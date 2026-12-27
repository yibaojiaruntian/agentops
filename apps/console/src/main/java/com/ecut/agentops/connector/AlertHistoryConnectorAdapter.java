package com.ecut.agentops.connector;

import com.ecut.agentops.mapper.AlertMapper;
import com.ecut.agentops.model.AlertClusterRow;
import com.ecut.agentops.service.AlertPayloadParser;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 告警历史适配器（真实源）：读取控制面本地 alert 表（由 Alertmanager Webhook 写入）。
 * 按服务名与时间窗过滤，返回活动告警条目；不伪造数据——无告警时返回空列表而非占位条目。
 */
@Component
public class AlertHistoryConnectorAdapter implements ConnectorAdapter {

    public static final String TYPE = "alert-history";
    public static final String PROVIDER = "AlertHistory";

    /** 解析 raw_payload 用；只读反序列化，可在并发请求间共享。 */
    private static final ObjectMapper JSON = new ObjectMapper();

    private final AlertMapper alertMapper;

    public AlertHistoryConnectorAdapter(AlertMapper alertMapper) {
        this.alertMapper = alertMapper;
    }

    @Override public String type() { return TYPE; }
    @Override public String provider() { return PROVIDER; }
    @Override public String category() { return com.ecut.agentops.model.Connector.CATEGORY_INCIDENT; }
    @Override public String displayName() { return "告警历史"; }
    @Override public String description() {
        return "读取控制面本地 alert 表（Alertmanager Webhook 写入），按服务与时间窗返回活动告警";
    }
    @Override public java.util.Set<String> capabilities() { return java.util.Set.of(Query.CAP_ALERTS); }
    @Override public boolean mock() { return false; }
    @Override public int priority() { return 50; }

    @Override
    public ProbeResult probe(ConnectorContext context) {
        long start = System.currentTimeMillis();
        try {
            alertMapper.count();
            return ProbeResult.ok(System.currentTimeMillis() - start);
        } catch (Exception e) {
            return ProbeResult.failed(e.getMessage(), System.currentTimeMillis() - start);
        }
    }

    @Override
    public String describeQuery(Query.QueryRequest request, ConnectorContext context) {
        String service = request == null ? null : request.service();
        String window = describeWindow(request);
        return "alert 表" + (service == null || service.isBlank() ? "（全部服务）" : "（service=" + service + "）")
                + window;
    }

    @Override
    public Query.QueryResult execute(Query.QueryRequest request, ConnectorContext context) {
        try {
            LocalDateTime now = LocalDateTime.now();
            LocalDateTime from = request != null && request.start() != null ? request.start() : now.minusHours(1);
            LocalDateTime to = request != null && request.end() != null ? request.end() : now;
            String service = request == null ? null : request.service();
            int limit = request == null ? Query.DEFAULT_LIMIT : request.effectiveLimit(Query.DEFAULT_LIMIT);

            Long orgId = context == null || context.orgId() == null
                    ? com.ecut.agentops.auth.AuthContext.DEFAULT_ORG_ID
                    : context.orgId();
            List<AlertClusterRow> rows = alertMapper.selectCluster(orgId, from, to);
            List<Query.AlertItem> matched = new ArrayList<>();
            Long incidentId = request == null ? null : request.incidentId();
            for (AlertClusterRow row : rows) {
                if (service != null && !service.isBlank() && !service.equals(row.getServiceName())) {
                    continue;
                }
                // 事故上下文查询只返回本事故关联的告警，避免证据引用其他事故的 alert id
                if (incidentId != null && !incidentId.equals(row.getIncidentId())) {
                    continue;
                }
                matched.add(toAlertItem(row));
            }
            boolean truncated = matched.size() > limit;
            List<Query.AlertItem> alerts = truncated
                    ? new ArrayList<>(matched.subList(0, limit))
                    : matched;
            Query.QueryResult base = Query.QueryResult.ofAlerts(TYPE, alerts, false);
            if (!truncated) {
                return base;
            }
            return new Query.QueryResult(base.source(), base.mock(), base.series(), base.logs(), base.traces(),
                    base.serviceStates(), base.deployments(), base.matchCount(), true, base.error(),
                    base.alerts(), base.topology(), base.provenance());
        } catch (Exception e) {
            return Query.QueryResult.failure(TYPE, false, "查询告警历史失败: " + e.getMessage());
        }
    }

    private Query.AlertItem toAlertItem(AlertClusterRow row) {
        AlertPayloadParser.NormalizedAlert parsed = parseAlert(row);
        Map<String, String> labels = new LinkedHashMap<>();
        if (parsed != null) {
            labels.putAll(parsed.labels());
        }
        if (row.getServiceName() != null) {
            labels.put("service", row.getServiceName());
        }
        if (row.getIncidentId() != null) {
            labels.put("incidentId", String.valueOf(row.getIncidentId()));
        }
        String startsAt = parsed != null && parsed.startsAt() != null
                ? parsed.startsAt().toString()
                : (row.getReceivedAt() == null ? null : row.getReceivedAt().toString());
        String summary = parsed != null && parsed.summary() != null && !parsed.summary().isBlank()
                ? parsed.summary()
                : row.getRawPayload();
        return new Query.AlertItem(
                row.getRawPayload() == null ? "alert-" + row.getId() : "alert-" + row.getId(),
                row.getAlertName(),
                row.getServiceName(),
                parsed == null ? null : parsed.severity(),
                row.getStatus(),
                startsAt,
                summary,
                labels,
                parsed == null ? null : parsed.labels().get("rule"),
                parsed == null ? null : parsed.metric(),
                parsed == null ? null : parsed.value(),
                parsed == null ? null : parsed.threshold(),
                parsed == null ? null : parsed.scale(),
                parsed != null && parsed.endsAt() != null ? parsed.endsAt().toString() : null);
    }

    /**
     * 从 raw_payload 解析单条告警：Alertmanager 聚合载荷含多条 alert 时，先按
     * alertName + service + status 匹配，再按 alertName + service 匹配，最后取第一条。
     * 解析失败或缺少标识时返回 null，调用方回退旧字段行为且不抛错。
     */
    private AlertPayloadParser.NormalizedAlert parseAlert(AlertClusterRow row) {
        String raw = row.getRawPayload();
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            Map<String, Object> payload = JSON.readValue(raw, new TypeReference<Map<String, Object>>() { });
            List<AlertPayloadParser.NormalizedAlert> alerts =
                    AlertPayloadParser.parse(payload, raw, "Alertmanager");
            if (alerts.isEmpty()) {
                return null;
            }
            for (AlertPayloadParser.NormalizedAlert a : alerts) {
                if (matches(a, row) && Objects.equals(a.status(), row.getStatus())) {
                    return a;
                }
            }
            for (AlertPayloadParser.NormalizedAlert a : alerts) {
                if (matches(a, row)) {
                    return a;
                }
            }
            return alerts.get(0);
        } catch (Exception e) {
            return null;
        }
    }

    private static boolean matches(AlertPayloadParser.NormalizedAlert a, AlertClusterRow row) {
        if (row.getAlertName() != null && !row.getAlertName().equals(a.alertName())) {
            return false;
        }
        return row.getServiceName() == null || row.getServiceName().equals(a.serviceName());
    }

    private String describeWindow(Query.QueryRequest request) {
        if (request == null || (request.start() == null && request.end() == null)) {
            return "（默认最近 1 小时）";
        }
        return "（" + (request.start() == null ? "最早" : request.start()) + " ~ "
                + (request.end() == null ? "现在" : request.end()) + "）";
    }
}
