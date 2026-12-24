package com.ecut.agentops.connector;

import com.ecut.agentops.config.ProjectConfig;
import com.ecut.agentops.mapper.ConnectorMapper;
import com.ecut.agentops.model.Connector;
import com.ecut.agentops.web.BusinessException;
import com.ecut.agentops.web.ErrorCode;
import com.ecut.agentops.web.NotFoundException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 连接器服务：内置清单同步、配置读写与脱敏、连通性探测、查询分发。
 */
@Service
public class ConnectorService {

    /** 配置中视为密钥的键名。 */
    private static final Pattern SECRET_KEY = Pattern.compile(
            "(?i).*(password|secret|token|apikey|api_key|credential|privatekey|private_key).*");

    /** 脱敏占位。 */
    public static final String MASK = "***";

    /** 预检示例请求默认值（控制在很小的查询范围内，避免误触发大查询）。 */
    public static final String DEFAULT_SAMPLE_SERVICE = "product-service";
    public static final String DEFAULT_SAMPLE_METRIC = "process_cpu_usage";
    public static final int DEFAULT_SAMPLE_LIMIT = 3;
    public static final int MAX_SAMPLE_LIMIT = 10;

    /** 切换预检：目标适配器与连接器实例解析结果（不含任何配置值）。 */
    public record PreflightTarget(String adapterType, String name, String provider, String connectorStatus,
                                  boolean mock, boolean configured, Long connectorId, String environment) {
    }

    /** 切换预检：目标适配器连通性探测结果。 */
    public record PreflightProbe(boolean available, String error, long elapsedMs) {
    }

    /** 切换预检：当前/目标同一示例请求的试查摘要（含溯源，便于界面展示实例与查询条件）。 */
    public record PreflightQuery(String routeSource, String source, boolean mock, boolean ok, String error,
                                 long itemCount, long matchCount, boolean truncated, long durationMs,
                                 Query.Provenance provenance) {
        /** 兼容既有 9 参构造：溯源为 null。 */
        public PreflightQuery(String routeSource, String source, boolean mock, boolean ok, String error,
                              long itemCount, long matchCount, boolean truncated, long durationMs) {
            this(routeSource, source, mock, ok, error, itemCount, matchCount, truncated, durationMs, null);
        }
    }

    /** 切换预检实际使用的示例参数。 */
    public record PreflightSample(String service, String metric, Integer limit) {
    }

    /** 预检目标解析结果：目标适配器、实例行与配置快照。 */
    private record PreflightTargetInfo(ConnectorAdapter adapter, Connector row, ConnectorContext context,
                                       String name, String environment) {
    }

    /** 切换预检结果：只读，不修改路由或连接器状态。 */
    public record RoutePreflight(String capability, String currentSource, String targetSource,
                                 PreflightTarget target, PreflightProbe targetProbe,
                                 PreflightQuery current, PreflightQuery candidate,
                                 PreflightSample sample, boolean switchable, String blockingReason) {
    }

    private final ConnectorMapper connectorMapper;
    private final ConnectorRegistry registry;
    private final BuiltinConnectors builtinConnectors;
    private final ProjectConfig projectConfig;
    private final ConnectorRoutingService routingService;
    /** 服务标签映射解析器；未注入时按无映射处理（适配器沿用默认口径）。 */
    private ServiceLabelResolver labelResolver;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public ConnectorService(ConnectorMapper connectorMapper,
                            ConnectorRegistry registry,
                            BuiltinConnectors builtinConnectors,
                            ProjectConfig projectConfig,
                            ConnectorRoutingService routingService) {
        this.connectorMapper = connectorMapper;
        this.registry = registry;
        this.builtinConnectors = builtinConnectors;
        this.projectConfig = projectConfig;
        this.routingService = routingService;
    }

    /** 注入标签映射解析器（Spring 装配；测试可直接设置）。 */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setLabelResolver(ServiceLabelResolver labelResolver) {
        this.labelResolver = labelResolver;
    }

    /** 解析该组织该适配器对该服务的标签映射；无解析器或无映射返回空。 */
    private java.util.Map<String, String> resolveLabels(Long orgId, String adapterType, String service) {
        if (labelResolver == null || service == null || service.isBlank()) {
            return java.util.Map.of();
        }
        try {
            java.util.Map<String, String> labels = labelResolver.resolve(orgId, adapterType, service);
            return labels == null ? java.util.Map.of() : labels;
        } catch (Exception e) {
            // 映射解析失败不应中断查询：退回默认口径
            return java.util.Map.of();
        }
    }

    /** 为本次调用构造带标签映射快照的上下文。 */
    private ConnectorContext toContextWithLabels(Connector c, String adapterType, String service) {
        ConnectorContext base = toContext(c, adapterType);
        java.util.Map<String, String> labels = resolveLabels(base.orgId(), adapterType, service);
        return labels.isEmpty() ? base : base.withLabels(labels);
    }

    /** 启动时把内置清单同步到当前组织（代码为准）。 */
    @Transactional
    public void syncBuiltins() {
        syncBuiltins(com.ecut.agentops.auth.AuthContext.orgId());
    }

    /** 按组织同步内置连接器清单。 */
    @Transactional
    public void syncBuiltins(Long orgId) {
        LocalDateTime now = LocalDateTime.now();
        for (BuiltinConnectors.Definition def : builtinConnectors.definitions()) {
            Connector existing = connectorMapper.selectByName(orgId, def.name());
            if (existing == null) {
                Connector c = new Connector();
                c.setOrgId(orgId);
                c.setName(def.name());
                c.setCategory(def.category());
                c.setProvider(def.provider());
                c.setAdapterType(def.adapterType());
                c.setEnvironment("default");
                c.setStatus(def.status());
                c.setConfig(initialConfig(def));
                c.setCreatedAt(now);
                c.setUpdatedAt(now);
                connectorMapper.insert(c);
            } else {
                Connector c = new Connector();
                c.setId(existing.getId());
                c.setOrgId(orgId);
                c.setName(def.name());
                c.setCategory(def.category());
                c.setProvider(def.provider());
                c.setAdapterType(def.adapterType());
                c.setEnvironment(existing.getEnvironment() == null || existing.getEnvironment().isBlank()
                        ? "default" : existing.getEnvironment());
                // 适配器由骨架升级为真实源时，清掉历史 mock 状态，等待重新探测连接
                String oldStatus = existing.getStatus();
                if (Connector.STATUS_MOCK.equals(oldStatus) && !Connector.STATUS_MOCK.equals(def.status())) {
                    oldStatus = def.status();
                }
                c.setStatus(oldStatus == null ? def.status() : oldStatus);
                c.setConfig(mergeMissingConfig(existing.getConfig(), initialConfig(def)));
                c.setCreatedAt(existing.getCreatedAt());
                c.setUpdatedAt(now);
                connectorMapper.upsert(c);
            }
        }
        routingService.ensureInitialized(orgId);
    }

    /** 连接器初始配置：优先用项目配置（datasources.*），否则用内置默认值。 */
    String initialConfig(BuiltinConnectors.Definition def) {
        if ("prometheus".equals(def.adapterType())) {
            return "{\"baseUrl\":\"" + projectConfig.prometheusBaseUrl() + "\"}";
        }
        if ("logfile".equals(def.adapterType())) {
            return "{\"rootDir\":\"" + projectConfig.logsRootDir() + "\"}";
        }
        if ("loki".equals(def.adapterType()) || "log-trace".equals(def.adapterType())) {
            return "{\"baseUrl\":\"" + projectConfig.lokiBaseUrl() + "\"}";
        }
        if ("ssh-log".equals(def.adapterType())) {
            Map<String, Object> cfg = new LinkedHashMap<>();
            cfg.put("sshTarget", projectConfig.logsSshTarget() == null ? "" : projectConfig.logsSshTarget());
            cfg.put("remoteRoot", projectConfig.logsRemoteRoot());
            return toJson(cfg, def.configJson());
        }
        if ("docker-state".equals(def.adapterType()) || "docker-deploy".equals(def.adapterType())) {
            Map<String, Object> cfg = new LinkedHashMap<>();
            cfg.put("sshTarget", projectConfig.dockerSshTarget() == null ? "" : projectConfig.dockerSshTarget());
            return toJson(cfg, def.configJson());
        }
        return def.configJson();
    }

    /** 管理员创建连接器实例（同适配器类型可多实例，名称在当前组织内唯一）。 */
    @Transactional
    public ConnectorView createInstance(String name, String adapterType, String environment, String configJson) {
        Long orgId = com.ecut.agentops.auth.AuthContext.orgId();
        String nm = trimToNull(name);
        if (nm == null) {
            throw new IllegalArgumentException("连接器名称不能为空");
        }
        if (nm.length() > 128) {
            throw new IllegalArgumentException("连接器名称过长（最多 128 字符）");
        }
        String type = trimToNull(adapterType);
        if (type == null) {
            throw new IllegalArgumentException("缺少适配器类型");
        }
        type = type.toLowerCase(Locale.ROOT);
        ConnectorAdapter adapter = registry.findOne(type);
        if (adapter == null) {
            throw new IllegalArgumentException("适配器不存在: " + type);
        }
        String env = trimToNull(environment);
        if (env == null) {
            env = "default";
        }
        if (env.length() > 32) {
            throw new IllegalArgumentException("环境标识过长（最多 32 字符）");
        }
        if (connectorMapper.selectByName(orgId, nm) != null) {
            throw new IllegalArgumentException("连接器名称已存在: " + nm);
        }
        String cfg;
        if (configJson == null || configJson.isBlank()) {
            BuiltinConnectors.Definition def = builtinConnectors.findByAdapterType(type);
            cfg = def == null ? "{}" : initialConfig(def);
        } else {
            JsonNode parsed;
            try {
                parsed = objectMapper.readTree(configJson);
            } catch (Exception e) {
                throw new IllegalArgumentException("配置不是合法 JSON: " + e.getMessage());
            }
            if (parsed == null || !parsed.isObject()) {
                throw new IllegalArgumentException("配置必须是 JSON 对象");
            }
            cfg = configJson;
        }
        LocalDateTime now = LocalDateTime.now();
        Connector c = new Connector();
        c.setOrgId(orgId);
        c.setName(nm);
        c.setCategory(adapter.category());
        c.setProvider(adapter.provider());
        c.setAdapterType(type);
        c.setEnvironment(env);
        c.setStatus(adapter.mock() ? Connector.STATUS_MOCK : Connector.STATUS_DISCONNECTED);
        c.setConfig(cfg);
        c.setCreatedAt(now);
        c.setUpdatedAt(now);
        connectorMapper.insert(c);
        return toView(require(c.getId()));
    }

    /** 连接器卡片列表。 */
    @Transactional(readOnly = true)
    public List<ConnectorView> list() {
        return list(com.ecut.agentops.auth.AuthContext.orgId());
    }

    /** 按组织列出连接器卡片。 */
    @Transactional(readOnly = true)
    public List<ConnectorView> list(Long orgId) {
        List<ConnectorView> out = new ArrayList<>();
        for (Connector c : connectorMapper.selectAll(orgId)) {
            out.add(toView(c));
        }
        return out;
    }

    @Transactional(readOnly = true)
    public Connector require(Long id) {
        return require(id, com.ecut.agentops.auth.AuthContext.orgId());
    }

    /** 按组织要求连接器存在，跨组织按不存在处理。 */
    @Transactional(readOnly = true)
    public Connector require(Long id, Long orgId) {
        Connector c = connectorMapper.selectByIdAndOrg(id, orgId);
        if (c == null) {
            throw new NotFoundException("连接器不存在: " + id);
        }
        return c;
    }

    @Transactional(readOnly = true)
    public ConnectorView detail(Long id) {
        return toView(require(id));
    }

    /** 保存配置：非法 JSON 拒绝；值为掩码的密钥字段保留原值。 */
    @Transactional
    public ConnectorView saveConfig(Long id, String configJson) {
        Connector c = require(id);
        if (configJson == null || configJson.isBlank()) {
            throw new IllegalArgumentException("配置不能为空");
        }
        JsonNode parsed;
        try {
            parsed = objectMapper.readTree(configJson);
        } catch (Exception e) {
            throw new IllegalArgumentException("配置不是合法 JSON: " + e.getMessage());
        }
        if (parsed == null || !parsed.isObject()) {
            throw new IllegalArgumentException("配置必须是 JSON 对象");
        }
        String merged = mergeMasked(c.getConfig(), configJson);
        connectorMapper.updateConfig(id, merged, LocalDateTime.now());
        return toView(require(id));
    }

    /** 连接/断开：触发真实探测并回写状态。 */
    @Transactional
    public ConnectorView connect(Long id) {
        Connector c = require(id);
        String adapterType = adapterTypeOf(c);
        ConnectorAdapter adapter = registry.findOne(adapterType);
        if (adapter == null) {
            connectorMapper.updateStatus(id, Connector.STATUS_DISCONNECTED, LocalDateTime.now());
            throw new NotFoundException("连接器未注册适配器: " + adapterType);
        }
        ConnectorAdapter.ProbeResult probe = adapter.probe(toContext(c, adapterType));
        String status = probe.available()
                ? (adapter.mock() ? Connector.STATUS_MOCK : Connector.STATUS_CONNECTED)
                : Connector.STATUS_DISCONNECTED;
        connectorMapper.updateStatus(id, status, LocalDateTime.now());
        Connector updated = require(id);
        ConnectorView view = toView(updated);
        view.setProbeError(probe.error());
        view.setProbeElapsedMs(probe.elapsedMs());
        return view;
    }

    @Transactional
    public ConnectorView disconnect(Long id) {
        require(id);
        connectorMapper.updateStatus(id, Connector.STATUS_DISCONNECTED, LocalDateTime.now());
        return toView(require(id));
    }

    /** 按组织 + 适配器类型解析默认实例的不可变上下文；缺失时抛可读错误。 */
    public ConnectorContext requireContext(Long orgId, String adapterType) {
        Connector c = findByAdapterType(orgId, adapterType);
        if (c == null) {
            throw new NotFoundException("当前组织未配置连接器: " + adapterType);
        }
        return toContext(c, adapterType);
    }

    /**
     * 查找当前组织某适配器类型的默认实例：显式 adapter_type 匹配且 id 最小的一行。
     * 旧数据未回填 adapter_type 时，回退按内置名称查找。
     */
    private Connector findByAdapterType(Long orgId, String adapterType) {
        List<Connector> rows = connectorMapper.selectByAdapterType(orgId, adapterType);
        if (rows != null && !rows.isEmpty()) {
            return rows.get(0);
        }
        BuiltinConnectors.Definition def = builtinConnectors.findByAdapterType(adapterType);
        if (def == null) {
            return null;
        }
        Connector legacy = connectorMapper.selectByName(orgId, def.name());
        if (legacy == null) {
            return null;
        }
        String explicit = trimToNull(legacy.getAdapterType());
        if (explicit == null || explicit.equalsIgnoreCase(adapterType)) {
            return legacy;
        }
        return null;
    }

    /** 按组织 + 实例 ID 加载连接器行；跨组织或不存在返回 null。 */
    private Connector findInstance(Long orgId, Long connectorId) {
        if (connectorId == null) {
            return null;
        }
        return connectorMapper.selectByIdAndOrg(connectorId, orgId);
    }

    /**
     * 为一次调用构造上下文快照。
     * 内置真实适配器必须存在当前组织的连接器行；缺失返回 null，由调用方返回可读错误。
     * 非内置自定义适配器与 Mock 适配器没有持久化行时，构造空配置上下文，不读取全局配置。
     */
    private ConnectorContext contextFor(Long orgId, ConnectorAdapter adapter) {
        return contextFor(orgId, adapter, null);
    }

    private ConnectorContext contextFor(Long orgId, ConnectorAdapter adapter, String service) {
        Connector c = findByAdapterType(orgId, adapter.type());
        if (c != null) {
            return toContextWithLabels(c, adapter.type(), service);
        }
        BuiltinConnectors.Definition def = builtinConnectors.findByAdapterType(adapter.type());
        if (def != null && !adapter.mock()) {
            return null;
        }
        return new ConnectorContext(orgId, null, adapter.displayName(), adapter.type(), Map.of());
    }

    private ConnectorContext toContext(Connector c, String adapterType) {
        Long org = c.getOrgId() == null ? com.ecut.agentops.auth.AuthContext.DEFAULT_ORG_ID : c.getOrgId();
        return ConnectorContext.fromJson(org, c.getId(), c.getName(), adapterType, c.getConfig());
    }

    /**
     * 按能力分发查询：按路由选择适配器。
     * 显式路由只调用指定适配器且失败不回退；auto 优先真实适配器，失败返回真实错误，
     * 仅当能力没有任何真实适配器时才使用 Mock。
     */
    @Transactional(readOnly = true)
    public Query.QueryResult query(String capability, Query.QueryRequest request) {
        return query(capability, request, com.ecut.agentops.auth.AuthContext.orgId());
    }

    /** 按组织分发查询：路由、连接器配置与组合依赖都按组织隔离，每次调用使用一个不可变配置快照。 */
    @Transactional
    public Query.QueryResult query(String capability, Query.QueryRequest request, Long orgId) {
        Long targetOrg = orgId == null ? com.ecut.agentops.auth.AuthContext.DEFAULT_ORG_ID : orgId;
        String route = routingService.route(targetOrg, capability);
        return executeRoute(capability, route, request, targetOrg);
    }

    /** 按指定路由执行一次查询（不持久化路由）；供正常查询与切换预检复用。 */
    private Query.QueryResult executeRoute(String capability, String route, Query.QueryRequest request, Long targetOrg) {
        List<ConnectorAdapter> adapters = registry.findByCapability(capability);
        if (adapters.isEmpty()) {
            throw new NotFoundException("没有支持该能力的连接器: " + capability);
        }
        if (route != null && !route.isBlank() && !"auto".equalsIgnoreCase(route)) {
            String normalized = route.trim().toLowerCase(Locale.ROOT);
            if (normalized.startsWith(ConnectorRoutingService.INSTANCE_PREFIX)) {
                Long instanceId = parseInstanceId(normalized);
                if (instanceId == null) {
                    return Query.QueryResult.failure(capability, false,
                            "连接器实例目标非法: " + route);
                }
                Connector instance = findInstance(targetOrg, instanceId);
                if (instance == null) {
                    return Query.QueryResult.failure(capability, false,
                            "当前组织不存在连接器实例: " + normalized);
                }
                String instanceAdapterType = adapterTypeOf(instance);
                ConnectorAdapter instanceAdapter = adapters.stream()
                        .filter(a -> a.type().equalsIgnoreCase(instanceAdapterType))
                        .findFirst().orElse(null);
                if (instanceAdapter == null) {
                    return Query.QueryResult.failure(capability, false,
                            "连接器实例的适配器不存在或不支持该能力: " + instance.getName());
                }
                if (instanceAdapter.mock()) {
                    return Query.QueryResult.failure(capability, false,
                            "连接器实例使用已停用的 Mock 适配器: " + instance.getName());
                }
                return runWithProvenance(instanceAdapter, instance, capability, request,
                        toContextWithLabels(instance, instanceAdapterType, request == null ? null : request.service()));
            }
            ConnectorAdapter chosen = adapters.stream()
                    .filter(a -> a.type().equalsIgnoreCase(normalized))
                    .findFirst().orElse(null);
            if (chosen == null) {
                return Query.QueryResult.failure(capability, false,
                        "路由的适配器不存在或不支持该能力: " + route);
            }
            if (chosen.mock()) {
                return Query.QueryResult.failure(capability, false,
                        "路由目标是已停用的 Mock 适配器: " + route);
            }
            ConnectorContext context = contextFor(targetOrg, chosen, request == null ? null : request.service());
            if (context == null) {
                return Query.QueryResult.failure(capability, false,
                        "当前组织未配置连接器: " + chosen.type());
            }
            return runWithProvenance(chosen, findByAdapterType(targetOrg, chosen.type()), capability, request, context);
        }
        List<ConnectorAdapter> real = adapters.stream()
                .filter(a -> !a.mock())
                .sorted(java.util.Comparator.comparingInt(ConnectorAdapter::priority)
                        .thenComparing(ConnectorAdapter::type))
                .toList();
        if (!real.isEmpty()) {
            Query.QueryResult lastError = null;
            boolean attempted = false;
            for (ConnectorAdapter adapter : real) {
                ConnectorContext context = contextFor(targetOrg, adapter, request == null ? null : request.service());
                if (context == null) {
                    continue;
                }
                attempted = true;
                Query.QueryResult result = runWithProvenance(adapter, findByAdapterType(targetOrg, adapter.type()),
                        capability, request, context);
                if (result.error() == null) {
                    return result;
                }
                lastError = result;
            }
            if (!attempted) {
                return Query.QueryResult.failure(capability, false,
                        "当前组织未配置支持该能力的连接器: " + capability);
            }
            return lastError;
        }
        return Query.QueryResult.failure(capability, false, "没有可用的真实数据源: " + capability);
    }

    /**
     * 执行一次适配器查询并附加溯源：实际使用的实例（可为 null：Mock/无持久化行）、
     * 生效时间窗与是否由后端补齐、可公开查询描述、耗时与部分失败标记。
     * 只写入条件与元信息，绝不写入任何配置值或密钥。
     */
    private Query.QueryResult runWithProvenance(ConnectorAdapter adapter, Connector row, String capability,
                                                Query.QueryRequest request, ConnectorContext context) {
        long start = System.nanoTime();
        String retentionMessage = retentionExceededMessage(capability, request);
        Query.QueryResult result;
        if (retentionMessage != null) {
            result = Query.QueryResult.notObtained(adapter.type(), "retention_exceeded", retentionMessage);
        } else {
            try {
                result = adapter.execute(request, context);
            } catch (Exception e) {
                String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                result = Query.QueryResult.failure(adapter.type(), adapter.mock(), "执行失败: " + msg);
            }
        }
        long latencyMs = elapsedMs(start);

        // 适配器可能已给出部分失败原因（组合能力），保留它并补齐其余溯源字段
        Query.Provenance existing = result.provenance();
        boolean partial = existing != null && existing.partial();
        String partialReason = existing == null ? null : existing.partialReason();

        String query;
        try {
            query = adapter.describeQuery(request, context);
        } catch (Exception e) {
            query = "";
        }
        String timeRange = describeTimeRange(request);
        boolean defaulted = request != null && (request.start() == null || request.end() == null);

        java.util.Map<String, String> labelsApplied = context == null ? java.util.Map.of() : context.labels();
        Query.TimeWindow window = request == null ? null : request.timeWindow();
        String timeRangeSource = window == null ? Query.TimeWindow.SOURCE_DEFAULT : window.source();
        String requestedWindow = window == null ? null : window.requestedWindowText();
        String effectiveWindow = window == null ? null : window.effectiveWindowText();
        boolean windowClamped = window != null && window.clamped();
        String clampReason = window == null ? null : window.clampReason();
        Query.Provenance provenance = new Query.Provenance(
                adapter.type(),
                row == null ? null : row.getId(),
                row == null ? null : row.getName(),
                row == null ? null : envOf(row),
                query,
                timeRange,
                defaulted,
                latencyMs,
                partial,
                partialReason,
                LocalDateTime.now().toString(),
                labelsApplied,
                timeRangeSource,
                requestedWindow,
                effectiveWindow,
                windowClamped,
                clampReason,
                result.notObtained(),
                result.notObtainedReason());
        return result.withProvenance(provenance);
    }

    /**
     * 保留期校验：metrics.query 按 retention.metricsHours，logs.search/trace.query 按
     * retention.logsHours 校验生效窗口结束时间；alerts.query 与非时间能力不套用数据源保留期。
     * 超过保留期时返回可读说明，调用方据此跳过适配器取数。
     */
    private String retentionExceededMessage(String capability, Query.QueryRequest request) {
        int hours = retentionHours(capability);
        if (hours <= 0) {
            return null;
        }
        LocalDateTime end = effectiveWindowEnd(request);
        if (end == null) {
            return null;
        }
        if (end.isBefore(LocalDateTime.now().minusHours(hours))) {
            return "查询时间窗超出数据源保留期（保留最近 " + hours + " 小时）";
        }
        return null;
    }

    private int retentionHours(String capability) {
        if (Query.CAP_METRICS.equals(capability)) {
            return projectConfig == null ? 168 : projectConfig.retentionMetricsHours();
        }
        if (Query.CAP_LOGS.equals(capability) || Query.CAP_TRACE.equals(capability)) {
            return projectConfig == null ? 168 : projectConfig.retentionLogsHours();
        }
        return -1;
    }

    private static LocalDateTime effectiveWindowEnd(Query.QueryRequest request) {
        if (request == null) {
            return null;
        }
        if (request.timeWindow() != null && request.timeWindow().effectiveEnd() != null) {
            return request.timeWindow().effectiveEnd();
        }
        return request.end();
    }

    /** 规范化时间窗描述：两端齐全时给出闭区间，否则标注由后端补齐默认窗口。 */
    private static String describeTimeRange(Query.QueryRequest request) {
        if (request == null) {
            return null;
        }
        String start = request.start() == null ? null : request.start().toString();
        String end = request.end() == null ? null : request.end().toString();
        if (start == null && end == null) {
            return "默认窗口";
        }
        if (start == null || end == null) {
            return (start == null ? "(默认开始)" : start) + " ~ " + (end == null ? "(默认结束)" : end);
        }
        return start + " ~ " + end;
    }

    /** 预检试查：按指定目标路由执行一次示例查询，不改变持久化路由。 */
    public Query.QueryResult previewQuery(String capability, String routeSource, Query.QueryRequest request) {
        return previewQuery(capability, routeSource, request, com.ecut.agentops.auth.AuthContext.orgId());
    }

    @Transactional(readOnly = true)
    public Query.QueryResult previewQuery(String capability, String routeSource, Query.QueryRequest request, Long orgId) {
        Long targetOrg = orgId == null ? com.ecut.agentops.auth.AuthContext.DEFAULT_ORG_ID : orgId;
        String route = routingService.validateTarget(targetOrg, capability, routeSource);
        return executeRoute(capability, route, request, targetOrg);
    }

    /**
     * 路由切换预检：解析目标连接器并探活，使用同一示例请求对比当前路由与目标路由的试查摘要。
     * 全程只读，不修改 connector_route、connector 状态或配置。
     */
    public RoutePreflight preflightRoute(String capability, String source, Query.QueryRequest sample) {
        return preflightRoute(com.ecut.agentops.auth.AuthContext.orgId(), capability, source, sample);
    }

    @Transactional(readOnly = true)
    public RoutePreflight preflightRoute(Long orgId, String capability, String source, Query.QueryRequest sample) {
        Long targetOrg = orgId == null ? com.ecut.agentops.auth.AuthContext.DEFAULT_ORG_ID : orgId;
        String targetSource = routingService.validateTarget(targetOrg, capability, source);
        String currentSource = routingService.route(targetOrg, capability);
        Query.QueryRequest effective = normalizeSample(capability, sample);

        long start = System.nanoTime();
        Query.QueryResult currentResult = executeRoute(capability, currentSource, effective, targetOrg);
        long currentMs = elapsedMs(start);

        start = System.nanoTime();
        Query.QueryResult candidateResult = executeRoute(capability, targetSource, effective, targetOrg);
        long candidateMs = elapsedMs(start);

        PreflightTargetInfo info = resolvePreflightTarget(targetOrg, targetSource, candidateResult);
        ConnectorAdapter targetAdapter = info.adapter();
        ConnectorContext targetContext = info.context();
        boolean configured = targetAdapter != null && targetContext != null;
        PreflightTarget target;
        PreflightProbe probe;
        if (targetAdapter == null) {
            target = new PreflightTarget(targetSource, info.name(), "", "missing", false, false, null, null);
            probe = new PreflightProbe(false, "未找到目标适配器: " + targetSource, 0);
        } else {
            String status = info.row() != null ? info.row().getStatus()
                    : (targetAdapter.mock() ? Connector.STATUS_MOCK : "missing");
            Long connectorId = info.row() == null ? null : info.row().getId();
            target = new PreflightTarget(targetAdapter.type(), info.name(),
                    targetAdapter.provider(), status, targetAdapter.mock(), configured,
                    connectorId, info.environment());
            if (!configured) {
                probe = new PreflightProbe(false, "当前组织未配置连接器: " + targetAdapter.type(), 0);
            } else {
                ConnectorAdapter.ProbeResult raw = safeProbe(targetAdapter, targetContext);
                probe = new PreflightProbe(raw.available(), raw.error(), raw.elapsedMs());
            }
        }
        PreflightQuery current = digest(currentSource, currentResult, currentMs);
        PreflightQuery candidate = digest(targetSource, candidateResult, candidateMs);
        String blockingReason = null;
        if (!configured) {
            blockingReason = probe.error() == null ? "目标连接器未配置" : probe.error();
        } else if (!probe.available()) {
            blockingReason = "目标连接器探测失败: " + (probe.error() == null ? "未知原因" : probe.error());
        } else if (!candidate.ok()) {
            blockingReason = "试查失败: " + (candidate.error() == null ? "未知原因" : candidate.error());
        }
        return new RoutePreflight(capability, currentSource, targetSource, target, probe, current, candidate,
                new PreflightSample(effective.service(), effective.metric(), effective.limit()),
                blockingReason == null, blockingReason);
    }

    /** 解析预检目标：实例目标使用实例配置快照，适配器/auto 使用默认实例。 */
    private PreflightTargetInfo resolvePreflightTarget(Long orgId, String targetSource,
                                                       Query.QueryResult candidateResult) {
        if (targetSource != null && targetSource.startsWith(ConnectorRoutingService.INSTANCE_PREFIX)) {
            Long id = parseInstanceId(targetSource);
            Connector row = findInstance(orgId, id);
            if (row == null) {
                return new PreflightTargetInfo(null, null, null, targetSource, null);
            }
            String adapterType = adapterTypeOf(row);
            ConnectorAdapter adapter = registry.findOne(adapterType);
            if (adapter == null) {
                return new PreflightTargetInfo(null, row, null, row.getName(), envOf(row));
            }
            return new PreflightTargetInfo(adapter, row, toContext(row, adapterType),
                    row.getName(), envOf(row));
        }
        ConnectorAdapter adapter;
        if (!"auto".equals(targetSource)) {
            adapter = registry.findOne(targetSource);
        } else {
            adapter = candidateResult.source() == null ? null : registry.findOne(candidateResult.source());
        }
        if (adapter == null) {
            return new PreflightTargetInfo(null, null, null, targetSource, null);
        }
        Connector row = findByAdapterType(orgId, adapter.type());
        ConnectorContext context = contextFor(orgId, adapter);
        String name = row != null ? row.getName() : adapter.displayName();
        return new PreflightTargetInfo(adapter, row, context, name, row == null ? null : envOf(row));
    }

    private static Long parseInstanceId(String normalizedRoute) {
        if (normalizedRoute == null || !normalizedRoute.startsWith(ConnectorRoutingService.INSTANCE_PREFIX)) {
            return null;
        }
        String raw = normalizedRoute.substring(ConnectorRoutingService.INSTANCE_PREFIX.length());
        try {
            return Long.parseLong(raw);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String envOf(Connector c) {
        String env = trimToNull(c.getEnvironment());
        return env == null ? "default" : env;
    }

    private Query.QueryRequest normalizeSample(String capability, Query.QueryRequest sample) {
        String service = sample == null ? null : trimToNull(sample.service());
        if (service == null) {
            service = DEFAULT_SAMPLE_SERVICE;
        }
        String metric = sample == null ? null : trimToNull(sample.metric());
        if (Query.CAP_METRICS.equals(capability) && metric == null) {
            metric = DEFAULT_SAMPLE_METRIC;
        }
        List<String> keywords = new ArrayList<>();
        if (sample != null && sample.keywords() != null) {
            for (String k : sample.keywords()) {
                String t = trimToNull(k);
                if (t != null && !keywords.contains(t)) {
                    keywords.add(t);
                }
            }
        }
        int limit = sample == null || sample.limit() == null ? DEFAULT_SAMPLE_LIMIT : sample.limit();
        limit = Math.max(1, Math.min(limit, MAX_SAMPLE_LIMIT));
        return new Query.QueryRequest(service, metric, keywords, null, null, limit, null, null);
    }

    private ConnectorAdapter.ProbeResult safeProbe(ConnectorAdapter adapter, ConnectorContext context) {
        long start = System.nanoTime();
        try {
            ConnectorAdapter.ProbeResult result = adapter.probe(context);
            if (result != null) {
                return result;
            }
            return ConnectorAdapter.ProbeResult.failed("探活未返回结果", elapsedMs(start));
        } catch (Exception e) {
            String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            return ConnectorAdapter.ProbeResult.failed(msg, elapsedMs(start));
        }
    }

    private static PreflightQuery digest(String routeSource, Query.QueryResult result, long durationMs) {
        long items = sizeOf(result.series()) + sizeOf(result.logs()) + sizeOf(result.traces())
                + sizeOf(result.serviceStates()) + sizeOf(result.deployments())
                + sizeOf(result.alerts())
                + (result.topology() == null ? 0 : sizeOf(result.topology().nodes()));
        if (result.topology() != null) {
            items += sizeOf(result.topology().edges());
        }
        // 显式路由失败时 QueryResult.failure 的 source 是能力名，预检展示改用目标路由名
        String source = result.source();
        if (result.error() != null && routeSource != null && !"auto".equalsIgnoreCase(routeSource)) {
            source = routeSource;
        }
        return new PreflightQuery(routeSource, source, result.mock(), result.error() == null,
                result.error(), items, result.matchCount(), result.truncated(), durationMs,
                result.provenance());
    }

    private static long sizeOf(List<?> list) {
        return list == null ? 0 : list.size();
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static long elapsedMs(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000L;
    }

    /** 暴露路由服务给控制器做运行时切换演示。 */
    public ConnectorRoutingService routing() {
        return routingService;
    }

    /** 适配器类型：优先显式列，旧数据回退按内置清单名称反查。 */
    String adapterTypeOf(Connector c) {
        String explicit = trimToNull(c.getAdapterType());
        if (explicit != null) {
            return explicit.toLowerCase(Locale.ROOT);
        }
        for (BuiltinConnectors.Definition def : builtinConnectors.definitions()) {
            if (def.name().equals(c.getName())) {
                return def.adapterType();
            }
        }
        return c.getProvider() == null ? "" : c.getProvider().toLowerCase(Locale.ROOT);
    }

    ConnectorView toView(Connector c) {
        String adapterType = adapterTypeOf(c);
        ConnectorAdapter adapter = registry.findOne(adapterType);
        ConnectorView view = new ConnectorView();
        view.setId(c.getId());
        view.setName(c.getName());
        view.setCategory(c.getCategory());
        view.setProvider(c.getProvider());
        view.setStatus(c.getStatus());
        view.setDescription(adapter == null ? "" : adapter.description());
        view.setAdapterType(adapterType);
        view.setEnvironment(envOf(c));
        view.setCapabilities(adapter == null ? List.of() : List.copyOf(adapter.capabilities()));
        view.setConfigSchema(ConnectorConfigSchemas.forAdapterType(view.getAdapterType()));
        view.setConfig(maskConfig(c.getConfig()));
        view.setCreatedAt(c.getCreatedAt() == null ? null : c.getCreatedAt().toString());
        view.setUpdatedAt(c.getUpdatedAt() == null ? null : c.getUpdatedAt().toString());
        return view;
    }

    /** 配置脱敏：密钥字段值替换为掩码。 */
    public String maskConfig(String configJson) {
        if (configJson == null || configJson.isBlank()) {
            return configJson;
        }
        try {
            var node = objectMapper.readTree(configJson);
            if (!node.isObject()) {
                return configJson;
            }
            Map<String, Object> out = new LinkedHashMap<>();
            node.fields().forEachRemaining(e -> {
                if (SECRET_KEY.matcher(e.getKey()).matches()) {
                    out.put(e.getKey(), MASK);
                } else {
                    out.put(e.getKey(), e.getValue().isTextual() ? e.getValue().asText() : e.getValue().toString());
                }
            });
            return objectMapper.writeValueAsString(out);
        } catch (Exception e) {
            return configJson;
        }
    }

    /** 保存时：值为掩码的字段保留库中原值。 */
    String mergeMasked(String oldJson, String newJson) {
        try {
            var oldNode = oldJson == null || oldJson.isBlank()
                    ? objectMapper.createObjectNode() : objectMapper.readTree(oldJson);
            var newNode = objectMapper.readTree(newJson);
            if (!oldNode.isObject() || !newNode.isObject()) {
                return newJson;
            }
            var merged = objectMapper.createObjectNode();
            newNode.fields().forEachRemaining(e -> {
                String key = e.getKey();
                String value = e.getValue().isTextual() ? e.getValue().asText() : e.getValue().toString();
                if (MASK.equals(value) && oldNode.has(key)) {
                    merged.set(key, oldNode.get(key));
                } else {
                    merged.set(key, e.getValue());
                }
            });
            return merged.toString();
        } catch (Exception e) {
            throw new BusinessException(ErrorCode.VALIDATION_BAD_REQUEST, "配置合并失败: " + e.getMessage());
        }
    }

    /** 内置连接器配置补齐：只填缺失键，不覆盖已有键。 */
    String mergeMissingConfig(String existingJson, String defaultJson) {
        if (existingJson == null || existingJson.isBlank()) {
            return defaultJson;
        }
        try {
            JsonNode existing = objectMapper.readTree(existingJson);
            JsonNode defaults = objectMapper.readTree(defaultJson == null ? "{}" : defaultJson);
            if (!(existing instanceof com.fasterxml.jackson.databind.node.ObjectNode) || !defaults.isObject()) {
                return existingJson;
            }
            var merged = (com.fasterxml.jackson.databind.node.ObjectNode) existing.deepCopy();
            defaults.fields().forEachRemaining(e -> {
                JsonNode cur = merged.get(e.getKey());
                if (cur == null || cur.isNull() || (cur.isTextual() && cur.asText().isBlank())) {
                    merged.set(e.getKey(), e.getValue());
                }
            });
            return merged.toString();
        } catch (Exception e) {
            return existingJson;
        }
    }

    private String toJson(Map<String, Object> cfg, String fallback) {
        try {
            return objectMapper.writeValueAsString(cfg);
        } catch (Exception e) {
            return fallback;
        }
    }

    /** 连接器视图。 */
    public static class ConnectorView {
        private Long id;
        private String name;
        private String category;
        private String provider;
        private String status;
        private String description;
        private String adapterType;
        private String environment;
        private List<String> capabilities;
        private String config;
        private String createdAt;
        private String updatedAt;
        private String probeError;
        private long probeElapsedMs;
        private List<ConnectorConfigField> configSchema;

        public Long getId() { return id; }
        public void setId(Long id) { this.id = id; }
        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public String getCategory() { return category; }
        public void setCategory(String category) { this.category = category; }
        public String getProvider() { return provider; }
        public void setProvider(String provider) { this.provider = provider; }
        public String getStatus() { return status; }
        public void setStatus(String status) { this.status = status; }
        public String getDescription() { return description; }
        public void setDescription(String description) { this.description = description; }
        public String getAdapterType() { return adapterType; }
        public void setAdapterType(String adapterType) { this.adapterType = adapterType; }
        public String getEnvironment() { return environment; }
        public void setEnvironment(String environment) { this.environment = environment; }
        public List<String> getCapabilities() { return capabilities; }
        public void setCapabilities(List<String> capabilities) { this.capabilities = capabilities; }
        public String getConfig() { return config; }
        public void setConfig(String config) { this.config = config; }
        public String getCreatedAt() { return createdAt; }
        public void setCreatedAt(String createdAt) { this.createdAt = createdAt; }
        public String getUpdatedAt() { return updatedAt; }
        public void setUpdatedAt(String updatedAt) { this.updatedAt = updatedAt; }
        public String getProbeError() { return probeError; }
        public void setProbeError(String probeError) { this.probeError = probeError; }
        public long getProbeElapsedMs() { return probeElapsedMs; }
        public void setProbeElapsedMs(long probeElapsedMs) { this.probeElapsedMs = probeElapsedMs; }
        public List<ConnectorConfigField> getConfigSchema() { return configSchema; }
        public void setConfigSchema(List<ConnectorConfigField> configSchema) { this.configSchema = configSchema; }
    }
}
