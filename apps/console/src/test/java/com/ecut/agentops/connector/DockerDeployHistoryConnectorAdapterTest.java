package com.ecut.agentops.connector;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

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

    private ConnectorContext ctx(String target) {
        return new ConnectorContext(1L, 12L, "部署历史", "docker-deploy", Map.of("sshTarget", target));
    }

    @Test
    void returnsRealDeploymentEntries() {
        SshCommandExecutor ssh = (target, cmd) -> {
            assertEquals("root@test", target);
            assertEquals("docker inspect gateway-service", cmd);
            return INSPECT;
        };
        DockerDeployHistoryConnectorAdapter adapter = new DockerDeployHistoryConnectorAdapter(ssh);
        Query.QueryResult r = adapter.execute(new Query.QueryRequest(
                "gateway-service", null, List.of(), null, null, null, null, null), ctx("root@test"));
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
        DockerDeployHistoryConnectorAdapter adapter = new DockerDeployHistoryConnectorAdapter((t, c) -> INSPECT);
        Query.QueryResult blank = adapter.execute(Query.QueryRequest.of("", null), ctx("root@test"));
        assertNotNull(blank.error());
        Query.QueryResult bad = adapter.execute(Query.QueryRequest.of("gateway;rm -rf", null), ctx("root@test"));
        assertNotNull(bad.error());
        assertTrue(bad.error().contains("不合法"), bad.error());
    }

    @Test
    void missingTargetReturnsReadableError() {
        DockerDeployHistoryConnectorAdapter adapter = new DockerDeployHistoryConnectorAdapter((t, c) -> INSPECT);
        Query.QueryResult r = adapter.execute(Query.QueryRequest.of("gateway-service", null), ctx(""));
        assertTrue(r.error() != null && r.error().contains("未配置 SSH 目标"), r.error());
        assertFalse(adapter.probe(ctx("")).available());
    }

    @Test
    void sshFailureReturnsErrorNotMock() {
        DockerDeployHistoryConnectorAdapter adapter = new DockerDeployHistoryConnectorAdapter((t, c) -> {
            throw new IllegalStateException("SSH 命令超时");
        });
        Query.QueryResult r = adapter.execute(Query.QueryRequest.of("gateway-service", null), ctx("root@test"));
        assertFalse(r.mock());
        assertNotNull(r.error());
        assertTrue(r.error().contains("部署历史查询失败"), r.error());
        assertTrue(r.deployments().isEmpty());
    }
}
