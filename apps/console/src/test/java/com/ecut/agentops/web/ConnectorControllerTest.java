package com.ecut.agentops.web;

import com.ecut.agentops.connector.ConnectorService;
import com.ecut.agentops.connector.Query;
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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 路由切换预检接口：信封、示例参数透传与参数错误码。 */
class ConnectorControllerTest {

    private final ConnectorService connectorService = Mockito.mock(ConnectorService.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders
                .standaloneSetup(new ConnectorController(connectorService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    private ConnectorService.RoutePreflight sampleResult(boolean switchable, String blockingReason) {
        return new ConnectorService.RoutePreflight(
                Query.CAP_LOGS, "ssh-log", "loki",
                new ConnectorService.PreflightTarget("loki", "Loki 日志", "Loki", "connected", false, true, 1L, "default"),
                new ConnectorService.PreflightProbe(true, null, 12),
                new ConnectorService.PreflightQuery("ssh-log", "ssh-log", false, true, null, 1, 1, false, 20),
                new ConnectorService.PreflightQuery("loki", "loki", false, switchable, switchable ? null : "试查失败: timeout",
                        2, 4, true, 30),
                new ConnectorService.PreflightSample("product-service", null, 3),
                switchable, blockingReason);
    }

    @Test
    void preflightReturnsEnvelopeAndPassesSampleRequest() throws Exception {
        Mockito.when(connectorService.preflightRoute(Mockito.anyString(), Mockito.anyString(), Mockito.any()))
                .thenReturn(sampleResult(true, null));

        mvc.perform(post("/api/connectors/routes/preflight")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"capability\":\"logs.search\",\"source\":\"loki\","
                                + "\"service\":\"order-service\",\"keywords\":[\"error\"],\"limit\":5}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.capability").value("logs.search"))
                .andExpect(jsonPath("$.data.currentSource").value("ssh-log"))
                .andExpect(jsonPath("$.data.targetSource").value("loki"))
                .andExpect(jsonPath("$.data.target.adapterType").value("loki"))
                .andExpect(jsonPath("$.data.target.provider").value("Loki"))
                .andExpect(jsonPath("$.data.target.configured").value(true))
                .andExpect(jsonPath("$.data.targetProbe.available").value(true))
                .andExpect(jsonPath("$.data.targetProbe.elapsedMs").value(12))
                .andExpect(jsonPath("$.data.current.routeSource").value("ssh-log"))
                .andExpect(jsonPath("$.data.current.itemCount").value(1))
                .andExpect(jsonPath("$.data.candidate.source").value("loki"))
                .andExpect(jsonPath("$.data.candidate.matchCount").value(4))
                .andExpect(jsonPath("$.data.candidate.truncated").value(true))
                .andExpect(jsonPath("$.data.sample.service").value("product-service"))
                .andExpect(jsonPath("$.data.sample.limit").value(3))
                .andExpect(jsonPath("$.data.switchable").value(true));

        ArgumentCaptor<Query.QueryRequest> captor = ArgumentCaptor.forClass(Query.QueryRequest.class);
        Mockito.verify(connectorService).preflightRoute(
                Mockito.eq("logs.search"), Mockito.eq("loki"), captor.capture());
        Query.QueryRequest req = captor.getValue();
        assertEquals("order-service", req.service());
        assertEquals(List.of("error"), req.keywords());
        assertEquals(5, req.limit());
        assertNull(req.start());
        assertNull(req.end());
        assertNull(req.traceId());
        assertNull(req.incidentId());
    }

    @Test
    void preflightReturnsBlockingReasonWhenNotSwitchable() throws Exception {
        Mockito.when(connectorService.preflightRoute(Mockito.anyString(), Mockito.anyString(), Mockito.any()))
                .thenReturn(sampleResult(false, "试查失败: timeout"));

        mvc.perform(post("/api/connectors/routes/preflight")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"capability\":\"logs.search\",\"source\":\"loki\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.switchable").value(false))
                .andExpect(jsonPath("$.data.blockingReason").value("试查失败: timeout"))
                .andExpect(jsonPath("$.data.candidate.ok").value(false))
                .andExpect(jsonPath("$.data.candidate.error").value("试查失败: timeout"));
    }

    @Test
    void preflightRejectsMissingCapabilityOrSource() throws Exception {
        mvc.perform(post("/api/connectors/routes/preflight")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"source\":\"loki\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(40001))
                .andExpect(jsonPath("$.message").value("缺少能力"));

        mvc.perform(post("/api/connectors/routes/preflight")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"capability\":\"logs.search\",\"source\":\" \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(40001))
                .andExpect(jsonPath("$.message").value("缺少目标数据源"));

        Mockito.verifyNoInteractions(connectorService);
    }

    @Test
    void createReturnsEnvelopeAndPassesRequestFields() throws Exception {
        ConnectorService.ConnectorView view = new ConnectorService.ConnectorView();
        view.setId(77L);
        view.setName("Loki 预发");
        view.setAdapterType("loki");
        view.setEnvironment("staging");
        view.setStatus("disconnected");
        Mockito.when(connectorService.createInstance(Mockito.any(), Mockito.any(), Mockito.any(), Mockito.any()))
                .thenReturn(view);

        String body = new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(
                java.util.Map.of("name", "Loki 预发", "adapterType", "loki",
                        "environment", "staging", "config", "{\"baseUrl\":\"http://127.0.0.1:19999\"}"));
        mvc.perform(post("/api/connectors")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.id").value(77))
                .andExpect(jsonPath("$.data.adapterType").value("loki"))
                .andExpect(jsonPath("$.data.environment").value("staging"));

        ArgumentCaptor<String> name = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> adapter = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> env = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> config = ArgumentCaptor.forClass(String.class);
        Mockito.verify(connectorService).createInstance(name.capture(), adapter.capture(),
                env.capture(), config.capture());
        assertEquals("Loki 预发", name.getValue());
        assertEquals("loki", adapter.getValue());
        assertEquals("staging", env.getValue());
        assertTrue(config.getValue().contains("19999"));
    }

    @Test
    void createRejectsEmptyBodyAndMapsIllegalArgumentTo40001() throws Exception {
        mvc.perform(post("/api/connectors")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(40001))
                .andExpect(jsonPath("$.message").value("连接器名称不能为空"));

        mvc.perform(post("/api/connectors")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"x\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(40001))
                .andExpect(jsonPath("$.message").value("缺少适配器类型"));

        Mockito.when(connectorService.createInstance(Mockito.any(), Mockito.any(), Mockito.any(), Mockito.any()))
                .thenThrow(new IllegalArgumentException("适配器不存在: no-such"));
        mvc.perform(post("/api/connectors")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"x\",\"adapterType\":\"no-such\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(40001))
                .andExpect(jsonPath("$.message").value("适配器不存在: no-such"));
    }

    @Test
    void timeParamsAcceptOffsetIsoAndNormalizeToServerZone() throws Exception {
        Mockito.when(connectorService.query(Mockito.eq(Query.CAP_METRICS), Mockito.any()))
                .thenReturn(Query.QueryResult.ofSeries("prometheus", List.of(), false));
        mvc.perform(post("/api/connectors/metrics/query")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"service\":\"product-service\",\"metric\":\"process_cpu_usage\","
                                + "\"start\":\"2026-12-16T10:00:00Z\","
                                + "\"end\":\"2026-12-16T18:30:00+08:00\"}"))
                .andExpect(status().isOk());
        ArgumentCaptor<Query.QueryRequest> captor = ArgumentCaptor.forClass(Query.QueryRequest.class);
        Mockito.verify(connectorService).query(Mockito.eq(Query.CAP_METRICS), captor.capture());
        assertEquals(OffsetDateTime.parse("2026-12-16T10:00:00Z")
                        .atZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime(),
                captor.getValue().start());
        assertEquals(OffsetDateTime.parse("2026-12-16T18:30:00+08:00")
                        .atZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime(),
                captor.getValue().end());
    }

    @Test
    void localTimeIsKeptAsIsAndInvalidFormatReturns400() throws Exception {
        Mockito.when(connectorService.query(Mockito.eq(Query.CAP_LOGS), Mockito.any()))
                .thenReturn(Query.QueryResult.ofLogs("loki", List.of(), 0, false));
        mvc.perform(post("/api/connectors/logs/search")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"service\":\"product-service\",\"start\":\"2026-12-16 10:00:00\"}"))
                .andExpect(status().isOk());
        ArgumentCaptor<Query.QueryRequest> captor = ArgumentCaptor.forClass(Query.QueryRequest.class);
        Mockito.verify(connectorService).query(Mockito.eq(Query.CAP_LOGS), captor.capture());
        assertEquals(LocalDateTime.of(2026, 12, 16, 10, 0, 0), captor.getValue().start());

        mvc.perform(post("/api/connectors/logs/search")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"service\":\"product-service\",\"start\":\"not-a-time\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(40001))
                .andExpect(jsonPath("$.message").value("非法时间格式: start=not-a-time"));
    }

    @Test
    void preflightMapsIllegalArgumentTo40001() throws Exception {
        Mockito.when(connectorService.preflightRoute(Mockito.anyString(), Mockito.anyString(), Mockito.any()))
                .thenThrow(new IllegalArgumentException("未知能力: no.such"));

        mvc.perform(post("/api/connectors/routes/preflight")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"capability\":\"no.such\",\"source\":\"loki\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(40001))
                .andExpect(jsonPath("$.message").value("未知能力: no.such"));
    }
}
