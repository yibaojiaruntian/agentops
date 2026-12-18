package com.ecut.agentops.service;

import com.ecut.agentops.model.Alert;
import com.ecut.agentops.model.AlertStatus;
import com.ecut.agentops.model.Incident;
import com.ecut.agentops.model.IncidentStatus;
import com.ecut.agentops.repo.AlertRepository;
import com.ecut.agentops.repo.DiagnosisTaskRepository;
import com.ecut.agentops.repo.IncidentRepository;
import com.ecut.agentops.web.BusinessException;
import com.ecut.agentops.web.NotFoundException;
import com.ecut.agentops.web.dto.Dto;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 告警去重合并与事故状态流转的服务层集成测试（H2 内存库）。
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class AlertIngestionServiceTest {

    @Autowired
    private AlertService alertService;
    @Autowired
    private IncidentService incidentService;
    @Autowired
    private IncidentRepository incidentRepository;
    @Autowired
    private AlertRepository alertRepository;
    @Autowired
    private DiagnosisTaskRepository taskRepository;

    private AlertPayloadParser.NormalizedAlert firing(String name, String service) {
        return new AlertPayloadParser.NormalizedAlert("alertmanager", name, service, "high",
                "firing", LocalDateTime.now(), "{}");
    }

    private AlertPayloadParser.NormalizedAlert resolved(String name, String service) {
        return new AlertPayloadParser.NormalizedAlert("alertmanager", name, service, "high",
                "resolved", LocalDateTime.now(), "{}");
    }

    @Test
    void firstAlertCreatesIncident() {
        Dto.AlertIngestView view = alertService.ingest(firing("HighCPU", "order-service"));
        assertNotNull(view.incidentId());
        assertEquals(1, incidentRepository.count());
        assertEquals(IncidentStatus.NEW, incidentRepository.findById(view.incidentId()).orElseThrow().getStatus());
    }

    @Test
    void duplicateAlertMergesIntoSameIncident() {
        Dto.AlertIngestView first = alertService.ingest(firing("HighCPU", "order-service"));
        Dto.AlertIngestView second = alertService.ingest(firing("HighCPU", "order-service"));

        assertEquals(first.incidentId(), second.incidentId());
        assertEquals(1, incidentRepository.count());
        assertEquals(2, alertRepository.countByIncidentId(first.incidentId()));
        assertEquals(2, second.alertCount());
    }

    @Test
    void sameServiceDifferentAlertNameMergesIntoSameIncident() {
        Dto.AlertIngestView first = alertService.ingest(firing("HighCPU", "order-service"));
        Dto.AlertIngestView second = alertService.ingest(firing("HighMemory", "order-service"));

        assertEquals(first.incidentId(), second.incidentId());
        assertEquals(1, incidentRepository.count());
        assertEquals(2, alertRepository.countByIncidentId(first.incidentId()));
        // 事故标题以首次告警为准
        assertEquals("HighCPU", incidentRepository.findById(first.incidentId()).orElseThrow().getTitle());
    }

    @Test
    void differentServiceCreatesDifferentIncident() {
        Dto.AlertIngestView first = alertService.ingest(firing("HighCPU", "order-service"));
        Dto.AlertIngestView second = alertService.ingest(firing("HighCPU", "payment-service"));
        assertTrue(!first.incidentId().equals(second.incidentId()));
        assertEquals(2, incidentRepository.count());
    }

    @Test
    void resolvedAlertMarksIncidentResolved() {
        Dto.AlertIngestView firingView = alertService.ingest(firing("HighCPU", "order-service"));
        alertService.ingest(resolved("HighCPU", "order-service"));

        Incident incident = incidentRepository.findById(firingView.incidentId()).orElseThrow();
        assertNotNull(incident.getResolvedAt());

        // 同指纹的历史 firing 告警也一并标记恢复
        List<Alert> alerts = alertRepository.findByIncidentIdOrderByIdDesc(firingView.incidentId());
        assertEquals(2, alerts.size());
        assertTrue(alerts.stream().allMatch(a -> a.getStatus() == AlertStatus.resolved && a.getResolvedAt() != null));
    }

    @Test
    void singleResolvedAlertMarksIncidentResolved() {
        Dto.AlertIngestView view = alertService.ingest(resolved("HighCPU", "order-service"));
        Incident incident = incidentRepository.findById(view.incidentId()).orElseThrow();
        assertNotNull(incident.getResolvedAt());
        assertEquals(1, alertRepository.countByIncidentId(view.incidentId()));
    }

    @Test
    void incidentListIsGroupedByStatus() {
        alertService.ingest(firing("HighCPU", "order-service"));
        Dto.IncidentListView view = incidentService.listGrouped(null, null);
        assertEquals(1, view.total());
        assertEquals(1, view.groups().get("NEW").size());
        assertEquals(0, view.groups().get("COMPLETED").size());
        assertEquals(5, view.groups().size());
    }

    @Test
    void incidentListFiltersByServiceName() {
        alertService.ingest(firing("HighCPU", "order-service"));
        alertService.ingest(firing("HighCPU", "payment-service"));

        Dto.IncidentListView filtered = incidentService.listGrouped(null, "order-service");
        assertEquals(1, filtered.total());
        assertEquals(1, filtered.groups().get("NEW").size());
    }

    @Test
    void illegalIncidentTransitionIsRejected() {
        Dto.AlertIngestView view = alertService.ingest(firing("HighCPU", "order-service"));
        assertThrows(BusinessException.class,
                () -> incidentService.transit(view.incidentId(), IncidentStatus.COMPLETED));
        assertEquals(IncidentStatus.NEW,
                incidentRepository.findById(view.incidentId()).orElseThrow().getStatus());
    }

    @Test
    void legalIncidentTransitionSucceeds() {
        Dto.AlertIngestView view = alertService.ingest(firing("HighCPU", "order-service"));
        Incident incident = incidentService.transit(view.incidentId(), IncidentStatus.TRIAGED);
        assertEquals(IncidentStatus.TRIAGED, incident.getStatus());
    }

    @Test
    void missingIncidentRaisesNotFound() {
        assertThrows(NotFoundException.class, () -> incidentService.detail(999999L));
    }

    @Test
    void alertsForUnknownIncidentReturnEmptyList() {
        assertEquals(0, alertService.listByIncident(999999L).size());
    }

    @Test
    void detailIncludesAlerts() {
        Dto.AlertIngestView view = alertService.ingest(firing("HighCPU", "order-service"));
        Dto.IncidentDetailView detail = incidentService.detail(view.incidentId());
        assertEquals(view.incidentId(), detail.incident().id());
        assertEquals(1, detail.alerts().size());
    }

    @Test
    void creatingTaskWithSameFingerprintReusesIncident() {
        Dto.AlertIngestView view = alertService.ingest(firing("HighCPU", "order-service"));
        String fingerprint = AlertFingerprint.of("alertmanager", "HighCPU", "order-service");
        Incident reused = incidentService.createOrReuse("HighCPU",
                com.ecut.agentops.model.Severity.high, null, null, "order-service",
                com.ecut.agentops.model.IncidentSource.webhook, fingerprint, LocalDateTime.now());
        assertEquals(view.incidentId(), reused.getId());
        assertEquals(1, incidentRepository.count());
    }

    @Test
    void taskIllegalTransitionIsRejected() {
        Dto.AlertIngestView view = alertService.ingest(firing("HighCPU", "order-service"));
        var task = incidentService.createTask(view.incidentId(), com.ecut.agentops.model.DiagnosisMethod.llm);
        assertThrows(BusinessException.class,
                () -> incidentService.transitTask(task.getId(), com.ecut.agentops.model.DiagnosisTaskStatus.COMPLETED));
        // 非法流转后任务状态不变
        assertEquals(com.ecut.agentops.model.DiagnosisTaskStatus.PENDING,
                taskRepository.findById(task.getId()).orElseThrow().getStatus());
    }

    @Test
    void taskLegalTransitionSucceeds() {
        Dto.AlertIngestView view = alertService.ingest(firing("HighCPU", "order-service"));
        var task = incidentService.createTask(view.incidentId(), com.ecut.agentops.model.DiagnosisMethod.llm);
        assertEquals(com.ecut.agentops.model.DiagnosisTaskStatus.RUNNING,
                incidentService.transitTask(task.getId(), com.ecut.agentops.model.DiagnosisTaskStatus.RUNNING).getStatus());
    }

    @Test
    void manualCreateWithSameFingerprintReusesIncident() {
        String fingerprint = AlertFingerprint.of("manual", "手动录入事故", "order-service");
        Incident first = incidentService.createOrReuse("手动录入事故",
                com.ecut.agentops.model.Severity.medium, null, null, "order-service",
                com.ecut.agentops.model.IncidentSource.manual, fingerprint, LocalDateTime.now());
        Incident second = incidentService.createOrReuse("手动录入事故",
                com.ecut.agentops.model.Severity.medium, null, null, "order-service",
                com.ecut.agentops.model.IncidentSource.manual, fingerprint, LocalDateTime.now());
        assertEquals(first.getId(), second.getId());
        assertEquals(1, incidentRepository.count());
    }

    @Test
    void summaryUpdateDoesNotChangeStatus() {
        Dto.AlertIngestView view = alertService.ingest(firing("HighCPU", "order-service"));
        Incident updated = incidentService.updateSummary(view.incidentId(), "初步判断为 CPU 饱和", null, null);
        assertEquals("初步判断为 CPU 饱和", updated.getSummary());
        assertEquals(IncidentStatus.NEW, updated.getStatus());
    }

    @Test
    void rawPayloadIsRetained() {
        Dto.AlertIngestView view = alertService.ingest(
                new AlertPayloadParser.NormalizedAlert("alertmanager", "HighCPU", "order-service",
                        "high", "firing", LocalDateTime.now(), "{\"foo\":\"bar\"}"));
        List<Alert> alerts = alertRepository.findByIncidentIdOrderByIdDesc(view.incidentId());
        assertEquals("{\"foo\":\"bar\"}", alerts.get(0).getRawPayload());
    }
}
