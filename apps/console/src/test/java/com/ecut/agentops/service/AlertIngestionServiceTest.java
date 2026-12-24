package com.ecut.agentops.service;

import com.ecut.agentops.model.Alert;
import com.ecut.agentops.model.AlertStatus;
import com.ecut.agentops.model.Incident;
import com.ecut.agentops.model.IncidentStatus;
import com.ecut.agentops.mapper.AlertMapper;
import com.ecut.agentops.mapper.DiagnosisTaskMapper;
import com.ecut.agentops.mapper.IncidentMapper;
import com.ecut.agentops.mapper.NotificationMapper;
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
import static org.junit.jupiter.api.Assertions.assertNull;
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
    private IncidentMapper incidentMapper;
    @Autowired
    private AlertMapper alertMapper;
    @Autowired
    private DiagnosisTaskMapper taskMapper;
    @Autowired
    private NotificationMapper notificationMapper;

    private AlertPayloadParser.NormalizedAlert firing(String name, String service) {
        return new AlertPayloadParser.NormalizedAlert("alertmanager", name, service, "high",
                "firing", LocalDateTime.now(), "{}");
    }

    private AlertPayloadParser.NormalizedAlert firingAt(String name, String service, LocalDateTime startsAt) {
        return new AlertPayloadParser.NormalizedAlert("alertmanager", name, service, "high",
                "firing", startsAt, "{}");
    }

    private AlertPayloadParser.NormalizedAlert resolved(String name, String service) {
        return new AlertPayloadParser.NormalizedAlert("alertmanager", name, service, "high",
                "resolved", LocalDateTime.now(), "{}");
    }

    @Test
    void firstAlertCreatesIncident() {
        Dto.AlertIngestView view = alertService.ingest(firing("HighCPU", "order-service"));
        assertNotNull(view.incidentId());
        assertEquals(1, incidentMapper.count());
        assertEquals(IncidentStatus.NEW, incidentMapper.selectById(view.incidentId()).getStatus());
    }

    @Test
    void duplicateAlertMergesIntoSameIncident() {
        Dto.AlertIngestView first = alertService.ingest(firing("HighCPU", "order-service"));
        Dto.AlertIngestView second = alertService.ingest(firing("HighCPU", "order-service"));

        assertEquals(first.incidentId(), second.incidentId());
        assertEquals(1, incidentMapper.count());
        assertEquals(2, alertMapper.countByIncidentId(first.incidentId()));
        assertEquals(2, second.alertCount());
        // 只有新建事故触发一次通知，合并告警不重复通知
        assertEquals(1, notificationMapper.count());
        var notes = notificationMapper.selectByIncidentId(first.incidentId());
        assertEquals(1, notes.size());
        assertEquals("Investigation Started", notes.get(0).getTitle());
        assertEquals("mock", notes.get(0).getChannel());
        assertEquals("mock", notes.get(0).getStatus());
    }

    @Test
    void resolvedAlertWithoutExistingIncidentIsIdempotentlyIgnored() {
        Dto.AlertIngestView view = alertService.ingest(resolved("HighCPU", "order-service"));
        assertNull(view.incidentId());
        assertNull(view.incident());
        assertEquals(0, view.alertCount());
        assertEquals(0, incidentMapper.count());
        assertEquals(0, alertMapper.count());
        assertEquals(0, notificationMapper.count());
    }

    @Test
    void sameServiceDifferentAlertNameMergesIntoSameIncident() {
        Dto.AlertIngestView first = alertService.ingest(firing("HighCPU", "order-service"));
        Dto.AlertIngestView second = alertService.ingest(firing("HighMemory", "order-service"));

        assertEquals(first.incidentId(), second.incidentId());
        assertEquals(1, incidentMapper.count());
        assertEquals(2, alertMapper.countByIncidentId(first.incidentId()));
        // 事故标题以首次告警为准
        assertEquals("HighCPU", incidentMapper.selectById(first.incidentId()).getTitle());
    }

    @Test
    void sameServiceAlertOutsideDedupeWindowCreatesNewIncident() {
        LocalDateTime now = LocalDateTime.now();
        Dto.AlertIngestView first = alertService.ingest(
                firingAt("HighCPU", "order-service", now.minusMinutes(5)));
        Dto.AlertIngestView second = alertService.ingest(
                firingAt("HighMemory", "order-service", now));

        assertEquals(2, incidentMapper.count());
        assertTrue(!first.incidentId().equals(second.incidentId()));
    }

    @Test
    void differentServiceCreatesDifferentIncident() {
        Dto.AlertIngestView first = alertService.ingest(firing("HighCPU", "order-service"));
        Dto.AlertIngestView second = alertService.ingest(firing("HighCPU", "payment-service"));
        assertTrue(!first.incidentId().equals(second.incidentId()));
        assertEquals(2, incidentMapper.count());
    }

    @Test
    void resolvedAlertMarksIncidentResolved() {
        Dto.AlertIngestView firingView = alertService.ingest(firing("HighCPU", "order-service"));
        alertService.ingest(resolved("HighCPU", "order-service"));

        Incident incident = incidentMapper.selectById(firingView.incidentId());
        assertNotNull(incident.getResolvedAt());
        assertEquals(IncidentStatus.NEW, incident.getStatus());

        // 同指纹的历史 firing 告警也一并标记恢复
        List<Alert> alerts = alertMapper.selectByIncidentId(firingView.incidentId());
        assertEquals(2, alerts.size());
        assertTrue(alerts.stream().allMatch(a -> a.getStatus() == AlertStatus.resolved && a.getResolvedAt() != null));
    }

    @Test
    void resolvedAlertKeepsInvestigatingStatusAndAllowsCompletion() {
        Dto.AlertIngestView view = alertService.ingest(firing("HighCPU", "order-service"));
        incidentService.transit(view.incidentId(), IncidentStatus.INVESTIGATING);

        alertService.ingest(resolved("HighCPU", "order-service"));

        Incident incident = incidentMapper.selectById(view.incidentId());
        assertEquals(IncidentStatus.INVESTIGATING, incident.getStatus());
        assertNotNull(incident.getResolvedAt());
        Incident completed = incidentService.transit(view.incidentId(), IncidentStatus.COMPLETED);
        assertEquals(IncidentStatus.COMPLETED, completed.getStatus());
    }

    @Test
    void resolvedAlertForMergedAlertAttachesToCompletedIncident() {
        Dto.AlertIngestView first = alertService.ingest(firing("HighCPU", "order-service"));
        alertService.ingest(firing("HighMemory", "order-service"));
        incidentService.transit(first.incidentId(), IncidentStatus.INVESTIGATING);
        incidentService.transit(first.incidentId(), IncidentStatus.COMPLETED);

        Dto.AlertIngestView resolvedView = alertService.ingest(resolved("HighMemory", "order-service"));

        assertEquals(first.incidentId(), resolvedView.incidentId());
        assertEquals(1, incidentMapper.count());
        Incident incident = incidentMapper.selectById(first.incidentId());
        assertEquals(IncidentStatus.COMPLETED, incident.getStatus());
        List<Alert> alerts = alertMapper.selectByIncidentId(first.incidentId());
        assertEquals(3, alerts.size());
        long resolvedCount = alerts.stream().filter(a -> a.getStatus() == AlertStatus.resolved).count();
        assertEquals(2, resolvedCount);
    }

    @Test
    void resolvedAlertForOriginalFingerprintAttachesToCompletedIncident() {
        Dto.AlertIngestView first = alertService.ingest(firing("HighCPU", "order-service"));
        incidentService.transit(first.incidentId(), IncidentStatus.INVESTIGATING);
        incidentService.transit(first.incidentId(), IncidentStatus.COMPLETED);

        Dto.AlertIngestView resolvedView = alertService.ingest(resolved("HighCPU", "order-service"));

        assertEquals(first.incidentId(), resolvedView.incidentId());
        assertEquals(1, incidentMapper.count());
        assertEquals(2, alertMapper.countByIncidentId(first.incidentId()));
    }

    @Test
    void resolvedAlertWithNoMatchingHistoricalAlertIsIgnored() {
        Dto.AlertIngestView first = alertService.ingest(firing("HighCPU", "order-service"));
        incidentService.transit(first.incidentId(), IncidentStatus.INVESTIGATING);
        incidentService.transit(first.incidentId(), IncidentStatus.COMPLETED);

        Dto.AlertIngestView resolvedView = alertService.ingest(resolved("HighMemory", "order-service"));

        assertNull(resolvedView.incidentId());
        assertEquals(1, incidentMapper.count());
        assertEquals(1, alertMapper.countByIncidentId(first.incidentId()));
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
                incidentMapper.selectById(view.incidentId()).getStatus());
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
        assertEquals(1, incidentMapper.count());
    }

    @Test
    void taskIllegalTransitionIsRejected() {
        Dto.AlertIngestView view = alertService.ingest(firing("HighCPU", "order-service"));
        var task = incidentService.createTask(view.incidentId(), com.ecut.agentops.model.DiagnosisMethod.llm);
        assertThrows(BusinessException.class,
                () -> incidentService.transitTask(task.getId(), com.ecut.agentops.model.DiagnosisTaskStatus.COMPLETED));
        // 非法流转后任务状态不变
        assertEquals(com.ecut.agentops.model.DiagnosisTaskStatus.PENDING,
                taskMapper.selectById(task.getId()).getStatus());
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
        assertEquals(1, incidentMapper.count());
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
        List<Alert> alerts = alertMapper.selectByIncidentId(view.incidentId());
        assertEquals("{\"foo\":\"bar\"}", alerts.get(0).getRawPayload());
    }
}
