package com.ecut.agentops.connector;

import com.ecut.agentops.auth.AuthContext;
import com.ecut.agentops.model.Connector;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import static org.junit.jupiter.api.Assertions.*;

/** H2 集成：两组织顺序保存/查询不覆盖，缺失不静默回退。 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class ConnectorServiceIsolationTest {

    @Autowired
    private ConnectorService connectorService;

    private Long connectorId(Long orgId, String name) {
        return connectorService.list(orgId).stream()
                .filter(c -> name.equals(c.getName()))
                .findFirst().orElseThrow().getId();
    }

    private void runAs(long orgId, Runnable action) {
        AuthContext.set(new AuthContext.Principal(1L, "tester", "tester", orgId, "admin"));
        try {
            action.run();
        } finally {
            AuthContext.clear();
        }
    }

    @Test
    void sequentialSaveAcrossOrgsDoesNotOverwrite() {
        connectorService.syncBuiltins(2L);
        connectorService.syncBuiltins(3L);
        Long aId = connectorId(2L, "Prometheus 指标");
        Long bId = connectorId(3L, "Prometheus 指标");

        runAs(2L, () -> connectorService.saveConfig(aId,
                "{\"baseUrl\":\"http://127.0.0.1:19101\",\"apiToken\":\"secret-a\"}"));
        runAs(3L, () -> connectorService.saveConfig(bId,
                "{\"baseUrl\":\"http://127.0.0.1:19102\",\"apiToken\":\"secret-b\"}"));

        ConnectorContext ctxA = connectorService.requireContext(2L, "prometheus");
        ConnectorContext ctxB = connectorService.requireContext(3L, "prometheus");
        assertEquals("http://127.0.0.1:19101", ctxA.value("baseUrl", ""));
        assertEquals("http://127.0.0.1:19102", ctxB.value("baseUrl", ""));
        assertNotEquals(ctxA.connectorId(), ctxB.connectorId());
        assertFalse(ctxA.toString().contains("secret-a"));

        Query.QueryResult ra = connectorService.query(Query.CAP_METRICS,
                Query.QueryRequest.of("order-service", "up"), 2L);
        Query.QueryResult rb = connectorService.query(Query.CAP_METRICS,
                Query.QueryRequest.of("order-service", "up"), 3L);
        assertNotNull(ra.error());
        assertNotNull(rb.error());
        assertTrue(ra.error().contains("127.0.0.1:19101"), ra.error());
        assertFalse(ra.error().contains("127.0.0.1:19102"), ra.error());
        assertFalse(ra.error().contains("secret-a"), ra.error());
        assertTrue(rb.error().contains("127.0.0.1:19102"), rb.error());
        assertFalse(rb.error().contains("127.0.0.1:19101"), rb.error());
        assertFalse(rb.error().contains("secret-b"), rb.error());
    }

    @Test
    void sshTargetsAreIsolatedPerOrg() {
        connectorService.syncBuiltins(2L);
        connectorService.syncBuiltins(3L);
        Long aId = connectorId(2L, "远程日志检索");
        Long bId = connectorId(3L, "远程日志检索");
        runAs(2L, () -> connectorService.saveConfig(aId,
                "{\"sshTarget\":\"root@org-a\",\"remoteRoot\":\"/logs/a\"}"));
        runAs(3L, () -> connectorService.saveConfig(bId,
                "{\"sshTarget\":\"root@org-b\",\"remoteRoot\":\"/logs/b\"}"));
        assertEquals("root@org-a", connectorService.requireContext(2L, "ssh-log").value("sshTarget", ""));
        assertEquals("root@org-b", connectorService.requireContext(3L, "ssh-log").value("sshTarget", ""));
    }

    @Test
    void missingConnectorDoesNotFallbackToGlobalOrOtherOrg() {
        connectorService.syncBuiltins(1L);
        // 组织 9 从未同步过连接器行
        Query.QueryResult auto = connectorService.query(Query.CAP_METRICS,
                Query.QueryRequest.of("order-service", "up"), 9L);
        assertNotNull(auto.error());
        assertTrue(auto.error().contains("未配置"), auto.error());
        assertTrue(auto.series().isEmpty());

        connectorService.routing().update(9L, java.util.Map.of(Query.CAP_METRICS, "prometheus"));
        Query.QueryResult explicit = connectorService.query(Query.CAP_METRICS,
                Query.QueryRequest.of("order-service", "up"), 9L);
        assertNotNull(explicit.error());
        assertTrue(explicit.error().contains("未配置连接器"), explicit.error());

        assertThrows(com.ecut.agentops.web.NotFoundException.class,
                () -> connectorService.requireContext(9L, "prometheus"));
    }

    @Test
    void syncBuiltinsFillsMissingKeysWithoutOverwritingExisting() {
        connectorService.syncBuiltins(5L);
        Long sshId = connectorId(5L, "远程日志检索");
        runAs(5L, () -> connectorService.saveConfig(sshId, "{\"sshTarget\":\"root@custom\"}"));
        connectorService.syncBuiltins(5L);
        ConnectorContext ctx = connectorService.requireContext(5L, "ssh-log");
        assertEquals("root@custom", ctx.value("sshTarget", ""));
        assertFalse(ctx.value("remoteRoot", "").isBlank(), "缺失的 remoteRoot 应被补齐");
    }

    @Test
    void savingConfigDoesNotMutateOtherOrgAndMaskPreservedPerOrg() {
        connectorService.syncBuiltins(2L);
        connectorService.syncBuiltins(3L);
        Long aId = connectorId(2L, "Prometheus 指标");
        Long bId = connectorId(3L, "Prometheus 指标");
        runAs(2L, () -> connectorService.saveConfig(aId,
                "{\"baseUrl\":\"http://a\",\"apiToken\":\"token-a\"}"));
        runAs(3L, () -> connectorService.saveConfig(bId,
                "{\"baseUrl\":\"http://b\",\"apiToken\":\"token-b\"}"));
        runAs(2L, () -> connectorService.saveConfig(aId,
                "{\"baseUrl\":\"http://a2\",\"apiToken\":\"***\"}"));
        Connector storedA = connectorService.require(aId, 2L);
        assertTrue(storedA.getConfig().contains("token-a"));
        Connector storedB = connectorService.require(bId, 3L);
        assertTrue(storedB.getConfig().contains("token-b"));
        assertFalse(storedB.getConfig().contains("token-a"));
    }
}
