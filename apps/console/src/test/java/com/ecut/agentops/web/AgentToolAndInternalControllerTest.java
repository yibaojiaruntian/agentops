package com.ecut.agentops.web;

import com.ecut.agentops.connector.ConnectorService;
import com.ecut.agentops.connector.Query;
import com.ecut.agentops.model.DiagnosisStep;
import com.ecut.agentops.service.DiagnosisRunService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import org.mockito.ArgumentCaptor;

import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 工具网关与内部回调的接口层测试。 */
class AgentToolAndInternalControllerTest {

    private final ConnectorService connectorService = Mockito.mock(ConnectorService.class);
    private final DiagnosisRunService runService = Mockito.mock(DiagnosisRunService.class);
    private final com.ecut.agentops.service.IncidentService incidentService = Mockito.mock(com.ecut.agentops.service.IncidentService.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders
                .standaloneSetup(new AgentToolController(connectorService, incidentService),
                        new InternalRunController(runService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void queryMetricsMapsToConnectorCapabilityAndKeepsMockFlag() throws Exception {
        Mockito.when(connectorService.query(Mockito.eq(Query.CAP_METRICS), Mockito.any(), Mockito.anyLong()))
                .thenReturn(Query.QueryResult.ofSeries("prometheus", java.util.List.of(), false));

        mvc.perform(post("/api/agent/tools/query_metrics")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"service\":\"product-service\",\"metric\":\"process_cpu_usage\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.tool").value("query_metrics"))
                .andExpect(jsonPath("$.data.capability").value(Query.CAP_METRICS))
                .andExpect(jsonPath("$.data.mock").value(false));
    }

    @Test
    void queryAlertsMapsToCapabilityAndKeepsMockFlag() throws Exception {
        Mockito.when(connectorService.query(Mockito.eq(Query.CAP_ALERTS), Mockito.any(), Mockito.anyLong()))
                .thenReturn(Query.QueryResult.ofAlerts("alert-source",
                        java.util.List.of(new Query.AlertItem("fp-1", "HighCpu", "product-service",
                                "critical", "firing", "2026-12-22T10:00:00",
                                "CPU 持续高于阈值", java.util.Map.of("mock", "true"))), true));

        mvc.perform(post("/api/agent/tools/query_alerts")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"service\":\"product-service\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.tool").value("query_alerts"))
                .andExpect(jsonPath("$.data.capability").value(Query.CAP_ALERTS))
                .andExpect(jsonPath("$.data.mock").value(true))
                .andExpect(jsonPath("$.data.alerts[0].alertName").value("HighCpu"))
                .andExpect(jsonPath("$.data.alerts[0].service").value("product-service"));
    }

    @Test
    void getTopologyMapsToCapabilityAndKeepsMockFlag() throws Exception {
        Mockito.when(connectorService.query(Mockito.eq(Query.CAP_TOPOLOGY), Mockito.any(), Mockito.anyLong()))
                .thenReturn(Query.QueryResult.ofTopology("service-catalog",
                        new Query.TopologyPayload(
                                java.util.List.of(new Query.TopologyNode("gateway-service", "service", java.util.Map.of())),
                                java.util.List.of(new Query.TopologyEdge("gateway-service", "order-service", "calls", java.util.Map.of())),
                                "service-catalog"), true));

        mvc.perform(post("/api/agent/tools/get_topology")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"service\":\"gateway-service\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tool").value("get_topology"))
                .andExpect(jsonPath("$.data.capability").value(Query.CAP_TOPOLOGY))
                .andExpect(jsonPath("$.data.mock").value(true))
                .andExpect(jsonPath("$.data.topology.nodes[0].service").value("gateway-service"))
                .andExpect(jsonPath("$.data.topology.edges[0].to").value("order-service"));
    }

    @Test
    void toolResponseCarriesProvenance() throws Exception {
        Query.Provenance provenance = new Query.Provenance("loki", 21L, "Loki 日志", "default",
                "service=\"product-service\"", "默认窗口", true, 42, false, null, "2026-12-22T10:00:00");
        Mockito.when(connectorService.query(Mockito.eq(Query.CAP_LOGS), Mockito.any(), Mockito.anyLong()))
                .thenReturn(Query.QueryResult.ofLogs("loki", java.util.List.of(), 0, false)
                        .withProvenance(provenance));

        mvc.perform(post("/api/agent/tools/query_logs")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"service\":\"product-service\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.provenance.adapterType").value("loki"))
                .andExpect(jsonPath("$.data.provenance.connectorId").value(21))
                .andExpect(jsonPath("$.data.provenance.environment").value("default"))
                .andExpect(jsonPath("$.data.provenance.timeRangeDefaulted").value(true))
                .andExpect(jsonPath("$.data.provenance.partial").value(false));
    }

    @Test
    void getTraceReturnsMockFlagFromConnector() throws Exception {
        Mockito.when(connectorService.query(Mockito.eq(Query.CAP_TRACE), Mockito.any(), Mockito.anyLong()))
                .thenReturn(Query.QueryResult.ofTraces("trace", java.util.List.of(), true));

        mvc.perform(post("/api/agent/tools/get_trace")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"service\":\"product-service\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.mock").value(true));
    }

    @Test
    void getServiceStateMapsToCapabilityAndKeepsMockFlag() throws Exception {
        Mockito.when(connectorService.query(Mockito.eq(Query.CAP_SERVICE_STATE), Mockito.any(), Mockito.anyLong()))
                .thenReturn(Query.QueryResult.ofServiceStates("service-state",
                        java.util.List.of(new Query.ServiceState("product-service", "UNKNOWN",
                                0, null, null, true)), true));

        mvc.perform(post("/api/agent/tools/get_service_state")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"service\":\"product-service\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tool").value("get_service_state"))
                .andExpect(jsonPath("$.data.capability").value(Query.CAP_SERVICE_STATE))
                .andExpect(jsonPath("$.data.mock").value(true))
                .andExpect(jsonPath("$.data.serviceStates[0].mock").value(true));
    }

    @Test
    void getServiceStateCarriesHostBlock() throws Exception {
        Mockito.when(connectorService.query(Mockito.eq(Query.CAP_SERVICE_STATE), Mockito.any(), Mockito.anyLong()))
                .thenReturn(Query.QueryResult.empty("docker-state", false)
                        .withHost(new Query.HostState(0.47, 0.31, 0.22, 2, 42.1,
                                3623L, 1488L, 2048L, 0L, false, null, null)));

        mvc.perform(post("/api/agent/tools/get_service_state")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"service\":\"host\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tool").value("get_service_state"))
                .andExpect(jsonPath("$.data.host.load1").value(0.47))
                .andExpect(jsonPath("$.data.host.cpuCores").value(2))
                .andExpect(jsonPath("$.data.host.cpuPercent").value(42.1))
                .andExpect(jsonPath("$.data.host.swapUsedMb").value(0))
                .andExpect(jsonPath("$.data.host.notObtained").value(false));
    }

    @Test
    void getDeployHistoryMapsToCapabilityAndReturnsDeployments() throws Exception {
        Mockito.when(connectorService.query(Mockito.eq(Query.CAP_DEPLOY_HISTORY), Mockito.any(), Mockito.anyLong()))
                .thenReturn(Query.QueryResult.ofDeployments("deploy-history", java.util.List.of(), true));

        mvc.perform(post("/api/agent/tools/get_deploy_history")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"service\":\"product-service\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tool").value("get_deploy_history"))
                .andExpect(jsonPath("$.data.capability").value(Query.CAP_DEPLOY_HISTORY))
                .andExpect(jsonPath("$.data.mock").value(true))
                .andExpect(jsonPath("$.data.deployments").isArray());
    }

    @Test
    void getTracePassesTraceIdToConnector() throws Exception {
        Mockito.when(connectorService.query(Mockito.eq(Query.CAP_TRACE), Mockito.any(), Mockito.anyLong()))
                .thenReturn(Query.QueryResult.ofTraces("trace", java.util.List.of(), true));

        mvc.perform(post("/api/agent/tools/get_trace")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"traceId\":\"t-9\",\"service\":\"product-service\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.capability").value(Query.CAP_TRACE));

        ArgumentCaptor<Query.QueryRequest> captor = ArgumentCaptor.forClass(Query.QueryRequest.class);
        Mockito.verify(connectorService).query(Mockito.eq(Query.CAP_TRACE), captor.capture(), Mockito.anyLong());
        assertEquals("t-9", captor.getValue().traceId());
        assertEquals("product-service", captor.getValue().service());
    }

    @Test
    void getTracePassesIncidentIdHeaderToQueryRequest() throws Exception {
        com.ecut.agentops.model.Incident incident = new com.ecut.agentops.model.Incident();
        incident.setId(42L);
        incident.setOrgId(7L);
        Mockito.when(incidentService.findAnyById(42L)).thenReturn(incident);
        Mockito.when(connectorService.query(Mockito.eq(Query.CAP_TRACE), Mockito.any(), Mockito.eq(7L)))
                .thenReturn(Query.QueryResult.ofTraces("log-trace",
                        java.util.List.of(new Query.TraceEntry("t-1", "order-service", 2, 90, false)), false));

        mvc.perform(post("/api/agent/tools/get_trace")
                        .header("X-Incident-Id", "42")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"service\":\"order-service\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.source").value("log-trace"))
                .andExpect(jsonPath("$.data.mock").value(false));

        ArgumentCaptor<Query.QueryRequest> captor = ArgumentCaptor.forClass(Query.QueryRequest.class);
        Mockito.verify(connectorService).query(Mockito.eq(Query.CAP_TRACE), captor.capture(), Mockito.eq(7L));
        assertEquals(42L, captor.getValue().incidentId());
    }

    @Test
    void missingIncidentReturnsReadableError() throws Exception {
        Mockito.when(incidentService.findAnyById(404L)).thenReturn(null);
        mvc.perform(post("/api/agent/tools/get_trace")
                        .header("X-Incident-Id", "404")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"service\":\"order-service\"}"))
                .andExpect(status().isNotFound());
    }

    @Test
    void invalidIncidentIdHeaderIsRejected() throws Exception {
        mvc.perform(post("/api/agent/tools/query_logs")
                        .header("X-Incident-Id", "abc")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"service\":\"order-service\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(40001));
    }

    @Test
    void timeParamsAcceptOffsetIsoAndInvalidFormatReturns400() throws Exception {
        Mockito.when(connectorService.query(Mockito.eq(Query.CAP_LOGS), Mockito.any(), Mockito.anyLong()))
                .thenReturn(Query.QueryResult.ofLogs("loki", java.util.List.of(), 0, false));
        mvc.perform(post("/api/agent/tools/query_logs")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"service\":\"product-service\","
                                + "\"start\":\"2026-12-16T10:00:00Z\","
                                + "\"end\":\"2026-12-16T18:30:00+08:00\"}"))
                .andExpect(status().isOk());
        ArgumentCaptor<Query.QueryRequest> captor = ArgumentCaptor.forClass(Query.QueryRequest.class);
        Mockito.verify(connectorService).query(Mockito.eq(Query.CAP_LOGS), captor.capture(), Mockito.anyLong());
        assertEquals(OffsetDateTime.parse("2026-12-16T10:00:00Z")
                        .atZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime(),
                captor.getValue().start());
        assertEquals(OffsetDateTime.parse("2026-12-16T18:30:00+08:00")
                        .atZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime(),
                captor.getValue().end());

        mvc.perform(post("/api/agent/tools/query_logs")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"service\":\"product-service\",\"start\":\"bad-time\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(40001))
                .andExpect(jsonPath("$.message").value("非法时间格式: start=bad-time"));
    }

    @Test
    void unknownToolIsRejectedWith40001() throws Exception {
        mvc.perform(post("/api/agent/tools/no_such_tool")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(40001));
    }

    @Test
    void stepCallbackRequiresToken() throws Exception {
        Mockito.doThrow(new BusinessException(ErrorCode.AUTH_UNAUTHORIZED, "内部令牌校验失败"))
                .when(runService).recordStep(Mockito.eq(1L), Mockito.isNull(), Mockito.any());

        mvc.perform(post("/api/internal/runs/1/steps")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"round\":1,\"title\":\"t\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(40101));
    }

    @Test
    void stepCallbackWithTokenReturnsStepId() throws Exception {
        DiagnosisStep saved = new DiagnosisStep();
        saved.setId(77L);
        saved.setRound(1);
        Mockito.when(runService.recordStep(Mockito.eq(1L), Mockito.eq("tok"), Mockito.any()))
                .thenReturn(saved);

        mvc.perform(post("/api/internal/runs/1/steps")
                        .header("X-Internal-Token", "tok")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"round\":1,\"title\":\"t\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.stepId").value(77))
                .andExpect(jsonPath("$.data.round").value(1));
    }

    @Test
    void completeCallbackReturnsResult() throws Exception {
        Mockito.when(runService.complete(Mockito.eq(1L), Mockito.eq("tok"), Mockito.any()))
                .thenReturn(Map.of("taskId", 1, "status", "COMPLETED"));

        mvc.perform(post("/api/internal/runs/1/complete")
                        .header("X-Internal-Token", "tok")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"COMPLETED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("COMPLETED"));
    }
}