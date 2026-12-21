package com.ecut.agentops.connector;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConnectorRegistryTest {

    private ConnectorAdapter fake(String type, String provider, Set<String> caps) {
        return new ConnectorAdapter() {
            @Override public String type() { return type; }
            @Override public String provider() { return provider; }
            @Override public String category() { return "Monitoring"; }
            @Override public String displayName() { return type; }
            @Override public String description() { return type; }
            @Override public Set<String> capabilities() { return caps; }
            @Override public boolean mock() { return false; }
            @Override public ProbeResult probe(ConnectorContext context) { return ProbeResult.ok(1); }
            @Override public Query.QueryResult execute(Query.QueryRequest request, ConnectorContext context) {
                return Query.QueryResult.empty(type, false);
            }
        };
    }

    @Test
    void findByCapabilityReturnsAllMatches() {
        ConnectorRegistry registry = new ConnectorRegistry();
        registry.register(fake("a", "P", Set.of(Query.CAP_METRICS)));
        registry.register(fake("b", "P", Set.of(Query.CAP_METRICS)));
        registry.register(fake("c", "P", Set.of(Query.CAP_LOGS)));
        assertEquals(2, registry.findByCapability(Query.CAP_METRICS).size());
        assertEquals(1, registry.findByCapability(Query.CAP_LOGS).size());
    }

    @Test
    void findByTypeAndProviderWork() {
        ConnectorRegistry registry = new ConnectorRegistry();
        registry.register(fake("a", "Prometheus", Set.of(Query.CAP_METRICS)));
        registry.register(fake("b", "LogFile", Set.of(Query.CAP_LOGS)));
        assertEquals(1, registry.findByType("a").size());
        assertEquals(0, registry.findByType("zzz").size());
        assertEquals(1, registry.findByProvider("Prometheus").size());
        assertEquals(2, registry.size());
    }

    @Test
    void registeringNewAdapterNeedsNoCallerChange() {
        ConnectorRegistry registry = new ConnectorRegistry();
        registry.register(fake("a", "P", Set.of(Query.CAP_METRICS)));
        List<ConnectorAdapter> before = registry.findByCapability(Query.CAP_METRICS);
        registry.register(fake("new", "Q", Set.of(Query.CAP_METRICS)));
        List<ConnectorAdapter> after = registry.findByCapability(Query.CAP_METRICS);
        assertEquals(1, before.size());
        assertEquals(2, after.size());
        assertTrue(after.stream().anyMatch(a -> "new".equals(a.type())));
    }
}
