package com.ecut.agentops.config;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * 项目配置：读取 config/project.template.json，再以 config/user.project.json 递归深合并。
 * 配置路径优先级：--agentops.config / 环境变量 AGENTOPS_CONFIG（指向 user.project.json 或 config 目录）
 * → 从当前工作目录向上查找 config 目录 → 回退到 user.dir/../config。
 */
@Component
public class ProjectConfig {

    private final JsonNode merged;
    private final Path templatePath;
    private final Path userPath;
    private final Function<String, String> envLookup;

    @Autowired
    public ProjectConfig(@Value("${agentops.config:}") String configuredPath) {
        this(resolveConfigDir(configuredPath), System::getenv);
    }

    /** 解析配置目录：参数可以是 user.project.json 文件路径，也可以是 config 目录。 */
    static Path resolveConfigDir(String configuredPath) {
        String raw = configuredPath != null && !configuredPath.isBlank()
                ? configuredPath
                : System.getenv("AGENTOPS_CONFIG");
        if (raw != null && !raw.isBlank()) {
            Path p = Path.of(raw).toAbsolutePath().normalize();
            return Files.isRegularFile(p) || raw.toLowerCase().endsWith(".json") ? p.getParent() : p;
        }
        // 从工作目录向上查找含 project.template.json 的 config 目录
        Path cur = Path.of(System.getProperty("user.dir")).toAbsolutePath().normalize();
        for (int i = 0; i < 6 && cur != null; i++, cur = cur.getParent()) {
            Path candidate = cur.resolve("config");
            if (Files.exists(candidate.resolve("project.template.json"))) {
                return candidate;
            }
        }
        return Path.of(System.getProperty("user.dir")).resolve("../config").normalize();
    }

    public ProjectConfig(Path configDir) {
        this(configDir, System::getenv);
    }

    ProjectConfig(Path configDir, Function<String, String> envLookup) {
        this.templatePath = configDir.resolve("project.template.json");
        this.userPath = configDir.resolve("user.project.json");
        this.envLookup = envLookup == null ? name -> null : envLookup;
        ObjectMapper mapper = new ObjectMapper();
        JsonNode base = readJson(mapper, templatePath);
        JsonNode user = readJson(mapper, userPath);
        // deepMerge 返回 deepCopy，不修改原节点；这里确保 base 是 ObjectNode（空文件时是空对象）
        this.merged = deepMerge(base, user);
    }

    private static JsonNode readJson(ObjectMapper mapper, Path p) {
        if (!Files.exists(p)) return mapper.createObjectNode();
        try {
            return mapper.readTree(Files.readString(p));
        } catch (IOException e) {
            throw new IllegalStateException("无法读取配置文件: " + p, e);
        }
    }

    static JsonNode deepMerge(JsonNode base, JsonNode over) {
        if (base == null || !base.isObject()) base = new ObjectMapper().createObjectNode();
        if (over == null || !over.isObject()) return base;
        ObjectNode out = ((ObjectNode) base).deepCopy();
        over.fields().forEachRemaining(e -> {
            String k = e.getKey();
            JsonNode v = e.getValue();
            if (out.has(k) && out.get(k).isObject() && v.isObject()) {
                out.set(k, deepMerge(out.get(k), v));
            } else {
                out.set(k, v.deepCopy());
            }
        });
        return out;
    }

    private JsonNode at(String path) {
        JsonNode cur = merged;
        for (String seg : path.split("\\.")) {
            cur = cur.path(seg);
        }
        return cur;
    }

    public String text(String path, String def) {
        JsonNode n = at(path);
        return n.isTextual() ? n.asText() : def;
    }

    public int integer(String path, int def) {
        JsonNode n = at(path);
        return n.isNumber() ? n.asInt() : def;
    }

    public boolean bool(String path, boolean def) {
        JsonNode n = at(path);
        return n.isBoolean() ? n.asBoolean() : def;
    }

    public boolean isMysqlPasswordConfigured() {
        String p = text("mysql.password", "");
        return p != null && !p.isBlank() && !p.contains("在这里填");
    }

    public String mysqlHost() { return text("mysql.host", "127.0.0.1"); }
    public int mysqlPort() { return integer("mysql.port", 3306); }
    public String mysqlDatabase() { return text("mysql.database", "agentops"); }
    public String mysqlUsername() { return text("mysql.username", "root"); }
    public String mysqlPassword() { return text("mysql.password", ""); }
    public String agentBaseUrl() { return text("server.agentBaseUrl", "http://localhost:8000"); }
    public String consoleBaseUrl() { return text("server.consoleBaseUrl", "http://localhost:8088"); }
    public String frontendBaseUrl() { return text("server.frontendBaseUrl", "http://localhost:5173"); }

    /** 空值、空白或模板占位符视为未配置，返回 null。 */
    private static String clean(String v) {
        if (v == null) return null;
        v = v.trim();
        if (v.isEmpty() || v.contains("在这里填")) return null;
        return v;
    }

    private String envOrConfig(String envName, String path) {
        String fromEnv = clean(envLookup.apply(envName));
        if (fromEnv != null) return fromEnv;
        return clean(text(path, ""));
    }

    /** 飞书 Webhook：空值或占位符视为未配置（返回 null），不落库不打印。 */
    public String feishuWebhook() {
        return clean(text("notify.feishuWebhook", ""));
    }

    /** 飞书自建应用凭证：优先环境变量 FEISHU_APP_ID / FEISHU_APP_SECRET，再回退配置项。 */
    public String feishuAppId() {
        return envOrConfig("FEISHU_APP_ID", "notify.feishu.appId");
    }

    public String feishuAppSecret() {
        return envOrConfig("FEISHU_APP_SECRET", "notify.feishu.appSecret");
    }

    /** 目标群 chatId（oc_...）：优先环境变量 FEISHU_CHAT_ID，再回退 notify.feishu.chatId。 */
    public String feishuChatId() {
        return envOrConfig("FEISHU_CHAT_ID", "notify.feishu.chatId");
    }

    /**
     * 按事故服务选择要 @ 的负责人 open_id：优先 notify.feishu.owners[service]，
     * 未命中或为空时回退 notify.feishu.oncallOpenIds。只保留安全字符并去重。
     */
    public List<String> feishuMentionOpenIds(String serviceName) {
        List<String> owners = new ArrayList<>();
        JsonNode ownersNode = at("notify.feishu.owners");
        if (serviceName != null && !serviceName.isBlank()
                && ownersNode.isObject() && ownersNode.has(serviceName)) {
            addOpenIds(ownersNode.get(serviceName), owners);
        }
        List<String> out = sanitizeOpenIds(owners);
        if (out.isEmpty()) {
            List<String> oncall = new ArrayList<>();
            addOpenIds(at("notify.feishu.oncallOpenIds"), oncall);
            out = sanitizeOpenIds(oncall);
        }
        return out;
    }

    private static List<String> sanitizeOpenIds(List<String> raw) {
        return raw.stream()
                .filter(v -> v != null)
                .map(String::trim)
                .filter(v -> v.matches("[A-Za-z0-9_-]{1,128}"))
                .distinct()
                .toList();
    }

    private static void addOpenIds(JsonNode node, List<String> out) {
        if (node == null) return;
        if (node.isArray()) {
            for (JsonNode item : node) {
                if (item.isTextual()) out.add(item.asText());
            }
        } else if (node.isTextual()) {
            out.add(node.asText());
        }
    }

    /** 读取字符串数组配置；不存在或非数组返回空列表。 */
    public List<String> list(String path) {
        JsonNode n = at(path);
        List<String> out = new ArrayList<>();
        if (n instanceof com.fasterxml.jackson.databind.node.ArrayNode arr) {
            for (JsonNode item : arr) {
                if (item.isTextual() && !item.asText().isBlank()) {
                    out.add(item.asText().trim());
                }
            }
        }
        return out;
    }
    public int agentMaxRounds() { return integer("agent.maxRounds", 5); }
    public int alertDedupeWindowSeconds() { return Math.max(0, integer("alert.dedupeWindowSeconds", 120)); }
    public int timeWindowPreMarginSeconds() { return integer("agent.timeWindow.preMarginSeconds", 60); }
    public int timeWindowPostMarginSeconds() { return integer("agent.timeWindow.postMarginSeconds", 60); }
    public int timeWindowMaxWindowSeconds() { return integer("agent.timeWindow.maxWindowSeconds", 600); }
    public int retentionMetricsHours() { return integer("retention.metricsHours", 168); }
    public int retentionLogsHours() { return integer("retention.logsHours", 168); }
    public int traceMaxLines() { return integer("trace.maxLines", 20000); }
    public String llmAgentModel() { return text("llm.agentModel", text("llm.model", "deepseek-chat")); }
    public boolean topologyDiscoveryEnabled() { return bool("topology.discovery.enabled", true); }
    public String topologySshTarget() { return clean(text("topology.discovery.sshTarget", "")); }
    public String topologyRemoteCommand() { return clean(text("topology.discovery.remoteCommand", "")); }
    public List<String> topologyExcludeNames() { return list("topology.discovery.excludeNames"); }
    public String prometheusBaseUrl() { return text("datasources.prometheus.baseUrl", "http://127.0.0.1:19093"); }
    public String lokiBaseUrl() { return text("datasources.loki.baseUrl", "http://127.0.0.1:13100"); }
    public String logsRootDir() { return text("datasources.logs.rootDir", "D:/graduation thesis/cascade-fault-lab/logs"); }

    /** 远程日志检索的 SSH 目标；未单配时回退到部署发现的 SSH 目标。 */
    public String logsSshTarget() {
        String explicit = clean(text("datasources.logs.sshTarget", ""));
        return explicit != null ? explicit : topologySshTarget();
    }

    /** 远程日志根目录（服务器路径）。 */
    public String logsRemoteRoot() {
        String v = clean(text("datasources.logs.remoteRoot", ""));
        return v == null ? "/opt/cascade-fault-lab/logs" : v;
    }

    /** 容器状态/部署历史使用的 SSH 目标；未单配时依次回退部署发现目标与取证目标。 */
    public String dockerSshTarget() {
        String explicit = clean(text("datasources.docker.sshTarget", ""));
        if (explicit != null) {
            return explicit;
        }
        String topology = topologySshTarget();
        return topology != null ? topology : clean(text("capture.sshTarget", ""));
    }

    /** 连接器路由表：能力 → 适配器类型或 auto。键名含点，直接按 JSON 字段读取。 */
    public java.util.Map<String, String> connectorRoutes() {
        java.util.Map<String, String> out = new java.util.LinkedHashMap<>();
        JsonNode node = at("connectors.routes");
        if (node != null && node.isObject()) {
            node.fields().forEachRemaining(e -> {
                if (e.getValue().isTextual() && !e.getValue().asText().isBlank()) {
                    out.put(e.getKey(), e.getValue().asText().trim());
                }
            });
        }
        return out;
    }
    /** 新事故自动取证开关（默认关闭）。 */
    public boolean captureEnabled() { return bool("capture.enabled", false); }

    /** 取证 SSH 目标；未单配时回退到部署发现的 SSH 目标。 */
    public String captureSshTarget() {
        String explicit = clean(text("capture.sshTarget", ""));
        return explicit != null ? explicit : topologySshTarget();
    }

    /** 取证在数据面上的实验床根目录（含 scripts/capture_window.sh 与 data/）。 */
    public String captureRemoteRoot() {
        String v = clean(text("capture.remoteRoot", ""));
        return v == null ? "/opt/cascade-fault-lab" : v;
    }

    /** 取证样本回传的本地根目录；未单配时返回 null，由调用方回退到 SampleResolver 的样本根。 */
    public String captureLocalRoot() {
        return clean(text("capture.localRoot", ""));
    }

    public int captureIntervalSeconds() { return integer("capture.intervalSeconds", 5); }
    public int capturePreMarginSeconds() { return integer("capture.preMarginSeconds", 30); }
    public int capturePostMarginSeconds() { return integer("capture.postMarginSeconds", 30); }
    public int captureMaxLiveTailSeconds() { return integer("capture.maxLiveTailSeconds", 60); }
    public int captureTimeoutSeconds() { return integer("capture.timeoutSeconds", 120); }

    /** 组织同时进行中的诊断任务上限。 */
    public int quotaMaxConcurrentDiagnosis() { return integer("quota.maxConcurrentDiagnosis", 2); }

    /** 组织每日 LLM 费用上限（元）。 */
    public double quotaDailyBudgetYuan() {
        JsonNode n = at("quota.dailyBudgetYuan");
        return n.isNumber() ? n.asDouble() : 5.0;
    }

    public Path templatePath() { return templatePath; }
    public Path userPath() { return userPath; }
}
