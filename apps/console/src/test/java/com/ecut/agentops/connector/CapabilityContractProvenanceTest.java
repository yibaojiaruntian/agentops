package com.ecut.agentops.connector;

import com.ecut.agentops.auth.AuthContext;
import com.ecut.agentops.config.ProjectConfig;
import com.ecut.agentops.mapper.ConnectorMapper;
import com.ecut.agentops.model.Connector;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 能力契约与溯源：7 项能力、载荷结构、provenance 字段、骨架适配器与部分失败。
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class CapabilityContractProvenanceTest {

    @Autowired
    private ConnectorService connectorService;
    @Autowired
    private ConnectorRoutingService routingService;
    @Autowired
    private ConnectorRegistry registry;

    private void runAs(long orgId, Runnable action) {
        AuthContext.set(new AuthContext.Principal(1L, "tester", "tester", orgId, "admin"));
        try {
            action.run();
        } finally {
            AuthContext.clear();
        }
    }

    @Test
    void capabilityListHasSevenEntriesAndIsSingleSourceOfTruth() {
        assertEquals(7, Query.CAPABILITIES.size());
        assertTrue(Query.CAPABILITIES.contains(Query.CAP_ALERTS));
        assertTrue(Query.CAPABILITIES.contains(Query.CAP_TOPOLOGY));
        // 路由服务引用同一清单，避免两处漂移
        assertEquals(Query.CAPABILITIES, ConnectorRoutingService.CAPABILITIES);
    }

    @Test
    void extendedCapabilitiesGetAutoRouteWithoutOverwritingExisting() {
        connectorService.syncBuiltins(2L);
        runAs(2L, () -> routingService.update(2L, Map.of(Query.CAP_LOGS, "loki")));
        // 再次初始化（模拟升级到 7 项能力）
        connectorService.syncBuiltins(2L);
        assertEquals("loki", routingService.route(2L, Query.CAP_LOGS), "既有路由不被覆盖");
        assertEquals("auto", routingService.route(2L, Query.CAP_ALERTS), "新能力补齐 auto");
        assertEquals("auto", routingService.route(2L, Query.CAP_TOPOLOGY), "新能力补齐 auto");
        ConnectorRoutingService.RoutesView view = routingService.view(2L);
        assertNotNull(view.routes().get(Query.CAP_ALERTS));
        assertTrue(view.available().containsKey(Query.CAP_TOPOLOGY));
        assertNotNull(view.instances().get(Query.CAP_ALERTS));
    }

    @Test
    void skeletonAdaptersServeAlertsAndTopologyWithMockFlag() {
        assertTrue(registry.findOne("alert-source") != null, "告警源骨架适配器已注册");
        assertTrue(registry.findOne("service-catalog") != null, "服务目录骨架适配器已注册");
        assertTrue(registry.findOne("alert-source").mock());
        assertTrue(registry.findOne("service-catalog").mock());
        assertTrue(registry.findOne("alert-source").priority() >= 900, "骨架优先级低于真实适配器");

        connectorService.syncBuiltins(2L);
        Query.QueryResult alerts = connectorService.query(Query.CAP_ALERTS,
                Query.QueryRequest.of("product-service", null), 2L);
        assertTrue(alerts.mock());
        assertNull(alerts.error());
        assertEquals(1, alerts.alerts().size());
        assertEquals("MockAlert", alerts.alerts().get(0).alertName());
        assertEquals("product-service", alerts.alerts().get(0).service());

        Query.QueryResult topology = connectorService.query(Query.CAP_TOPOLOGY,
                Query.QueryRequest.of("product-service", null), 2L);
        assertTrue(topology.mock());
        assertNull(topology.error());
        assertNotNull(topology.topology());
        assertTrue(topology.topology().nodes().isEmpty(), "骨架不伪造拓扑节点");
        assertTrue(topology.topology().edges().isEmpty(), "骨架不伪造拓扑边");
    }

    @Test
    void provenanceCarriesInstanceQueryTimeRangeAndLatency() {
        connectorService.syncBuiltins(2L);
        final Long[] lokiIdHolder = new Long[1];
        runAs(2L, () -> {
            lokiIdHolder[0] = connectorService.list(2L).stream()
                    .filter(c -> "loki".equals(c.getAdapterType())).findFirst().orElseThrow().getId();
            connectorService.saveConfig(lokiIdHolder[0], "{\"baseUrl\":\"http://127.0.0.1:13100\"}");
            routingService.update(2L, Map.of(Query.CAP_LOGS, "loki"));
        });
        Query.QueryResult result = connectorService.query(Query.CAP_LOGS,
                Query.QueryRequest.of("product-service", null), 2L);
        Query.Provenance p = result.provenance();
        assertNotNull(p, "结果必须带溯源");
        assertEquals("loki", p.adapterType());
        assertEquals(lokiIdHolder[0], p.connectorId(), "适配器类型路由溯源指向默认实例");
        assertEquals("default", p.environment());
        assertNotNull(p.fetchedAt());
        assertTrue(p.latencyMs() >= 0);
        assertTrue(p.query().contains("service=\"product-service\"") || p.query().contains("product-service"),
                p.query());
        assertTrue(p.timeRangeDefaulted(), "未给时间窗时应标注默认窗口");
    }

    @Test
    void provenanceDoesNotLeakConfigOrSecrets() {
        connectorService.syncBuiltins(2L);
        final Long[] lokiIdHolder = new Long[1];
        runAs(2L, () -> {
            lokiIdHolder[0] = connectorService.list(2L).stream()
                    .filter(c -> "loki".equals(c.getAdapterType())).findFirst().orElseThrow().getId();
            connectorService.saveConfig(lokiIdHolder[0],
                    "{\"baseUrl\":\"http://127.0.0.1:13100\",\"bearerToken\":\"prov-secret-xyz\"}");
            routingService.update(2L, Map.of(Query.CAP_LOGS, "loki"));
        });
        Query.QueryResult result = connectorService.query(Query.CAP_LOGS,
                Query.QueryRequest.of("product-service", null), 2L);
        Query.Provenance p = result.provenance();
        assertNotNull(p);
        String text = p.toString();
        assertFalse(text.contains("prov-secret-xyz"), text);
        assertFalse(text.contains("127.0.0.1:13100"), "溯源不得包含配置地址");
        assertFalse(p.query().contains("bearerToken"), p.query());
    }

    @Test
    void instanceRouteProvenancePointsToBoundInstance() {
        connectorService.syncBuiltins(2L);
        final Long[] secondIdHolder = new Long[1];
        runAs(2L, () -> {
            secondIdHolder[0] = connectorService.createInstance("Loki 预发", "loki", "staging",
                    "{\"baseUrl\":\"http://127.0.0.1:19999\"}").getId();
            routingService.update(2L, Map.of(Query.CAP_LOGS,
                    ConnectorRoutingService.INSTANCE_PREFIX + secondIdHolder[0]));
        });
        Query.QueryResult result = connectorService.query(Query.CAP_LOGS,
                Query.QueryRequest.of("product-service", null), 2L);
        Query.Provenance p = result.provenance();
        assertNotNull(p);
        assertEquals(secondIdHolder[0], p.connectorId());
        assertEquals("staging", p.environment());
        assertEquals("Loki 预发", p.connectorName());
    }

    @Test
    void preflightDigestCarriesProvenance() {
        connectorService.syncBuiltins(2L);
        runAs(2L, () -> {
            Long lokiId = connectorService.list(2L).stream()
                    .filter(c -> "loki".equals(c.getAdapterType())).findFirst().orElseThrow().getId();
            connectorService.saveConfig(lokiId, "{\"baseUrl\":\"http://127.0.0.1:13100\"}");
            routingService.update(2L, Map.of(Query.CAP_LOGS, "loki"));
        });
        // 目标为骨架能力（无真实源），预检仍应给出目标与试查的溯源
        ConnectorService.RoutePreflight preflight = connectorService.preflightRoute(2L,
                Query.CAP_ALERTS, "alert-source", null);
        assertNotNull(preflight.candidate().provenance(), "预检试查摘要必须带溯源");
        assertEquals("alert-source", preflight.candidate().provenance().adapterType());
        assertTrue(preflight.candidate().mock());
        assertTrue(preflight.switchable());
        // 当前路由（logs.search=loki）的试查也应带溯源
        ConnectorService.RoutePreflight logs = connectorService.preflightRoute(2L,
                Query.CAP_LOGS, "loki", null);
        assertNotNull(logs.candidate().provenance());
        assertEquals("loki", logs.candidate().provenance().adapterType());
    }

    @Test
    void queryResultFactoriesKeepLegacyShapeAndAddNewPayloads() {
        Query.QueryResult logs = Query.QueryResult.ofLogs("loki", List.of(), 0, false);
        assertEquals("loki", logs.source());
        assertTrue(logs.alerts().isEmpty());
        assertNull(logs.topology());
        assertNull(logs.provenance());

        Query.QueryResult alerts = Query.QueryResult.ofAlerts("alert-source",
                List.of(new Query.AlertItem("fp", "A", "svc", "warning", "firing", null, "s", Map.of())), true);
        assertEquals(1, alerts.alerts().size());
        assertEquals(1, alerts.matchCount());

        Query.QueryResult topo = Query.QueryResult.ofTopology("service-catalog",
                new Query.TopologyPayload(
                        List.of(new Query.TopologyNode("gateway-service", "service", Map.of())),
                        List.of(new Query.TopologyEdge("gateway-service", "order-service", "calls", Map.of())),
                        "service-catalog"), true);
        assertNotNull(topo.topology());
        assertEquals(1, topo.topology().nodes().size());
        assertEquals(1, topo.topology().edges().size());

        // 兼容既有 10 参构造
        Query.QueryResult legacy = new Query.QueryResult("s", false, List.of(), List.of(), List.of(),
                List.of(), List.of(), 0, false, null);
        assertTrue(legacy.alerts().isEmpty());
        assertNull(legacy.provenance());
    }

    @Test
    void adapterDescribeQueryNeverIncludesConfigValues() {
        ConnectorContext ctx = ConnectorContext.fromJson(1L, 1L, "Loki 日志", "loki",
                "{\"baseUrl\":\"http://secret-host:13100\",\"bearerToken\":\"tok-abc\"}");
        LokiConnectorAdapter loki = new LokiConnectorAdapter();
        String described = loki.describeQuery(
                new Query.QueryRequest("product-service", null, List.of("error"), null, null, 10, null, null), ctx);
        assertFalse(described.contains("secret-host"), described);
        assertFalse(described.contains("tok-abc"), described);
        assertTrue(described.contains("product-service"), described);

        PrometheusConnectorAdapter prom = new PrometheusConnectorAdapter();
        String promql = prom.describeQuery(
                new Query.QueryRequest("order-service", "up", List.of(), null, null, null, null, null),
                ConnectorContext.fromJson(1L, 1L, "Prometheus 指标", "prometheus",
                        "{\"baseUrl\":\"http://secret-host:19090\"}"));
        assertEquals("up{service=\"order-service\"}", promql);
        assertFalse(promql.contains("secret-host"));

        SkeletonConnectorAdapter skeleton = new SkeletonConnectorAdapter();
        assertEquals("", skeleton.describeQuery(null, null), "未实现描述的适配器返回空串");
    }
}
