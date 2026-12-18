package com.ecut.agentops.service;

import com.ecut.agentops.model.Alert;
import com.ecut.agentops.model.AlertStatus;
import com.ecut.agentops.model.Incident;
import com.ecut.agentops.model.IncidentSource;
import com.ecut.agentops.model.IncidentStatus;
import com.ecut.agentops.model.Severity;
import com.ecut.agentops.repo.AlertRepository;
import com.ecut.agentops.repo.IncidentRepository;
import com.ecut.agentops.web.dto.Dto;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 告警接入：指纹去重、活动事故合并、resolved 恢复处理（规格 9.3）。
 */
@Service
public class AlertService {

    private final IncidentRepository incidentRepository;
    private final AlertRepository alertRepository;
    private final IncidentService incidentService;

    public AlertService(IncidentRepository incidentRepository,
                        AlertRepository alertRepository,
                        IncidentService incidentService) {
        this.incidentRepository = incidentRepository;
        this.alertRepository = alertRepository;
        this.incidentService = incidentService;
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

        Optional<Incident> target = incidentRepository.findActiveByFingerprint(fingerprint).stream().findFirst();
        boolean merged = true;
        if (target.isEmpty()) {
            target = incidentRepository.findActiveByServiceName(normalized.serviceName()).stream().findFirst();
        }
        if (target.isEmpty()) {
            merged = false;
            Incident created = incidentService.createOrReuse(
                    normalized.alertName(),
                    parseSeverity(normalized.severity()),
                    null,
                    null,
                    normalized.serviceName(),
                    IncidentSource.webhook,
                    fingerprint,
                    normalized.startsAt());
            target = Optional.of(created);
        }

        Incident incident = target.get();

        Alert alert = new Alert();
        alert.setIncidentId(incident.getId());
        alert.setSource(normalized.source());
        alert.setAlertName(normalized.alertName());
        alert.setRawPayload(normalized.rawJson());
        alert.setStatus(AlertStatus.parse(normalized.status()));
        alert.setReceivedAt(LocalDateTime.now());
        alert.setFingerprint(fingerprint);
        if (alert.getStatus() == AlertStatus.resolved) {
            alert.setResolvedAt(LocalDateTime.now());
        }
        alertRepository.save(alert);

        if (alert.getStatus() == AlertStatus.resolved) {
            // 同一指纹的告警恢复即代表该告警条件不再成立，历史 firing 记录一并标记恢复
            markPriorFiringResolved(incident.getId(), fingerprint, alert.getResolvedAt());
            handleResolved(incident);
        }

        long count = alertRepository.countByIncidentId(incident.getId());
        return new Dto.AlertIngestView(incident.getId(), Dto.IncidentView.of(incident), count, merged);
    }

    /** 同指纹的历史 firing 告警标记为已恢复。 */
    private void markPriorFiringResolved(Long incidentId, String fingerprint, LocalDateTime resolvedAt) {
        for (Alert a : alertRepository.findByIncidentIdOrderByIdDesc(incidentId)) {
            if (a.getStatus() == AlertStatus.firing && fingerprint.equals(a.getFingerprint())) {
                a.setStatus(AlertStatus.resolved);
                a.setResolvedAt(resolvedAt);
                alertRepository.save(a);
            }
        }
    }

    /** 告警恢复：该事故下全部告警均已恢复时，标记事故已恢复。 */
    private void handleResolved(Incident incident) {
        List<Alert> alerts = alertRepository.findByIncidentIdOrderByIdDesc(incident.getId());
        boolean allResolved = alerts.stream().allMatch(a -> a.getStatus() == AlertStatus.resolved);
        if (allResolved && incident.getResolvedAt() == null) {
            incident.setResolvedAt(LocalDateTime.now());
            if (incident.getStatus() == IncidentStatus.NEW || incident.getStatus() == IncidentStatus.TRIAGED
                    || incident.getStatus() == IncidentStatus.INVESTIGATING) {
                incident.setStatus(IncidentStatus.COMPLETED);
            }
            incidentRepository.save(incident);
        }
    }

    @Transactional(readOnly = true)
    public List<Dto.AlertView> listByIncident(Long incidentId) {
        if (incidentId == null) {
            return List.of();
        }
        return alertRepository.findByIncidentIdOrderByIdDesc(incidentId).stream()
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
