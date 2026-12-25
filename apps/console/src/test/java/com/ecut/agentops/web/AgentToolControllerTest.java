package com.ecut.agentops.web;

import com.ecut.agentops.config.ProjectConfig;
import com.ecut.agentops.connector.ConnectorService;
import com.ecut.agentops.connector.Query;
import com.ecut.agentops.model.Incident;
import com.ecut.agentops.service.IncidentService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 工具网关事故时间窗注入、显式优先、截断标注与非时间能力不注入。 */
class AgentToolControllerTest {

    private final ConnectorService connectorService = Mockito.mock(ConnectorService.class);
    private final IncidentService incidentService = Mockito.mock(IncidentService.class);
    private final ProjectConfig projectConfig = Mockito.mock(ProjectConfig.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        Mockito.when(projectConfig.timeWindowPreMarginSeconds()).thenReturn(60);
        Mockito.when(projectConfig.timeWindowPostMarginSeconds()).thenReturn(60);
        Mockito.when(projectConfig.timeWindowMaxWindowSeconds()).thenReturn(600);
        mvc = MockMvcBuilders
                .standaloneSetup(new AgentToolController(connectorService, incidentService, projectConfig))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    private Incident incident(long id, long orgId, LocalDateTime startedAt, LocalDateTime resolvedAt) {
        Incident incident = new Incident();
        incident.setId(id);
        incident.setOrgId(orgId);
        incident.setServiceName("product-service");
        incident.setStartedAt(startedAt);
        incident.setResolvedAt(resolvedAt);
        return incident;
    }

    private Query.QueryRequest captureRequest(String capability, long orgId, boolean hasIncident) throws Exception {
        ArgumentCaptor<Query.QueryRequest> captor = ArgumentCaptor.forClass(Query.QueryRequest.class);
        if (hasIncident) {
            Mockito.verify(connectorService).query(Mockito.eq(capability), captor.capture(), Mockito.eq(orgId));
        } else {
            Mockito.verify(connectorService).query(Mockito.eq(capability), captor.capture(), Mockito.anyLong());
        }
        return captor.getValue();
    }

    @Test
    void missingWindowInjectsIncidentWindowAndClampsToMaxWindow() throws Exception {
        LocalDateTime started = LocalDateTime.of(2026, 12, 22, 8, 57, 7);
        Mockito.when(incidentService.findAnyById(12L))
                .thenReturn(incident(12L, 1L, started, null));
        Mockito.when(connectorService.query(Mockito.eq(Query.CAP_METRICS), Mockito.any(), Mockito.eq(1L)))
                .thenReturn(Query.QueryResult.ofSeries("prometheus", List.of(), false));

        mvc.perform(post("/api/agent/tools/query_metrics")
                        .header("X-Incident-Id", "12")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"service\":\"product-service\",\"metric\":\"process_cpu_usage\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.notObtained").value(false));

        Query.QueryRequest req = captureRequest(Query.CAP_METRICS, 1L, true);
        assertEquals(LocalDateTime.of(2026, 12, 22, 8, 56, 7), req.start());
        assertEquals(LocalDateTime.of(2026, 12, 22, 9, 8, 7), req.end());
        Query.TimeWindow window = req.timeWindow();
        assertNotNull(window);
        assertEquals(Query.TimeWindow.SOURCE_INCIDENT, window.source());
        assertEquals(LocalDateTime.of(2026, 12, 22, 8, 56, 7), window.effectiveStart());
        assertEquals(LocalDateTime.of(2026, 12, 22, 9, 8, 7), window.effectiveEnd());
        assertTrue(window.clamped());
        assertEquals(Query.TimeWindow.CLAMP_MAX_WINDOW, window.clampReason());
        assertNotNull(window.requestedWindowText());
        assertTrue(window.requestedEnd().isAfter(window.effectiveEnd()));
    }

    @Test
    void resolvedWithinMaxWindowIsNotClamped() throws Exception {
        LocalDateTime started = LocalDateTime.of(2026, 12, 22, 8, 57, 7);
        Mockito.when(incidentService.findAnyById(13L))
                .thenReturn(incident(13L, 1L, started, LocalDateTime.of(2026, 12, 22, 8, 59, 0)));
        Mockito.when(connectorService.query(Mockito.eq(Query.CAP_LOGS), Mockito.any(), Mockito.eq(1L)))
                .thenReturn(Query.QueryResult.ofLogs("loki", List.of(), 0, false));

        mvc.perform(post("/api/agent/tools/query_logs")
                        .header("X-Incident-Id", "13")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"service\":\"product-service\"}"))
                .andExpect(status().isOk());

        Query.QueryRequest req = captureRequest(Query.CAP_LOGS, 1L, true);
        assertFalse(req.timeWindow().clamped());
        assertNull(req.timeWindow().clampReason());
        assertEquals(LocalDateTime.of(2026, 12, 22, 9, 0, 0), req.end());
        assertEquals(req.timeWindow().requestedEnd(), req.timeWindow().effectiveEnd());
    }

    @Test
    void explicitModelWindowWinsOverIncidentWindow() throws Exception {
        Mockito.when(incidentService.findAnyById(12L))
                .thenReturn(incident(12L, 1L, LocalDateTime.of(2026, 12, 22, 8, 57, 7), null));
        Mockito.when(connectorService.query(Mockito.eq(Query.CAP_LOGS), Mockito.any(), Mockito.eq(1L)))
                .thenReturn(Query.QueryResult.ofLogs("loki", List.of(), 0, false));

        mvc.perform(post("/api/agent/tools/query_logs")
                        .header("X-Incident-Id", "12")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"service\":\"product-service\","
                                + "\"start\":\"2026-12-22T00:57:07Z\","
                                + "\"end\":\"2026-12-22T09:00:00+08:00\"}"))
                .andExpect(status().isOk());

        Query.QueryRequest req = captureRequest(Query.CAP_LOGS, 1L, true);
        LocalDateTime expectedStart = OffsetDateTime.parse("2026-12-22T00:57:07Z")
                .atZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime();
        LocalDateTime expectedEnd = OffsetDateTime.parse("2026-12-22T09:00:00+08:00")
                .atZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime();
        assertEquals(expectedStart, req.start());
        assertEquals(expectedEnd, req.end());
        assertEquals(Query.TimeWindow.SOURCE_MODEL, req.timeWindow().source());
        assertFalse(req.timeWindow().clamped());
    }

    @Test
    void nonTimeCapabilityDoesNotInjectIncidentWindow() throws Exception {
        Mockito.when(incidentService.findAnyById(12L))
                .thenReturn(incident(12L, 1L, LocalDateTime.of(2026, 12, 22, 8, 57, 7), null));
        Mockito.when(connectorService.query(Mockito.eq(Query.CAP_TOPOLOGY), Mockito.any(), Mockito.eq(1L)))
                .thenReturn(Query.QueryResult.ofTopology("service-topology",
                        new Query.TopologyPayload(List.of(), List.of(), "service-topology"), false));

        mvc.perform(post("/api/agent/tools/get_topology")
                        .header("X-Incident-Id", "12")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"service\":\"gateway-service\"}"))
                .andExpect(status().isOk());

        Query.QueryRequest req = captureRequest(Query.CAP_TOPOLOGY, 1L, true);
        assertNull(req.start());
        assertNull(req.end());
        assertEquals(Query.TimeWindow.SOURCE_DEFAULT, req.timeWindow().source());
        assertNull(req.timeWindow().requestedWindowText());
    }

    @Test
    void serviceStateInjectsIncidentWindowAndReturnsEvidenceFields() throws Exception {
        LocalDateTime started = LocalDateTime.of(2026, 12, 22, 8, 57, 7);
        Mockito.when(incidentService.findAnyById(14L))
                .thenReturn(incident(14L, 1L, started, LocalDateTime.of(2026, 12, 22, 8, 59, 0)));
        Query.ServiceState state = new Query.ServiceState("product-service", "running", 0,
                30.0, 2.0, false, 55.0, 20.0, 2.75, 350.0, 60.0, 380.0);
        Mockito.when(connectorService.query(Mockito.eq(Query.CAP_SERVICE_STATE), Mockito.any(), Mockito.eq(1L)))
                .thenReturn(Query.QueryResult.ofServiceStates("docker-state", List.of(state), false));

        mvc.perform(post("/api/agent/tools/get_service_state")
                        .header("X-Incident-Id", "14")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"service\":\"product-service\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.serviceStates[0].cpuWindowPeakPercent").value(55.0))
                .andExpect(jsonPath("$.data.serviceStates[0].cpuRelativeRatio").value(2.75))
                .andExpect(jsonPath("$.data.serviceStates[0].containerShmemPeakMb").value(60.0));

        Query.QueryRequest req = captureRequest(Query.CAP_SERVICE_STATE, 1L, true);
        assertEquals(LocalDateTime.of(2026, 12, 22, 8, 56, 7), req.start());
        assertEquals(LocalDateTime.of(2026, 12, 22, 9, 0, 0), req.end());
        assertEquals(Query.TimeWindow.SOURCE_INCIDENT, req.timeWindow().source());
    }

    @Test
    void deployHistoryDoesNotInjectIncidentWindow() throws Exception {
        Mockito.when(incidentService.findAnyById(12L))
                .thenReturn(incident(12L, 1L, LocalDateTime.of(2026, 12, 22, 8, 57, 7), null));
        Mockito.when(connectorService.query(Mockito.eq(Query.CAP_DEPLOY_HISTORY), Mockito.any(), Mockito.eq(1L)))
                .thenReturn(Query.QueryResult.ofDeployments("docker-deploy", List.of(), false));

        mvc.perform(post("/api/agent/tools/get_deploy_history")
                        .header("X-Incident-Id", "12")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"service\":\"product-service\"}"))
                .andExpect(status().isOk());

        Query.QueryRequest req = captureRequest(Query.CAP_DEPLOY_HISTORY, 1L, true);
        assertNull(req.start());
        assertNull(req.end());
        assertEquals(Query.TimeWindow.SOURCE_DEFAULT, req.timeWindow().source());
    }

    @Test
    void noIncidentNoTimeMarksDefaultSource() throws Exception {
        Mockito.when(connectorService.query(Mockito.eq(Query.CAP_METRICS), Mockito.any(), Mockito.anyLong()))
                .thenReturn(Query.QueryResult.ofSeries("prometheus", List.of(), false));

        mvc.perform(post("/api/agent/tools/query_metrics")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"service\":\"product-service\",\"metric\":\"process_cpu_usage\"}"))
                .andExpect(status().isOk());

        Query.QueryRequest req = captureRequest(Query.CAP_METRICS, 1L, false);
        assertNull(req.start());
        assertNull(req.end());
        assertEquals(Query.TimeWindow.SOURCE_DEFAULT, req.timeWindow().source());
    }

    @Test
    void rejectsInvertedWindowAndFutureTimeWithoutCallingConnector() throws Exception {
        mvc.perform(post("/api/agent/tools/query_logs")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"service\":\"product-service\","
                                + "\"start\":\"2026-12-22T10:00:00\","
                                + "\"end\":\"2026-12-22T09:00:00\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(40001))
                .andExpect(jsonPath("$.message").value("结束时间早于开始时间"));

        String future = LocalDateTime.now().plusMinutes(5).toString();
        mvc.perform(post("/api/agent/tools/query_logs")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"service\":\"product-service\",\"start\":\"" + future + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(40001))
                .andExpect(jsonPath("$.message").value("开始时间晚于当前时间超过 60 秒"));

        mvc.perform(post("/api/agent/tools/query_logs")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"service\":\"product-service\",\"start\":\"bad-time\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(40001))
                .andExpect(jsonPath("$.message").value("非法时间格式: start=bad-time"));

        Mockito.verifyNoInteractions(connectorService);
    }
}
