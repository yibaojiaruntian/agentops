package com.ecut.agentops.connector;

/** 连接器配置表单字段元数据（仅描述字段，不包含任何配置值）。 */
public record ConnectorConfigField(
        String key,
        String label,
        String type,
        boolean required,
        boolean secret,
        String placeholder,
        String help
) {
}
