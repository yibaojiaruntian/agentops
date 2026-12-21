package com.ecut.agentops.connector;

import java.util.List;

/** 内置适配器的配置表单 schema：字段元数据与密钥标记，不含任何配置值。 */
public final class ConnectorConfigSchemas {

    private ConnectorConfigSchemas() {
    }

    public static List<ConnectorConfigField> forAdapterType(String adapterType) {
        if (adapterType == null) {
            return List.of();
        }
        return switch (adapterType) {
            case "prometheus" -> List.of(
                    field("baseUrl", "Prometheus 地址", "text", true,
                            "http://127.0.0.1:9090", "Prometheus HTTP API 根地址"),
                    field("apiToken", "访问令牌（可选）", "password", false,
                            "", "Bearer token，可留空；读取时返回 ***"));
            case "logfile" -> List.of(
                    field("rootDir", "日志根目录", "text", true,
                            "D:/graduation thesis/cascade-fault-lab/logs", "包含各服务日志子目录的本机路径"));
            case "ssh-log" -> List.of(
                    field("sshTarget", "SSH 目标", "text", true,
                            "root@118.31.108.178", "只读 SSH 目标，需已配置免密登录"),
                    field("remoteRoot", "远程日志根目录", "text", false,
                            "/opt/cascade-fault-lab/logs", "留空使用默认目录"));
            case "docker-state", "docker-deploy" -> List.of(
                    field("sshTarget", "SSH 目标", "text", true,
                            "root@118.31.108.178", "只读 SSH 目标，需已配置免密登录"));
            default -> List.of();
        };
    }

    private static ConnectorConfigField field(String key, String label, String type, boolean required,
                                              String placeholder, String help) {
        boolean secret = ConnectorContext.isSecretKey(key) || "password".equals(type);
        return new ConnectorConfigField(key, label, secret ? "password" : type,
                required, secret, placeholder, help);
    }
}
