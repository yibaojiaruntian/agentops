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

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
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
                new ConnectorService.PreflightTarget("loki", "Loki 日志", "Loki", "connected", false, true),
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
