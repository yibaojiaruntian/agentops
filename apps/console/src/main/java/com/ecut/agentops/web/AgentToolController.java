package com.ecut.agentops.web;

import com.ecut.agentops.config.ProjectConfig;
import com.ecut.agentops.connector.ConnectorService;
import com.ecut.agentops.connector.Query;
import com.ecut.agentops.model.Incident;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Agent 工具网关：把 Python 工具调用映射到 M2 的连接器能力查询。
 *
 * <p>工具名 → 连接器能力：query_metrics → metrics.query；query_logs → logs.search；
 * get_trace → trace.query；get_service_state → service.state；get_deploy_history → deploy.history。
 * 返回结果原样保留连接器的 mock 标注。
 */
@RestController
@RequestMapping("/api/agent/tools")
public class AgentToolController {

    /** 工具名 → 连接器能力标识。 */
    private static final Map<String, String> TOOL_CAPABILITY = Map.ofEntries(
            Map.entry("query_metrics", Query.CAP_METRICS),
            Map.entry("query_logs", Query.CAP_LOGS),
            Map.entry("get_trace", Query.CAP_TRACE),
            Map.entry("get_service_state", Query.CAP_SERVICE_STATE),
            Map.entry("get_deploy_history", Query.CAP_DEPLOY_HISTORY),
            Map.entry("query_alerts", Query.CAP_ALERTS),
            Map.entry("get_topology", Query.CAP_TOPOLOGY)
    );

    /** 可注入事故时间窗的能力；其余能力不注入事故窗口。 */
    private static final Set<String> TIME_CAPABILITIES = Set.of(
            Query.CAP_METRICS, Query.CAP_LOGS, Query.CAP_TRACE, Query.CAP_ALERTS,
            Query.CAP_SERVICE_STATE);

    private final ConnectorService connectorService;
    private final com.ecut.agentops.service.IncidentService incidentService;
    private final ProjectConfig projectConfig;

    /** 兼容测试与旧调用点：时间窗配置取默认值。 */
    public AgentToolController(ConnectorService connectorService,
                               com.ecut.agentops.service.IncidentService incidentService) {
        this(connectorService, incidentService, null);
    }

    @Autowired
    public AgentToolController(ConnectorService connectorService,
                               com.ecut.agentops.service.IncidentService incidentService,
                               ProjectConfig projectConfig) {
        this.connectorService = connectorService;
        this.incidentService = incidentService;
        this.projectConfig = projectConfig;
    }

    public record ToolRequest(String service, String metric, List<String> keywords,
                              String start, String end, Integer limit, String traceId) {
    }

    @PostMapping("/{tool}")
    public ApiResponse<Map<String, Object>> call(@PathVariable String tool,
                                                  @RequestBody(required = false) ToolRequest req,
                                                  @RequestHeader(value = "X-Incident-Id", required = false)
                                                  String incidentIdRaw) {
        String capability = TOOL_CAPABILITY.get(tool);
        if (capability == null) {
            throw new IllegalArgumentException("未知工具: " + tool);
        }
        Long incidentId = parseIncidentId(incidentIdRaw);
        Incident incident = loadIncident(incidentId);
        Long orgId = incident == null
                ? com.ecut.agentops.auth.AuthContext.orgId()
                : (incident.getOrgId() == null
                    ? com.ecut.agentops.auth.AuthContext.DEFAULT_ORG_ID : incident.getOrgId());
        LocalDateTime start = parseTime(req == null ? null : req.start(), "start");
        LocalDateTime end = parseTime(req == null ? null : req.end(), "end");
        TimeParsing.validateRange(start, end);
        Query.TimeWindow window = resolveTimeWindow(capability, start, end, incident);
        Query.QueryRequest request = new Query.QueryRequest(
                req == null ? null : req.service(),
                req == null ? null : req.metric(),
                req == null || req.keywords() == null ? List.of() : req.keywords(),
                window.effectiveStart(),
                window.effectiveEnd(),
                req == null ? null : req.limit(),
                req == null ? null : req.traceId(),
                incidentId,
                window);
        Query.QueryResult result = connectorService.query(capability, request, orgId);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("tool", tool);
        m.put("capability", capability);
        m.put("source", result.source());
        m.put("mock", result.mock());
        m.put("series", result.series());
        m.put("logs", result.logs());
        m.put("traces", result.traces());
        m.put("serviceStates", result.serviceStates());
        m.put("deployments", result.deployments());
        m.put("matchCount", result.matchCount());
        m.put("truncated", result.truncated());
        m.put("alerts", result.alerts());
        m.put("topology", result.topology());
        m.put("provenance", result.provenance());
        m.put("notObtained", result.notObtained());
        if (result.notObtainedReason() != null) {
            m.put("notObtainedReason", result.notObtainedReason());
        }
        if (result.middleware() != null) {
            m.put("middleware", result.middleware());
        }
        if (result.host() != null) {
            m.put("host", result.host());
        }
        if (result.error() != null) {
            m.put("error", result.error());
        }
        return ApiResponse.ok(m);
    }

    /** 携带事故标识时加载事故；不存在返回可读错误。 */
    private Incident loadIncident(Long incidentId) {
        if (incidentId == null) {
            return null;
        }
        Incident incident = incidentService.findAnyById(incidentId);
        if (incident == null) {
            throw new NotFoundException("事故不存在: " + incidentId);
        }
        return incident;
    }

    /**
     * 解析时间窗：模型显式 start/end 优先（model）；缺失时仅对时间序列能力按事故窗口注入
     * （incident，结束时间受 started_at + maxWindow 截断并标注 clampReason）；其余记为 default。
     */
    private Query.TimeWindow resolveTimeWindow(String capability, LocalDateTime start, LocalDateTime end,
                                               Incident incident) {
        if (start != null || end != null) {
            return Query.TimeWindow.ofModel(start, end);
        }
        if (incident != null && TIME_CAPABILITIES.contains(capability) && incident.getStartedAt() != null) {
            int pre = projectConfig == null ? 60 : projectConfig.timeWindowPreMarginSeconds();
            int post = projectConfig == null ? 60 : projectConfig.timeWindowPostMarginSeconds();
            int maxWindow = projectConfig == null ? 600 : projectConfig.timeWindowMaxWindowSeconds();
            LocalDateTime startedAt = incident.getStartedAt();
            LocalDateTime requestedStart = startedAt.minusSeconds(pre);
            LocalDateTime anchorEnd = incident.getResolvedAt() != null
                    ? incident.getResolvedAt() : LocalDateTime.now();
            LocalDateTime requestedEnd = anchorEnd.plusSeconds(post);
            LocalDateTime maxEnd = startedAt.plusSeconds(maxWindow);
            boolean clamped = anchorEnd.isAfter(maxEnd);
            LocalDateTime effectiveEnd = clamped ? maxEnd.plusSeconds(post) : requestedEnd;
            return Query.TimeWindow.ofIncident(requestedStart, requestedEnd,
                    requestedStart, effectiveEnd, clamped,
                    clamped ? Query.TimeWindow.CLAMP_MAX_WINDOW : null);
        }
        return Query.TimeWindow.ofDefault(null, null);
    }

    private Long parseIncidentId(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            long id = Long.parseLong(raw.trim());
            if (id <= 0) {
                throw new NumberFormatException("non-positive");
            }
            return id;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("非法事故标识: X-Incident-Id=" + raw);
        }
    }

    private LocalDateTime parseTime(String raw, String field) {
        return TimeParsing.parseTime(raw, field);
    }
}