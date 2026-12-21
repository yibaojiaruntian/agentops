package com.ecut.agentops.connector;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ConnectorContextTest {

    @Test
    void defensiveCopyMakesConfigImmutable() {
        Map<String, String> source = new LinkedHashMap<>();
        source.put("baseUrl", "http://a");
        ConnectorContext ctx = new ConnectorContext(1L, 2L, "Prometheus 指标", "prometheus", source);
        source.put("baseUrl", "http://b");
        assertEquals("http://a", ctx.value("baseUrl", ""));
        assertThrows(UnsupportedOperationException.class, () -> ctx.config().put("x", "y"));
    }

    @Test
    void valueAndHasTreatBlankAsMissing() {
        ConnectorContext ctx = new ConnectorContext(1L, 2L, "n", "t",
                Map.of("sshTarget", "root@host", "remoteRoot", "   "));
        assertEquals("root@host", ctx.value("sshTarget", ""));
        assertTrue(ctx.has("sshTarget"));
        assertFalse(ctx.has("remoteRoot"));
        assertEquals("/default", ctx.value("remoteRoot", "/default"));
        assertNull(ctx.value("absent"));
    }

    @Test
    void fromJsonParsesScalarsAndToleratesInvalidJson() {
        ConnectorContext ctx = ConnectorContext.fromJson(1L, 2L, "n", "t",
                "{\"baseUrl\":\"http://x\",\"limit\":10,\"enabled\":true,\"apiToken\":\"secret\"}");
        assertEquals("http://x", ctx.value("baseUrl", ""));
        assertEquals("10", ctx.value("limit", ""));
        assertEquals("true", ctx.value("enabled", ""));
        assertEquals("secret", ctx.value("apiToken", ""));
        assertTrue(ConnectorContext.fromJson(1L, 2L, "n", "t", "{bad").config().isEmpty());
        assertTrue(ConnectorContext.fromJson(1L, 2L, "n", "t", null).config().isEmpty());
    }

    @Test
    void toStringNeverLeaksConfigValuesAndMasksSecrets() {
        ConnectorContext ctx = new ConnectorContext(1L, 2L, "Prometheus 指标", "prometheus",
                Map.of("baseUrl", "http://10.0.0.1:9090", "apiToken", "plain-secret-value"));
        String text = ctx.toString();
        assertTrue(text.contains("apiToken=***"), text);
        assertTrue(text.contains("baseUrl=***"), text);
        assertFalse(text.contains("plain-secret-value"), text);
        assertFalse(text.contains("10.0.0.1"), text);
        assertTrue(ConnectorContext.isSecretKey("apiToken"));
        assertTrue(ConnectorContext.isSecretKey("password"));
        assertFalse(ConnectorContext.isSecretKey("baseUrl"));
    }
}
