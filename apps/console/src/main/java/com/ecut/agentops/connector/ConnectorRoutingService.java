package com.ecut.agentops.connector;

import com.ecut.agentops.auth.AuthContext;
import com.ecut.agentops.config.ProjectConfig;
import com.ecut.agentops.mapper.ConnectorMapper;
import com.ecut.agentops.mapper.ConnectorRouteMapper;
import com.ecut.agentops.model.Connector;
import com.ecut.agentops.model.ConnectorRoute;
import org.springframework.beans.factory.annotation.Autowired;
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
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 数据源路由：按组织为每个能力持久化目标（适配器类型、auto 或 instance:&lt;connectorId&gt;）。
 * 默认值只在组织首次初始化时从 ProjectConfig.connectorRoutes() 复制，之后以数据库为准。
 */
@Service
public class ConnectorRoutingService {

    /** 已知能力清单（顺序用于展示）；与 `Query.CAPABILITIES` 保持单一真相源。 */
    public static final List<String> CAPABILITIES = Query.CAPABILITIES;

    /** 实例路由目标前缀。 */
    public static final String INSTANCE_PREFIX = "instance:";

    private static final Pattern INSTANCE_TARGET = Pattern.compile("^instance:(\\d+)$");

    private final ConnectorRegistry registry;
    private final ProjectConfig config;
    private final ConnectorRouteMapper routeMapper;
    private final ConnectorMapper connectorMapper;
    private final Object initLock = new Object();

    @Autowired
    public ConnectorRoutingService(ConnectorRegistry registry, ProjectConfig config,
                                   ConnectorRouteMapper routeMapper, ConnectorMapper connectorMapper) {
        this.registry = registry;
        this.config = config;
        this.routeMapper = routeMapper;
        this.connectorMapper = connectorMapper;
    }

    /** 兼容既有单测/旧调用：不解析实例目标（仅适配器类型与 auto）。 */
    public ConnectorRoutingService(ConnectorRegistry registry, ProjectConfig config,
                                   ConnectorRouteMapper routeMapper) {
        this(registry, config, routeMapper, null);
    }

    /** 路由可选实例（值用于路由选择器：默认实例为适配器类型，非默认实例为 instance:<id>）。 */
    public record RouteInstanceView(Long connectorId, String value, String name, String adapterType,
                                    String environment, String status, boolean isDefault) {
    }

    /** 当前路由、可选适配器与可选实例。 */
    public record RoutesView(Map<String, String> routes, Map<String, List<String>> available,
                             Map<String, List<RouteInstanceView>> instances) {
        public RoutesView(Map<String, String> routes, Map<String, List<String>> available) {
            this(routes, available, Map.of());
        }
    }

    private record Target(String adapterType, Long connectorId, String value) {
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
                if (!"auto".equals(source) && !source.startsWith(INSTANCE_PREFIX) && !supports(source, cap)) {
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
        Map<String, List<RouteInstanceView>> instances = new LinkedHashMap<>();
        Map<String, ConnectorRoute> stored = new LinkedHashMap<>();
        for (ConnectorRoute r : routeMapper.selectByOrg(org)) {
            stored.put(r.getCapability(), r);
        }
        List<Connector> orgConnectors = connectorMapper == null ? null : connectorMapper.selectAll(org);
        if (orgConnectors == null) {
            orgConnectors = List.of();
        }
        Map<String, List<Connector>> rowsByAdapter = new LinkedHashMap<>();
        for (Connector c : orgConnectors) {
            String type = normalize(c.getAdapterType());
            if (type.isBlank()) {
                continue;
            }
            rowsByAdapter.computeIfAbsent(type, k -> new ArrayList<>()).add(c);
        }
        for (String cap : CAPABILITIES) {
            ConnectorRoute row = stored.get(cap);
            current.put(cap, row == null ? "auto" : routeValue(row));
            List<ConnectorAdapter> adapters = registry.findByCapability(cap).stream()
                    .filter(a -> !a.mock())
                    .sorted(Comparator.comparingInt(ConnectorAdapter::priority)
                            .thenComparing(ConnectorAdapter::type))
                    .toList();
            List<String> types = new ArrayList<>();
            List<RouteInstanceView> instanceViews = new ArrayList<>();
            for (ConnectorAdapter a : adapters) {
                types.add(a.type());
                List<Connector> rows = rowsByAdapter.get(normalize(a.type()));
                if (rows == null) {
                    continue;
                }
                for (int i = 0; i < rows.size(); i++) {
                    Connector c = rows.get(i);
                    boolean isDefault = i == 0;
                    String value = isDefault ? a.type() : INSTANCE_PREFIX + c.getId();
                    String env = c.getEnvironment() == null || c.getEnvironment().isBlank()
                            ? "default" : c.getEnvironment();
                    instanceViews.add(new RouteInstanceView(c.getId(), value, c.getName(), a.type(),
                            env, c.getStatus(), isDefault));
                }
            }
            available.put(cap, types);
            instances.put(cap, instanceViews);
        }
        return new RoutesView(current, available, instances);
    }

    /** 当前组织某能力路由；未配置时为 auto。 */
    public String route(String capability) {
        return route(AuthContext.orgId(), capability);
    }

    public String route(Long orgId, String capability) {
        Long org = orgId == null ? AuthContext.DEFAULT_ORG_ID : orgId;
        ensureInitialized(org);
        ConnectorRoute row = routeMapper.selectOne(org, capability);
        return row == null ? "auto" : routeValue(row);
    }

    /** 修改当前组织一条或多条路由；非法输入抛 IllegalArgumentException。 */
    public RoutesView update(Map<String, String> changes) {
        return update(AuthContext.orgId(), changes);
    }

    @Transactional
    public RoutesView update(Long orgId, Map<String, String> changes) {
        Long org = orgId == null ? AuthContext.DEFAULT_ORG_ID : orgId;
        if (changes == null || changes.isEmpty()) {
            throw new IllegalArgumentException("路由变更不能为空");
        }
        Map<String, Target> validated = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : changes.entrySet()) {
            String cap = e.getKey() == null ? "" : e.getKey().trim();
            validated.put(cap, resolveTarget(org, cap, e.getValue()));
        }
        ensureInitialized(org);
        LocalDateTime now = LocalDateTime.now();
        for (Map.Entry<String, Target> e : validated.entrySet()) {
            Target t = e.getValue();
            routeMapper.upsert(new ConnectorRoute(org, e.getKey(), t.adapterType(), t.connectorId(), now));
        }
        return view(org);
    }

    /**
     * 校验并规范化一个路由目标（能力 + 适配器类型、auto 或 instance:&lt;id&gt;）。
     * 供路由修改与切换预检复用，非法能力/适配器/实例抛 IllegalArgumentException。
     */
    public String validateTarget(String capability, String source) {
        return validateTarget(null, capability, source);
    }

    public String validateTarget(Long orgId, String capability, String source) {
        String cap = capability == null ? "" : capability.trim();
        if (!CAPABILITIES.contains(cap)) {
            throw new IllegalArgumentException("未知能力: " + cap);
        }
        return resolveTarget(orgId, cap, source).value();
    }

    private Target resolveTarget(Long orgId, String cap, String source) {
        String normalized = normalize(source);
        if ("auto".equals(normalized)) {
            return new Target("auto", null, "auto");
        }
        if (normalized.startsWith(INSTANCE_PREFIX) && !INSTANCE_TARGET.matcher(normalized).matches()) {
            throw new IllegalArgumentException("连接器实例不存在: " + normalized);
        }
        Matcher m = INSTANCE_TARGET.matcher(normalized);
        if (m.matches()) {
            Long id;
            try {
                id = Long.parseLong(m.group(1));
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("连接器实例不存在: " + normalized);
            }
            if (connectorMapper == null || orgId == null) {
                throw new IllegalArgumentException("连接器实例不存在: " + normalized);
            }
            Long org = orgId == null ? AuthContext.DEFAULT_ORG_ID : orgId;
            Connector c = connectorMapper.selectByIdAndOrg(id, org);
            if (c == null) {
                throw new IllegalArgumentException("连接器实例不存在: " + normalized);
            }
            String adapterType = normalize(c.getAdapterType());
            if (adapterType.isBlank()) {
                throw new IllegalArgumentException("连接器实例缺少适配器类型: " + normalized);
            }
            requireAdapterSupports(adapterType, cap);
            return new Target(adapterType, id, INSTANCE_PREFIX + id);
        }
        requireAdapterSupports(normalized, cap);
        return new Target(normalized, null, normalized);
    }

    private void requireAdapterSupports(String adapterType, String capability) {
        ConnectorAdapter adapter = registry.findOne(adapterType);
        if (adapter == null) {
            throw new IllegalArgumentException("适配器不存在: " + adapterType);
        }
        if (adapter.mock()) {
            throw new IllegalArgumentException("适配器已停用（Mock 骨架不再支持路由）: " + adapterType);
        }
        if (!adapter.capabilities().contains(capability)) {
            throw new IllegalArgumentException("适配器 " + adapterType + " 不支持能力 " + capability);
        }
    }

    private boolean supports(String adapterType, String capability) {
        ConnectorAdapter adapter = registry.findOne(adapterType);
        return adapter != null && adapter.capabilities().contains(capability);
    }

    private static String routeValue(ConnectorRoute row) {
        if (row.getConnectorId() != null) {
            return INSTANCE_PREFIX + row.getConnectorId();
        }
        return normalize(row.getAdapterType());
    }

    private static String normalize(String raw) {
        if (raw == null || raw.isBlank()) {
            return "auto";
        }
        return raw.trim().toLowerCase(Locale.ROOT);
    }
}
