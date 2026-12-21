package com.ecut.agentops.connector;

import com.ecut.agentops.config.ProjectConfig;
import com.ecut.agentops.model.Connector;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** 线程池 + barrier 让两组织同时进入同一适配器实例，断言零串扰；覆盖 docker-state 组合调用。 */
class ConnectorConcurrencyIsolationTest {

    private static Connector connector(long orgId, long id, String name, String config) {
        Connector c = new Connector();
        c.setId(id);
        c.setOrgId(orgId);
        c.setName(name);
        c.setCategory("Log");
        c.setProvider("test");
        c.setStatus("connected");
        c.setConfig(config);
        return c;
    }

    static final class BarrierLogAdapter implements ConnectorAdapter {
        private final CyclicBarrier barrier;
        BarrierLogAdapter(CyclicBarrier barrier) { this.barrier = barrier; }

        @Override public String type() { return "ssh-log"; }
        @Override public String provider() { return "SshLog"; }
        @Override public String category() { return "Log"; }
        @Override public String displayName() { return "并发日志"; }
        @Override public String description() { return "测试用"; }
        @Override public Set<String> capabilities() { return Set.of(Query.CAP_LOGS); }
        @Override public boolean mock() { return false; }
        @Override public int priority() { return 10; }

        private void sync() {
            try {
                barrier.await(5, TimeUnit.SECONDS);
            } catch (Exception e) {
                throw new IllegalStateException("并发屏障失败: " + e.getMessage(), e);
            }
        }

        @Override public ProbeResult probe(ConnectorContext context) {
            sync();
            return ProbeResult.ok(1);
        }

        @Override public Query.QueryResult execute(Query.QueryRequest request, ConnectorContext context) {
            sync();
            String target = context.value("sshTarget", "");
            return Query.QueryResult.ofLogs("ssh-log",
                    List.of(new Query.LogHit("svc", "app.log", 1, null, target)), 1, false);
        }
    }

    @Test
    void concurrentQueriesAndProbesOnSameAdapterNeverCrossTalk() throws Exception {
        ConnectorConfigSnapshotTest.InMemoryConnectorMapper mapper =
                new ConnectorConfigSnapshotTest.InMemoryConnectorMapper();
        mapper.add(connector(10L, 101L, "远程日志检索",
                "{\"sshTarget\":\"root@log-a\",\"remoteRoot\":\"/logs/a\"}"));
        mapper.add(connector(20L, 201L, "远程日志检索",
                "{\"sshTarget\":\"root@log-b\",\"remoteRoot\":\"/logs/b\"}"));

        CyclicBarrier barrier = new CyclicBarrier(2);
        BarrierLogAdapter adapter = new BarrierLogAdapter(barrier);
        ConnectorRegistry registry = new ConnectorRegistry();
        registry.register(adapter);
        ProjectConfig config = Mockito.mock(ProjectConfig.class);
        Mockito.when(config.connectorRoutes()).thenReturn(Map.of(Query.CAP_LOGS, "ssh-log"));
        ConnectorRoutingService routing = new ConnectorRoutingService(
                registry, config, new ConnectorRoutingServiceTest.InMemoryRouteMapper());
        ConnectorService service = new ConnectorService(mapper, registry, new BuiltinConnectors(), config, routing);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int i = 0; i < 20; i++) {
                Future<Query.QueryResult> fa = pool.submit(() ->
                        service.query(Query.CAP_LOGS, Query.QueryRequest.of("svc", null), 10L));
                Future<Query.QueryResult> fb = pool.submit(() ->
                        service.query(Query.CAP_LOGS, Query.QueryRequest.of("svc", null), 20L));
                Query.QueryResult ra = fa.get(10, TimeUnit.SECONDS);
                Query.QueryResult rb = fb.get(10, TimeUnit.SECONDS);
                assertNull(ra.error());
                assertNull(rb.error());
                assertEquals("root@log-a", ra.logs().get(0).message());
                assertEquals("root@log-b", rb.logs().get(0).message());
            }

            ConnectorContext ctxA = service.requireContext(10L, "ssh-log");
            ConnectorContext ctxB = service.requireContext(20L, "ssh-log");
            for (int i = 0; i < 10; i++) {
                Future<ConnectorAdapter.ProbeResult> pa = pool.submit(() -> adapter.probe(ctxA));
                Future<ConnectorAdapter.ProbeResult> pb = pool.submit(() -> adapter.probe(ctxB));
                assertTrue(pa.get(10, TimeUnit.SECONDS).available());
                assertTrue(pb.get(10, TimeUnit.SECONDS).available());
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void dockerStateCompositeUsesSameOrgContextsConcurrently() throws Exception {
        ConnectorConfigSnapshotTest.InMemoryConnectorMapper mapper =
                new ConnectorConfigSnapshotTest.InMemoryConnectorMapper();
        mapper.add(connector(10L, 102L, "服务状态", "{\"sshTarget\":\"root@docker-a\"}"));
        mapper.add(connector(20L, 202L, "服务状态", "{\"sshTarget\":\"root@docker-b\"}"));
        mapper.add(connector(10L, 103L, "Prometheus 指标", "{\"baseUrl\":\"http://prom-a:9090\"}"));
        mapper.add(connector(20L, 203L, "Prometheus 指标", "{\"baseUrl\":\"http://prom-b:9090\"}"));

        ConnectorContextResolver resolver = new ConnectorContextService(mapper, new BuiltinConnectors());
        ConnectorContext ctxA = resolver.resolve(10L, "docker-state");
        ConnectorContext ctxB = resolver.resolve(20L, "docker-state");
        assertNotNull(ctxA);
        assertNotNull(ctxB);

        CyclicBarrier barrier = new CyclicBarrier(2);
        SshCommandExecutor ssh = (target, command) -> {
            try {
                barrier.await(5, TimeUnit.SECONDS);
            } catch (Exception e) {
                throw new IllegalStateException("SSH 屏障失败: " + e.getMessage(), e);
            }
            String status = target.contains("docker-a") ? "running" : "exited";
            return "[{\"Created\":\"2026-12-20T07:40:52Z\",\"Config\":{\"Image\":\"img\"},"
                    + "\"State\":{\"Status\":\"" + status + "\",\"StartedAt\":\"2026-12-20T07:40:52Z\","
                    + "\"OOMKilled\":false},\"RestartCount\":0}]";
        };
        PrometheusConnectorAdapter prom = new PrometheusConnectorAdapter() {
            @Override
            public Query.QueryResult execute(Query.QueryRequest request, ConnectorContext context) {
                try {
                    barrier.await(5, TimeUnit.SECONDS);
                } catch (Exception e) {
                    throw new IllegalStateException("指标屏障失败: " + e.getMessage(), e);
                }
                String url = context.value("baseUrl", "");
                double value = switch (request.metric()) {
                    case "up" -> 1.0;
                    case "process_cpu_usage" -> url.contains("prom-a") ? 0.1 : 0.2;
                    case "jvm_memory_used_bytes" -> url.contains("prom-a") ? 1048576.0 : 2097152.0;
                    default -> 0.0;
                };
                return Query.QueryResult.ofSeries("prometheus",
                        List.of(new Query.Series(request.metric(), Map.of("url", url),
                                List.of(new Query.Point(1, value)))), false);
            }
        };
        DockerServiceStateConnectorAdapter adapter =
                new DockerServiceStateConnectorAdapter(ssh, prom, resolver);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Query.QueryResult> fa = pool.submit(() ->
                    adapter.execute(Query.QueryRequest.of("gateway-service", null), ctxA));
            Future<Query.QueryResult> fb = pool.submit(() ->
                    adapter.execute(Query.QueryRequest.of("gateway-service", null), ctxB));
            Query.QueryResult ra = fa.get(10, TimeUnit.SECONDS);
            Query.QueryResult rb = fb.get(10, TimeUnit.SECONDS);

            assertNull(ra.error(), ra.error());
            assertNull(rb.error(), rb.error());
            assertEquals("running", ra.serviceStates().get(0).status());
            assertEquals("exited", rb.serviceStates().get(0).status());
            assertEquals(10.0, ra.serviceStates().get(0).cpuPercent(), 0.01);
            assertEquals(20.0, rb.serviceStates().get(0).cpuPercent(), 0.01);
            assertEquals(1.0, ra.serviceStates().get(0).memoryMb(), 0.01);
            assertEquals(2.0, rb.serviceStates().get(0).memoryMb(), 0.01);
        } finally {
            pool.shutdownNow();
        }
    }
}
