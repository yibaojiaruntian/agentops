package com.ecut.agentops.connector;

import com.ecut.agentops.auth.AuthContext;
import com.ecut.agentops.config.ProjectConfig;
import com.ecut.agentops.mapper.ConnectorRouteMapper;
import com.ecut.agentops.model.ConnectorRoute;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 数据源路由：按组织为每个能力持久化适配器类型或 auto。
 * 默认值只在组织首次初始化时从 ProjectConfig.connectorRoutes() 复制，之后以数据库为准。
 */
@Service
public class ConnectorRoutingService {

    /** 已知能力清单（顺序用于展示）。 */
    public static final List<String> CAPABILITIES = List.of(
            Query.CAP_METRICS, Query.CAP_LOGS, Query.CAP_TRACE,
            Query.CAP_SERVICE_STATE, Query.CAP_DEPLOY_HISTORY);

    private final ConnectorRegistry registry;
    private final ProjectConfig config;
    private final ConnectorRouteMapper routeMapper;
    private final Object initLock = new Object();

    public ConnectorRoutingService(ConnectorRegistry registry, ProjectConfig config,
                                   ConnectorRouteMapper routeMapper) {
        this.registry = registry;
        this.config = config;
        this.routeMapper = routeMapper;
    }

    /** 当前路由与可选适配器列表。 */
    public record RoutesView(Map<String, String> routes, Map<String, List<String>> available) {
    }

    /** 为组织补齐缺失的能力路由；已有路由（含用户修改）不覆盖。 */
    @Transactional
    public void ensureInitialized(Long orgId) {
        Long org = orgId == null ? AuthContext.DEFAULT_ORG_ID : orgId;
        Set<String> existing = routeMapper.selectByOrg(org).stream()
                .map(ConnectorRoute::getCapability)
                .collect(Collectors.toSet());
        if (existing.containsAll(CAPABILITIES)) {
            return;
        }
        synchronized (initLock) {
            existing = routeMapper.selectByOrg(org).stream()
                    .map(ConnectorRoute::getCapability)
                    .collect(Collectors.toSet());
            Map<String, String> defaults = config == null ? Map.of() : config.connectorRoutes();
            LocalDateTime now = LocalDateTime.now();
            for (String cap : CAPABILITIES) {
                if (existing.contains(cap)) {
                    continue;
                }
                String source = normalize(defaults.getOrDefault(cap, "auto"));
                if (!"auto".equals(source) && !supports(source, cap)) {
                    source = "auto";
                }
                routeMapper.upsert(new ConnectorRoute(org, cap, source, now));
            }
        }
    }

    public RoutesView view() {
        return view(AuthContext.orgId());
    }

    public RoutesView view(Long orgId) {
        Long org = orgId == null ? AuthContext.DEFAULT_ORG_ID : orgId;
        ensureInitialized(org);
        Map<String, String> current = new LinkedHashMap<>();
        Map<String, List<String>> available = new LinkedHashMap<>();
        Map<String, String> stored = new LinkedHashMap<>();
        for (ConnectorRoute r : routeMapper.selectByOrg(org)) {
            stored.put(r.getCapability(), normalize(r.getAdapterType()));
        }
        for (String cap : CAPABILITIES) {
            current.put(cap, stored.getOrDefault(cap, "auto"));
            List<String> types = new ArrayList<>();
            registry.findByCapability(cap).stream()
                    .sorted(Comparator.comparingInt(ConnectorAdapter::priority)
                            .thenComparing(ConnectorAdapter::type))
                    .forEach(a -> types.add(a.type()));
            available.put(cap, types);
        }
        return new RoutesView(current, available);
    }

    /** 当前组织某能力路由；未配置时为 auto。 */
    public String route(String capability) {
        return route(AuthContext.orgId(), capability);
    }

    public String route(Long orgId, String capability) {
        Long org = orgId == null ? AuthContext.DEFAULT_ORG_ID : orgId;
        ensureInitialized(org);
        ConnectorRoute row = routeMapper.selectOne(org, capability);
        return row == null ? "auto" : normalize(row.getAdapterType());
    }

    /** 修改当前组织一条或多条路由；校验能力与适配器支持关系，非法输入抛 IllegalArgumentException。 */
    public RoutesView update(Map<String, String> changes) {
        return update(AuthContext.orgId(), changes);
    }

    @Transactional
    public RoutesView update(Long orgId, Map<String, String> changes) {
        Long org = orgId == null ? AuthContext.DEFAULT_ORG_ID : orgId;
        if (changes == null || changes.isEmpty()) {
            throw new IllegalArgumentException("路由变更不能为空");
        }
        Map<String, String> validated = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : changes.entrySet()) {
            String cap = e.getKey() == null ? "" : e.getKey().trim();
            validated.put(cap, validateTarget(cap, e.getValue()));
        }
        ensureInitialized(org);
        LocalDateTime now = LocalDateTime.now();
        for (Map.Entry<String, String> e : validated.entrySet()) {
            routeMapper.upsert(new ConnectorRoute(org, e.getKey(), e.getValue(), now));
        }
        return view(org);
    }

    /**
     * 校验并规范化一个路由目标（能力 + 适配器类型或 auto）。
     * 供路由修改与切换预检复用，非法能力/适配器抛 IllegalArgumentException。
     */
    public String validateTarget(String capability, String source) {
        String cap = capability == null ? "" : capability.trim();
        if (!CAPABILITIES.contains(cap)) {
            throw new IllegalArgumentException("未知能力: " + cap);
        }
        String normalized = normalize(source);
        if (!"auto".equals(normalized) && !supports(normalized, cap)) {
            ConnectorAdapter adapter = registry.findOne(normalized);
            if (adapter == null) {
                throw new IllegalArgumentException("适配器不存在: " + normalized);
            }
            throw new IllegalArgumentException("适配器 " + normalized + " 不支持能力 " + cap);
        }
        return normalized;
    }

    private boolean supports(String adapterType, String capability) {
        ConnectorAdapter adapter = registry.findOne(adapterType);
        return adapter != null && adapter.capabilities().contains(capability);
    }

    private static String normalize(String raw) {
        if (raw == null || raw.isBlank()) {
            return "auto";
        }
        return raw.trim().toLowerCase(Locale.ROOT);
    }
}
