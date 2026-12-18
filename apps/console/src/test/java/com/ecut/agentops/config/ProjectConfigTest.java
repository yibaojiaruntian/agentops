package com.ecut.agentops.config;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProjectConfigTest {

    @TempDir
    Path tmp;

    @Test
    void deepMerge_overridesOnlyGivenKeys() throws Exception {
        ObjectMapper m = new ObjectMapper();
        JsonNode base = m.readTree("{\"mysql\":{\"host\":\"127.0.0.1\",\"password\":\"\"},\"app\":{\"name\":\"AgentOps\"}}");
        JsonNode over = m.readTree("{\"mysql\":{\"password\":\"secret\"}}");
        JsonNode merged = ProjectConfig.deepMerge(base, over);
        assertEquals("127.0.0.1", merged.path("mysql").path("host").asText());
        assertEquals("secret", merged.path("mysql").path("password").asText());
        assertEquals("AgentOps", merged.path("app").path("name").asText());
    }

    @Test
    void readsTemplateAndUserConfigFromDir() throws Exception {
        Files.writeString(tmp.resolve("project.template.json"),
                "{\"mysql\":{\"host\":\"10.0.0.9\",\"port\":3307,\"database\":\"agentops_t\",\"username\":\"root\",\"password\":\"\"},\"server\":{\"agentBaseUrl\":\"http://localhost:8001\"}}");
        Files.writeString(tmp.resolve("user.project.json"),
                "{\"mysql\":{\"password\":\"p@ss\"}}");
        ProjectConfig cfg = new ProjectConfig(tmp);
        assertEquals("10.0.0.9", cfg.mysqlHost());
        assertEquals(3307, cfg.mysqlPort());
        assertEquals("agentops_t", cfg.mysqlDatabase());
        assertEquals("p@ss", cfg.mysqlPassword());
        assertTrue(cfg.isMysqlPasswordConfigured());
        assertEquals("http://localhost:8001", cfg.agentBaseUrl());
    }

    @Test
    void resolveConfigDir_acceptsFileOrDirectory() throws Exception {
        Files.writeString(tmp.resolve("project.template.json"), "{}");
        Files.writeString(tmp.resolve("user.project.json"), "{}");
        assertEquals(tmp, ProjectConfig.resolveConfigDir(tmp.toString()));
        assertEquals(tmp, ProjectConfig.resolveConfigDir(tmp.resolve("user.project.json").toString()));
    }

    @Test
    void placeholderPasswordCountsAsNotConfigured() throws Exception {
        Files.writeString(tmp.resolve("project.template.json"), "{}");
        Files.writeString(tmp.resolve("user.project.json"),
                "{\"mysql\":{\"password\":\"在这里填你本机 MySQL8 的 root 密码\"}}");
        ProjectConfig cfg = new ProjectConfig(tmp);
        assertFalse(cfg.isMysqlPasswordConfigured());
    }
}
