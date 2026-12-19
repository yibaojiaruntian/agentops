package com.ecut.agentops.web;

import com.ecut.agentops.model.Incident;
import com.ecut.agentops.service.AlertFunnelService;
import com.ecut.agentops.service.DiagnosisArtifactService;
import com.ecut.agentops.service.IncidentService;
import com.ecut.agentops.service.TopologyService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.LocalDateTime;
import java.util.List;

import org.springframework.http.MediaType;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 取证视图接口层测试：统一响应体、有/无报告三种情形、事故不存在返回 404。
 */
class ReportControllerTest {

    private final DiagnosisArtifactService artifactService = Mockito.mock(DiagnosisArtifactService.class);
    private final TopologyService topologyService = Mockito.mock(TopologyService.class);
    private final AlertFunnelService funnelService = Mockito.mock(AlertFunnelService.class);
    private final IncidentService incidentService = Mockito.mock(IncidentService.class);

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders
                .standaloneSetup(new ReportController(artifactService, topologyService, funnelService, incidentService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void reportReturnsEnvelopeWithVerdict() throws Exception {
        Mockito.when(incidentService.require(9002L)).thenReturn(incident(9002L));
        Mockito.when(artifactService.latestReport(9002L)).thenReturn(reportView());

        mvc.perform(get("/api/incidents/9002/report"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.message").value("ok"))
                .andExpect(jsonPath("$.data.verdict").value("likely"))
                .andExpect(jsonPath("$.data.rootCauseService").value("product-service"))
                .andExpect(jsonPath("$.data.sourceNote").value("来自 2026-12-16 的真实诊断"));
    }

    @Test
    void reportReturnsNullDataWhenIncidentHasNoReport() throws Exception {
        Mockito.when(incidentService.require(9003L)).thenReturn(incident(9003L));
        Mockito.when(artifactService.latestReport(9003L)).thenReturn(null);

        mvc.perform(get("/api/incidents/9003/report"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data").doesNotExist());
    }

    @Test
    void missingIncidentReturns404WithErrorCode() throws Exception {
        // /report 由服务层负责校验事故存在性，服务层抛出 NotFoundException
        Mockito.when(artifactService.latestReport(404L)).thenThrow(new NotFoundException("事故不存在: 404"));

        mvc.perform(get("/api/incidents/404/report"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(40401))
                .andExpect(jsonPath("$.message").value("事故不存在: 404"))
                .andExpect(jsonPath("$.data").doesNotExist());
    }

    @Test
    void evidenceReturnsFlatLedgerWithStances() throws Exception {
        Mockito.when(incidentService.require(9002L)).thenReturn(incident(9002L));
        Mockito.when(artifactService.ledger(9002L)).thenReturn(List.of(
                new DiagnosisArtifactService.EvidenceView("E01", "trace", "traces.json", "loc-1", "obs-1", "support"),
                new DiagnosisArtifactService.EvidenceView("X1", "exclusion", "ruled_out", "慢 SQL", "p99 无抬升", "rule_out"),
                new DiagnosisArtifactService.EvidenceView("N1", "not_obtained", "not_obtained", "—", "未采集 CPU 配额", "not_obtained")));

        mvc.perform(get("/api/incidents/9002/evidence"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(3))
                .andExpect(jsonPath("$.data[0].id").value("E01"))
                .andExpect(jsonPath("$.data[1].supports").value("rule_out"))
                .andExpect(jsonPath("$.data[2].supports").value("not_obtained"));
    }

    @Test
    void funnelReturnsConservedStages() throws Exception {
        Mockito.when(incidentService.require(9002L)).thenReturn(incident(9002L));
        Mockito.when(funnelService.build(Mockito.any(Incident.class))).thenReturn(
                new AlertFunnelService.FunnelView(
                        new AlertFunnelService.FunnelStages(4, 1, 1, 1, 2), List.of(), true));

        mvc.perform(get("/api/incidents/9002/funnel"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.stages.raw").value(4))
                .andExpect(jsonPath("$.data.stages.stripped").value(1))
                .andExpect(jsonPath("$.data.stages.candidate").value(1))
                .andExpect(jsonPath("$.data.stages.pending").value(2))
                .andExpect(jsonPath("$.data.conserved").value(true));
    }

    @Test
    void topologyReturnsUnavailableWhenNoSample() throws Exception {
        Mockito.when(incidentService.require(9002L)).thenReturn(incident(9002L));
        Mockito.when(funnelService.clusterAlerts(Mockito.any(Incident.class))).thenReturn(List.of());
        Mockito.when(topologyService.of(Mockito.any(Incident.class), Mockito.any())).thenReturn(
                new TopologyService.TopologyView(false, null, null, List.of(), List.of(), 0, 0, "未找到样本目录"));

        mvc.perform(get("/api/incidents/9002/topology"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.available").value(false))
                .andExpect(jsonPath("$.data.error").value("未找到样本目录"));
    }

    @Test
    void topologyReturns404ForMissingIncident() throws Exception {
        Mockito.when(incidentService.require(404L)).thenThrow(new NotFoundException("事故不存在: 404"));

        mvc.perform(get("/api/incidents/404/topology"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(40401));
    }

    @Test
    void reviewReturnsUpdatedIncidentView() throws Exception {
        Incident reviewed = incident(9002L);
        reviewed.setReviewStatus("accepted");
        reviewed.setReviewer("console");
        reviewed.setReviewedAt(LocalDateTime.of(2026, 12, 19, 18, 30));
        Mockito.when(artifactService.review(9002L, "accepted", null, null)).thenReturn(reviewed);

        mvc.perform(post("/api/incidents/9002/review")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"accepted\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.incident.reviewStatus").value("accepted"))
                .andExpect(jsonPath("$.data.incident.reviewer").value("console"))
                .andExpect(jsonPath("$.data.incident.reviewedAt").value("2026-12-19 18:30:00"));
    }

    @Test
    void reviewInvalidDecisionReturns40001() throws Exception {
        Mockito.when(artifactService.review(9002L, "bogus", null, null))
                .thenThrow(new IllegalArgumentException("非法复核结论（仅支持 accepted / deviated）: bogus"));

        mvc.perform(post("/api/incidents/9002/review")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"bogus\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(40001));
    }

    private Incident incident(long id) {
        Incident i = new Incident();
        i.setId(id);
        i.setServiceName("product-service");
        i.setStartedAt(LocalDateTime.of(2026, 12, 16, 13, 21, 17));
        return i;
    }

    private DiagnosisArtifactService.ReportView reportView() {
        return new DiagnosisArtifactService.ReportView(9201L, 9002L, "agent", "likely", "moderate",
                "product-service", "cpu", "推理说明", "处置建议", "deepseek-chat", 0.032433, 18000L,
                "来自 2026-12-16 的真实诊断", "2026-12-16 13:21:17",
                List.of(), List.of(), List.of());
    }
}
