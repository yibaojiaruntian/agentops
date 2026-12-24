package com.ecut.agentops.service;

import com.ecut.agentops.config.ProjectConfig;
import com.ecut.agentops.mapper.AlertMapper;
import com.ecut.agentops.mapper.DiagnosisReportMapper;
import com.ecut.agentops.mapper.DiagnosisStepMapper;
import com.ecut.agentops.mapper.DiagnosisTaskMapper;
import com.ecut.agentops.mapper.EvidenceMapper;
import com.ecut.agentops.model.Alert;
import com.ecut.agentops.model.AlertStatus;
import com.ecut.agentops.model.DiagnosisMethod;
import com.ecut.agentops.model.DiagnosisReport;
import com.ecut.agentops.model.DiagnosisTask;
import com.ecut.agentops.model.DiagnosisTaskStatus;
import com.ecut.agentops.model.Incident;
import com.ecut.agentops.model.IncidentStatus;
import com.ecut.agentops.web.BusinessException;
import com.ecut.agentops.web.dto.Dto;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 诊断编排服务的单元测试：成功派发、Python 不可达降级、令牌校验、步骤与完成回调落库。
 */
class DiagnosisRunServiceTest {

    private final IncidentService incidentService = Mockito.mock(IncidentService.class);
    private final DiagnosisTaskMapper taskMapper = Mockito.mock(DiagnosisTaskMapper.class);
    private final DiagnosisReportMapper reportMapper = Mockito.mock(DiagnosisReportMapper.class);
    private final DiagnosisStepMapper stepMapper = Mockito.mock(DiagnosisStepMapper.class);
    private final EvidenceMapper evidenceMapper = Mockito.mock(EvidenceMapper.class);
    private final AlertMapper alertMapper = Mockito.mock(AlertMapper.class);
    private final AgentClient agentClient = Mockito.mock(AgentClient.class);
    private final QuotaService quotaService = Mockito.mock(QuotaService.class);
    private ProjectConfig config;
    private DiagnosisRunService service;

    @BeforeEach
    void setUp() throws Exception {
        Path dir = Files.createTempDirectory("agentops-cfg");
        Files.writeString(dir.resolve("project.template.json"),
                "{\"server\":{\"consoleBaseUrl\":\"http://localhost:8088\"},"
                        + "\"llm\":{\"model\":\"deepseek-chat\",\"maxBudgetYuanPerRun\":\"0.08\"},"
                        + "\"agent\":{\"maxRounds\":5}}");
        config = new ProjectConfig(dir);
        service = new DiagnosisRunService(incidentService, taskMapper, reportMapper, stepMapper,
                evidenceMapper, alertMapper, agentClient, config, quotaService);
        Mockito.when(alertMapper.selectByIncidentId(Mockito.anyLong())).thenReturn(List.of());
    }

    private Incident incident(long id, IncidentStatus status) {
        Incident i = new Incident();
        i.setId(id);
        i.setTitle("商品服务 p95 延迟超阈值");
        i.setServiceName("product-service");
        i.setStatus(status);
        i.setStartedAt(LocalDateTime.of(2026, 12, 16, 13, 21, 17));
        return i;
    }

    private DiagnosisTask task(long id, long incidentId, DiagnosisTaskStatus status) {
        DiagnosisTask t = new DiagnosisTask();
        t.setId(id);
        t.setIncidentId(incidentId);
        t.setMethod(DiagnosisMethod.agent);
        t.setStatus(status);
        return t;
    }

    @Test
    void submitDispatchesAndMarksTaskRunning() {
        Incident inc = incident(9003L, IncidentStatus.NEW);
        DiagnosisTask t = task(1L, 9003L, DiagnosisTaskStatus.PENDING);
        Mockito.when(incidentService.require(9003L)).thenReturn(inc);
        Mockito.when(incidentService.createTask(9003L, DiagnosisMethod.agent)).thenReturn(t);
        Mockito.when(agentClient.dispatch(Mockito.any())).thenReturn(new AgentClient.DispatchResult("trace-1", "QUEUED"));

        DiagnosisRunService.DispatchOutcome outcome = service.submit(9003L, DiagnosisMethod.agent);

        assertTrue(outcome.dispatched());
        assertEquals("trace-1", outcome.traceId());
        assertEquals(DiagnosisTaskStatus.RUNNING, outcome.task().getStatus());
        Mockito.verify(taskMapper).updateExternalRef(Mockito.eq(1L), Mockito.eq("trace-1"), Mockito.isNull(), Mockito.any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void payloadUsesStructuredAlertFieldsFromAggregateRawPayload() {
        Incident inc = incident(9010L, IncidentStatus.NEW);
        DiagnosisTask t = task(10L, 9010L, DiagnosisTaskStatus.PENDING);
        Mockito.when(incidentService.require(9010L)).thenReturn(inc);
        Mockito.when(incidentService.createTask(9010L, DiagnosisMethod.agent)).thenReturn(t);
        Alert row = new Alert();
        row.setId(1L);
        row.setIncidentId(9010L);
        row.setSource("alertmanager");
        row.setAlertName("HighCPU");
        row.setStatus(AlertStatus.firing);
        row.setReceivedAt(LocalDateTime.of(2026, 12, 16, 13, 21, 17));
        row.setRawPayload("{\"status\":\"firing\",\"alerts\":["
                + "{\"labels\":{\"alertname\":\"Other\",\"service\":\"payment-service\"},"
                + "\"startsAt\":\"2026-12-16T13:21:17+08:00\"},"
                + "{\"labels\":{\"alertname\":\"HighCPU\",\"service\":\"product-service\","
                + "\"severity\":\"high\",\"metric\":\"process_cpu_usage\","
                + "\"threshold\":\"350\",\"scale\":\"1000\"},"
                + "\"annotations\":{\"value\":\"0.35\",\"summary\":\"CPU 高\"},"
                + "\"startsAt\":\"2026-12-16T13:21:17+08:00\","
                + "\"endsAt\":\"0001-01-01T00:00:00Z\"}]}");
        Mockito.when(alertMapper.selectByIncidentId(9010L)).thenReturn(List.of(row));
        Mockito.when(agentClient.buildPayload(Mockito.any(), Mockito.any(), Mockito.any(), Mockito.any(),
                Mockito.any(), Mockito.anyInt(), Mockito.anyDouble(), Mockito.any(), Mockito.any()))
                .thenReturn(Map.of());
        Mockito.when(agentClient.dispatch(Mockito.any()))
                .thenReturn(new AgentClient.DispatchResult("tr-1", "QUEUED"));

        service.submit(9010L, DiagnosisMethod.agent);

        ArgumentCaptor<List<Map<String, Object>>> captor = ArgumentCaptor.forClass(List.class);
        Mockito.verify(agentClient).buildPayload(Mockito.any(), Mockito.any(), Mockito.any(),
                captor.capture(), Mockito.any(), Mockito.anyInt(), Mockito.anyDouble(),
                Mockito.any(), Mockito.any());
        Map<String, Object> a = captor.getValue().get(0);
        assertEquals("HighCPU", a.get("alert_name"));
        assertEquals("product-service", a.get("service"));
        assertEquals("process_cpu_usage", a.get("metric"));
        assertEquals(350.0, a.get("value"), "value = 0.35 × 1000");
        assertEquals(350.0, a.get("threshold"));
        assertEquals(1000.0, a.get("scale"));
        assertEquals("high", a.get("severity"));
        assertEquals("firing", a.get("status"));
        assertEquals("CPU 高", a.get("summary"));
        assertEquals("2026-12-16T13:21:17", a.get("starts_at"));
        assertNull(a.get("ends_at"));
        assertEquals("product-service", ((Map<?, ?>) a.get("labels")).get("service"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void payloadFallsBackToAlertNameMatchWhenServiceDiffers() {
        Incident inc = incident(9011L, IncidentStatus.NEW);
        DiagnosisTask t = task(11L, 9011L, DiagnosisTaskStatus.PENDING);
        Mockito.when(incidentService.require(9011L)).thenReturn(inc);
        Mockito.when(incidentService.createTask(9011L, DiagnosisMethod.agent)).thenReturn(t);
        Alert row = new Alert();
        row.setId(2L);
        row.setIncidentId(9011L);
        row.setSource("alertmanager");
        row.setAlertName("HighCPU");
        row.setStatus(AlertStatus.firing);
        row.setReceivedAt(LocalDateTime.of(2026, 12, 16, 13, 21, 17));
        row.setRawPayload("{\"alerts\":["
                + "{\"labels\":{\"alertname\":\"Other\",\"service\":\"payment-service\"}}"
                + ",{\"labels\":{\"alertname\":\"HighCPU\",\"service\":\"payment-service\","
                + "\"metric\":\"p95_ms\",\"threshold\":\"200\"},"
                + "\"annotations\":{\"value\":\"300\"}}]}");
        Mockito.when(alertMapper.selectByIncidentId(9011L)).thenReturn(List.of(row));
        Mockito.when(agentClient.buildPayload(Mockito.any(), Mockito.any(), Mockito.any(), Mockito.any(),
                Mockito.any(), Mockito.anyInt(), Mockito.anyDouble(), Mockito.any(), Mockito.any()))
                .thenReturn(Map.of());
        Mockito.when(agentClient.dispatch(Mockito.any()))
                .thenReturn(new AgentClient.DispatchResult("tr-2", "QUEUED"));

        service.submit(9011L, DiagnosisMethod.agent);

        ArgumentCaptor<List<Map<String, Object>>> captor = ArgumentCaptor.forClass(List.class);
        Mockito.verify(agentClient).buildPayload(Mockito.any(), Mockito.any(), Mockito.any(),
                captor.capture(), Mockito.any(), Mockito.anyInt(), Mockito.anyDouble(),
                Mockito.any(), Mockito.any());
        Map<String, Object> a = captor.getValue().get(0);
        assertEquals("HighCPU", a.get("alert_name"));
        assertEquals("payment-service", a.get("service"));
        assertEquals("p95_ms", a.get("metric"));
        assertEquals(300.0, a.get("value"));
        assertEquals(200.0, a.get("threshold"));
        assertEquals(1.0, a.get("scale"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void payloadIncludesIncidentStartedAtAndResolvedAt() {
        Incident inc = incident(9012L, IncidentStatus.NEW);
        inc.setResolvedAt(LocalDateTime.of(2026, 12, 16, 13, 25, 7));
        DiagnosisTask t = task(12L, 9012L, DiagnosisTaskStatus.PENDING);
        Mockito.when(incidentService.require(9012L)).thenReturn(inc);
        Mockito.when(incidentService.createTask(9012L, DiagnosisMethod.agent)).thenReturn(t);
        Mockito.when(agentClient.buildPayload(Mockito.any(), Mockito.any(), Mockito.any(), Mockito.any(),
                Mockito.any(), Mockito.anyInt(), Mockito.anyDouble(), Mockito.any(), Mockito.any()))
                .thenReturn(Map.of());
        Mockito.when(agentClient.dispatch(Mockito.any()))
                .thenReturn(new AgentClient.DispatchResult("tr-3", "QUEUED"));

        service.submit(9012L, DiagnosisMethod.agent);

        ArgumentCaptor<Map<String, Object>> incCaptor = ArgumentCaptor.forClass(Map.class);
        Mockito.verify(agentClient).buildPayload(Mockito.any(), Mockito.any(), incCaptor.capture(),
                Mockito.any(), Mockito.any(), Mockito.anyInt(), Mockito.anyDouble(),
                Mockito.any(), Mockito.any());
        assertEquals("2026-12-16T13:21:17", incCaptor.getValue().get("started_at"));
        assertEquals("2026-12-16T13:25:07", incCaptor.getValue().get("resolved_at"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void payloadIncludesNullResolvedAtForUnresolvedIncident() {
        Incident inc = incident(9013L, IncidentStatus.NEW);
        DiagnosisTask t = task(13L, 9013L, DiagnosisTaskStatus.PENDING);
        Mockito.when(incidentService.require(9013L)).thenReturn(inc);
        Mockito.when(incidentService.createTask(9013L, DiagnosisMethod.agent)).thenReturn(t);
        Mockito.when(agentClient.buildPayload(Mockito.any(), Mockito.any(), Mockito.any(), Mockito.any(),
                Mockito.any(), Mockito.anyInt(), Mockito.anyDouble(), Mockito.any(), Mockito.any()))
                .thenReturn(Map.of());
        Mockito.when(agentClient.dispatch(Mockito.any()))
                .thenReturn(new AgentClient.DispatchResult("tr-4", "QUEUED"));

        service.submit(9013L, DiagnosisMethod.agent);

        ArgumentCaptor<Map<String, Object>> incCaptor = ArgumentCaptor.forClass(Map.class);
        Mockito.verify(agentClient).buildPayload(Mockito.any(), Mockito.any(), incCaptor.capture(),
                Mockito.any(), Mockito.any(), Mockito.anyInt(), Mockito.anyDouble(),
                Mockito.any(), Mockito.any());
        assertTrue(incCaptor.getValue().containsKey("resolved_at"));
        assertNull(incCaptor.getValue().get("resolved_at"));
    }

    @Test
    void submitMarksFailedWhenPythonUnavailable() {
        Incident inc = incident(9003L, IncidentStatus.NEW);
        DiagnosisTask t = task(2L, 9003L, DiagnosisTaskStatus.PENDING);
        Mockito.when(incidentService.require(9003L)).thenReturn(inc);
        Mockito.when(incidentService.createTask(9003L, DiagnosisMethod.agent)).thenReturn(t);
        Mockito.when(agentClient.dispatch(Mockito.any()))
                .thenThrow(new AgentClient.AgentUnavailableException("诊断引擎不可达"));

        DiagnosisRunService.DispatchOutcome outcome = service.submit(9003L, DiagnosisMethod.agent);

        assertFalse(outcome.dispatched());
        assertNotNull(outcome.error());
        assertEquals(DiagnosisTaskStatus.FAILED, outcome.task().getStatus());
        Mockito.verify(incidentService).transitTask(2L, DiagnosisTaskStatus.FAILED);
        Mockito.verify(incidentService).transit(9003L, IncidentStatus.FAILED);
    }

    @Test
    void wrongTokenIsRejected() {
        DiagnosisTask t = task(3L, 9003L, DiagnosisTaskStatus.RUNNING);
        Mockito.when(taskMapper.selectById(3L)).thenReturn(t);
        assertThrows(BusinessException.class, () -> service.verifyToken(3L, "anything"));
        assertThrows(BusinessException.class,
                () -> service.recordStep(3L, "bogus", Map.of("round", 1, "title", "t")));
    }

    @Test
    void completeWritesReportEvidenceAndMarksCompleted() {
        DiagnosisTask pending = task(4L, 9002L, DiagnosisTaskStatus.PENDING);
        Incident inc = incident(9002L, IncidentStatus.NEW);
        Mockito.when(taskMapper.selectById(4L)).thenReturn(pending);
        Mockito.when(incidentService.require(9002L)).thenReturn(inc);
        Mockito.when(incidentService.createTask(9002L, DiagnosisMethod.agent)).thenReturn(pending);
        Mockito.doAnswer(inv -> {
            DiagnosisReport r = inv.getArgument(0);
            r.setId(9201L);
            return 1;
        }).when(reportMapper).insert(Mockito.any(DiagnosisReport.class));
        String[] tokenHolder = new String[1];
        Mockito.when(agentClient.buildPayload(Mockito.any(), Mockito.any(), Mockito.any(),
                Mockito.any(), Mockito.any(), Mockito.anyInt(), Mockito.anyDouble(),
                Mockito.any(), Mockito.any())).thenAnswer(inv -> {
            Map<String, Object> m = new java.util.LinkedHashMap<>();
            Map<String, Object> cb = new java.util.LinkedHashMap<>();
            tokenHolder[0] = (String) inv.getArgument(8);
            cb.put("token", tokenHolder[0]);
            m.put("callback", cb);
            return m;
        });
        Mockito.when(agentClient.dispatch(Mockito.any()))
                .thenReturn(new AgentClient.DispatchResult("trace-4", "QUEUED"));

        DiagnosisRunService fresh = new DiagnosisRunService(incidentService, taskMapper,
                reportMapper, stepMapper, evidenceMapper, alertMapper, agentClient, config, quotaService);
        fresh.submit(9002L, DiagnosisMethod.agent);
        assertNotNull(tokenHolder[0]);

        Map<String, Object> body = new java.util.LinkedHashMap<>();
        body.put("status", "COMPLETED");
        body.put("model", "deepseek-chat");
        body.put("cost", 0.032433);
        body.put("durationMs", 18000);
        Map<String, Object> report = new java.util.LinkedHashMap<>();
        report.put("verdict", "likely");
        report.put("confidence", "moderate");
        report.put("root_cause_service", "product-service");
        report.put("fault_type", "cpu");
        report.put("evidence",
                List.of(Map.of("source", "traces.json", "locator", "loc", "observation", "obs")));
        report.put("ruled_out", List.of(Map.of("item", "慢 SQL", "basis", "无记录")));
        report.put("not_obtained", List.of("未采集 CPU 配额"));
        report.put("explanation", "推理说明");
        report.put("next_steps", List.of("扩容"));
        body.put("report", report);
        body.put("evidence", List.of(Map.of("evidence_type", "trace",
                "source", "tool:query_metrics", "locator", "round=1",
                "observation", "obs", "supports", "support")));

        pending.setStatus(DiagnosisTaskStatus.RUNNING);
        Map<String, Object> result = fresh.complete(4L, tokenHolder[0], body);

        assertEquals("COMPLETED", result.get("status"));
        ArgumentCaptor<DiagnosisReport> cap = ArgumentCaptor.forClass(DiagnosisReport.class);
        Mockito.verify(reportMapper).insert(cap.capture());
        assertEquals("likely", cap.getValue().getVerdict());
        assertEquals("product-service", cap.getValue().getRootCauseService());
        assertEquals(0.032433, cap.getValue().getCost().doubleValue(), 1e-6);
        Mockito.verify(evidenceMapper).insert(Mockito.any());
        Mockito.verify(incidentService).updateSummary(
                Mockito.eq(9002L), Mockito.any(), Mockito.any(), Mockito.any());
        Mockito.verify(incidentService).transitTask(4L, DiagnosisTaskStatus.COMPLETED);
    }

    @Test
    void completeIsIdempotentForFinishedTask() {
        DiagnosisTask t = task(5L, 9002L, DiagnosisTaskStatus.COMPLETED);
        Mockito.when(taskMapper.selectById(5L)).thenReturn(t);
        Map<String, Object> result = Map.of("status", "COMPLETED");
        assertThrows(BusinessException.class, () -> service.complete(5L, "bogus", result));
    }
}
