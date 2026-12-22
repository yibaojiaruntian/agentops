package com.ecut.agentops.connector;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 数据源查询的统一入参与返回结构：能力标识、载荷与溯源。
 */
public final class Query {

    /** 能力标识。 */
    public static final String CAP_METRICS = "metrics.query";
    public static final String CAP_LOGS = "logs.search";
    public static final String CAP_TRACE = "trace.query";
    public static final String CAP_SERVICE_STATE = "service.state";
    public static final String CAP_DEPLOY_HISTORY = "deploy.history";
    /** 活动告警与告警规则查询（无真实源时由骨架适配器返回占位）。 */
    public static final String CAP_ALERTS = "alerts.query";
    /** 外部拓扑/服务目录查询（无真实源时由骨架适配器返回空拓扑）。 */
    public static final String CAP_TOPOLOGY = "service.topology";

    /** 全部能力（顺序用于展示）。 */
    public static final List<String> CAPABILITIES = List.of(
            CAP_METRICS, CAP_LOGS, CAP_TRACE, CAP_SERVICE_STATE, CAP_DEPLOY_HISTORY,
            CAP_ALERTS, CAP_TOPOLOGY);

    /** 单次查询默认上限。 */
    public static final int DEFAULT_LIMIT = 200;
    public static final int DEFAULT_METRIC_LIMIT = 1000;

    private Query() {
    }

    /** 查询请求。 */
    public record QueryRequest(
            String service,
            String metric,
            List<String> keywords,
            LocalDateTime start,
            LocalDateTime end,
            Integer limit,
            String traceId,
            Long incidentId
    ) {
        public QueryRequest {
            keywords = keywords == null ? List.of() : List.copyOf(keywords);
        }

        /** 兼容旧调用点：不带事故上下文的七参构造。 */
        public QueryRequest(String service, String metric, List<String> keywords,
                            LocalDateTime start, LocalDateTime end, Integer limit, String traceId) {
            this(service, metric, keywords, start, end, limit, traceId, null);
        }

        /** 兼容旧调用点：不带 traceId 与事故上下文的六参构造。 */
        public QueryRequest(String service, String metric, List<String> keywords,
                            LocalDateTime start, LocalDateTime end, Integer limit) {
            this(service, metric, keywords, start, end, limit, null, null);
        }

        public static QueryRequest of(String service, String metric) {
            return new QueryRequest(service, metric, List.of(), null, null, null, null, null);
        }

        public int effectiveLimit(int defaultLimit) {
            return limit == null || limit <= 0 ? defaultLimit : Math.min(limit, defaultLimit);
        }
    }

    /** 一条指标时序。 */
    public record Series(String metric, Map<String, String> labels, List<Point> points) {
    }

    /** 指标数据点。 */
    public record Point(long timestampEpochSecond, double value) {
    }

    /** 一条日志命中。 */
    public record LogHit(String service, String file, long lineNumber, String timestamp, String message) {
    }

    /** 调用链条目。 */
    public record TraceEntry(String traceId, String service, int spanCount, long durationMs, boolean hasError) {
    }

    /** 服务状态。 */
    public record ServiceState(String service, String status, Integer restartCount, Double cpuPercent,
                               Double memoryMb, boolean mock) {
    }

    /** 部署/配置变更条目。 */
    public record Deployment(String service, String version, String changedAt, String summary) {
    }

    /** 活动告警条目（告警源查询能力的载荷）。 */
    public record AlertItem(String fingerprint, String alertName, String service, String severity,
                            String status, String startsAt, String summary, Map<String, String> labels) {
        public AlertItem {
            labels = labelsOf(labels);
        }
    }

    /** 拓扑节点（外部拓扑/服务目录查询能力的载荷）。 */
    public record TopologyNode(String service, String kind, Map<String, String> labels) {
        public TopologyNode {
            labels = labelsOf(labels);
        }
    }

    /** 拓扑依赖边。 */
    public record TopologyEdge(String from, String to, String kind, Map<String, String> labels) {
        public TopologyEdge {
            labels = labelsOf(labels);
        }
    }

    /** 拓扑查询载荷。 */
    public record TopologyPayload(List<TopologyNode> nodes, List<TopologyEdge> edges, String source) {
        public TopologyPayload {
            nodes = nodes == null ? List.of() : List.copyOf(nodes);
            edges = edges == null ? List.of() : List.copyOf(edges);
        }

        public static TopologyPayload empty(String source) {
            return new TopologyPayload(List.of(), List.of(), source);
        }
    }

    /**
     * 查询溯源：这次取数实际用了哪个实例、下发了什么查询、时间窗与耗时、是否截断/部分失败。
     * 只含条件与元信息，绝不包含连接器配置值或密钥。
     */
    public record Provenance(
            String adapterType,
            Long connectorId,
            String connectorName,
            String environment,
            String query,
            String timeRange,
            boolean timeRangeDefaulted,
            long latencyMs,
            boolean partial,
            String partialReason,
            String fetchedAt,
            Map<String, String> labelsApplied
    ) {
        /** 兼容既有 11 参构造：实际应用标签为空。 */
        public Provenance(String adapterType, Long connectorId, String connectorName, String environment,
                          String query, String timeRange, boolean timeRangeDefaulted, long latencyMs,
                          boolean partial, String partialReason, String fetchedAt) {
            this(adapterType, connectorId, connectorName, environment, query, timeRange,
                    timeRangeDefaulted, latencyMs, partial, partialReason, fetchedAt, Map.of());
        }

        public Provenance {
            labelsApplied = labelsApplied == null ? Map.of() : Map.copyOf(labelsApplied);
        }

        /** 不输出配置值；查询描述本身由适配器保证不含配置。 */
        @Override
        public String toString() {
            return "Provenance{adapterType=" + adapterType
                    + ", connectorId=" + connectorId
                    + ", connectorName=" + connectorName
                    + ", environment=" + environment
                    + ", query=" + query
                    + ", timeRange=" + timeRange
                    + ", timeRangeDefaulted=" + timeRangeDefaulted
                    + ", latencyMs=" + latencyMs
                    + ", partial=" + partial
                    + ", partialReason=" + partialReason
                    + ", fetchedAt=" + fetchedAt
                    + ", labelsApplied=" + labelsApplied.keySet() + "}";
        }
    }

    /** 查询结果。 */
    public record QueryResult(
            String source,
            boolean mock,
            List<Series> series,
            List<LogHit> logs,
            List<TraceEntry> traces,
            List<ServiceState> serviceStates,
            List<Deployment> deployments,
            long matchCount,
            boolean truncated,
            String error,
            List<AlertItem> alerts,
            TopologyPayload topology,
            Provenance provenance
    ) {
        /** 兼容既有 10 参构造：新增载荷取空值、溯源为 null。 */
        public QueryResult(String source, boolean mock, List<Series> series, List<LogHit> logs,
                           List<TraceEntry> traces, List<ServiceState> serviceStates,
                           List<Deployment> deployments, long matchCount, boolean truncated, String error) {
            this(source, mock, series, logs, traces, serviceStates, deployments, matchCount,
                    truncated, error, List.of(), null, null);
        }

        public QueryResult {
            alerts = alerts == null ? List.of() : List.copyOf(alerts);
        }

        /** 附加溯源信息；保持其余字段不变。 */
        public QueryResult withProvenance(Provenance value) {
            return new QueryResult(source, mock, series, logs, traces, serviceStates, deployments,
                    matchCount, truncated, error, alerts, topology, value);
        }

        public static QueryResult empty(String source, boolean mock) {
            return new QueryResult(source, mock, List.of(), List.of(), List.of(), List.of(),
                    List.of(), 0, false, null);
        }

        public static QueryResult failure(String source, boolean mock, String error) {
            return new QueryResult(source, mock, List.of(), List.of(), List.of(), List.of(),
                    List.of(), 0, false, error);
        }

        public static QueryResult ofSeries(String source, List<Series> series, boolean truncated) {
            return new QueryResult(source, false, series, List.of(), List.of(), List.of(),
                    List.of(), series.size(), truncated, null);
        }

        public static QueryResult ofLogs(String source, List<LogHit> logs, long matchCount, boolean truncated) {
            return new QueryResult(source, false, List.of(), logs, List.of(), List.of(),
                    List.of(), matchCount, truncated, null);
        }

        public static QueryResult ofTraces(String source, List<TraceEntry> traces, boolean mock) {
            return new QueryResult(source, mock, List.of(), List.of(), traces, List.of(),
                    List.of(), traces.size(), false, null);
        }

        public static QueryResult ofServiceStates(String source, List<ServiceState> states, boolean mock) {
            return new QueryResult(source, mock, List.of(), List.of(), List.of(), states,
                    List.of(), states.size(), false, null);
        }

        public static QueryResult ofDeployments(String source, List<Deployment> deployments, boolean mock) {
            return new QueryResult(source, mock, List.of(), List.of(), List.of(), List.of(),
                    deployments, deployments.size(), false, null);
        }

        /** 活动告警查询结果。 */
        public static QueryResult ofAlerts(String source, List<AlertItem> alerts, boolean mock) {
            return new QueryResult(source, mock, List.of(), List.of(), List.of(), List.of(),
                    List.of(), alerts.size(), false, null, alerts, null, null);
        }

        /** 拓扑查询结果。 */
        public static QueryResult ofTopology(String source, TopologyPayload payload, boolean mock) {
            return new QueryResult(source, mock, List.of(), List.of(), List.of(), List.of(),
                    List.of(), payload == null ? 0 : payload.nodes().size(), false, null,
                    List.of(), payload, null);
        }

        /** 附加部分失败标记（保留既有载荷）。 */
        public QueryResult withPartial(Provenance value) {
            return withProvenance(value);
        }
    }

    /** 构造标签 Map 的小工具。 */
    public static Map<String, String> labelsOf(Map<String, String> src) {
        return src == null ? new LinkedHashMap<>() : new LinkedHashMap<>(src);
    }

    /** 构造列表的便捷方法。 */
    public static <T> List<T> listOf(T... items) {
        List<T> list = new ArrayList<>();
        for (T item : items) {
            list.add(item);
        }
        return list;
    }
}
