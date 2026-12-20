package com.ecut.agentops.connector;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 数据源查询的统一入参与返回结构。
 */
public final class Query {

    /** 能力标识。 */
    public static final String CAP_METRICS = "metrics.query";
    public static final String CAP_LOGS = "logs.search";
    public static final String CAP_TRACE = "trace.query";
    public static final String CAP_SERVICE_STATE = "service.state";
    public static final String CAP_DEPLOY_HISTORY = "deploy.history";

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
            String error
    ) {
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
