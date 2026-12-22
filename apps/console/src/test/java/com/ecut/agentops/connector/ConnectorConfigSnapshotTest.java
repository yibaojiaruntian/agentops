package com.ecut.agentops.connector;

import com.ecut.agentops.config.ProjectConfig;
import com.ecut.agentops.mapper.ConnectorMapper;
import com.ecut.agentops.model.Connector;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** 在途查询使用开始时的不可变配置快照，保存新配置只影响下一次查询。 */
class ConnectorConfigSnapshotTest {

    static final class InMemoryConnectorMapper implements ConnectorMapper {
        private final Map<Long, Connector> rows = new ConcurrentHashMap<>();

        void add(Connector c) {
            rows.put(c.getId(), c);
        }

        @Override public synchronized int insert(Connector connector) { add(connector); return 1; }
        @Override public synchronized int upsert(Connector connector) { add(connector); return 1; }
        @Override public synchronized Connector selectById(Long id) { return rows.get(id); }
        @Override public synchronized Connector selectByIdAndOrg(Long id, Long orgId) {
            Connector c = rows.get(id);
            return c != null && orgId.equals(c.getOrgId()) ? c : null;
        }
        @Override public synchronized Connector selectByName(Long orgId, String name) {
            return rows.values().stream()
                    .filter(c -> orgId.equals(c.getOrgId()) && name.equals(c.getName()))
                    .findFirst().orElse(null);
        }
        @Override public synchronized List<Connector> selectAll(Long orgId) {
            return rows.values().stream().filter(c -> orgId.equals(c.getOrgId())).toList();
        }
        @Override public synchronized List<Connector> selectByAdapterType(Long orgId, String adapterType) {
            return rows.values().stream()
                    .filter(c -> orgId.equals(c.getOrgId()) && adapterType.equals(c.getAdapterType()))
                    .sorted((a, b) -> Long.compare(a.getId(), b.getId()))
                    .toList();
        }
        @Override public synchronized int updateStatus(Long id, String status, LocalDateTime updatedAt) {
            Connector c = rows.get(id);
            if (c == null) return 0;
            c.setStatus(status);
            c.setUpdatedAt(updatedAt);
            return 1;
        }
        @Override public synchronized int updateConfig(Long id, String config, LocalDateTime updatedAt) {
            Connector c = rows.get(id);
            if (c == null) return 0;
            c.setConfig(config);
            c.setUpdatedAt(updatedAt);
            return 1;
        }
        @Override public synchronized long count() { return rows.size(); }
    }

    static final class BlockingLogAdapter implements ConnectorAdapter {
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final List<String> observed = new ArrayList<>();

        @Override public String type() { return "logfile"; }
        @Override public String provider() { return "LogFile"; }
        @Override public String category() { return "Log"; }
        @Override public String displayName() { return "阻塞日志"; }
        @Override public String description() { return "测试用"; }
        @Override public java.util.Set<String> capabilities() { return java.util.Set.of(Query.CAP_LOGS); }
        @Override public boolean mock() { return false; }
        @Override public ProbeResult probe(ConnectorContext context) { return ProbeResult.ok(1); }
        @Override public Query.QueryResult execute(Query.QueryRequest request, ConnectorContext context) {
            String root = context.value("rootDir", "");
            synchronized (observed) {
                observed.add(root);
            }
            entered.countDown();
            try {
                if (!release.await(5, TimeUnit.SECONDS)) {
                    return Query.QueryResult.failure("logfile", false, "等待超时");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return Query.QueryResult.failure("logfile", false, "被中断");
            }
            return Query.QueryResult.ofLogs("logfile",
                    List.of(new Query.LogHit("svc", "app.log", 1, null, root)), 1, false);
        }
    }

    @Test
    void inFlightQueryKeepsOldSnapshotAndNextQueryUsesNewConfig() throws Exception {
        InMemoryConnectorMapper mapper = new InMemoryConnectorMapper();
        Connector c = new Connector();
        c.setId(10L);
        c.setOrgId(1L);
        c.setName("日志文件检索");
        c.setCategory("Log");
        c.setProvider("LogFile");
        c.setStatus("connected");
        c.setConfig("{\"rootDir\":\"/old\"}");
        mapper.add(c);

        BlockingLogAdapter adapter = new BlockingLogAdapter();
        ConnectorRegistry registry = new ConnectorRegistry();
        registry.register(adapter);
        ProjectConfig config = Mockito.mock(ProjectConfig.class);
        Mockito.when(config.connectorRoutes()).thenReturn(Map.of(Query.CAP_LOGS, "logfile"));
        ConnectorRoutingService routing = new ConnectorRoutingService(
                registry, config, new ConnectorRoutingServiceTest.InMemoryRouteMapper());
        ConnectorService service = new ConnectorService(mapper, registry, new BuiltinConnectors(), config, routing);

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<Query.QueryResult> inFlight = pool.submit(() ->
                    service.query(Query.CAP_LOGS, Query.QueryRequest.of("svc", null), 1L));
            assertTrue(adapter.entered.await(5, TimeUnit.SECONDS), "查询应进入适配器");

            service.saveConfig(10L, "{\"rootDir\":\"/new\"}");
            adapter.release.countDown();

            Query.QueryResult first = inFlight.get(5, TimeUnit.SECONDS);
            assertNull(first.error());
            assertEquals("/old", first.logs().get(0).message(), "在途查询必须使用旧配置快照");

            Query.QueryResult second = service.query(Query.CAP_LOGS, Query.QueryRequest.of("svc", null), 1L);
            assertNull(second.error());
            assertEquals("/new", second.logs().get(0).message(), "后续查询应使用新配置");
        } finally {
            adapter.release.countDown();
            pool.shutdownNow();
        }
    }
}
