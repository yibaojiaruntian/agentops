package com.ecut.agentops.connector;

import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;

class DockerServiceStateContainerCpuTest {

    private static final String INSPECT = """
            [
              {
                "Created": "2026-12-14T11:35:09Z",
                "Config": {"Image": "lab/product-service:1.0.0"},
                "State": {"Status": "running", "StartedAt": "2026-12-20T07:40:52Z", "OOMKilled": false},
                "HostConfig": {"Memory": 398458880},
                "RestartCount": 0
              }
            ]
            """;

    private ConnectorContext ctx() {
        return new ConnectorContext(1L, 11L, "服务状态", "docker-state", Map.of("sshTarget", "root@test"));
    }

    private ConnectorContextResolver resolver() {
        return (orgId, type) -> "prometheus".equals(type)
                ? new ConnectorContext(orgId, 2L, "Prometheus 指标", type, Map.of("baseUrl", "http://127.0.0.1:19090"))
                : null;
    }

    private Query.QueryRequest windowRequest() {
        LocalDateTime start = LocalDateTime.of(2026, 12, 25, 13, 0, 0);
        LocalDateTime end = LocalDateTime.of(2026, 12, 25, 13, 5, 0);
        return new Query.QueryRequest("product-service", null, List.of(), start, end, null, null, 99L);
    }

    private PrometheusConnectorAdapter prometheus(boolean quotaPresent) {
        return prometheus(quotaPresent, new AtomicReference<>());
    }

    private PrometheusConnectorAdapter prometheus(boolean quotaPresent,
                                                  AtomicReference<Query.QueryRequest> usageRequest) {
        PrometheusConnectorAdapter prom = Mockito.mock(PrometheusConnectorAdapter.class);
        Mockito.when(prom.execute(any(), any())).thenAnswer(inv -> {
            Query.QueryRequest req = inv.getArgument(0);
            String metric = req.metric();
            return switch (metric) {
                case "up" -> series("up", Map.of("service", "product-service"),
                        new Query.Point(1, 1.0));
                case "process_cpu_usage" -> {
                    if (req.service() != null) {
                        yield series("process_cpu_usage", Map.of("service", "product-service"),
                                new Query.Point(1, 0.20), new Query.Point(2, 0.30));
                    }
                    yield Query.QueryResult.ofSeries("prometheus", List.of(
                            new Query.Series("process_cpu_usage", Map.of("service", "product-service"),
                                    List.of(new Query.Point(1, 0.20), new Query.Point(2, 0.30))),
                            new Query.Series("process_cpu_usage", Map.of("service", "order-service"),
                                    List.of(new Query.Point(1, 0.10), new Query.Point(2, 0.12)))), false);
                }
                case "jvm_memory_used_bytes" -> series("jvm_memory_used_bytes", Map.of("service", "product-service"),
                        new Query.Point(1, 2097152));
                case "process_container_memory_used_bytes" -> series(
                        "process_container_memory_used_bytes", Map.of("service", "product-service"),
                        new Query.Point(1, 314572800), new Query.Point(2, 367001600));
                case "process_container_memory_shmem_bytes" -> series(
                        "process_container_memory_shmem_bytes", Map.of("service", "product-service"),
                        new Query.Point(1, 0), new Query.Point(2, 0));
                case "process_container_cpu_usage_seconds" -> {
                    if (req.service() != null) {
                        usageRequest.set(req);
                        if (!"1m".equals(req.rateWindow())) {
                            // 真实采集形态：5s 抓取、2s 区间步长，阶梯重复值直接差分被放大 2.5 倍
                            // （0.7 核增量被压进 2s 间隔 -> 1.75 核 / 饱和 250.59%）。
                            yield series("process_container_cpu_usage_seconds",
                                    Map.of("service", "product-service"),
                                    new Query.Point(100, 297.707882), new Query.Point(102, 297.791623),
                                    new Query.Point(104, 297.791623), new Query.Point(106, 301.291623));
                        }
                        // PromQL rate(process_container_cpu_usage_seconds[1m]) 的真实峰值：0.6995 核（配额 0.7 核）
                        yield series("process_container_cpu_usage_seconds",
                                Map.of("service", "product-service"),
                                new Query.Point(1, 0.012), new Query.Point(11, 0.6995),
                                new Query.Point(21, 0.20));
                    }
                    // 其他服务 rate 峰值：order 0.26、payment 0.33、gateway 0.24、user 0.02 -> 中位数 0.25
                    yield Query.QueryResult.ofSeries("prometheus", List.of(
                            new Query.Series("process_container_cpu_usage_seconds",
                                    Map.of("service", "product-service"),
                                    List.of(new Query.Point(1, 0.012), new Query.Point(11, 0.6995))),
                            new Query.Series("process_container_cpu_usage_seconds",
                                    Map.of("service", "order-service"),
                                    List.of(new Query.Point(1, 0.02), new Query.Point(11, 0.26))),
                            new Query.Series("process_container_cpu_usage_seconds",
                                    Map.of("service", "payment-service"),
                                    List.of(new Query.Point(1, 0.02), new Query.Point(11, 0.33))),
                            new Query.Series("process_container_cpu_usage_seconds",
                                    Map.of("service", "gateway-service"),
                                    List.of(new Query.Point(1, 0.01), new Query.Point(11, 0.24))),
                            new Query.Series("process_container_cpu_usage_seconds",
                                    Map.of("service", "user-service"),
                                    List.of(new Query.Point(1, 0.01), new Query.Point(11, 0.02)))), false);
                }
                case "process_container_cpu_quota_cores" -> quotaPresent
                        ? series("process_container_cpu_quota_cores", Map.of("service", "product-service"),
                                new Query.Point(1, 0.7))
                        : Query.QueryResult.ofSeries("prometheus", List.of(), false);
                case "process_container_cpu_periods" -> series("process_container_cpu_periods",
                        Map.of("service", "product-service"),
                        new Query.Point(1, 1000), new Query.Point(3, 1600));
                case "process_container_cpu_throttled_periods" -> series(
                        "process_container_cpu_throttled_periods", Map.of("service", "product-service"),
                        new Query.Point(1, 0), new Query.Point(3, 480));
                default -> Query.QueryResult.failure("prometheus", false, "unknown metric: " + metric);
            };
        });
        return prom;
    }

    private static Query.QueryResult series(String metric, Map<String, String> labels, Query.Point... points) {
        return Query.QueryResult.ofSeries("prometheus",
                List.of(new Query.Series(metric, labels, List.of(points))), false);
    }

    @Test
    void computesContainerCpuSaturationQuotaThrottleAndPeerBaseline() {
        DockerServiceStateConnectorAdapter adapter = new DockerServiceStateConnectorAdapter(
                (t, c) -> INSPECT, prometheus(true), resolver());

        Query.QueryResult r = adapter.execute(windowRequest(), ctx());

        Query.ServiceState s = r.serviceStates().get(0);
        assertEquals(0.6995, s.containerCpuUsagePeakCores(), 0.0001);
        assertEquals(0.7, s.containerCpuQuotaCores(), 0.0001);
        assertEquals(99.93, s.containerCpuSaturationPeakPercent(), 0.01);
        assertEquals(0.25, s.containerCpuPeerMedianPeakCores(), 0.0001);
        assertEquals(2.8, s.containerCpuRelativeRatio(), 0.01);
        assertEquals(80.0, s.containerCpuThrottledRatioPercent(), 0.01);
        // JVM 字段保留为辅助证据，口径不变
        assertEquals(30.0, s.cpuPercent(), 0.01);
    }

    @Test
    void containerCpuPeakComesFromPromqlRateOverWindowNotStepGridDiff() {
        AtomicReference<Query.QueryRequest> usageRequest = new AtomicReference<>();
        DockerServiceStateConnectorAdapter adapter = new DockerServiceStateConnectorAdapter(
                (t, c) -> INSPECT, prometheus(true, usageRequest), resolver());

        Query.QueryResult r = adapter.execute(windowRequest(), ctx());

        Query.ServiceState s = r.serviceStates().get(0);
        assertNotNull(usageRequest.get());
        assertEquals("1m", usageRequest.get().rateWindow(),
                "容器 CPU 峰值须交给 PromQL rate()[1m] 计算，避免步长网格把 5s 抓取增量压短成虚高速率");
        assertEquals(99.93, s.containerCpuSaturationPeakPercent(), 0.01,
                "0.7 核配额下饱和率应为 99.93%，不得出现 250.59% 这类物理不可能值");
    }

    @Test
    void quotaTakesMinimumPositiveInWindowSoPostRecoveryValueDoesNotDiluteSaturation() {
        PrometheusConnectorAdapter prom = Mockito.mock(PrometheusConnectorAdapter.class);
        Mockito.when(prom.execute(any(), any())).thenAnswer(inv -> {
            Query.QueryRequest req = inv.getArgument(0);
            String svc = req.service();
            return switch (req.metric()) {
                case "up" -> series("up", Map.of("service", "product-service"), new Query.Point(1, 1.0));
                case "process_cpu_usage" -> svc != null
                        ? series("process_cpu_usage", Map.of("service", "product-service"), new Query.Point(1, 0.3))
                        : Query.QueryResult.ofSeries("prometheus", List.of(
                                new Query.Series("process_cpu_usage", Map.of("service", "product-service"),
                                        List.of(new Query.Point(1, 0.3))),
                                new Query.Series("process_cpu_usage", Map.of("service", "order-service"),
                                        List.of(new Query.Point(1, 0.1)))), false);
                case "jvm_memory_used_bytes" -> series("jvm_memory_used_bytes",
                        Map.of("service", "product-service"), new Query.Point(1, 1048576));
                case "process_container_memory_used_bytes" -> series(
                        "process_container_memory_used_bytes", Map.of("service", "product-service"),
                        new Query.Point(1, 314572800));
                case "process_container_memory_shmem_bytes" -> series(
                        "process_container_memory_shmem_bytes", Map.of("service", "product-service"),
                        new Query.Point(1, 0));
                case "process_container_cpu_usage_seconds" -> svc != null
                        ? series("process_container_cpu_usage_seconds", Map.of("service", "product-service"),
                                new Query.Point(1, 0.01), new Query.Point(11, 0.6995))
                        : Query.QueryResult.ofSeries("prometheus", List.of(
                                new Query.Series("process_container_cpu_usage_seconds",
                                        Map.of("service", "product-service"),
                                        List.of(new Query.Point(1, 0.01), new Query.Point(11, 0.6995)))), false);
                case "process_container_cpu_quota_cores" -> series("process_container_cpu_quota_cores",
                        Map.of("service", "product-service"),
                        new Query.Point(1, 2.0), new Query.Point(11, 0.7), new Query.Point(31, 2.0));
                case "process_container_cpu_periods" -> series("process_container_cpu_periods",
                        Map.of("service", "product-service"),
                        new Query.Point(1, 1000), new Query.Point(31, 1600));
                case "process_container_cpu_throttled_periods" -> series("process_container_cpu_throttled_periods",
                        Map.of("service", "product-service"),
                        new Query.Point(1, 0), new Query.Point(31, 800));
                default -> Query.QueryResult.ofSeries("prometheus", List.of(), false);
            };
        });
        DockerServiceStateConnectorAdapter adapter = new DockerServiceStateConnectorAdapter(
                (t, c) -> INSPECT, prom, resolver());

        Query.QueryResult r = adapter.execute(windowRequest(), ctx());

        Query.ServiceState s = r.serviceStates().get(0);
        assertEquals(0.7, s.containerCpuQuotaCores(), 0.0001,
                "窗口内先限流(0.7)后恢复(2.0)时，配额须取窗口内最小正配额，不能取恢复后的末值");
        assertEquals(99.93, s.containerCpuSaturationPeakPercent(), 0.01,
                "恢复后的配额不能把注入期间的饱和率冲淡到 35%");
    }

    @Test
    void missingQuotaLeavesSaturationNullButKeepsUsagePeak() {
        DockerServiceStateConnectorAdapter adapter = new DockerServiceStateConnectorAdapter(
                (t, c) -> INSPECT, prometheus(false), resolver());

        Query.QueryResult r = adapter.execute(windowRequest(), ctx());

        Query.ServiceState s = r.serviceStates().get(0);
        assertEquals(0.6995, s.containerCpuUsagePeakCores(), 0.0001);
        assertNull(s.containerCpuQuotaCores());
        assertNull(s.containerCpuSaturationPeakPercent(), "无限配额不得算成 0 或 Infinity");
        assertNotNull(r.provenance());
        assertTrue(r.provenance().partial());
        assertTrue(r.provenance().partialReason().contains("容器 CPU"),
                r.provenance().partialReason());
    }

    @Test
    void throttledRatioIsNullWhenNoPeriodsElapsed() {
        PrometheusConnectorAdapter prom = Mockito.mock(PrometheusConnectorAdapter.class);
        Mockito.when(prom.execute(any(), any())).thenAnswer(inv -> {
            Query.QueryRequest req = inv.getArgument(0);
            return switch (req.metric()) {
                case "up" -> series("up", Map.of("service", "product-service"), new Query.Point(1, 1.0));
                case "process_cpu_usage" -> series("process_cpu_usage", Map.of("service", "product-service"),
                        new Query.Point(1, 0.1));
                case "jvm_memory_used_bytes" -> series("jvm_memory_used_bytes",
                        Map.of("service", "product-service"), new Query.Point(1, 1048576));
                case "process_container_memory_used_bytes" -> series(
                        "process_container_memory_used_bytes", Map.of("service", "product-service"),
                        new Query.Point(1, 314572800));
                case "process_container_memory_shmem_bytes" -> series(
                        "process_container_memory_shmem_bytes", Map.of("service", "product-service"),
                        new Query.Point(1, 0));
                case "process_container_cpu_usage_seconds" -> series(
                        "process_container_cpu_usage_seconds", Map.of("service", "product-service"),
                        new Query.Point(1, 0.08), new Query.Point(2, 0.10));
                case "process_container_cpu_quota_cores" -> series(
                        "process_container_cpu_quota_cores", Map.of("service", "product-service"),
                        new Query.Point(1, 2.0));
                case "process_container_cpu_periods" -> series("process_container_cpu_periods",
                        Map.of("service", "product-service"),
                        new Query.Point(1, 100), new Query.Point(2, 100));
                case "process_container_cpu_throttled_periods" -> series(
                        "process_container_cpu_throttled_periods", Map.of("service", "product-service"),
                        new Query.Point(1, 0), new Query.Point(2, 0));
                default -> Query.QueryResult.ofSeries("prometheus", List.of(), false);
            };
        });
        DockerServiceStateConnectorAdapter adapter = new DockerServiceStateConnectorAdapter(
                (t, c) -> INSPECT, prom, resolver());

        Query.QueryResult r = adapter.execute(windowRequest(), ctx());

        Query.ServiceState s = r.serviceStates().get(0);
        assertEquals(0.1, s.containerCpuUsagePeakCores(), 0.0001);
        assertEquals(5.0, s.containerCpuSaturationPeakPercent(), 0.01);
        assertNull(s.containerCpuThrottledRatioPercent(), "周期数无增量时不得除零");
    }
}
