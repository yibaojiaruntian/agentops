package com.ecut.agentops.web;

import com.ecut.agentops.connector.ConnectorRoutingService;
import com.ecut.agentops.auth.RequireRole;
import com.ecut.agentops.connector.ConnectorService;
import com.ecut.agentops.connector.Query;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 连接器接口。
 */
@RestController
@RequestMapping("/api/connectors")
public class ConnectorController {

    private final ConnectorService connectorService;

    public ConnectorController(ConnectorService connectorService) {
        this.connectorService = connectorService;
    }

    /** 配置保存请求。 */
    public record ConfigRequest(String config) {
    }

    /** 创建连接器实例请求。 */
    public record CreateRequest(String name, String adapterType, String environment, String config) {
    }

    /** 查询请求。 */
    public record DataQueryRequest(String service, String metric, List<String> keywords,
                                   String start, String end, Integer limit) {
    }

    /** 路由切换预检请求：示例字段均可选，后端补齐受控默认值。 */
    public record RoutePreflightRequest(String capability, String source, String service, String metric,
                                        List<String> keywords, Integer limit) {
    }

    @GetMapping
    public ApiResponse<List<ConnectorService.ConnectorView>> list() {
        return ApiResponse.ok(connectorService.list());
    }

    /** 创建连接器实例（同适配器类型可多实例，名称在当前组织内唯一）。 */
    @RequireRole({"admin"})
    @PostMapping
    public ApiResponse<ConnectorService.ConnectorView> create(@RequestBody CreateRequest req) {
        if (req == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        if (req.name() == null || req.name().isBlank()) {
            throw new IllegalArgumentException("连接器名称不能为空");
        }
        if (req.adapterType() == null || req.adapterType().isBlank()) {
            throw new IllegalArgumentException("缺少适配器类型");
        }
        return ApiResponse.ok(connectorService.createInstance(req.name(), req.adapterType(),
                req.environment(), req.config()));
    }

    @GetMapping("/{id}")
    public ApiResponse<ConnectorService.ConnectorView> detail(@PathVariable Long id) {
        return ApiResponse.ok(connectorService.detail(id));
    }

    @RequireRole({"admin"})
    @PutMapping("/{id}/config")
    public ApiResponse<ConnectorService.ConnectorView> saveConfig(@PathVariable Long id,
                                                                  @RequestBody ConfigRequest req) {
        if (req == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        return ApiResponse.ok(connectorService.saveConfig(id, req.config()));
    }

    @RequireRole({"admin"})
    @PostMapping("/{id}/connect")
    public ApiResponse<ConnectorService.ConnectorView> connect(@PathVariable Long id) {
        return ApiResponse.ok(connectorService.connect(id));
    }

    @RequireRole({"admin"})
    @PostMapping("/{id}/disconnect")
    public ApiResponse<ConnectorService.ConnectorView> disconnect(@PathVariable Long id) {
        return ApiResponse.ok(connectorService.disconnect(id));
    }

    /** 当前数据源路由与可选适配器。 */
    @GetMapping("/routes")
    public ApiResponse<ConnectorRoutingService.RoutesView> routes() {
        return ApiResponse.ok(connectorService.routing().view(com.ecut.agentops.auth.AuthContext.orgId()));
    }

    /** 运行时切换数据源路由（适配器类型或 auto）；非法输入 40001。 */
    @RequireRole({"admin"})
    @PutMapping("/routes")
    public ApiResponse<ConnectorRoutingService.RoutesView> updateRoutes(
            @RequestBody Map<String, String> routes) {
        try {
            return ApiResponse.ok(connectorService.routing().update(com.ecut.agentops.auth.AuthContext.orgId(), routes));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(e.getMessage());
        }
    }

    /**
     * 路由切换预检：只读探测目标并对比当前/目标试查结果，不修改路由或连接器状态。
     * 非法能力/适配器返回 40001；仅管理员可调用。
     */
    @RequireRole({"admin"})
    @PostMapping("/routes/preflight")
    public ApiResponse<ConnectorService.RoutePreflight> preflightRoutes(@RequestBody RoutePreflightRequest req) {
        if (req == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        if (req.capability() == null || req.capability().isBlank()) {
            throw new IllegalArgumentException("缺少能力");
        }
        if (req.source() == null || req.source().isBlank()) {
            throw new IllegalArgumentException("缺少目标数据源");
        }
        Query.QueryRequest sample = new Query.QueryRequest(req.service(), req.metric(), req.keywords(),
                null, null, req.limit(), null, null);
        return ApiResponse.ok(connectorService.preflightRoute(req.capability(), req.source(), sample));
    }

    /** 指标查询。 */
    @PostMapping("/metrics/query")
    public ApiResponse<Map<String, Object>> queryMetrics(@RequestBody DataQueryRequest req) {
        return ApiResponse.ok(toMap(connectorService.query(Query.CAP_METRICS, toRequest(req, true))));
    }

    /** 日志检索。 */
    @PostMapping("/logs/search")
    public ApiResponse<Map<String, Object>> searchLogs(@RequestBody DataQueryRequest req) {
        return ApiResponse.ok(toMap(connectorService.query(Query.CAP_LOGS, toRequest(req, false))));
    }

    private Query.QueryRequest toRequest(DataQueryRequest req, boolean requireMetric) {
        if (req == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        if (requireMetric && (req.metric() == null || req.metric().isBlank())) {
            throw new IllegalArgumentException("缺少指标名");
        }
        LocalDateTime start = parseTime(req.start(), "start");
        LocalDateTime end = parseTime(req.end(), "end");
        if (start != null && end != null && end.isBefore(start)) {
            throw new IllegalArgumentException("结束时间早于开始时间");
        }
        return new Query.QueryRequest(req.service(), req.metric(), req.keywords(), start, end, req.limit());
    }

    private LocalDateTime parseTime(String raw, String field) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return LocalDateTime.parse(raw.trim().replace(" ", "T"));
        } catch (Exception e) {
            throw new IllegalArgumentException("非法时间格式: " + field + "=" + raw);
        }
    }

    private Map<String, Object> toMap(Query.QueryResult r) {
        Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("source", r.source());
        m.put("mock", r.mock());
        m.put("series", r.series());
        m.put("logs", r.logs());
        m.put("traces", r.traces());
        m.put("serviceStates", r.serviceStates());
        m.put("deployments", r.deployments());
        m.put("matchCount", r.matchCount());
        m.put("truncated", r.truncated());
        m.put("alerts", r.alerts());
        m.put("topology", r.topology());
        m.put("provenance", r.provenance());
        if (r.error() != null) {
            m.put("error", r.error());
        }
        return m;
    }
}
