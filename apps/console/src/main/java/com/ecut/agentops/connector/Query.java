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

    /**
     * 时间窗元数据：来源（model/incident/default）、请求窗口与生效窗口（截断后）。
     * 仅作为查询元信息随请求传递，不包含任何配置值。
     */
    public record TimeWindow(
            String source,
            LocalDateTime requestedStart,
            LocalDateTime requestedEnd,
            LocalDateTime effectiveStart,
            LocalDateTime effectiveEnd,
            boolean clamped,
            String clampReason
    ) {
        public static final String SOURCE_MODEL = "model";
        public static final String SOURCE_INCIDENT = "incident";
        public static final String SOURCE_DEFAULT = "default";
        public static final String CLAMP_MAX_WINDOW = "max_window";

        public static TimeWindow ofModel(LocalDateTime start, LocalDateTime end) {
            return new TimeWindow(SOURCE_MODEL, start, end, start, end, false, null);
        }

        public static TimeWindow ofDefault(LocalDateTime start, LocalDateTime end) {
            return new TimeWindow(SOURCE_DEFAULT, start, end, start, end, false, null);
        }

        public static TimeWindow ofIncident(LocalDateTime requestedStart, LocalDateTime requestedEnd,
                                            LocalDateTime effectiveStart, LocalDateTime effectiveEnd,
                                            boolean clamped, String clampReason) {
            return new TimeWindow(SOURCE_INCIDENT, requestedStart, requestedEnd,
                    effectiveStart, effectiveEnd, clamped, clampReason);
        }

        public String requestedWindowText() {
            return windowText(requestedStart, requestedEnd);
        }

        public String effectiveWindowText() {
            return windowText(effectiveStart, effectiveEnd);
        }

        private static String windowText(LocalDateTime start, LocalDateTime end) {
            if (start == null && end == null) {
                return null;
            }
            return (start == null ? "(未指定)" : start.toString()) + " ~ "
                    + (end == null ? "(未指定)" : end.toString());
        }
    }

    /**
     * 查询请求。
     *
     * <p>rateWindow 非空时表示该指标是累计计数器，由数据源适配器计算窗口速率
     * （Prometheus 包装为 rate(选择器[窗口])）；其余适配器忽略该字段。
     */
    public record QueryRequest(
            String service,
            String metric,
            List<String> keywords,
            LocalDateTime start,
            LocalDateTime end,
            Integer limit,
            String traceId,
            Long incidentId,
            TimeWindow timeWindow,
            String rateWindow
    ) {
        public QueryRequest {
            keywords = keywords == null ? List.of() : List.copyOf(keywords);
            rateWindow = rateWindow == null || rateWindow.isBlank() ? null : rateWindow.trim();
        }

        /** 兼容旧调用点：不带 rate 窗口的九参构造。 */
        public QueryRequest(String service, String metric, List<String> keywords,
                            LocalDateTime start, LocalDateTime end, Integer limit,
                            String traceId, Long incidentId, TimeWindow timeWindow) {
            this(service, metric, keywords, start, end, limit, traceId, incidentId, timeWindow, null);
        }

        /** 兼容旧调用点：不带时间窗元数据的八参构造。 */
        public QueryRequest(String service, String metric, List<String> keywords,
                            LocalDateTime start, LocalDateTime end, Integer limit,
                            String traceId, Long incidentId) {
            this(service, metric, keywords, start, end, limit, traceId, incidentId, null);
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

    /** 调用链中的单个 span（逐 span 明细，用于自耗时与错误类型对照）。 */
    public record TraceSpan(String spanId, String parentSpanId, String service, String spanName,
                            Long durationMs, Long selfTimeMs, String errorType, Long startOffsetMs) {
    }

    /** 调用链条目（保留既有 5 字段，新增逐 span 明细）。 */
    public record TraceEntry(String traceId, String service, int spanCount, long durationMs, boolean hasError,
                             List<TraceSpan> spans) {
        public TraceEntry {
            spans = spans == null ? List.of() : List.copyOf(spans);
        }

        /** 兼容既有 5 参构造：逐 span 明细缺省为空。 */
        public TraceEntry(String traceId, String service, int spanCount, long durationMs, boolean hasError) {
            this(traceId, service, spanCount, durationMs, hasError, List.of());
        }
    }

    /**
     * 服务状态（含事故窗口峰值、跨服务基线、容器内存/shmem 与容器级 CPU 证据）。
     *
     * <p>CPU 主判据是容器级字段：containerCpuUsagePeakCores（cgroup 累计用量速率峰值）、
     * containerCpuQuotaCores（CPU 配额）、containerCpuSaturationPeakPercent（峰值/配额）、
     * containerCpuThrottledRatioPercent（CFS 节流周期占比）；JVM process_cpu_usage 字段
     * （cpuPercent/cpuWindowPeakPercent/cpuPeerMedianPeakPercent/cpuRelativeRatio）仅作辅助。
     */
    public record ServiceState(String service, String status, Integer restartCount, Double cpuPercent,
                               Double memoryMb, boolean mock,
                               Double cpuWindowPeakPercent, Double cpuPeerMedianPeakPercent,
                               Double cpuRelativeRatio, Double containerMemoryPeakMb,
                               Double containerShmemPeakMb, Double containerMemoryLimitMb,
                               Double containerCpuUsagePeakCores, Double containerCpuQuotaCores,
                               Double containerCpuSaturationPeakPercent,
                               Double containerCpuPeerMedianPeakCores,
                               Double containerCpuRelativeRatio,
                               Double containerCpuThrottledRatioPercent) {

        /** 兼容既有 12 参构造：容器 CPU 字段缺省。 */
        public ServiceState(String service, String status, Integer restartCount, Double cpuPercent,
                            Double memoryMb, boolean mock,
                            Double cpuWindowPeakPercent, Double cpuPeerMedianPeakPercent,
                            Double cpuRelativeRatio, Double containerMemoryPeakMb,
                            Double containerShmemPeakMb, Double containerMemoryLimitMb) {
            this(service, status, restartCount, cpuPercent, memoryMb, mock,
                    cpuWindowPeakPercent, cpuPeerMedianPeakPercent, cpuRelativeRatio,
                    containerMemoryPeakMb, containerShmemPeakMb, containerMemoryLimitMb,
                    null, null, null, null, null, null);
        }

        /** 兼容既有 6 参构造：新增故障证据字段缺省。 */
        public ServiceState(String service, String status, Integer restartCount, Double cpuPercent,
                            Double memoryMb, boolean mock) {
            this(service, status, restartCount, cpuPercent, memoryMb, mock,
                    null, null, null, null, null, null, null, null, null, null, null, null);
        }
    }

    /** 部署/配置变更条目。 */
    public record Deployment(String service, String version, String changedAt, String summary) {
    }

    /**
     * 活动告警条目（告警源查询能力的载荷）。
     * 结构化语义字段（rule/metric/value/threshold/scale/endsAt）来自告警原始载荷的解析，
     * 解析失败时可为 null，不影响既有 8 个字段。
     */
    public record AlertItem(String fingerprint, String alertName, String service, String severity,
                            String status, String startsAt, String summary, Map<String, String> labels,
                            String rule, String metric, Double value, Double threshold, Double scale,
                            String endsAt) {
        public AlertItem {
            labels = labelsOf(labels);
        }

        /** 兼容既有 8 参构造：结构化字段缺省。 */
        public AlertItem(String fingerprint, String alertName, String service, String severity,
                         String status, String startsAt, String summary, Map<String, String> labels) {
            this(fingerprint, alertName, service, severity, status, startsAt, summary, labels,
                    null, null, null, null, null, null);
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
            Map<String, String> labelsApplied,
            String timeRangeSource,
            String requestedWindow,
            String effectiveWindow,
            boolean windowClamped,
            String clampReason,
            boolean notObtained,
            String notObtainedReason
    ) {
        /** 兼容既有 11 参构造：标签为空、时间窗元数据缺省。 */
        public Provenance(String adapterType, Long connectorId, String connectorName, String environment,
                          String query, String timeRange, boolean timeRangeDefaulted, long latencyMs,
                          boolean partial, String partialReason, String fetchedAt) {
            this(adapterType, connectorId, connectorName, environment, query, timeRange,
                    timeRangeDefaulted, latencyMs, partial, partialReason, fetchedAt, Map.of(),
                    null, null, null, false, null, false, null);
        }

        /** 兼容既有 12 参构造：时间窗元数据缺省。 */
        public Provenance(String adapterType, Long connectorId, String connectorName, String environment,
                          String query, String timeRange, boolean timeRangeDefaulted, long latencyMs,
                          boolean partial, String partialReason, String fetchedAt,
                          Map<String, String> labelsApplied) {
            this(adapterType, connectorId, connectorName, environment, query, timeRange,
                    timeRangeDefaulted, latencyMs, partial, partialReason, fetchedAt, labelsApplied,
                    null, null, null, false, null, false, null);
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
                    + ", labelsApplied=" + labelsApplied.keySet()
                    + ", timeRangeSource=" + timeRangeSource
                    + ", requestedWindow=" + requestedWindow
                    + ", effectiveWindow=" + effectiveWindow
                    + ", windowClamped=" + windowClamped
                    + ", clampReason=" + clampReason
                    + ", notObtained=" + notObtained
                    + ", notObtainedReason=" + notObtainedReason + "}";
        }
    }

    /** RabbitMQ 队列快照（rabbitmqctl list_queues 的一行）。 */
    public record QueueState(String name, long ready, long unacknowledged, int consumers) {
    }

    /**
     * 中间件只读状态（当前为 RabbitMQ）：容器状态、应用是否运行、版本与队列快照。
     * 应用停止 / SSH 失败 / 队列查询失败时 notObtained=true 并给 reason
     * （app_stopped / ssh_failed / list_queues_failed），不以 0 或空列表冒充正常。
     */
    public record MiddlewareState(String service, String status, Boolean appRunning, String version,
                                  List<QueueState> queues, boolean notObtained, String reason, String error) {
        public MiddlewareState {
            queues = queues == null ? List.of() : List.copyOf(queues);
        }
    }

    /**
     * 宿主只读状态（无 node_exporter，经 SSH 读取 /proc/loadavg、/proc/stat 差分、/proc/meminfo、nproc）。
     * SSH 或解析失败时 notObtained=true 并给 reason（ssh_failed / parse_failed），不伪造 0。
     */
    public record HostState(Double load1, Double load5, Double load15, Integer cpuCores,
                            Double cpuPercent, Long memTotalMb, Long memAvailableMb,
                            Long swapTotalMb, Long swapUsedMb,
                            boolean notObtained, String reason, String error) {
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
            Provenance provenance,
            boolean notObtained,
            String notObtainedReason,
            MiddlewareState middleware,
            HostState host
    ) {
        /** 兼容既有 16 参构造：宿主状态缺省为 null。 */
        public QueryResult(String source, boolean mock, List<Series> series, List<LogHit> logs,
                           List<TraceEntry> traces, List<ServiceState> serviceStates,
                           List<Deployment> deployments, long matchCount, boolean truncated, String error,
                           List<AlertItem> alerts, TopologyPayload topology, Provenance provenance,
                           boolean notObtained, String notObtainedReason, MiddlewareState middleware) {
            this(source, mock, series, logs, traces, serviceStates, deployments, matchCount,
                    truncated, error, alerts, topology, provenance, notObtained, notObtainedReason,
                    middleware, null);
        }

        /** 兼容既有 15 参构造：中间件状态缺省为 null。 */
        public QueryResult(String source, boolean mock, List<Series> series, List<LogHit> logs,
                           List<TraceEntry> traces, List<ServiceState> serviceStates,
                           List<Deployment> deployments, long matchCount, boolean truncated, String error,
                           List<AlertItem> alerts, TopologyPayload topology, Provenance provenance,
                           boolean notObtained, String notObtainedReason) {
            this(source, mock, series, logs, traces, serviceStates, deployments, matchCount,
                    truncated, error, alerts, topology, provenance, notObtained, notObtainedReason,
                    null, null);
        }

        /** 兼容既有 13 参构造：未获取标注缺省为 false。 */
        public QueryResult(String source, boolean mock, List<Series> series, List<LogHit> logs,
                           List<TraceEntry> traces, List<ServiceState> serviceStates,
                           List<Deployment> deployments, long matchCount, boolean truncated, String error,
                           List<AlertItem> alerts, TopologyPayload topology, Provenance provenance) {
            this(source, mock, series, logs, traces, serviceStates, deployments, matchCount,
                    truncated, error, alerts, topology, provenance, false, null, null, null);
        }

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

        /** 附加溯源信息；保持其余字段不变（含未获取标注、中间件与宿主状态）。 */
        public QueryResult withProvenance(Provenance value) {
            return new QueryResult(source, mock, series, logs, traces, serviceStates, deployments,
                    matchCount, truncated, error, alerts, topology, value, notObtained, notObtainedReason,
                    middleware, host);
        }

        /** 附加未获取标注；保持其余字段不变。 */
        public QueryResult withNotObtained(boolean value, String reason) {
            return new QueryResult(source, mock, series, logs, traces, serviceStates, deployments,
                    matchCount, truncated, error, alerts, topology, provenance, value, reason,
                    middleware, host);
        }

        /** 附加中间件状态；保持其余字段不变。 */
        public QueryResult withMiddleware(MiddlewareState value) {
            return new QueryResult(source, mock, series, logs, traces, serviceStates, deployments,
                    matchCount, truncated, error, alerts, topology, provenance, notObtained,
                    notObtainedReason, value, host);
        }

        /** 附加宿主状态；保持其余字段不变。 */
        public QueryResult withHost(HostState value) {
            return new QueryResult(source, mock, series, logs, traces, serviceStates, deployments,
                    matchCount, truncated, error, alerts, topology, provenance, notObtained,
                    notObtainedReason, middleware, value);
        }

        public static QueryResult empty(String source, boolean mock) {
            return new QueryResult(source, mock, List.of(), List.of(), List.of(), List.of(),
                    List.of(), 0, false, null);
        }

        public static QueryResult failure(String source, boolean mock, String error) {
            return new QueryResult(source, mock, List.of(), List.of(), List.of(), List.of(),
                    List.of(), 0, false, error);
        }

        /** 因超出保留期等原因未向数据源取数：notObtained=true 并带原因与可读说明。 */
        public static QueryResult notObtained(String source, String notObtainedReason, String error) {
            return new QueryResult(source, false, List.of(), List.of(), List.of(), List.of(),
                    List.of(), 0, false, error, List.of(), null, null, true, notObtainedReason);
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
