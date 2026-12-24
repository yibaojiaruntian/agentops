package com.ecut.agentops.connector;

import com.ecut.agentops.config.ProjectConfig;
import com.ecut.agentops.mapper.ConnectorMapper;
import com.ecut.agentops.mapper.ConnectorRouteMapper;
import com.ecut.agentops.model.ConnectorRoute;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;

class ConnectorRoutingServiceTest {

    /** 内存路由表，模拟 connector_route 表。 */
    static final class InMemoryRouteMapper implements ConnectorRouteMapper {
        private final Map<String, ConnectorRoute> rows = new ConcurrentHashMap<>();

        private static String key(Long orgId, String capability) {
            return orgId + ":" + capability;
        }

        @Override
        public List<ConnectorRoute> selectByOrg(Long orgId) {
            List<ConnectorRoute> out = new ArrayList<>();
            for (ConnectorRoute r : rows.values()) {
                if (orgId.equals(r.getOrgId())) {
                    out.add(r);
                }
            }
            return out;
        }

        @Override
        public ConnectorRoute selectOne(Long orgId, String capability) {
            return rows.get(key(orgId, capability));
        }

        @Override
        public int upsert(ConnectorRoute route) {
            rows.put(key(route.getOrgId(), route.getCapability()), route);
            return 1;
        }
    }

    private ConnectorAdapter adapter(String type, String capability, boolean mock, Query.QueryResult result) {
        return new ConnectorAdapter() {
            @Override public String type() { return type; }
            @Override public String provider() { return type; }
            @Override public String category() { return "Log"; }
            @Override public String displayName() { return type; }
            @Override public String description() { return type; }
            @Override public Set<String> capabilities() { return Set.of(capability); }
            @Override public boolean mock() { return mock; }
            @Override public int priority() { return mock ? 900 : 10; }
            @Override public ProbeResult probe(ConnectorContext context) { return ProbeResult.ok(1); }
            @Override public Query.QueryResult execute(Query.QueryRequest request, ConnectorContext context) { return result; }
        };
    }

    private ProjectConfig config(String route) {
        ProjectConfig cfg = Mockito.mock(ProjectConfig.class);
        Mockito.when(cfg.connectorRoutes()).thenReturn(Map.of(Query.CAP_LOGS, route));
        return cfg;
    }

    @Test
    void switchesRouteWithoutCallerChanges() {
        ConnectorRegistry registry = new ConnectorRegistry();
        registry.register(adapter("a", Query.CAP_LOGS, false, Query.QueryResult.ofLogs("a", List.of(), 0, false)));
        registry.register(adapter("b", Query.CAP_LOGS, false, Query.QueryResult.ofLogs("b", List.of(), 0, false)));
        ConnectorRoutingService routing = new ConnectorRoutingService(registry, config("a"), new InMemoryRouteMapper());
        ConnectorService service = new ConnectorService(Mockito.mock(ConnectorMapper.class),
                registry, new BuiltinConnectors(), config("a"), routing);

        Query.QueryRequest request = new Query.QueryRequest("gateway-service", null,
                List.of("error"), null, null, 10, null, null);
        assertEquals("a", service.query(Query.CAP_LOGS, request).source());

        routing.update(Map.of(Query.CAP_LOGS, "b"));
        Query.QueryResult after = service.query(Query.CAP_LOGS, request);
        assertEquals("b", after.source());
        assertFalse(after.mock());
    }

    @Test
    void explicitRouteFailureDoesNotFallbackToMock() {
        ConnectorRegistry registry = new ConnectorRegistry();
        registry.register(adapter("real-broken", Query.CAP_LOGS, false,
                Query.QueryResult.failure("real-broken", false, "SSH 超时")));
        registry.register(adapter("mock", Query.CAP_LOGS, true,
                Query.QueryResult.empty("mock", true)));
        ConnectorRoutingService routing = new ConnectorRoutingService(registry, config("real-broken"), new InMemoryRouteMapper());
        ConnectorService service = new ConnectorService(Mockito.mock(ConnectorMapper.class),
                registry, new BuiltinConnectors(), config("real-broken"), routing);

        Query.QueryResult r = service.query(Query.CAP_LOGS,
                new Query.QueryRequest("gateway-service", null, List.of(), null, null, 10, null, null));
        assertNotNull(r.error());
        assertFalse(r.mock());
        assertTrue(r.error().contains("SSH 超时"), r.error());
    }

    @Test
    void autoDoesNotFallbackToMockWhenRealAdapterFails() {
        ConnectorRegistry registry = new ConnectorRegistry();
        registry.register(adapter("real-broken", Query.CAP_LOGS, false,
                Query.QueryResult.failure("real-broken", false, "SSH 超时")));
        registry.register(adapter("mock", Query.CAP_LOGS, true,
                Query.QueryResult.empty("mock", true)));
        ConnectorRoutingService routing = new ConnectorRoutingService(registry, config("auto"), new InMemoryRouteMapper());
        ConnectorService service = new ConnectorService(Mockito.mock(ConnectorMapper.class),
                registry, new BuiltinConnectors(), config("auto"), routing);

        Query.QueryResult r = service.query(Query.CAP_LOGS,
                new Query.QueryRequest("gateway-service", null, List.of(), null, null, 10, null, null));
        assertNotNull(r.error());
        assertFalse(r.mock());
    }

    @Test
    void autoWithoutRealAdapterReturnsError() {
        ConnectorRegistry registry = new ConnectorRegistry();
        registry.register(adapter("mock", Query.CAP_LOGS, true,
                Query.QueryResult.empty("mock", true)));
        ConnectorRoutingService routing = new ConnectorRoutingService(registry, config("auto"), new InMemoryRouteMapper());
        ConnectorService service = new ConnectorService(Mockito.mock(ConnectorMapper.class),
                registry, new BuiltinConnectors(), config("auto"), routing);
        Query.QueryResult r = service.query(Query.CAP_LOGS,
                new Query.QueryRequest("gateway-service", null, List.of(), null, null, 10, null, null));
        assertNotNull(r.error());
        assertFalse(r.mock());
        assertTrue(r.error().contains("真实"), r.error());
    }

    @Test
    void rejectsRoutingToMockAdapterAndHidesThemFromView() {
        ConnectorRegistry registry = new ConnectorRegistry();
        registry.register(adapter("real", Query.CAP_LOGS, false, Query.QueryResult.ofLogs("real", List.of(), 0, false)));
        registry.register(adapter("mock", Query.CAP_LOGS, true, Query.QueryResult.empty("mock", true)));
        ConnectorRoutingService routing = new ConnectorRoutingService(registry, config("auto"), new InMemoryRouteMapper());
        assertThrows(IllegalArgumentException.class, () -> routing.update(Map.of(Query.CAP_LOGS, "mock")));
        ConnectorRoutingService.RoutesView view = routing.view(1L);
        assertEquals(List.of("real"), view.available().get(Query.CAP_LOGS));
        assertTrue(view.instances().get(Query.CAP_LOGS).isEmpty());
    }

    @Test
    void rejectsUnknownCapabilityOrUnsupportedAdapter() {
        ConnectorRegistry registry = new ConnectorRegistry();
        registry.register(adapter("a", Query.CAP_LOGS, false, Query.QueryResult.empty("a", false)));
        ConnectorRoutingService routing = new ConnectorRoutingService(registry, config("a"), new InMemoryRouteMapper());
        assertThrows(IllegalArgumentException.class,
                () -> routing.update(Map.of("no.such.cap", "a")));
        assertThrows(IllegalArgumentException.class,
                () -> routing.update(Map.of(Query.CAP_LOGS, "not-exists")));
        assertThrows(IllegalArgumentException.class,
                () -> routing.update(Map.of(Query.CAP_LOGS, "no-such-adapter")));
        assertEquals("a", routing.route(Query.CAP_LOGS));
    }
}
