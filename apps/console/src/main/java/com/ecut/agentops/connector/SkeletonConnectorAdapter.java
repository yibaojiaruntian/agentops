package com.ecut.agentops.connector;

import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;

/**
 * 骨架适配器：调用链、服务状态、部署历史等尚未接入真实源的适配器。
 * 返回 Mock 结构并显式标注 mock=true，绝不伪装为真实数据。
 */
@Component
public class SkeletonConnectorAdapter implements ConnectorAdapter {

    private final String type;
    private final String provider;
    private final String category;
    private final String displayName;
    private final String description;
    private final Set<String> capabilities;

    public SkeletonConnectorAdapter() {
        this("trace", "LogTrace", com.ecut.agentops.model.Connector.CATEGORY_MONITORING,
                "调用链重建", "从服务日志的 trace 标识重建调用链（M3 接入真实重建）",
                Set.of(Query.CAP_TRACE));
    }

    public SkeletonConnectorAdapter(String type, String provider, String category,
                                    String displayName, String description, Set<String> capabilities) {
        this.type = type;
        this.provider = provider;
        this.category = category;
        this.displayName = displayName;
        this.description = description;
        this.capabilities = capabilities;
    }

    @Override
    public String type() { return type; }

    @Override
    public String provider() { return provider; }

    @Override
    public String category() { return category; }

    @Override
    public String displayName() { return displayName; }

    @Override
    public String description() { return description; }

    @Override
    public Set<String> capabilities() { return capabilities; }

    @Override
    public boolean mock() { return true; }

    @Override
    public ProbeResult probe() {
        return ProbeResult.ok(0);
    }

    @Override
    public Query.QueryResult execute(Query.QueryRequest request) {
        String service = request.service() == null ? "unknown" : request.service().trim();
        if (capabilities.contains(Query.CAP_TRACE)) {
            List<Query.TraceEntry> traces = Query.listOf(
                    new Query.TraceEntry("mock-trace-1", service, 4, 128, false));
            return Query.QueryResult.ofTraces(type, traces, true);
        }
        if (capabilities.contains(Query.CAP_SERVICE_STATE)) {
            List<Query.ServiceState> states = Query.listOf(
                    new Query.ServiceState(service, "UNKNOWN", 0, 0.0, 0.0, true));
            return Query.QueryResult.ofServiceStates(type, states, true);
        }
        return Query.QueryResult.empty(type, true);
    }
}
