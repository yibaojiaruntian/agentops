package com.ecut.agentops.connector;

import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;

class DockerServiceStateConnectorAdapterTest {

    private static final String INSPECT = """
            [
              {
                "Created": "2026-12-14T11:35:09Z",
                "Config": {"Image": "lab/gateway-service:1.0.0"},
                "State": {"Status": "running", "StartedAt": "2026-12-20T07:40:52Z", "OOMKilled": false},
                "RestartCount": 1
              }
            ]
            """;

    private ConnectorContext ctx(String target) {
        return new ConnectorContext(1L, 11L, "服务状态", "docker-state", Map.of("sshTarget", target));
    }

    private ConnectorContextResolver resolver(String baseUrl) {
        return (orgId, type) -> "prometheus".equals(type)
                ? new ConnectorContext(orgId, 2L, "Prometheus 指标", type, Map.of("baseUrl", baseUrl))
                : null;
    }

    private PrometheusConnectorAdapter prometheus(double up, double cpu) {
        PrometheusConnectorAdapter prom = Mockito.mock(PrometheusConnectorAdapter.class);
        Mockito.when(prom.execute(any(), any())).thenAnswer(inv -> {
            Query.QueryRequest req = inv.getArgument(0);
            return switch (req.metric()) {
                case "up" -> Query.QueryResult.ofSeries("prometheus",
                        List.of(new Query.Series("up", Map.of(), List.of(new Query.Point(1, up)))), false);
                case "process_cpu_usage" -> Query.QueryResult.ofSeries("prometheus",
                        List.of(new Query.Series("process_cpu_usage", Map.of(),
                                List.of(new Query.Point(1, cpu)))), false);
                case "jvm_memory_used_bytes" -> Query.QueryResult.ofSeries("prometheus",
                        List.of(
                                new Query.Series("jvm_memory_used_bytes", Map.of("area", "heap"),
                                        List.of(new Query.Point(1, 1048576))),
                                new Query.Series("jvm_memory_used_bytes", Map.of("area", "nonheap"),
                                        List.of(new Query.Point(1, 1048576)))), false);
                default -> Query.QueryResult.failure("prometheus", false, "unknown metric");
            };
        });
        return prom;
    }

    @Test
    void combinesDockerInspectAndWindowMetrics() {
        DockerServiceStateConnectorAdapter adapter = new DockerServiceStateConnectorAdapter(
                (t, c) -> INSPECT, prometheus(1.0, 0.5), resolver("http://127.0.0.1:19090"));
        Query.QueryResult r = adapter.execute(Query.QueryRequest.of("gateway-service", null), ctx("root@test"));
        assertFalse(r.mock());
        assertEquals("docker-state", r.source());
        Query.ServiceState s = r.serviceStates().get(0);
        assertEquals("gateway-service", s.service());
        assertEquals("running", s.status());
        assertEquals(1, s.restartCount());
        assertEquals(50.0, s.cpuPercent(), 0.01);
        assertEquals(2.0, s.memoryMb(), 0.01);
        assertFalse(s.mock());
    }

    @Test
    void marksDownWhenPrometheusUpIsZero() {
        DockerServiceStateConnectorAdapter adapter = new DockerServiceStateConnectorAdapter(
                (t, c) -> INSPECT, prometheus(0.0, 0.2), resolver("http://127.0.0.1:19090"));
        Query.QueryResult r = adapter.execute(Query.QueryRequest.of("gateway-service", null), ctx("root@test"));
        assertEquals("down", r.serviceStates().get(0).status());
    }

    @Test
    void missingSameOrgPrometheusConfigMarksPartialWithReason() {
        DockerServiceStateConnectorAdapter adapter = new DockerServiceStateConnectorAdapter(
                (t, c) -> INSPECT, prometheus(1.0, 0.2), (orgId, type) -> null);
        Query.QueryResult r = adapter.execute(Query.QueryRequest.of("gateway-service", null), ctx("root@test"));
        // 容器事实已拿到、指标子查询失败：如实标注部分失败并保留已获取的数据
        assertNull(r.error(), "部分失败不再整体报错");
        assertNotNull(r.provenance());
        assertTrue(r.provenance().partial());
        assertTrue(r.provenance().partialReason().contains("未配置 Prometheus 连接器"),
                r.provenance().partialReason());
        assertEquals(1, r.serviceStates().size());
        assertEquals("gateway-service", r.serviceStates().get(0).service());
    }

    @Test
    void sshFailureReturnsErrorNotMock() {
        DockerServiceStateConnectorAdapter adapter = new DockerServiceStateConnectorAdapter(
                (t, c) -> {
                    throw new IllegalStateException("SSH 不可达");
                }, prometheus(1.0, 0.1), resolver("http://127.0.0.1:19090"));
        Query.QueryResult r = adapter.execute(Query.QueryRequest.of("gateway-service", null), ctx("root@test"));
        assertFalse(r.mock());
        assertNotNull(r.error());
        assertTrue(r.error().contains("服务状态查询失败"), r.error());
        assertTrue(r.serviceStates().isEmpty());
    }

    @Test
    void passesSsHTargetFromContext() {
        AtomicReference<String> target = new AtomicReference<>();
        DockerServiceStateConnectorAdapter adapter = new DockerServiceStateConnectorAdapter(
                (t, c) -> {
                    target.set(t);
                    return INSPECT;
                }, prometheus(1.0, 0.1), resolver("http://127.0.0.1:19090"));
        adapter.execute(Query.QueryRequest.of("gateway-service", null), ctx("root@org-b"));
        assertEquals("root@org-b", target.get());
    }
}
