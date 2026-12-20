package com.ecut.agentops.connector;

import com.ecut.agentops.config.ProjectConfig;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 数据源路由：按能力选择适配器类型或 auto。默认读取项目配置，运行时覆盖用于演示切换。
 */
@Service
public class ConnectorRoutingService {

    /** 已知能力清单（顺序用于展示）。 */
    public static final List<String> CAPABILITIES = List.of(
            Query.CAP_METRICS, Query.CAP_LOGS, Query.CAP_TRACE,
            Query.CAP_SERVICE_STATE, Query.CAP_DEPLOY_HISTORY);

    private final ConnectorRegistry registry;
    private final Map<String, String> routes = new ConcurrentHashMap<>();

    public ConnectorRoutingService(ConnectorRegistry registry, ProjectConfig config) {
        this.registry = registry;
        for (String cap : CAPABILITIES) {
            routes.put(cap, normalize(config.connectorRoutes().getOrDefault(cap, "auto")));
        }
    }

    /** 当前路由与可选适配器列表。 */
    public record RoutesView(Map<String, String> routes, Map<String, List<String>> available) {
    }

    public RoutesView view() {
        Map<String, String> current = new LinkedHashMap<>();
        Map<String, List<String>> available = new LinkedHashMap<>();
        for (String cap : CAPABILITIES) {
            current.put(cap, route(cap));
            List<String> types = new ArrayList<>();
            registry.findByCapability(cap).stream()
                    .sorted(Comparator.comparingInt(ConnectorAdapter::priority)
                            .thenComparing(ConnectorAdapter::type))
                    .forEach(a -> types.add(a.type()));
            available.put(cap, types);
        }
        return new RoutesView(current, available);
    }

    /** 当前能力路由；未配置时为 auto。 */
    public String route(String capability) {
        return routes.getOrDefault(capability, "auto");
    }

    /** 修改一条或多条路由；校验能力与适配器支持关系，非法输入抛 IllegalArgumentException。 */
    public RoutesView update(Map<String, String> changes) {
        if (changes == null || changes.isEmpty()) {
            throw new IllegalArgumentException("路由变更不能为空");
        }
        Map<String, String> validated = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : changes.entrySet()) {
            String cap = e.getKey() == null ? "" : e.getKey().trim();
            if (!CAPABILITIES.contains(cap)) {
                throw new IllegalArgumentException("未知能力: " + cap);
            }
            String source = normalize(e.getValue());
            if (!"auto".equals(source)) {
                ConnectorAdapter adapter = registry.findOne(source);
                if (adapter == null) {
                    throw new IllegalArgumentException("适配器不存在: " + source);
                }
                if (!adapter.capabilities().contains(cap)) {
                    throw new IllegalArgumentException("适配器 " + source + " 不支持能力 " + cap);
                }
            }
            validated.put(cap, source);
        }
        routes.putAll(validated);
        return view();
    }

    private static String normalize(String raw) {
        if (raw == null || raw.isBlank()) {
            return "auto";
        }
        return raw.trim().toLowerCase(Locale.ROOT);
    }
}
