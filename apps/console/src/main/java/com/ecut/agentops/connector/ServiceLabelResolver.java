package com.ecut.agentops.connector;

/** 无状态解析器：按组织 + 适配器类型 + 规范服务名返回实际标签键值（无映射时返回空）。 */
public interface ServiceLabelResolver {

    /** 返回该组织该适配器对该服务的标签键值；无映射时返回空 Map，由适配器使用默认口径。 */
    java.util.Map<String, String> resolve(Long orgId, String adapterType, String serviceName);
}
