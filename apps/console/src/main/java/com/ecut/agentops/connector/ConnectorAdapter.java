package com.ecut.agentops.connector;

import java.util.Set;

/**
 * 连接器适配器契约：新增数据源只需实现本接口并注册，调用方无需修改。
 * 适配器为无状态单例，目标地址与凭证只通过每次调用的 ConnectorContext 传入。
 */
public interface ConnectorAdapter {

    /** 适配器类型（唯一键）。 */
    String type();

    /** 提供方。 */
    String provider();

    /** 连接器类别（Monitoring/Log/Incident/Orchestration/Code/Communication）。 */
    String category();

    /** 展示名。 */
    String displayName();

    /** 描述。 */
    String description();

    /** 支持的能力集合。 */
    Set<String> capabilities();

    /** 该适配器返回的数据是否为 Mock。 */
    boolean mock();

    /** auto 路由下的优先级：数值越小越优先，默认 100；Mock 适配器应大于真实适配器。 */
    default int priority() { return 100; }

    /** 连通性探测：只使用本次传入的上下文。 */
    ProbeResult probe(ConnectorContext context);

    /** 执行查询：只使用本次传入的上下文。 */
    Query.QueryResult execute(Query.QueryRequest request, ConnectorContext context);

    /**
     * 可公开的查询描述（下发的查询语句/选择器/命令摘要），用于结果溯源。
     * 只描述查询条件，MUST NOT 包含任何配置值或密钥；未实现时返回空串。
     */
    default String describeQuery(Query.QueryRequest request, ConnectorContext context) {
        return "";
    }

    /** 探测结果。 */
    record ProbeResult(boolean available, String error, long elapsedMs) {

        public static ProbeResult ok(long elapsedMs) {
            return new ProbeResult(true, null, elapsedMs);
        }

        public static ProbeResult failed(String error, long elapsedMs) {
            return new ProbeResult(false, error, elapsedMs);
        }
    }
}
