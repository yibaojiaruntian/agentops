package com.ecut.agentops.service;

import com.ecut.agentops.config.ProjectConfig;
import com.ecut.agentops.mapper.AlertMapper;
import com.ecut.agentops.mapper.IncidentMapper;
import com.ecut.agentops.model.Alert;
import com.ecut.agentops.model.AlertStatus;
import com.ecut.agentops.model.Incident;
import com.ecut.agentops.model.IncidentSource;
import com.ecut.agentops.model.Severity;
import com.ecut.agentops.web.dto.Dto;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 告警接入：指纹去重、同服务时间窗合并、resolved 恢复处理（规格 9.3）。
 */
@Service
public class AlertService {

    private static final Logger log = LoggerFactory.getLogger(AlertService.class);
    private static final int DEFAULT_DEDUPE_WINDOW_SECONDS = 120;

    private final IncidentMapper incidentMapper;
    private final AlertMapper alertMapper;
    private final IncidentService incidentService;
    private final NotificationService notificationService;
    private final int dedupeWindowSeconds;
    private final TransactionTemplate txTemplate;
    private final IncidentCorrelationService correlationService;
    private final ConcurrentHashMap<String, Object> ingestLocks = new ConcurrentHashMap<>();

    public AlertService(IncidentMapper incidentMapper,
                        AlertMapper alertMapper,
                        IncidentService incidentService,
                        NotificationService notificationService) {
        this(incidentMapper, alertMapper, incidentService, notificationService,
                DEFAULT_DEDUPE_WINDOW_SECONDS, null, null);
    }

    @Autowired
    public AlertService(IncidentMapper incidentMapper,
                        AlertMapper alertMapper,
                        IncidentService incidentService,
                        NotificationService notificationService,
                        ProjectConfig projectConfig,
                        PlatformTransactionManager transactionManager,
                        IncidentCorrelationService correlationService) {
        this(incidentMapper, alertMapper, incidentService, notificationService,
                projectConfig == null ? DEFAULT_DEDUPE_WINDOW_SECONDS
                        : projectConfig.alertDedupeWindowSeconds(),
                transactionManager == null ? null : new TransactionTemplate(transactionManager),
                correlationService);
    }

    AlertService(IncidentMapper incidentMapper,
                 AlertMapper alertMapper,
                 IncidentService incidentService,
                 NotificationService notificationService,
                 int dedupeWindowSeconds,
                 TransactionTemplate txTemplate) {
        this(incidentMapper, alertMapper, incidentService, notificationService,
                dedupeWindowSeconds, txTemplate, null);
    }

    AlertService(IncidentMapper incidentMapper,
                 AlertMapper alertMapper,
                 IncidentService incidentService,
                 NotificationService notificationService,
                 int dedupeWindowSeconds,
                 TransactionTemplate txTemplate,
                 IncidentCorrelationService correlationService) {
        this.incidentMapper = incidentMapper;
        this.alertMapper = alertMapper;
        this.incidentService = incidentService;
        this.notificationService = notificationService;
        this.dedupeWindowSeconds = Math.max(0, dedupeWindowSeconds);
        this.txTemplate = txTemplate;
        this.correlationService = correlationService;
    }

    /**
     * 接入一条归一化告警。
     * 按 orgId 串行加锁并在锁内开启事务：同一服务并发告警不会重复建事故；
     * 不同服务级联告警也必须有先后提交顺序，后到事故的轻量关联才能看到先到事故并成组。
     */
    public Dto.AlertIngestView ingest(AlertPayloadParser.NormalizedAlert normalized) {
        Long orgId = com.ecut.agentops.auth.AuthContext.DEFAULT_ORG_ID;
        String lockKey = "org:" + orgId;
        Object lock = ingestLocks.computeIfAbsent(lockKey, key -> new Object());
        synchronized (lock) {
            if (txTemplate == null) {
                return doIngest(normalized, orgId);
            }
            return txTemplate.execute(status -> doIngest(normalized, orgId));
        }
    }

    /**
     * 事务内的告警接入逻辑：
     * 1) 同指纹存在活动事故 → 并入该事故；
     * 2) 否则同服务存在开始时间在去重窗口内的活动事故 → 并入该事故；
     * 3) resolved 告警再按最近同指纹/最近同服务（需含同指纹 firing 告警）收口到已有事故，仍找不到则幂等忽略；
     * 4) firing 告警找不到活动事故时新建事故。
     * 告警始终作为独立记录追加。
     */
    private Dto.AlertIngestView doIngest(AlertPayloadParser.NormalizedAlert normalized, Long orgId) {
        String fingerprint = AlertFingerprint.of(normalized.source(), normalized.alertName(),
                normalized.serviceName());

        AlertStatus alertStatus = AlertStatus.parse(normalized.status());
        List<Incident> sameFingerprint = incidentMapper.selectByFingerprint(fingerprint, orgId);
        Incident incident = sameFingerprint.isEmpty() ? null : sameFingerprint.get(0);
        boolean merged = true;
        if (incident == null) {
            List<Incident> sameService = incidentMapper.selectByServiceName(normalized.serviceName(), orgId);
            incident = findWithinDedupeWindow(sameService, normalized.startsAt());
        }
        if (incident == null && alertStatus == AlertStatus.resolved) {
            incident = findResolvedTarget(fingerprint, normalized.serviceName(), orgId);
        }
        if (incident == null && alertStatus == AlertStatus.resolved) {
            // 孤立的 resolved 告警：不新建幽灵事故、不落库，幂等受理
            log.info("忽略无关联事故的恢复告警: source={}, alertName={}, service={}",
                    normalized.source(), normalized.alertName(), normalized.serviceName());
            return new Dto.AlertIngestView(null, null, 0, false);
        }
        if (incident == null) {
            merged = false;
            incident = incidentService.createOrReuse(
                    orgId,
                    normalized.alertName(),
                    parseSeverity(normalized.severity()),
                    null,
                    null,
                    normalized.serviceName(),
                    IncidentSource.webhook,
                    fingerprint,
                    normalized.startsAt());
            // 轻量关联：同一时间簇 + 静态上下游关系 → 事故组 / 根因事故；失败不影响告警入库
            if (correlationService != null) {
                try {
                    correlationService.linkNewIncident(incident);
                } catch (Exception e) {
                    log.warn("告警关联失败，保留独立事故: incidentId={}, error={}",
                            incident.getId(), e.getClass().getSimpleName());
                }
            }
        }

        LocalDateTime now = LocalDateTime.now();
        Alert alert = new Alert();
        alert.setIncidentId(incident.getId());
        alert.setSource(normalized.source());
        alert.setAlertName(normalized.alertName());
        alert.setRawPayload(normalized.rawJson());
        alert.setStatus(alertStatus);
        alert.setReceivedAt(now);
        alert.setFingerprint(fingerprint);
        if (alert.getStatus() == AlertStatus.resolved) {
            alert.setResolvedAt(now);
        }
        alertMapper.insert(alert);

        // 只有新建事故的首条 firing 告警发通知；合并告警不重复通知，通知失败不影响告警入库
        if (!merged && alert.getStatus() == AlertStatus.firing) {
            try {
                notificationService.notifyIncidentStarted(incident, alert);
            } catch (Exception e) {
                log.warn("通知记录写入失败: incidentId={}, error={}", incident.getId(),
                        e.getClass().getSimpleName());
            }
        }

        if (alert.getStatus() == AlertStatus.resolved) {
            // 同一指纹的告警恢复即代表该告警条件不再成立，历史 firing 记录一并标记恢复
            markPriorFiringResolved(incident.getId(), fingerprint, now);
            handleResolved(incident);
        }

        long count = alertMapper.countByIncidentId(incident.getId());
        return new Dto.AlertIngestView(incident.getId(), Dto.IncidentView.of(incident), count, merged);
    }

    /** 在同服务活动事故中选择开始时间与本次告警开始时间相差不超过去重窗口的事故。 */
    private Incident findWithinDedupeWindow(List<Incident> candidates, LocalDateTime alertStartsAt) {
        if (candidates == null || candidates.isEmpty()) {
            return null;
        }
        LocalDateTime anchor = alertStartsAt == null ? LocalDateTime.now() : alertStartsAt;
        for (Incident candidate : candidates) {
            LocalDateTime started = candidate.getStartedAt() != null
                    ? candidate.getStartedAt() : candidate.getCreatedAt();
            if (started == null) {
                continue;
            }
            long gap = Math.abs(Duration.between(started, anchor).getSeconds());
            if (gap <= dedupeWindowSeconds) {
                return candidate;
            }
        }
        return null;
    }

    /** 同指纹的历史 firing 告警标记为已恢复。 */
    private void markPriorFiringResolved(Long incidentId, String fingerprint, LocalDateTime resolvedAt) {
        for (Alert a : alertMapper.selectByIncidentId(incidentId)) {
            if (a.getStatus() == AlertStatus.firing && fingerprint.equals(a.getFingerprint())) {
                alertMapper.markResolved(a.getId(), AlertStatus.resolved, resolvedAt);
            }
        }
    }

    /** 告警恢复：该事故下全部告警均已恢复时，只写恢复时间，不改变诊断状态。 */
    private void handleResolved(Incident incident) {
        List<Alert> alerts = alertMapper.selectByIncidentId(incident.getId());
        boolean allResolved = alerts.stream().allMatch(a -> a.getStatus() == AlertStatus.resolved);
        if (allResolved && incident.getResolvedAt() == null) {
            LocalDateTime now = LocalDateTime.now();
            incidentMapper.updateStatus(incident.getId(), incident.getStatus(), now, now);
            incident.setResolvedAt(now);
        }
    }

    /** resolved 告警收口目标：最近同指纹事故，或最近同服务且含同指纹 firing 告警的事故。 */
    private Incident findResolvedTarget(String fingerprint, String serviceName, Long orgId) {
        List<Incident> byFingerprint = incidentMapper.selectLatestByFingerprint(fingerprint, orgId);
        if (!byFingerprint.isEmpty() && hasFiringAlert(byFingerprint.get(0).getId(), fingerprint)) {
            return byFingerprint.get(0);
        }
        List<Incident> byService = incidentMapper.selectLatestByServiceName(serviceName, orgId);
        if (!byService.isEmpty() && hasFiringAlert(byService.get(0).getId(), fingerprint)) {
            return byService.get(0);
        }
        return null;
    }

    private boolean hasFiringAlert(Long incidentId, String fingerprint) {
        return alertMapper.selectByIncidentId(incidentId).stream()
                .anyMatch(a -> a.getStatus() == AlertStatus.firing && fingerprint.equals(a.getFingerprint()));
    }

    @Transactional(readOnly = true)
    public List<Dto.AlertView> listByIncident(Long incidentId) {
        if (incidentId == null) {
            return List.of();
        }
        return alertMapper.selectByIncidentId(incidentId).stream()
                .map(Dto.AlertView::of)
                .toList();
    }

    private static Severity parseSeverity(String v) {
        if (v != null && Severity.isValid(v)) {
            return Severity.parse(v.toLowerCase());
        }
        return Severity.medium;
    }
}
