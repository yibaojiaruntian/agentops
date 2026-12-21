package com.ecut.agentops.connector;

/** 无状态上下文解析器：按组织与适配器类型从持久化连接器配置构造上下文。 */
public interface ConnectorContextResolver {

    /** 返回对应组织的连接器上下文；组织未配置该适配器时返回 null。 */
    ConnectorContext resolve(Long orgId, String adapterType);
}
