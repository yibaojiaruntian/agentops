package com.ecut.agentops.service;

import com.ecut.agentops.mapper.DiagnosisReportMapper;
import com.ecut.agentops.mapper.DiagnosisStepMapper;
import com.ecut.agentops.mapper.EvidenceMapper;
import com.ecut.agentops.model.DiagnosisReport;
import com.ecut.agentops.model.DiagnosisStep;
import com.ecut.agentops.model.Evidence;
import com.ecut.agentops.web.NotFoundException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 诊断产物服务的单元测试：报告装配、步骤排序、证据三组拆分。
 */
class DiagnosisArtifactServiceTest {

    private final DiagnosisReportMapper reportMapper = Mockito.mock(DiagnosisReportMapper.class);
    private final DiagnosisStepMapper stepMapper = Mockito.mock(DiagnosisStepMapper.class);
    private final EvidenceMapper evidenceMapper = Mockito.mock(EvidenceMapper.class);
    private final IncidentService incidentService = Mockito.mock(IncidentService.class);

    private DiagnosisArtifactService service() {
        return new DiagnosisArtifactService(reportMapper, stepMapper, evidenceMapper, incidentService);
    }

    @BeforeEach
    void incidentExists() {
        var incident = new com.ecut.agentops.model.Incident();
        incident.setId(9002L);
        incident.setServiceName("product-service");
        incident.setStartedAt(LocalDateTime.of(2026, 12, 16, 13, 21, 17));
        Mockito.when(incidentService.require(9002L)).thenReturn(incident);
    }

    @Test
    void latestReportIsNullWhenNone() {
        Mockito.when(reportMapper.selectLatestByIncident(9002L)).thenReturn(null);
        assertNull(service().latestReport(9002L));
    }

    @Test
    void reportAssemblesEvidenceRuledOutAndNotObtained() {
        Mockito.when(reportMapper.selectLatestByIncident(9002L)).thenReturn(report());
        DiagnosisArtifactService.ReportView view = service().latestReport(9002L);
        assertNotNull(view);
        assertEquals("likely", view.verdict());
        assertEquals("product-service", view.rootCauseService());
        assertEquals(2, view.evidence().size());
        assertEquals("E01", view.evidence().get(0).id());
        assertEquals("E02", view.evidence().get(1).id());
        assertEquals(1, view.ruledOut().size());
        assertEquals("X1", view.ruledOut().get(0).id());
        assertEquals(1, view.notObtained().size());
        assertEquals("未采集 CPU 配额", view.notObtained().get(0));
    }

    @Test
    void reportKeepsSourceNoteAndCost() {
        Mockito.when(reportMapper.selectLatestByIncident(9002L)).thenReturn(report());
        DiagnosisArtifactService.ReportView view = service().latestReport(9002L);
        assertNotNull(view);
        assertEquals(0.032433, view.cost(), 1e-6);
        assertTrue(view.sourceNote().contains("真实诊断"), view.sourceNote());
        assertEquals("deepseek-chat", view.model());
    }

    @Test
    void stepsAreReturnedInRoundOrder() {
        Mockito.when(stepMapper.selectByIncident(9002L)).thenReturn(List.of(
                step(1, 1, "读取告警"), step(2, 2, "查询指标"), step(3, 3, "生成报告")));
        List<DiagnosisArtifactService.StepView> steps = service().steps(9002L);
        assertEquals(3, steps.size());
        assertEquals(1, steps.get(0).round());
        assertEquals(3, steps.get(2).round());
        assertEquals("reconstructed", steps.get(0).origin());
    }

    @Test
    void reviewAcceptedStoresDecisionAndDefaultsReviewer() {
        var updated = new com.ecut.agentops.model.Incident();
        updated.setId(9002L);
        updated.setReviewStatus("accepted");
        Mockito.when(reportMapper.selectLatestByIncident(9002L)).thenReturn(report());
        Mockito.when(incidentService.updateReview(Mockito.eq(9002L), Mockito.eq("accepted"),
                Mockito.isNull(), Mockito.eq("console"), Mockito.any(LocalDateTime.class))).thenReturn(updated);

        var result = service().review(9002L, "ACCEPTED", "  ", null);

        assertEquals("accepted", result.getReviewStatus());
        Mockito.verify(incidentService).updateReview(Mockito.eq(9002L), Mockito.eq("accepted"),
                Mockito.isNull(), Mockito.eq("console"), Mockito.any(LocalDateTime.class));
    }

    @Test
    void reviewDeviatedStoresTrimmedNoteAndReviewer() {
        var updated = new com.ecut.agentops.model.Incident();
        updated.setId(9002L);
        updated.setReviewStatus("deviated");
        Mockito.when(reportMapper.selectLatestByIncident(9002L)).thenReturn(report());
        Mockito.when(incidentService.updateReview(Mockito.eq(9002L), Mockito.eq("deviated"),
                Mockito.eq("根因应为 order-service"), Mockito.eq("张三"),
                Mockito.any(LocalDateTime.class))).thenReturn(updated);

        var result = service().review(9002L, "deviated", "  根因应为 order-service  ", " 张三 ");

        assertEquals("deviated", result.getReviewStatus());
        Mockito.verify(incidentService).updateReview(Mockito.eq(9002L), Mockito.eq("deviated"),
                Mockito.eq("根因应为 order-service"), Mockito.eq("张三"),
                Mockito.any(LocalDateTime.class));
    }

    @Test
    void reviewRejectsInvalidDecision() {
        assertThrows(IllegalArgumentException.class, () -> service().review(9002L, "bogus", null, null));
        Mockito.verify(incidentService, Mockito.never()).updateReview(Mockito.any(), Mockito.any(),
                Mockito.any(), Mockito.any(), Mockito.any());
    }

    @Test
    void reviewRejectsWhenNoReportExists() {
        Mockito.when(reportMapper.selectLatestByIncident(9002L)).thenReturn(null);
        assertThrows(IllegalArgumentException.class, () -> service().review(9002L, "accepted", null, null));
        Mockito.verify(incidentService, Mockito.never()).updateReview(Mockito.any(), Mockito.any(),
                Mockito.any(), Mockito.any(), Mockito.any());
    }

    @Test
    void reviewRejectsDeviatedWithoutNote() {
        Mockito.when(reportMapper.selectLatestByIncident(9002L)).thenReturn(report());
        assertThrows(IllegalArgumentException.class, () -> service().review(9002L, "deviated", "   ", null));
        Mockito.verify(incidentService, Mockito.never()).updateReview(Mockito.any(), Mockito.any(),
                Mockito.any(), Mockito.any(), Mockito.any());
    }

    @Test
    void ledgerIsFlatAndCarriesSupportStance() {
        Mockito.when(evidenceMapper.selectByIncident(9002L)).thenReturn(List.of(
                evidence(1, "support"), evidence(2, "support"), evidence(3, "rule_out")));
        Mockito.when(reportMapper.selectLatestByIncident(9002L)).thenReturn(null);

        List<DiagnosisArtifactService.EvidenceView> ledger = service().ledger(9002L);
        assertEquals(3, ledger.size());
        assertEquals("E01", ledger.get(0).id());
        assertEquals("E02", ledger.get(1).id());
        assertEquals("support", ledger.get(0).supports());
        assertEquals("X1", ledger.get(2).id());
        assertEquals("rule_out", ledger.get(2).supports());
    }

    @Test
    void ledgerIncludesNotObtainedFromReport() {
        Mockito.when(evidenceMapper.selectByIncident(9002L)).thenReturn(List.of());
        Mockito.when(reportMapper.selectLatestByIncident(9002L)).thenReturn(report());

        List<DiagnosisArtifactService.EvidenceView> ledger = service().ledger(9002L);
        // 2 条支持性证据 + 1 条排除项 + 1 条未获取项
        assertEquals(4, ledger.size());
        assertEquals("X1", ledger.get(2).id());
        assertEquals("rule_out", ledger.get(2).supports());
        assertEquals("N1", ledger.get(3).id());
        assertEquals("not_obtained", ledger.get(3).supports());
    }

    @Test
    void missingIncidentRaisesNotFound() {
        Mockito.when(incidentService.require(404L)).thenThrow(new NotFoundException("事故不存在: 404"));
        assertThrows(NotFoundException.class, () -> service().latestReport(404L));
    }

    private DiagnosisReport report() {
        DiagnosisReport r = new DiagnosisReport();
        r.setId(9201L);
        r.setIncidentId(9002L);
        r.setMethod("agent");
        r.setVerdict("likely");
        r.setConfidence("moderate");
        r.setRootCauseService("product-service");
        r.setFaultType("cpu");
        r.setEvidenceJson("[{\"evidenceType\":\"trace\",\"source\":\"traces.json\","
                + "\"locator\":\"loc-1\",\"observation\":\"obs-1\",\"supports\":\"support\"},"
                + "{\"evidenceType\":\"metric\",\"source\":\"metrics.csv\","
                + "\"locator\":\"loc-2\",\"observation\":\"obs-2\",\"supports\":\"support\"}]");
        r.setRuledOutJson("[{\"item\":\"慢 SQL\",\"basis\":\"p99 全程无抬升\"}]");
        r.setNotObtainedJson("[\"未采集 CPU 配额\"]");
        r.setExplanation("推理说明");
        r.setNextSteps("处置建议");
        r.setModel("deepseek-chat");
        r.setCost(new java.math.BigDecimal("0.032433"));
        r.setSourceNote("来自 2026-12-16 13:21:17 的真实诊断");
        r.setCreatedAt(LocalDateTime.of(2026, 12, 16, 13, 21, 17));
        return r;
    }

    private DiagnosisStep step(long id, int round, String title) {
        DiagnosisStep s = new DiagnosisStep();
        s.setId(id);
        s.setIncidentId(9002L);
        s.setRound(round);
        s.setTitle(title);
        s.setTool("tool-" + round);
        s.setSummary("summary-" + round);
        s.setOrigin("reconstructed");
        s.setCreatedAt(LocalDateTime.of(2026, 12, 16, 13, 21, 17));
        return s;
    }

    private Evidence evidence(long id, String supports) {
        Evidence e = new Evidence();
        e.setId(id);
        e.setIncidentId(9002L);
        e.setEvidenceType("trace");
        e.setSource("traces.json");
        e.setLocator("loc-" + id);
        e.setObservation("obs-" + id);
        e.setSupports(supports);
        e.setCreatedAt(LocalDateTime.of(2026, 12, 16, 13, 21, 17));
        return e;
    }
}
