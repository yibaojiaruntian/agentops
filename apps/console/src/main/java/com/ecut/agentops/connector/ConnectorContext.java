package com.ecut.agentops.connector;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 连接器单次调用的不可变上下文：组织、连接器实例与配置快照。
 * 适配器只读取本次调用传入的上下文，不保存跨调用的租户状态。
 */
public record ConnectorContext(
        Long orgId,
        Long connectorId,
        String connectorName,
        String adapterType,
        Map<String, String> config,
        Map<String, String> labels
) {


    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** 配置中视为密钥的键名。 */
    private static final Pattern SECRET_KEY = Pattern.compile(
            "(?i).*(password|secret|token|apikey|api_key|credential|privatekey|private_key).*");

    public static final String MASK = "***";

    /** 兼容既有 5 参构造：标签映射为空。 */
    public ConnectorContext(Long orgId, Long connectorId, String connectorName,
                            String adapterType, Map<String, String> config) {
        this(orgId, connectorId, connectorName, adapterType, config, Map.of());
    }

    public ConnectorContext {
        Map<String, String> copy = new LinkedHashMap<>();
        if (config != null) {
            config.forEach((k, v) -> {
                if (k != null) {
                    copy.put(k, v == null ? "" : v);
                }
            });
        }
        config = Collections.unmodifiableMap(copy);

        Map<String, String> labelCopy = new LinkedHashMap<>();
        if (labels != null) {
            labels.forEach((k, v) -> {
                if (k != null && v != null && !v.isBlank()) {
                    labelCopy.put(k, v);
                }
            });
        }
        labels = Collections.unmodifiableMap(labelCopy);
    }

    /** 本次调用实际应用的服务标签（无映射时为空）。 */
    public boolean hasLabels() {
        return !labels.isEmpty();
    }

    /** 从 connector 表保存的 JSON 配置构造上下文；标量统一转为字符串。 */
    public static ConnectorContext fromJson(Long orgId, Long connectorId, String connectorName,
                                            String adapterType, String configJson) {
        return fromJson(orgId, connectorId, connectorName, adapterType, configJson, Map.of());
    }

    /** 附带服务标签映射快照的上下文构造。 */
    public static ConnectorContext fromJson(Long orgId, Long connectorId, String connectorName,
                                            String adapterType, String configJson,
                                            Map<String, String> labels) {
        Map<String, String> values = new LinkedHashMap<>();
        if (configJson != null && !configJson.isBlank()) {
            try {
                JsonNode node = MAPPER.readTree(configJson);
                if (node != null && node.isObject()) {
                    node.fields().forEachRemaining(e -> {
                        JsonNode v = e.getValue();
                        if (v == null || v.isNull()) {
                            values.put(e.getKey(), "");
                        } else if (v.isValueNode()) {
                            values.put(e.getKey(), v.asText());
                        } else {
                            values.put(e.getKey(), v.toString());
                        }
                    });
                }
            } catch (Exception ignored) {
                // 配置不是合法 JSON 时按空配置处理，由适配器返回可读的缺失配置错误
            }
        }
        return new ConnectorContext(orgId, connectorId, connectorName, adapterType, values, labels);
    }

    /** 用同一配置与标签快照换一个连接器实例（保留快照语义）。 */
    public ConnectorContext withLabels(Map<String, String> newLabels) {
        return new ConnectorContext(orgId, connectorId, connectorName, adapterType, config, newLabels);
    }

    /** 读取配置值；缺失或空白时返回 defaultValue。 */
    public String value(String key, String defaultValue) {
        String v = config.get(key);
        return v == null || v.isBlank() ? defaultValue : v;
    }

    public String value(String key) {
        return value(key, null);
    }

    public boolean has(String key) {
        String v = config.get(key);
        return v != null && !v.isBlank();
    }

    public static boolean isSecretKey(String key) {
        return key != null && SECRET_KEY.matcher(key).matches();
    }

    /** 不输出任何配置值；键名保留、值统一显示为掩码，密钥字段同样为 ***。 */
    @Override
    public String toString() {
        StringBuilder cfg = new StringBuilder();
        for (String key : config.keySet()) {
            if (cfg.length() > 0) {
                cfg.append(", ");
            }
            cfg.append(key).append('=').append(MASK);
        }
        return "ConnectorContext{"
                + "orgId=" + orgId
                + ", connectorId=" + connectorId
                + ", connectorName=" + connectorName
                + ", adapterType=" + adapterType
                + ", config={" + cfg + "}"
                + ", labels={" + String.join(", ", labels.keySet()) + "}}";
    }
}
