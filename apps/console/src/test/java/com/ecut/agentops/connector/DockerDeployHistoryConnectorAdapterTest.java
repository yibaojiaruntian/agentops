package com.ecut.agentops.connector;

import com.ecut.agentops.config.ProjectConfig;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class DockerDeployHistoryConnectorAdapterTest {

    private static final String INSPECT = """
            [
              {
                "Created": "2026-12-14T11:35:09.039719211Z",
                "Config": {"Image": "lab/gateway-service:1.0.0"},
                "Image": "sha256:abcdef1234567890",
                "State": {"Status": "running", "StartedAt": "2026-12-20T07:40:52.992667592Z", "OOMKilled": false},
                "RestartCount": 1
              }
            ]
            """;

    private ProjectConfig config() {
        ProjectConfig cfg = Mockito.mock(ProjectConfig.class);
        Mockito.when(cfg.dockerSshTarget()).thenReturn("root@test");
        return cfg;
    }

    @Test
    void returnsRealDeploymentEntries() {
        SshCommandExecutor ssh = (target, cmd) -> {
            assertEquals("docker inspect gateway-service", cmd);
            return INSPECT;
        };
        DockerDeployHistoryConnectorAdapter adapter =
                new DockerDeployHistoryConnectorAdapter(config(), ssh);
        Query.QueryResult r = adapter.execute(new Query.QueryRequest(
                "gateway-service", null, List.of(), null, null, null, null, null));
        assertFalse(r.mock());
        assertEquals("docker-deploy", r.source());
        assertEquals(2, r.deployments().size());
        Query.Deployment latest = r.deployments().get(0);
        assertEquals("gateway-service", latest.service());
        assertEquals("lab/gateway-service:1.0.0", latest.version());
        assertTrue(latest.summary().contains("重启 1 次"), latest.summary());
    }

    @Test
    void rejectsMissingOrIllegalService() {
        DockerDeployHistoryConnectorAdapter adapter =
                new DockerDeployHistoryConnectorAdapter(config(), (t, c) -> INSPECT);
        Query.QueryResult blank = adapter.execute(Query.QueryRequest.of("", null));
        assertNotNull(blank.error());
        Query.QueryResult bad = adapter.execute(Query.QueryRequest.of("gateway;rm -rf", null));
        assertNotNull(bad.error());
        assertTrue(bad.error().contains("不合法"), bad.error());
    }

    @Test
    void sshFailureReturnsErrorNotMock() {
        DockerDeployHistoryConnectorAdapter adapter =
                new DockerDeployHistoryConnectorAdapter(config(), (t, c) -> {
                    throw new IllegalStateException("SSH 命令超时");
                });
        Query.QueryResult r = adapter.execute(Query.QueryRequest.of("gateway-service", null));
        assertFalse(r.mock());
        assertNotNull(r.error());
        assertTrue(r.error().contains("部署历史查询失败"), r.error());
        assertTrue(r.deployments().isEmpty());
    }
}
