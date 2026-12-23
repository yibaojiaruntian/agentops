package com.ecut.agentops.service;

import com.ecut.agentops.mapper.AlertMapper;
import com.ecut.agentops.mapper.IncidentMapper;
import com.ecut.agentops.model.Alert;
import com.ecut.agentops.model.AlertStatus;
import com.ecut.agentops.model.Incident;
import com.ecut.agentops.model.IncidentSource;
import com.ecut.agentops.model.IncidentStatus;
import com.ecut.agentops.model.Severity;
import com.ecut.agentops.web.dto.Dto;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 告警接入：指纹去重、活动事故合并、resolved 恢复处理（规格 9.3）。
 */
@Service
public class AlertService {

    private static final Logger log = LoggerFactory.getLogger(AlertService.class);

    private final IncidentMapper incidentMapper;
    private final AlertMapper alertMapper;
    private final IncidentService incidentService;
    private final NotificationService notificationService;
    private final RemoteCaptureService remoteCapture;

    public AlertService(IncidentMapper incidentMapper,
                        AlertMapper alertMapper,
                        IncidentService incidentService,
                        NotificationService notificationService,
                        RemoteCaptureService remoteCapture) {
        this.incidentMapper = incidentMapper;
        this.alertMapper = alertMapper;
        this.incidentService = incidentService;
        this.notificationService = notificationService;
        this.remoteCapture = remoteCapture;
    }

    /**
     * 接入一条归一化告警。
     * 1) 同指纹存在活动事故 → 并入该事故；
     * 2) 否则同服务存在活动事故 → 并入该事故（同服务多指标合并）；
     * 3) 否则新建事故。
     * 告警始终作为独立记录追加。
     */
    @Transactional
    public Dto.AlertIngestView ingest(AlertPayloadParser.NormalizedAlert normalized) {
        String fingerprint = AlertFingerprint.of(normalized.source(), normalized.alertName(),
                normalized.serviceName());

        Long orgId = com.ecut.agentops.auth.AuthContext.DEFAULT_ORG_ID;
        List<Incident> sameFingerprint = incidentMapper.selectByFingerprint(fingerprint, orgId);
        Incident incident = sameFingerprint.isEmpty() ? null : sameFingerprint.get(0);
        boolean merged = true;
        if (incident == null) {
            List<Incident> sameService = incidentMapper.selectByServiceName(normalized.serviceName(), orgId);
            if (!sameService.isEmpty()) {
                incident = sameService.get(0);
            }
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
        }

        LocalDateTime now = LocalDateTime.now();
        Alert alert = new Alert();
        alert.setIncidentId(incident.getId());
        alert.setSource(normalized.source());
        alert.setAlertName(normalized.alertName());
        alert.setRawPayload(normalized.rawJson());
        alert.setStatus(AlertStatus.parse(normalized.status()));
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

        // 新建事故的首条 firing 告警触发一次取证（合并/恢复不重复取证）；失败只记日志、不阻断入库
        if (!merged && alert.getStatus() == AlertStatus.firing) {
            final Long incidentId = incident.getId();
            try {
                remoteCapture.captureEventAsync(incident.getStartedAt(), result -> {
                    if (result != null && !result.ok()) {
                        log.warn("事故 {} 取证未完成: {}", incidentId, result.error());
                    }
                });
            } catch (Exception e) {
                log.warn("事故 {} 取证触发失败: {}", incidentId, e.getMessage());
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

    /** 同指纹的历史 firing 告警标记为已恢复。 */
    private void markPriorFiringResolved(Long incidentId, String fingerprint, LocalDateTime resolvedAt) {
        for (Alert a : alertMapper.selectByIncidentId(incidentId)) {
            if (a.getStatus() == AlertStatus.firing && fingerprint.equals(a.getFingerprint())) {
                alertMapper.markResolved(a.getId(), AlertStatus.resolved, resolvedAt);
            }
        }
    }

    /** 告警恢复：该事故下全部告警均已恢复时，标记事故已恢复。 */
    private void handleResolved(Incident incident) {
        List<Alert> alerts = alertMapper.selectByIncidentId(incident.getId());
        boolean allResolved = alerts.stream().allMatch(a -> a.getStatus() == AlertStatus.resolved);
        if (allResolved && incident.getResolvedAt() == null) {
            LocalDateTime now = LocalDateTime.now();
            incidentMapper.updateStatus(incident.getId(), incident.getStatus(), now, now);
            incident.setResolvedAt(now);
            if (incident.getStatus() == IncidentStatus.NEW || incident.getStatus() == IncidentStatus.TRIAGED
                    || incident.getStatus() == IncidentStatus.INVESTIGATING) {
                incidentMapper.updateStatus(incident.getId(), IncidentStatus.COMPLETED, now, now);
                incident.setStatus(IncidentStatus.COMPLETED);
            }
        }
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
