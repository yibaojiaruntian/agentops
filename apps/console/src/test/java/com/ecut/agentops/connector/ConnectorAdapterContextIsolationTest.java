package com.ecut.agentops.connector;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;

/** 逐适配器双上下文隔离与错误脱敏测试。 */
class ConnectorAdapterContextIsolationTest {

    private ConnectorContext ctx(long orgId, String type, Map<String, String> config) {
        return new ConnectorContext(orgId, orgId * 10, type + "-" + orgId, type, config);
    }

    @Test
    void prometheusUsesOnlyCallContextAndNeverLeaksToken() {
        PrometheusConnectorAdapter adapter = new PrometheusConnectorAdapter();
        ConnectorContext a = ctx(1, "prometheus", Map.of(
                "baseUrl", "http://127.0.0.1:1", "apiToken", "secret-a"));
        ConnectorContext b = ctx(2, "prometheus", Map.of(
                "baseUrl", "http://127.0.0.1:2", "apiToken", "secret-b"));

        Query.QueryResult ra = adapter.execute(Query.QueryRequest.of("svc", "up"), a);
        Query.QueryResult rb = adapter.execute(Query.QueryRequest.of("svc", "up"), b);

        assertNotNull(ra.error());
        assertNotNull(rb.error());
        assertTrue(ra.error().contains("127.0.0.1:1"), ra.error());
        assertFalse(ra.error().contains("127.0.0.1:2"), ra.error());
        assertFalse(ra.error().contains("secret-a"), ra.error());
        assertTrue(rb.error().contains("127.0.0.1:2"), rb.error());
        assertFalse(rb.error().contains("127.0.0.1:1"), rb.error());
        assertFalse(rb.error().contains("secret-b"), rb.error());
    }

    @Test
    void sshLogUsesTargetFromEachContext() {
        AtomicReference<String> lastTarget = new AtomicReference<>();
        SshCommandExecutor ssh = (target, command) -> {
            lastTarget.set(target);
            return "ok\n";
        };
        SshLogConnectorAdapter adapter = new SshLogConnectorAdapter(ssh);
        ConnectorContext a = ctx(1, "ssh-log", Map.of(
                "sshTarget", "root@host-a", "remoteRoot", "/logs/a", "apiToken", "secret-a"));
        ConnectorContext b = ctx(2, "ssh-log", Map.of(
                "sshTarget", "root@host-b", "remoteRoot", "/logs/b", "apiToken", "secret-b"));

        adapter.execute(Query.QueryRequest.of("gateway-service", null), a);
        assertEquals("root@host-a", lastTarget.get());
        adapter.execute(Query.QueryRequest.of("gateway-service", null), b);
        assertEquals("root@host-b", lastTarget.get());
        assertTrue(adapter.probe(a).available());
        assertEquals("root@host-a", lastTarget.get());
    }

    @Test
    void logFileUsesRootDirFromEachContext(@TempDir Path root) throws Exception {
        Path dirA = root.resolve("a");
        Path dirB = root.resolve("b");
        Files.createDirectories(dirA.resolve("gateway-service"));
        Files.createDirectories(dirB.resolve("gateway-service"));
        Files.writeString(dirA.resolve("gateway-service/app.log"),
                "{\"timestamp\":\"2026-12-20T15:00:00\",\"message\":\"from-a\"}\n");
        Files.writeString(dirB.resolve("gateway-service/app.log"),
                "{\"timestamp\":\"2026-12-20T15:00:00\",\"message\":\"from-b\"}\n");

        LogFileConnectorAdapter adapter = new LogFileConnectorAdapter();
        Query.QueryResult ra = adapter.execute(Query.QueryRequest.of("gateway-service", null),
                ctx(1, "logfile", Map.of("rootDir", dirA.toString())));
        Query.QueryResult rb = adapter.execute(Query.QueryRequest.of("gateway-service", null),
                ctx(2, "logfile", Map.of("rootDir", dirB.toString())));

        assertNull(ra.error());
        assertNull(rb.error());
        assertTrue(ra.logs().get(0).message().contains("from-a"));
        assertFalse(ra.logs().get(0).message().contains("from-b"));
        assertTrue(rb.logs().get(0).message().contains("from-b"));
        assertFalse(rb.logs().get(0).message().contains("from-a"));
    }

    @Test
    void dockerDeployUsesTargetFromEachContext() {
        AtomicReference<String> lastTarget = new AtomicReference<>();
        String inspect = "[{\"Created\":\"2026-12-20T07:40:52Z\",\"Config\":{\"Image\":\"img\"},"
                + "\"State\":{\"Status\":\"running\",\"StartedAt\":\"2026-12-20T07:40:52Z\"},\"RestartCount\":0}]";
        SshCommandExecutor ssh = (target, cmd) -> {
            lastTarget.set(target);
            return inspect;
        };
        DockerDeployHistoryConnectorAdapter adapter = new DockerDeployHistoryConnectorAdapter(ssh);
        adapter.execute(Query.QueryRequest.of("gateway-service", null),
                ctx(1, "docker-deploy", Map.of("sshTarget", "root@host-a")));
        assertEquals("root@host-a", lastTarget.get());
        adapter.execute(Query.QueryRequest.of("gateway-service", null),
                ctx(2, "docker-deploy", Map.of("sshTarget", "root@host-b")));
        assertEquals("root@host-b", lastTarget.get());
    }

    @Test
    void dockerStateUsesSameOrgPrometheusContext() {
        String inspect = "[{\"Created\":\"2026-12-20T07:40:52Z\",\"Config\":{\"Image\":\"img\"},"
                + "\"State\":{\"Status\":\"running\",\"StartedAt\":\"2026-12-20T07:40:52Z\"},\"RestartCount\":0}]";
        PrometheusConnectorAdapter prom = Mockito.mock(PrometheusConnectorAdapter.class);
        java.util.List<String> usedUrls = new java.util.ArrayList<>();
        Mockito.when(prom.execute(any(), any())).thenAnswer(inv -> {
            ConnectorContext promCtx = inv.getArgument(1);
            String url = promCtx.value("baseUrl", "");
            usedUrls.add(url);
            double value = url.contains(":1") ? 0.1 : 0.2;
            return Query.QueryResult.ofSeries("prometheus",
                    List.of(new Query.Series("m", Map.of("url", url), List.of(new Query.Point(1, value)))), false);
        });
        ConnectorContextResolver resolver = (orgId, type) -> "prometheus".equals(type)
                ? new ConnectorContext(orgId, 99L, "Prometheus 指标", type,
                Map.of("baseUrl", "http://127.0.0.1:" + orgId))
                : null;
        DockerServiceStateConnectorAdapter adapter = new DockerServiceStateConnectorAdapter(
                (t, c) -> inspect, prom, resolver);

        Query.QueryResult ra = adapter.execute(Query.QueryRequest.of("gateway-service", null),
                ctx(1, "docker-state", Map.of("sshTarget", "root@a")));
        Query.QueryResult rb = adapter.execute(Query.QueryRequest.of("gateway-service", null),
                ctx(2, "docker-state", Map.of("sshTarget", "root@b")));

        assertEquals(10.0, ra.serviceStates().get(0).cpuPercent(), 0.01);
        assertEquals(20.0, rb.serviceStates().get(0).cpuPercent(), 0.01);
        // 每次执行会发起多个 Prometheus 查询（含容器 CPU 与容器内存），全部必须走调用方组织自己的上下文。
        assertFalse(usedUrls.isEmpty());
        assertEquals(0, usedUrls.size() % 2, "两次查询的 Prometheus 调用数应成对出现");
        int perCall = usedUrls.size() / 2;
        assertTrue(perCall >= 11, "每次应查询基础指标与容器 CPU 指标，实际 " + perCall);
        for (int i = 0; i < perCall; i++) {
            assertEquals("http://127.0.0.1:1", usedUrls.get(i), "org1 的查询必须使用 org1 的 Prometheus 上下文");
            assertEquals("http://127.0.0.1:2", usedUrls.get(perCall + i), "org2 的查询必须使用 org2 的 Prometheus 上下文");
        }
    }
}
