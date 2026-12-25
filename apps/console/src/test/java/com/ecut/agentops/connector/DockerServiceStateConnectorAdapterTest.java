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
                "HostConfig": {"Memory": 398458880},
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

    private PrometheusConnectorAdapter prometheusWithWindow(java.util.concurrent.atomic.AtomicReference<Query.QueryRequest> shmemRequest) {
        PrometheusConnectorAdapter prom = Mockito.mock(PrometheusConnectorAdapter.class);
        Mockito.when(prom.execute(any(), any())).thenAnswer(inv -> {
            Query.QueryRequest req = inv.getArgument(0);
            return switch (req.metric()) {
                case "up" -> Query.QueryResult.ofSeries("prometheus",
                        List.of(new Query.Series("up", Map.of("service", "product-service"),
                                List.of(new Query.Point(1, 1.0), new Query.Point(2, 1.0)))), false);
                case "process_cpu_usage" -> {
                    if (req.service() != null) {
                        yield Query.QueryResult.ofSeries("prometheus",
                                List.of(new Query.Series("process_cpu_usage", Map.of("service", "product-service"),
                                        List.of(new Query.Point(1, 0.55), new Query.Point(2, 0.30)))), false);
                    }
                    yield Query.QueryResult.ofSeries("prometheus", List.of(
                            new Query.Series("process_cpu_usage", Map.of("service", "product-service"),
                                    List.of(new Query.Point(1, 0.55), new Query.Point(2, 0.30))),
                            new Query.Series("process_cpu_usage", Map.of("service", "order-service"),
                                    List.of(new Query.Point(1, 0.20), new Query.Point(2, 0.10))),
                            new Query.Series("process_cpu_usage", Map.of("service", "payment-service"),
                                    List.of(new Query.Point(1, 0.21), new Query.Point(2, 0.11))),
                            new Query.Series("process_cpu_usage", Map.of("service", "gateway-service"),
                                    List.of(new Query.Point(1, 0.18), new Query.Point(2, 0.08)))), false);
                }
                case "jvm_memory_used_bytes" -> Query.QueryResult.ofSeries("prometheus",
                        List.of(new Query.Series("jvm_memory_used_bytes", Map.of("service", "product-service"),
                                List.of(new Query.Point(1, 2097152), new Query.Point(2, 2097152)))), false);
                case "process_container_memory_used_bytes" -> Query.QueryResult.ofSeries("prometheus",
                        List.of(new Query.Series("process_container_memory_used_bytes", Map.of("service", "product-service"),
                                List.of(new Query.Point(1, 314572800), new Query.Point(2, 367001600)))), false);
                case "process_container_memory_shmem_bytes" -> {
                    shmemRequest.set(req);
                    yield Query.QueryResult.ofSeries("prometheus",
                            List.of(new Query.Series("process_container_memory_shmem_bytes", Map.of("service", "product-service"),
                                    List.of(new Query.Point(1, 0), new Query.Point(2, 62914560)))), false);
                }
                default -> Query.QueryResult.failure("prometheus", false, "unknown metric");
            };
        });
        return prom;
    }

    @Test
    void computesWindowPeakPeerBaselineAndContainerEvidence() {
        java.util.concurrent.atomic.AtomicReference<Query.QueryRequest> shmemReq =
                new java.util.concurrent.atomic.AtomicReference<>();
        DockerServiceStateConnectorAdapter adapter = new DockerServiceStateConnectorAdapter(
                (t, c) -> INSPECT, prometheusWithWindow(shmemReq), resolver("http://127.0.0.1:19090"));
        java.time.LocalDateTime start = java.time.LocalDateTime.of(2026, 12, 24, 21, 12, 0);
        java.time.LocalDateTime end = java.time.LocalDateTime.of(2026, 12, 24, 21, 15, 0);
        Query.QueryRequest request = new Query.QueryRequest("product-service", null, List.of(),
                start, end, null, null, 99L);

        Query.QueryResult r = adapter.execute(request, ctx("root@test"));

        Query.ServiceState s = r.serviceStates().get(0);
        assertEquals(30.0, s.cpuPercent(), 0.01, "既有字段保持最后一个点");
        assertEquals(55.0, s.cpuWindowPeakPercent(), 0.01);
        assertEquals(20.0, s.cpuPeerMedianPeakPercent(), 0.01);
        assertEquals(2.75, s.cpuRelativeRatio(), 0.01);
        assertEquals(350.0, s.containerMemoryPeakMb(), 0.01);
        assertEquals(60.0, s.containerShmemPeakMb(), 0.01);
        assertEquals(380.0, s.containerMemoryLimitMb(), 0.01);
        assertNotNull(shmemReq.get());
        assertEquals(start, shmemReq.get().start());
        assertEquals(end, shmemReq.get().end());
    }

    @Test
    void missingContainerMemoryMetricsAreNullAndMarkedPartial() {
        DockerServiceStateConnectorAdapter adapter = new DockerServiceStateConnectorAdapter(
                (t, c) -> INSPECT, prometheus(1.0, 0.2), resolver("http://127.0.0.1:19090"));
        Query.QueryRequest request = new Query.QueryRequest("gateway-service", null, List.of(),
                java.time.LocalDateTime.of(2026, 12, 24, 21, 12, 0),
                java.time.LocalDateTime.of(2026, 12, 24, 21, 15, 0), null, null, 99L);

        Query.QueryResult r = adapter.execute(request, ctx("root@test"));

        Query.ServiceState s = r.serviceStates().get(0);
        assertNull(s.containerMemoryPeakMb());
        assertNull(s.containerShmemPeakMb());
        assertNotNull(r.provenance());
        assertTrue(r.provenance().partial(), "缺失容器内存指标需如实标注");
        assertTrue(r.provenance().partialReason().contains("容器内存"),
                r.provenance().partialReason());
    }

    @Test
    void zeroPeerBaselineDoesNotDivideByZero() {
        PrometheusConnectorAdapter prom = Mockito.mock(PrometheusConnectorAdapter.class);
        Mockito.when(prom.execute(any(), any())).thenAnswer(inv -> {
            Query.QueryRequest req = inv.getArgument(0);
            return switch (req.metric()) {
                case "up" -> Query.QueryResult.ofSeries("prometheus",
                        List.of(new Query.Series("up", Map.of(), List.of(new Query.Point(1, 1.0)))), false);
                case "process_cpu_usage" -> Query.QueryResult.ofSeries("prometheus", List.of(
                        new Query.Series("process_cpu_usage", Map.of("service", "product-service"),
                                List.of(new Query.Point(1, 0.40))),
                        new Query.Series("process_cpu_usage", Map.of("service", "order-service"),
                                List.of(new Query.Point(1, 0.0)))), false);
                case "jvm_memory_used_bytes" -> Query.QueryResult.ofSeries("prometheus",
                        List.of(new Query.Series("jvm_memory_used_bytes", Map.of(),
                                List.of(new Query.Point(1, 1048576)))), false);
                default -> Query.QueryResult.ofSeries("prometheus", List.of(), false);
            };
        });
        DockerServiceStateConnectorAdapter adapter = new DockerServiceStateConnectorAdapter(
                (t, c) -> INSPECT, prom, resolver("http://127.0.0.1:19090"));
        Query.QueryResult r = adapter.execute(Query.QueryRequest.of("product-service", null), ctx("root@test"));
        Query.ServiceState s = r.serviceStates().get(0);
        assertEquals(40.0, s.cpuWindowPeakPercent(), 0.01);
        assertEquals(0.0, s.cpuPeerMedianPeakPercent(), 0.01);
        assertNull(s.cpuRelativeRatio(), "分母为 0 时不得返回 Infinity 或强造比值");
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
