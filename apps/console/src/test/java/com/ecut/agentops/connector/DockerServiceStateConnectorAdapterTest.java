package com.ecut.agentops.connector;

import com.ecut.agentops.config.ProjectConfig;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.List;
import java.util.Map;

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

    private ProjectConfig config() {
        ProjectConfig cfg = Mockito.mock(ProjectConfig.class);
        Mockito.when(cfg.dockerSshTarget()).thenReturn("root@test");
        return cfg;
    }

    private PrometheusConnectorAdapter prometheus(double up, double cpu) {
        PrometheusConnectorAdapter prom = Mockito.mock(PrometheusConnectorAdapter.class);
        Mockito.when(prom.execute(any())).thenAnswer(inv -> {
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
                config(), (t, c) -> INSPECT, prometheus(1.0, 0.5));
        Query.QueryResult r = adapter.execute(Query.QueryRequest.of("gateway-service", null));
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
                config(), (t, c) -> INSPECT, prometheus(0.0, 0.2));
        Query.QueryResult r = adapter.execute(Query.QueryRequest.of("gateway-service", null));
        assertEquals("down", r.serviceStates().get(0).status());
    }

    @Test
    void sshFailureReturnsErrorNotMock() {
        DockerServiceStateConnectorAdapter adapter = new DockerServiceStateConnectorAdapter(
                config(), (t, c) -> {
                    throw new IllegalStateException("SSH 不可达");
                }, prometheus(1.0, 0.1));
        Query.QueryResult r = adapter.execute(Query.QueryRequest.of("gateway-service", null));
        assertFalse(r.mock());
        assertNotNull(r.error());
        assertTrue(r.error().contains("服务状态查询失败"), r.error());
        assertTrue(r.serviceStates().isEmpty());
    }
}
