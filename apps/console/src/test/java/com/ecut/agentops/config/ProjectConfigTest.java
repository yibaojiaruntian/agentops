package com.ecut.agentops.config;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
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

    @Test
    void readsFeishuAppConfigAndMentionMapping() throws Exception {
        Files.writeString(tmp.resolve("project.template.json"), "{}");
        Files.writeString(tmp.resolve("user.project.json"), """
                {
                  "notify": {
                    "feishuWebhook": " 在这里填 Webhook ",
                    "feishu": {
                      "appId": "cli_app",
                      "appSecret": "app_secret_value",
                      "chatId": "oc_group_1",
                      "oncallOpenIds": ["ou_oncall", "bad id"],
                      "owners": {
                        "order-service": ["ou_order", "ou_order", "<bad>"],
                        "payment-service": ["bad id"]
                      }
                    }
                  }
                }
                """);
        ProjectConfig cfg = new ProjectConfig(tmp, name -> null);
        assertEquals("cli_app", cfg.feishuAppId());
        assertEquals("app_secret_value", cfg.feishuAppSecret());
        assertEquals("oc_group_1", cfg.feishuChatId());
        assertNull(cfg.feishuWebhook());
        assertEquals(List.of("ou_order"), cfg.feishuMentionOpenIds("order-service"));
        // 服务映射全部非法时回退 oncallOpenIds，并过滤非法值
        assertEquals(List.of("ou_oncall"), cfg.feishuMentionOpenIds("payment-service"));
        assertEquals(List.of("ou_oncall"), cfg.feishuMentionOpenIds("unknown-service"));
    }

    @Test
    void dockerSshTargetFallsBackFromDockerToTopologyToCapture() throws Exception {
        Files.writeString(tmp.resolve("project.template.json"), "{}");
        Files.writeString(tmp.resolve("user.project.json"), """
                {"datasources":{"docker":{"sshTarget":"root@docker"}},
                 "topology":{"discovery":{"sshTarget":"root@topology"}},
                 "capture":{"sshTarget":"root@capture"}}
                """);
        assertEquals("root@docker", new ProjectConfig(tmp).dockerSshTarget());

        Files.writeString(tmp.resolve("user.project.json"), """
                {"datasources":{"docker":{"sshTarget":"   "}},
                 "topology":{"discovery":{"sshTarget":"root@topology"}},
                 "capture":{"sshTarget":"root@capture"}}
                """);
        assertEquals("root@topology", new ProjectConfig(tmp).dockerSshTarget());

        Files.writeString(tmp.resolve("user.project.json"), """
                {"topology":{"discovery":{"sshTarget":""}},
                 "capture":{"sshTarget":"root@capture"}}
                """);
        assertEquals("root@capture", new ProjectConfig(tmp).dockerSshTarget());
    }

    @Test
    void readsTimeWindowAndRetentionConfigWithDefaults() throws Exception {
        Files.writeString(tmp.resolve("project.template.json"), "{}");
        Files.writeString(tmp.resolve("user.project.json"), "{}");
        ProjectConfig defaults = new ProjectConfig(tmp, name -> null);
        assertEquals(60, defaults.timeWindowPreMarginSeconds());
        assertEquals(60, defaults.timeWindowPostMarginSeconds());
        assertEquals(600, defaults.timeWindowMaxWindowSeconds());
        assertEquals(168, defaults.retentionMetricsHours());
        assertEquals(168, defaults.retentionLogsHours());
        assertEquals(20000, defaults.traceMaxLines());

        Files.writeString(tmp.resolve("user.project.json"), """
                {"agent":{"timeWindow":{"preMarginSeconds":30,"postMarginSeconds":45,"maxWindowSeconds":300}},
                 "retention":{"metricsHours":24,"logsHours":48}}
                """);
        ProjectConfig cfg = new ProjectConfig(tmp, name -> null);
        assertEquals(30, cfg.timeWindowPreMarginSeconds());
        assertEquals(45, cfg.timeWindowPostMarginSeconds());
        assertEquals(300, cfg.timeWindowMaxWindowSeconds());
        assertEquals(24, cfg.retentionMetricsHours());
        assertEquals(48, cfg.retentionLogsHours());
    }

    @Test
    void readsAlertDedupeWindowWithDefault() throws Exception {
        Files.writeString(tmp.resolve("project.template.json"), "{}");
        Files.writeString(tmp.resolve("user.project.json"), "{}");
        assertEquals(120, new ProjectConfig(tmp, name -> null).alertDedupeWindowSeconds());

        Files.writeString(tmp.resolve("user.project.json"),
                "{\"alert\":{\"dedupeWindowSeconds\":45}}");
        assertEquals(45, new ProjectConfig(tmp, name -> null).alertDedupeWindowSeconds());
    }

    @Test
    void readsAgentMaxRoundsWithDefaultEight() throws Exception {
        Files.writeString(tmp.resolve("project.template.json"), "{}");
        Files.writeString(tmp.resolve("user.project.json"), "{}");
        assertEquals(8, new ProjectConfig(tmp, name -> null).agentMaxRounds());

        Files.writeString(tmp.resolve("user.project.json"), "{\"agent\":{\"maxRounds\":6}}");
        assertEquals(6, new ProjectConfig(tmp, name -> null).agentMaxRounds());
    }

    @Test
    void envOverridesFeishuConfig() throws Exception {
        Files.writeString(tmp.resolve("project.template.json"), "{}");
        Files.writeString(tmp.resolve("user.project.json"), """
                {"notify":{"feishu":{"appId":"cfg-app","appSecret":"cfg-secret","chatId":"oc_cfg"}}}
                """);
        Map<String, String> env = Map.of(
                "FEISHU_APP_ID", "env-app",
                "FEISHU_APP_SECRET", "env-secret",
                "FEISHU_CHAT_ID", "oc_env");
        ProjectConfig cfg = new ProjectConfig(tmp, env::get);
        assertEquals("env-app", cfg.feishuAppId());
        assertEquals("env-secret", cfg.feishuAppSecret());
        assertEquals("oc_env", cfg.feishuChatId());
    }

    @Test
    void blankOrPlaceholderFeishuConfigCountsAsUnconfigured() throws Exception {
        Files.writeString(tmp.resolve("project.template.json"), "{}");
        Files.writeString(tmp.resolve("user.project.json"), """
                {"notify":{"feishu":{"appId":"在这里填 App ID","appSecret":"","chatId":"   ","oncallOpenIds":[]}}}
                """);
        ProjectConfig cfg = new ProjectConfig(tmp, name -> "");
        assertNull(cfg.feishuAppId());
        assertNull(cfg.feishuAppSecret());
        assertNull(cfg.feishuChatId());
        assertTrue(cfg.feishuMentionOpenIds("order-service").isEmpty());
    }
}
