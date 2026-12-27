package com.ecut.agentops.connector;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 配置 schema 字段元数据与密钥标记规则。 */
class ConnectorConfigSchemasTest {

    private static ConnectorConfigField pick(List<ConnectorConfigField> fields, String key) {
        return fields.stream().filter(f -> key.equals(f.key())).findFirst().orElseThrow();
    }

    @Test
    void prometheusSchemaRequiresBaseUrlAndMarksApiTokenSecret() {
        List<ConnectorConfigField> schema = ConnectorConfigSchemas.forAdapterType("prometheus");
        assertEquals(2, schema.size());

        ConnectorConfigField baseUrl = pick(schema, "baseUrl");
        assertEquals("text", baseUrl.type());
        assertTrue(baseUrl.required());
        assertFalse(baseUrl.secret());
        assertTrue(baseUrl.placeholder().contains("9090"));

        ConnectorConfigField token = pick(schema, "apiToken");
        assertEquals("password", token.type());
        assertFalse(token.required());
        assertTrue(token.secret(), "apiToken 命中统一敏感键规则，必须标记为密钥");
    }

    @Test
    void logFileSchemaRequiresRootDir() {
        List<ConnectorConfigField> schema = ConnectorConfigSchemas.forAdapterType("logfile");
        assertEquals(1, schema.size());
        ConnectorConfigField rootDir = pick(schema, "rootDir");
        assertTrue(rootDir.required());
        assertFalse(rootDir.secret());
        assertEquals("text", rootDir.type());
    }

    @Test
    void sshLogSchemaRequiresTargetWithOptionalRemoteRoot() {
        List<ConnectorConfigField> schema = ConnectorConfigSchemas.forAdapterType("ssh-log");
        assertEquals(2, schema.size());
        assertTrue(pick(schema, "sshTarget").required());
        assertFalse(pick(schema, "sshTarget").secret());
        ConnectorConfigField remoteRoot = pick(schema, "remoteRoot");
        assertFalse(remoteRoot.required());
        assertTrue(remoteRoot.placeholder().contains("/opt/"));
    }

    @Test
    void lokiSchemaRequiresBaseUrlAndMarksBearerTokenSecret() {
        List<ConnectorConfigField> schema = ConnectorConfigSchemas.forAdapterType("loki");
        assertEquals(5, schema.size());

        ConnectorConfigField baseUrl = pick(schema, "baseUrl");
        assertEquals("text", baseUrl.type());
        assertTrue(baseUrl.required());
        assertFalse(baseUrl.secret());
        assertTrue(baseUrl.placeholder().contains("192.168.133.130:3100"));

        assertFalse(pick(schema, "tenant").secret());
        ConnectorConfigField token = pick(schema, "bearerToken");
        assertEquals("password", token.type());
        assertFalse(token.required());
        assertTrue(token.secret(), "bearerToken 命中统一敏感键规则，必须标记为密钥");
        assertEquals("service", pick(schema, "serviceLabel").placeholder());
        assertFalse(pick(schema, "extraSelector").required());
    }

    @Test
    void dockerAdaptersRequireSshTarget() {
        for (String type : List.of("docker-state", "docker-deploy")) {
            List<ConnectorConfigField> schema = ConnectorConfigSchemas.forAdapterType(type);
            assertEquals(1, schema.size(), type);
            ConnectorConfigField target = schema.get(0);
            assertEquals("sshTarget", target.key());
            assertTrue(target.required());
            assertFalse(target.secret());
        }
    }

    @Test
    void logTraceSchemaRequiresBaseUrlAndMarksBearerTokenSecret() {
        List<ConnectorConfigField> schema = ConnectorConfigSchemas.forAdapterType("log-trace");
        assertEquals(4, schema.size());
        ConnectorConfigField baseUrl = pick(schema, "baseUrl");
        assertTrue(baseUrl.required());
        assertFalse(baseUrl.secret());
        assertFalse(pick(schema, "tenant").secret());
        ConnectorConfigField token = pick(schema, "bearerToken");
        assertEquals("password", token.type());
        assertFalse(token.required());
        assertTrue(token.secret(), "bearerToken 命中统一敏感键规则，必须标记为密钥");
        ConnectorConfigField extra = pick(schema, "extraSelector");
        assertFalse(extra.required());
        assertTrue(extra.help().contains("cascade-fault-lab"));
    }

    @Test
    void adaptersWithoutSchemaReturnEmptyList() {
        assertTrue(ConnectorConfigSchemas.forAdapterType("github").isEmpty());
        assertTrue(ConnectorConfigSchemas.forAdapterType(null).isEmpty());
        assertTrue(ConnectorConfigSchemas.forAdapterType("unknown").isEmpty());
    }

    @Test
    void sensitiveKeysAlwaysUsePasswordType() throws Exception {
        ConnectorConfigField secret = new ConnectorConfigField(
                "accessToken", "令牌", "text", false, true, "", "help");
        assertTrue(secret.secret());
        assertTrue(ConnectorContext.isSecretKey("accessToken"));
        assertTrue(ConnectorContext.isSecretKey("apiToken"));
        assertFalse(ConnectorContext.isSecretKey("baseUrl"));
    }
}
