package com.ecut.agentops.connector;

import com.ecut.agentops.config.ProjectConfig;
import com.ecut.agentops.mapper.ConnectorMapper;
import com.ecut.agentops.model.Connector;
import com.ecut.agentops.web.BusinessException;
import com.ecut.agentops.web.ErrorCode;
import com.ecut.agentops.web.NotFoundException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 连接器服务：内置清单同步、配置读写与脱敏、连通性探测、查询分发。
 */
@Service
public class ConnectorService {

    /** 配置中视为密钥的键名。 */
    private static final Pattern SECRET_KEY = Pattern.compile(
            "(?i).*(password|secret|token|apikey|api_key|credential|privatekey|private_key).*");

    /** 脱敏占位。 */
    public static final String MASK = "***";

    private final ConnectorMapper connectorMapper;
    private final ConnectorRegistry registry;
    private final BuiltinConnectors builtinConnectors;
    private final ProjectConfig projectConfig;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public ConnectorService(ConnectorMapper connectorMapper,
                            ConnectorRegistry registry,
                            BuiltinConnectors builtinConnectors,
                            ProjectConfig projectConfig) {
        this.connectorMapper = connectorMapper;
        this.registry = registry;
        this.builtinConnectors = builtinConnectors;
        this.projectConfig = projectConfig;
    }

    /** 启动时把内置清单同步到数据库（代码为准）。 */
    @Transactional
    public void syncBuiltins() {
        LocalDateTime now = LocalDateTime.now();
        for (BuiltinConnectors.Definition def : builtinConnectors.definitions()) {
            Connector existing = connectorMapper.selectByName(def.name());
            if (existing == null) {
                Connector c = new Connector();
                c.setName(def.name());
                c.setCategory(def.category());
                c.setProvider(def.provider());
                c.setStatus(def.status());
                c.setConfig(initialConfig(def));
                c.setCreatedAt(now);
                c.setUpdatedAt(now);
                connectorMapper.insert(c);
            } else {
                Connector c = new Connector();
                c.setId(existing.getId());
                c.setName(def.name());
                c.setCategory(def.category());
                c.setProvider(def.provider());
                c.setStatus(existing.getStatus() == null ? def.status() : existing.getStatus());
                c.setConfig(existing.getConfig() == null ? def.configJson() : existing.getConfig());
                c.setCreatedAt(existing.getCreatedAt());
                c.setUpdatedAt(now);
                connectorMapper.upsert(c);
            }
        }
    }

    /** 连接器初始配置：优先用项目配置（datasources.*），否则用内置默认值。 */
    String initialConfig(BuiltinConnectors.Definition def) {
        if ("prometheus".equals(def.adapterType())) {
            return "{\"baseUrl\":\"" + projectConfig.prometheusBaseUrl() + "\"}";
        }
        if ("logfile".equals(def.adapterType())) {
            return "{\"rootDir\":\"" + projectConfig.logsRootDir() + "\"}";
        }
        return def.configJson();
    }

    /** 连接器卡片列表。 */
    @Transactional(readOnly = true)
    public List<ConnectorView> list() {
        List<ConnectorView> out = new ArrayList<>();
        for (Connector c : connectorMapper.selectAll()) {
            out.add(toView(c));
        }
        return out;
    }

    @Transactional(readOnly = true)
    public Connector require(Long id) {
        Connector c = connectorMapper.selectById(id);
        if (c == null) {
            throw new NotFoundException("连接器不存在: " + id);
        }
        return c;
    }

    @Transactional(readOnly = true)
    public ConnectorView detail(Long id) {
        return toView(require(id));
    }

    /** 保存配置：非法 JSON 拒绝；值为掩码的密钥字段保留原值。 */
    @Transactional
    public ConnectorView saveConfig(Long id, String configJson) {
        Connector c = require(id);
        if (configJson == null || configJson.isBlank()) {
            throw new IllegalArgumentException("配置不能为空");
        }
        JsonNode parsed;
        try {
            parsed = objectMapper.readTree(configJson);
        } catch (Exception e) {
            throw new IllegalArgumentException("配置不是合法 JSON: " + e.getMessage());
        }
        if (parsed == null || !parsed.isObject()) {
            throw new IllegalArgumentException("配置必须是 JSON 对象");
        }
        String merged = mergeMasked(c.getConfig(), configJson);
        connectorMapper.updateConfig(id, merged, LocalDateTime.now());
        applyConfigToAdapter(require(id));
        return toView(require(id));
    }

    /** 连接/断开：触发真实探测并回写状态。 */
    @Transactional
    public ConnectorView connect(Long id) {
        Connector c = require(id);
        ConnectorAdapter adapter = registry.findOne(adapterTypeOf(c));
        if (adapter == null) {
            connectorMapper.updateStatus(id, Connector.STATUS_DISCONNECTED, LocalDateTime.now());
            throw new NotFoundException("连接器未注册适配器: " + adapterTypeOf(c));
        }
        ConnectorAdapter.ProbeResult probe = adapter.probe();
        String status = probe.available()
                ? (adapter.mock() ? Connector.STATUS_MOCK : Connector.STATUS_CONNECTED)
                : Connector.STATUS_DISCONNECTED;
        connectorMapper.updateStatus(id, status, LocalDateTime.now());
        Connector updated = require(id);
        ConnectorView view = toView(updated);
        view.setProbeError(probe.error());
        view.setProbeElapsedMs(probe.elapsedMs());
        return view;
    }

    @Transactional
    public ConnectorView disconnect(Long id) {
        require(id);
        connectorMapper.updateStatus(id, Connector.STATUS_DISCONNECTED, LocalDateTime.now());
        return toView(require(id));
    }

    /** 把连接器配置同步到对应适配器，使 UI 编辑的配置立即生效。 */
    void applyConfigToAdapter(Connector c) {
        ConnectorAdapter adapter = registry.findOne(adapterTypeOf(c));
        if (adapter instanceof PrometheusConnectorAdapter prometheus) {
            prometheus.setConfiguredBaseUrl(c.getConfig());
        }
    }

    /** 按能力分发查询：优先返回真实数据源；全部为 Mock 时返回 Mock 结果并显式标注。 */
    @Transactional(readOnly = true)
    public Query.QueryResult query(String capability, Query.QueryRequest request) {
        List<ConnectorAdapter> adapters = registry.findByCapability(capability);
        if (adapters.isEmpty()) {
            throw new NotFoundException("没有支持该能力的连接器: " + capability);
        }
        Query.QueryResult lastError = null;
        for (ConnectorAdapter adapter : adapters) {
            if (!adapter.mock()) {
                Query.QueryResult result = adapter.execute(request);
                if (result.error() == null) {
                    return result;
                }
                lastError = result;
            }
        }
        for (ConnectorAdapter adapter : adapters) {
            if (adapter.mock()) {
                return adapter.execute(request);
            }
        }
        return lastError == null
                ? Query.QueryResult.failure(capability, false, "没有可用的数据源")
                : lastError;
    }

    /** 适配器类型：从内置清单里按连接器名反查。 */
    String adapterTypeOf(Connector c) {
        for (BuiltinConnectors.Definition def : builtinConnectors.definitions()) {
            if (def.name().equals(c.getName())) {
                return def.adapterType();
            }
        }
        return c.getProvider() == null ? "" : c.getProvider().toLowerCase();
    }

    ConnectorView toView(Connector c) {
        ConnectorAdapter adapter = registry.findOne(adapterTypeOf(c));
        ConnectorView view = new ConnectorView();
        view.setId(c.getId());
        view.setName(c.getName());
        view.setCategory(c.getCategory());
        view.setProvider(c.getProvider());
        view.setStatus(c.getStatus());
        view.setDescription(adapter == null ? "" : adapter.description());
        view.setAdapterType(adapterTypeOf(c));
        view.setCapabilities(adapter == null ? List.of() : List.copyOf(adapter.capabilities()));
        view.setConfig(maskConfig(c.getConfig()));
        view.setCreatedAt(c.getCreatedAt() == null ? null : c.getCreatedAt().toString());
        view.setUpdatedAt(c.getUpdatedAt() == null ? null : c.getUpdatedAt().toString());
        return view;
    }

    /** 配置脱敏：密钥字段值替换为掩码。 */
    public String maskConfig(String configJson) {
        if (configJson == null || configJson.isBlank()) {
            return configJson;
        }
        try {
            var node = objectMapper.readTree(configJson);
            if (!node.isObject()) {
                return configJson;
            }
            Map<String, Object> out = new LinkedHashMap<>();
            node.fields().forEachRemaining(e -> {
                if (SECRET_KEY.matcher(e.getKey()).matches()) {
                    out.put(e.getKey(), MASK);
                } else {
                    out.put(e.getKey(), e.getValue().isTextual() ? e.getValue().asText() : e.getValue().toString());
                }
            });
            return objectMapper.writeValueAsString(out);
        } catch (Exception e) {
            return configJson;
        }
    }

    /** 保存时：值为掩码的字段保留库中原值。 */
    String mergeMasked(String oldJson, String newJson) {
        try {
            var oldNode = oldJson == null || oldJson.isBlank()
                    ? objectMapper.createObjectNode() : objectMapper.readTree(oldJson);
            var newNode = objectMapper.readTree(newJson);
            if (!oldNode.isObject() || !newNode.isObject()) {
                return newJson;
            }
            var merged = objectMapper.createObjectNode();
            newNode.fields().forEachRemaining(e -> {
                String key = e.getKey();
                String value = e.getValue().isTextual() ? e.getValue().asText() : e.getValue().toString();
                if (MASK.equals(value) && oldNode.has(key)) {
                    merged.set(key, oldNode.get(key));
                } else {
                    merged.set(key, e.getValue());
                }
            });
            return merged.toString();
        } catch (Exception e) {
            throw new BusinessException(ErrorCode.VALIDATION_BAD_REQUEST, "配置合并失败: " + e.getMessage());
        }
    }

    /** 连接器视图。 */
    public static class ConnectorView {
        private Long id;
        private String name;
        private String category;
        private String provider;
        private String status;
        private String description;
        private String adapterType;
        private List<String> capabilities;
        private String config;
        private String createdAt;
        private String updatedAt;
        private String probeError;
        private long probeElapsedMs;

        public Long getId() { return id; }
        public void setId(Long id) { this.id = id; }
        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public String getCategory() { return category; }
        public void setCategory(String category) { this.category = category; }
        public String getProvider() { return provider; }
        public void setProvider(String provider) { this.provider = provider; }
        public String getStatus() { return status; }
        public void setStatus(String status) { this.status = status; }
        public String getDescription() { return description; }
        public void setDescription(String description) { this.description = description; }
        public String getAdapterType() { return adapterType; }
        public void setAdapterType(String adapterType) { this.adapterType = adapterType; }
        public List<String> getCapabilities() { return capabilities; }
        public void setCapabilities(List<String> capabilities) { this.capabilities = capabilities; }
        public String getConfig() { return config; }
        public void setConfig(String config) { this.config = config; }
        public String getCreatedAt() { return createdAt; }
        public void setCreatedAt(String createdAt) { this.createdAt = createdAt; }
        public String getUpdatedAt() { return updatedAt; }
        public void setUpdatedAt(String updatedAt) { this.updatedAt = updatedAt; }
        public String getProbeError() { return probeError; }
        public void setProbeError(String probeError) { this.probeError = probeError; }
        public long getProbeElapsedMs() { return probeElapsedMs; }
        public void setProbeElapsedMs(long probeElapsedMs) { this.probeElapsedMs = probeElapsedMs; }
    }
}
