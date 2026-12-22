package com.ecut.agentops.web;

import com.ecut.agentops.connector.ConnectorService;
import com.ecut.agentops.connector.Query;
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

    private final ConnectorService connectorService;
    private final com.ecut.agentops.service.IncidentService incidentService;

    public AgentToolController(ConnectorService connectorService,
                               com.ecut.agentops.service.IncidentService incidentService) {
        this.connectorService = connectorService;
        this.incidentService = incidentService;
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
        Query.QueryRequest request = new Query.QueryRequest(
                req == null ? null : req.service(),
                req == null ? null : req.metric(),
                req == null || req.keywords() == null ? List.of() : req.keywords(),
                parseTime(req == null ? null : req.start(), "start"),
                parseTime(req == null ? null : req.end(), "end"),
                req == null ? null : req.limit(),
                req == null ? null : req.traceId(),
                parseIncidentId(incidentIdRaw));
        Long orgId = resolveOrgId(request.incidentId());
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
        if (result.error() != null) {
            m.put("error", result.error());
        }
        return ApiResponse.ok(m);
    }

    /** 事故所属组织；携带事故标识时必须按事故组织解析，不存在则返回可读错误。 */
    private Long resolveOrgId(Long incidentId) {
        if (incidentId == null) {
            return com.ecut.agentops.auth.AuthContext.orgId();
        }
        com.ecut.agentops.model.Incident incident = incidentService.findAnyById(incidentId);
        if (incident == null) {
            throw new NotFoundException("事故不存在: " + incidentId);
        }
        return incident.getOrgId() == null
                ? com.ecut.agentops.auth.AuthContext.DEFAULT_ORG_ID : incident.getOrgId();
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
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return LocalDateTime.parse(raw.trim().replace(" ", "T"));
        } catch (Exception e) {
            throw new IllegalArgumentException("非法时间格式: " + field + "=" + raw);
        }
    }
}