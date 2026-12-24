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
    void alertsCapabilityIsRealAfterPromotion() {
        // alerts.query 已由骨架转正为读本地 alert 表的真实适配器（Alertmanager Webhook 写入的数据）
        ConnectorAdapter real = registry.findOne("alert-history");
        assertNotNull(real, "告警历史真实适配器已注册");
        assertFalse(real.mock(), "真实源不返回 mock");
        assertTrue(real.priority() < 900, "真实适配器优先级高于骨架");
        // 骨架已移除：无真实数据时不再保留 Mock 兜底
        assertNull(registry.findOne("alert-source"), "告警源骨架适配器已移除");

        connectorService.syncBuiltins(2L);
        Query.QueryResult alerts = connectorService.query(Query.CAP_ALERTS,
                Query.QueryRequest.of("product-service", null), 2L);
        assertFalse(alerts.mock(), "auto 路由命中真实源 alert-history");
        assertNull(alerts.error());
        // 组织 2 无告警数据时返回空列表，不伪造占位告警
        assertTrue(alerts.alerts().isEmpty(), "无告警数据时不伪造占位条目");
    }

    @Test
    void topologyCapabilityIsRealAfterPromotion() {
        // service.topology 已由骨架转正为读受管拓扑账本的真实适配器
        assertNull(registry.findOne("service-catalog"), "服务目录骨架适配器已移除");
        ConnectorAdapter real = registry.findOne("service-topology");
        assertNotNull(real, "服务拓扑真实适配器已注册");
        assertFalse(real.mock());
        assertTrue(real.priority() < 900, "真实适配器优先级高于骨架");

        connectorService.syncBuiltins(2L);
        // 组织 2 尚无拓扑版本时返回可读错误，不伪造
        Query.QueryResult noVersion = connectorService.query(Query.CAP_TOPOLOGY,
                Query.QueryRequest.of("gateway-service", null), 2L);
        assertFalse(noVersion.mock(), "真实源不返回 mock");
        assertNotNull(noVersion.error());
        assertTrue(noVersion.error().contains("受管拓扑版本"), noVersion.error());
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
        // 目标为真实告警历史适配器，预检仍应给出目标与试查的溯源
        ConnectorService.RoutePreflight preflight = connectorService.preflightRoute(2L,
                Query.CAP_ALERTS, "alert-history", null);
        assertNotNull(preflight.candidate().provenance(), "预检试查摘要必须带溯源");
        assertEquals("alert-history", preflight.candidate().provenance().adapterType());
        assertFalse(preflight.candidate().mock());
        assertTrue(preflight.switchable());
        // 当前路由（logs.search=loki）的试查也应带溯源
        ConnectorService.RoutePreflight logs = connectorService.preflightRoute(2L,
                Query.CAP_LOGS, "loki", null);
        assertNotNull(logs.candidate().provenance());
        assertEquals("loki", logs.candidate().provenance().adapterType());
    }

    @Test
    void preflightDigestCountsNewPayloads() {
        connectorService.syncBuiltins(2L);
        // alerts.query 真实适配器无告警时返回空列表，预检摘要按 0 条计入且不标 Mock
        ConnectorService.RoutePreflight alerts = connectorService.preflightRoute(2L,
                Query.CAP_ALERTS, "alert-history", null);
        assertEquals(0, alerts.candidate().itemCount(), "无告警数据时条目数为 0");
        assertFalse(alerts.candidate().mock());
        assertTrue(alerts.switchable());
    }

    @Test
    void queryResultFactoriesKeepLegacyShapeAndAddNewPayloads() {
        Query.QueryResult logs = Query.QueryResult.ofLogs("loki", List.of(), 0, false);
        assertEquals("loki", logs.source());
        assertTrue(logs.alerts().isEmpty());
        assertNull(logs.topology());
        assertNull(logs.provenance());

        Query.QueryResult alerts = Query.QueryResult.ofAlerts("alert-history",
                List.of(new Query.AlertItem("fp", "A", "svc", "warning", "firing", null, "s", Map.of())), true);
        assertEquals(1, alerts.alerts().size());
        assertEquals(1, alerts.matchCount());

        Query.QueryResult topo = Query.QueryResult.ofTopology("service-topology",
                new Query.TopologyPayload(
                        List.of(new Query.TopologyNode("gateway-service", "service", Map.of())),
                        List.of(new Query.TopologyEdge("gateway-service", "order-service", "calls", Map.of())),
                        "service-topology"), true);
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

        ConnectorAdapter plain = new ConnectorAdapter() {
            @Override public String type() { return "plain"; }
            @Override public String provider() { return "Plain"; }
            @Override public String category() { return "Log"; }
            @Override public String displayName() { return "无描述适配器"; }
            @Override public String description() { return "未实现查询描述的适配器"; }
            @Override public Set<String> capabilities() { return Set.of(); }
            @Override public boolean mock() { return false; }
            @Override public ProbeResult probe(ConnectorContext context) { return ProbeResult.ok(0); }
            @Override public Query.QueryResult execute(Query.QueryRequest request, ConnectorContext context) {
                return Query.QueryResult.empty("plain", false);
            }
        };
        assertEquals("", plain.describeQuery(null, null), "未实现描述的适配器返回空串");
    }
}
