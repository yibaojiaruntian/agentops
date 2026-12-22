package com.ecut.agentops.connector;

import com.ecut.agentops.config.ProjectConfig;
import com.ecut.agentops.mapper.ConnectorMapper;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 路由切换预检单元测试：预检通过/阻断、默认示例、只读与非法输入。
 * 不访问真实数据源（适配器为测试替身）。
 */
class ConnectorPreflightTest {

    private static final Long ORG = 1L;

    /** 可计数、可捕获入参的测试适配器。 */
    private static final class FakeAdapter implements ConnectorAdapter {
        private final String type;
        private final String capability;
        private final boolean mock;
        private final int priority;
        private final ProbeResult probeResult;
        private final Query.QueryResult queryResult;
        int probeCalls;
        int executeCalls;
        Query.QueryRequest lastRequest;

        FakeAdapter(String type, String capability, boolean mock, int priority,
                    ProbeResult probeResult, Query.QueryResult queryResult) {
            this.type = type;
            this.capability = capability;
            this.mock = mock;
            this.priority = priority;
            this.probeResult = probeResult;
            this.queryResult = queryResult;
        }

        @Override public String type() { return type; }
        @Override public String provider() { return type; }
        @Override public String category() { return "Log"; }
        @Override public String displayName() { return type; }
        @Override public String description() { return type; }
        @Override public Set<String> capabilities() { return Set.of(capability); }
        @Override public boolean mock() { return mock; }
        @Override public int priority() { return priority; }

        @Override
        public ProbeResult probe(ConnectorContext context) {
            probeCalls++;
            return probeResult;
        }

        @Override
        public Query.QueryResult execute(Query.QueryRequest request, ConnectorContext context) {
            executeCalls++;
            lastRequest = request;
            return queryResult;
        }
    }

    private static ProjectConfig config() {
        ProjectConfig cfg = Mockito.mock(ProjectConfig.class);
        Mockito.when(cfg.connectorRoutes()).thenReturn(Map.of());
        return cfg;
    }

    private static ConnectorService service(ConnectorRegistry registry, ConnectorMapper mapper,
                                            ConnectorRoutingService routing) {
        return new ConnectorService(mapper, registry, new BuiltinConnectors(), config(), routing);
    }

    private static ConnectorRoutingService routing(ConnectorRegistry registry, ConnectorMapper mapper) {
        return new ConnectorRoutingService(registry, config(), new ConnectorRoutingServiceTest.InMemoryRouteMapper(), mapper);
    }

    @Test
    void preflightPassesWithTargetProbeAndQueryComparison() {
        ConnectorRegistry registry = new ConnectorRegistry();
        FakeAdapter current = new FakeAdapter("alpha", Query.CAP_LOGS, false, 10,
                ConnectorAdapter.ProbeResult.ok(1), Query.QueryResult.ofLogs("alpha", List.of(), 0, false));
        FakeAdapter target = new FakeAdapter("beta", Query.CAP_LOGS, false, 20,
                ConnectorAdapter.ProbeResult.ok(3),
                Query.QueryResult.ofLogs("beta", List.of(
                        new Query.LogHit("product-service", "a.log", 1, "t1", "m1"),
                        new Query.LogHit("product-service", "a.log", 2, "t2", "m2")), 5, true));
        registry.register(current);
        registry.register(target);
        ConnectorMapper mapper = Mockito.mock(ConnectorMapper.class);
        ConnectorRoutingService routing = routing(registry, mapper);
        routing.update(ORG, Map.of(Query.CAP_LOGS, "alpha"));
        ConnectorService service = service(registry, mapper, routing);

        ConnectorService.RoutePreflight result = service.preflightRoute(ORG, Query.CAP_LOGS, "beta",
                new Query.QueryRequest("product-service", null, List.of("error"), null, null, 3, null, null));

        assertEquals(Query.CAP_LOGS, result.capability());
        assertEquals("alpha", result.currentSource());
        assertEquals("beta", result.targetSource());
        assertEquals("beta", result.target().adapterType());
        assertTrue(result.target().configured());
        assertFalse(result.target().mock());
        assertEquals("missing", result.target().connectorStatus());
        assertTrue(result.targetProbe().available());
        assertEquals(3, result.targetProbe().elapsedMs());
        assertEquals("alpha", result.current().routeSource());
        assertTrue(result.current().ok());
        assertEquals(0, result.current().itemCount());
        assertEquals("beta", result.candidate().routeSource());
        assertEquals("beta", result.candidate().source());
        assertTrue(result.candidate().ok());
        assertEquals(2, result.candidate().itemCount());
        assertEquals(5, result.candidate().matchCount());
        assertTrue(result.candidate().truncated());
        assertEquals("product-service", result.sample().service());
        assertNull(result.sample().metric());
        assertEquals(3, result.sample().limit());
        assertTrue(result.switchable());
        assertNull(result.blockingReason());

        assertEquals(1, target.probeCalls, "只探测目标适配器");
        assertEquals(0, current.probeCalls);
        assertEquals(1, current.executeCalls);
        assertEquals(1, target.executeCalls);
        // 预检只读：路由不变，连接器表无写操作
        assertEquals("alpha", routing.route(ORG, Query.CAP_LOGS));
        Mockito.verify(mapper, Mockito.never()).insert(Mockito.any());
        Mockito.verify(mapper, Mockito.never()).upsert(Mockito.any());
        Mockito.verify(mapper, Mockito.never()).updateStatus(Mockito.any(), Mockito.any(), Mockito.any());
        Mockito.verify(mapper, Mockito.never()).updateConfig(Mockito.any(), Mockito.any(), Mockito.any());
    }

    @Test
    void preflightBlocksWhenBuiltinConnectorRowMissing() {
        ConnectorRegistry registry = new ConnectorRegistry();
        FakeAdapter current = new FakeAdapter("alpha", Query.CAP_LOGS, false, 10,
                ConnectorAdapter.ProbeResult.ok(1), Query.QueryResult.ofLogs("alpha", List.of(), 0, false));
        FakeAdapter loki = new FakeAdapter(LokiConnectorAdapter.TYPE, Query.CAP_LOGS, false, 20,
                ConnectorAdapter.ProbeResult.ok(2), Query.QueryResult.ofLogs("loki", List.of(), 0, false));
        registry.register(current);
        registry.register(loki);
        ConnectorMapper mapper = Mockito.mock(ConnectorMapper.class);
        ConnectorRoutingService routing = routing(registry, mapper);
        routing.update(ORG, Map.of(Query.CAP_LOGS, "alpha"));
        ConnectorService service = service(registry, mapper, routing);

        ConnectorService.RoutePreflight result = service.preflightRoute(ORG, Query.CAP_LOGS, "loki", null);

        assertFalse(result.target().configured());
        assertEquals("missing", result.target().connectorStatus());
        assertFalse(result.targetProbe().available());
        assertFalse(result.candidate().ok());
        assertEquals("loki", result.candidate().source(), "失败时仍展示目标路由名而非能力名");
        assertEquals(0, loki.probeCalls, "未配置时不调用探活");
        assertEquals(0, loki.executeCalls);
        assertFalse(result.switchable());
        assertNotNull(result.blockingReason());
        assertTrue(result.blockingReason().contains("未配置连接器"), result.blockingReason());
        Mockito.verify(mapper, Mockito.never()).updateStatus(Mockito.any(), Mockito.any(), Mockito.any());
    }

    @Test
    void preflightBlocksWhenTargetProbeFails() {
        ConnectorRegistry registry = new ConnectorRegistry();
        FakeAdapter current = new FakeAdapter("alpha", Query.CAP_LOGS, false, 10,
                ConnectorAdapter.ProbeResult.ok(1), Query.QueryResult.ofLogs("alpha", List.of(), 0, false));
        FakeAdapter target = new FakeAdapter("beta", Query.CAP_LOGS, false, 20,
                ConnectorAdapter.ProbeResult.failed("connect refused", 5),
                Query.QueryResult.ofLogs("beta", List.of(), 0, false));
        registry.register(current);
        registry.register(target);
        ConnectorMapper mapper = Mockito.mock(ConnectorMapper.class);
        ConnectorRoutingService routing = routing(registry, mapper);
        routing.update(ORG, Map.of(Query.CAP_LOGS, "alpha"));
        ConnectorService service = service(registry, mapper, routing);

        ConnectorService.RoutePreflight result = service.preflightRoute(ORG, Query.CAP_LOGS, "beta", null);

        assertTrue(result.target().configured());
        assertFalse(result.targetProbe().available());
        assertEquals("connect refused", result.targetProbe().error());
        assertTrue(result.candidate().ok());
        assertFalse(result.switchable());
        assertTrue(result.blockingReason().contains("目标连接器探测失败"), result.blockingReason());
        assertTrue(result.blockingReason().contains("connect refused"), result.blockingReason());
        assertEquals("alpha", routing.route(ORG, Query.CAP_LOGS));
    }

    @Test
    void preflightBlocksWhenCandidateQueryFails() {
        ConnectorRegistry registry = new ConnectorRegistry();
        FakeAdapter current = new FakeAdapter("alpha", Query.CAP_LOGS, false, 10,
                ConnectorAdapter.ProbeResult.ok(1), Query.QueryResult.ofLogs("alpha", List.of(), 0, false));
        FakeAdapter target = new FakeAdapter("beta", Query.CAP_LOGS, false, 20,
                ConnectorAdapter.ProbeResult.ok(4),
                Query.QueryResult.failure("beta", false, "query timeout"));
        registry.register(current);
        registry.register(target);
        ConnectorMapper mapper = Mockito.mock(ConnectorMapper.class);
        ConnectorRoutingService routing = routing(registry, mapper);
        routing.update(ORG, Map.of(Query.CAP_LOGS, "alpha"));
        ConnectorService service = service(registry, mapper, routing);

        ConnectorService.RoutePreflight result = service.preflightRoute(ORG, Query.CAP_LOGS, "beta", null);

        assertTrue(result.targetProbe().available());
        assertFalse(result.candidate().ok());
        assertEquals("query timeout", result.candidate().error());
        assertFalse(result.switchable());
        assertTrue(result.blockingReason().contains("试查失败"), result.blockingReason());
        assertTrue(result.blockingReason().contains("query timeout"), result.blockingReason());
    }

    @Test
    void preflightSupportsAutoTargetResolvingActualAdapter() {
        ConnectorRegistry registry = new ConnectorRegistry();
        FakeAdapter current = new FakeAdapter("alpha", Query.CAP_LOGS, false, 50,
                ConnectorAdapter.ProbeResult.ok(1), Query.QueryResult.ofLogs("alpha", List.of(), 0, false));
        FakeAdapter beta = new FakeAdapter("beta", Query.CAP_LOGS, false, 20,
                ConnectorAdapter.ProbeResult.ok(2), Query.QueryResult.ofLogs("beta", List.of(), 0, false));
        FakeAdapter gamma = new FakeAdapter("gamma", Query.CAP_LOGS, false, 30,
                ConnectorAdapter.ProbeResult.ok(2), Query.QueryResult.ofLogs("gamma", List.of(), 0, false));
        registry.register(current);
        registry.register(beta);
        registry.register(gamma);
        ConnectorMapper mapper = Mockito.mock(ConnectorMapper.class);
        ConnectorRoutingService routing = routing(registry, mapper);
        routing.update(ORG, Map.of(Query.CAP_LOGS, "alpha"));
        ConnectorService service = service(registry, mapper, routing);

        ConnectorService.RoutePreflight result = service.preflightRoute(ORG, Query.CAP_LOGS, "auto", null);

        assertEquals("auto", result.targetSource());
        assertEquals("beta", result.candidate().source());
        assertEquals("beta", result.target().adapterType());
        assertEquals(1, beta.probeCalls);
        assertEquals(0, gamma.probeCalls, "auto 只探测实际命中的适配器");
        assertTrue(result.switchable());
        assertNull(result.blockingReason());
        assertEquals("alpha", routing.route(ORG, Query.CAP_LOGS));
    }

    @Test
    void preflightMockTargetUsesMockProbeAndResult() {
        ConnectorRegistry registry = new ConnectorRegistry();
        FakeAdapter current = new FakeAdapter("alpha", Query.CAP_LOGS, false, 10,
                ConnectorAdapter.ProbeResult.ok(1), Query.QueryResult.ofLogs("alpha", List.of(), 0, false));
        FakeAdapter mockTarget = new FakeAdapter("mock-logs", Query.CAP_LOGS, true, 900,
                ConnectorAdapter.ProbeResult.ok(0), Query.QueryResult.empty("mock-logs", true));
        registry.register(current);
        registry.register(mockTarget);
        ConnectorMapper mapper = Mockito.mock(ConnectorMapper.class);
        ConnectorRoutingService routing = routing(registry, mapper);
        routing.update(ORG, Map.of(Query.CAP_LOGS, "alpha"));
        ConnectorService service = service(registry, mapper, routing);

        ConnectorService.RoutePreflight result = service.preflightRoute(ORG, Query.CAP_LOGS, "mock-logs", null);

        assertTrue(result.target().configured());
        assertTrue(result.target().mock());
        assertEquals("mock", result.target().connectorStatus());
        assertTrue(result.targetProbe().available());
        assertTrue(result.candidate().mock());
        assertTrue(result.switchable());
        assertNull(result.blockingReason());
    }

    @Test
    void preflightNormalizesSampleDefaultsClampAndDeduplicatesKeywords() {
        ConnectorRegistry registry = new ConnectorRegistry();
        FakeAdapter current = new FakeAdapter("m-alpha", Query.CAP_METRICS, false, 10,
                ConnectorAdapter.ProbeResult.ok(1), Query.QueryResult.ofSeries("m-alpha", List.of(), false));
        FakeAdapter target = new FakeAdapter("m-beta", Query.CAP_METRICS, false, 20,
                ConnectorAdapter.ProbeResult.ok(1), Query.QueryResult.ofSeries("m-beta", List.of(), false));
        registry.register(current);
        registry.register(target);
        ConnectorMapper mapper = Mockito.mock(ConnectorMapper.class);
        ConnectorRoutingService routing = routing(registry, mapper);
        routing.update(ORG, Map.of(Query.CAP_METRICS, "m-alpha"));
        ConnectorService service = service(registry, mapper, routing);

        ConnectorService.RoutePreflight result = service.preflightRoute(ORG, Query.CAP_METRICS, "m-beta",
                new Query.QueryRequest("  ", null, List.of("error", " error ", "", "timeout"), null, null, 999, null, null));

        assertEquals("product-service", result.sample().service());
        assertEquals("process_cpu_usage", result.sample().metric());
        assertEquals(10, result.sample().limit());
        assertEquals("product-service", current.lastRequest.service());
        assertEquals("process_cpu_usage", current.lastRequest.metric());
        assertEquals(List.of("error", "timeout"), current.lastRequest.keywords());
        assertEquals(10, current.lastRequest.limit());
        assertNull(current.lastRequest.start());
        assertNull(current.lastRequest.end());
        assertNull(current.lastRequest.incidentId());
        assertNull(current.lastRequest.traceId());
        assertEquals(current.lastRequest, target.lastRequest, "当前与目标必须使用同一示例请求");

        ConnectorService.RoutePreflight defaults = service.preflightRoute(ORG, Query.CAP_METRICS, "m-beta", null);
        assertEquals("product-service", defaults.sample().service());
        assertEquals("process_cpu_usage", defaults.sample().metric());
        assertEquals(3, defaults.sample().limit());

        service.preflightRoute(ORG, Query.CAP_METRICS, "m-beta",
                new Query.QueryRequest("svc", "up", List.of(), null, null, 0, null, null));
        assertEquals(1, current.lastRequest.limit(), "limit 下限为 1");
    }

    @Test
    void preflightRejectsUnknownCapabilityOrInvalidTarget() {
        ConnectorRegistry registry = new ConnectorRegistry();
        FakeAdapter logs = new FakeAdapter("alpha", Query.CAP_LOGS, false, 10,
                ConnectorAdapter.ProbeResult.ok(1), Query.QueryResult.ofLogs("alpha", List.of(), 0, false));
        registry.register(logs);
        ConnectorMapper mapper = Mockito.mock(ConnectorMapper.class);
        ConnectorRoutingService routing = routing(registry, mapper);
        routing.update(ORG, Map.of(Query.CAP_LOGS, "alpha"));
        ConnectorService service = service(registry, mapper, routing);

        IllegalArgumentException unknownCap = assertThrows(IllegalArgumentException.class,
                () -> service.preflightRoute(ORG, "no.such.capability", "alpha", null));
        assertTrue(unknownCap.getMessage().contains("未知能力"), unknownCap.getMessage());

        IllegalArgumentException unknownAdapter = assertThrows(IllegalArgumentException.class,
                () -> service.preflightRoute(ORG, Query.CAP_LOGS, "no-such-adapter", null));
        assertTrue(unknownAdapter.getMessage().contains("适配器不存在"), unknownAdapter.getMessage());

        IllegalArgumentException unsupported = assertThrows(IllegalArgumentException.class,
                () -> service.preflightRoute(ORG, Query.CAP_METRICS, "alpha", null));
        assertTrue(unsupported.getMessage().contains("不支持能力"), unsupported.getMessage());

        assertEquals("alpha", routing.route(ORG, Query.CAP_LOGS));
        Mockito.verify(mapper, Mockito.never()).updateStatus(Mockito.any(), Mockito.any(), Mockito.any());
    }
}
