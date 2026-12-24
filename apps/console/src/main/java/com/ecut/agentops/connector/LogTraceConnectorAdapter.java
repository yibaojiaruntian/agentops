package com.ecut.agentops.connector;

import com.ecut.agentops.config.ProjectConfig;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.ConnectException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 真实调用链适配器（log-trace）：通过 Loki query_range 读取实验床各服务的结构化 JSON 日志，
 * 由 LokiTraceRebuilder 按 span 去重聚合重建调用链。
 * 不读取本地样本目录或 traces.json；service 过滤在重建后应用，LogQL 不按 service 收窄。
 */
@Component
public class LogTraceConnectorAdapter implements ConnectorAdapter {

    public static final String TYPE = "log-trace";
    public static final String PROVIDER = "LogTrace";
    static final int MAX_TRACES = 50;
    static final int PAGE_LIMIT = 5000;
    static final int DEFAULT_MAX_LINES = 20000;
    static final String DEFAULT_JOB = "cascade-fault-lab";
    private static final Pattern TRACE_ID = Pattern.compile("[A-Za-z0-9_.-]{1,128}");

    private final ProjectConfig projectConfig;
    private final ObjectMapper mapper = new ObjectMapper();
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3)).build();

    public LogTraceConnectorAdapter(ProjectConfig projectConfig) {
        this.projectConfig = projectConfig;
    }

    @Override public String type() { return TYPE; }
    @Override public String provider() { return PROVIDER; }
    @Override public String category() { return com.ecut.agentops.model.Connector.CATEGORY_MONITORING; }
    @Override public String displayName() { return "调用链重建"; }
    @Override public String description() { return "从 Loki 服务日志重建调用链，支持 traceId 与服务过滤"; }
    @Override public Set<String> capabilities() { return Set.of(Query.CAP_TRACE); }
    @Override public boolean mock() { return false; }
    @Override public int priority() { return 10; }

    @Override
    public ProbeResult probe(ConnectorContext context) {
        long start = System.currentTimeMillis();
        String base = LokiSupport.baseUrl(context);
        if (base == null) {
            return ProbeResult.failed("未配置 Loki 地址", 0);
        }
        try {
            HttpRequest req = LokiSupport.requestBuilder(base + "/ready", context)
                    .timeout(Duration.ofSeconds(3)).GET().build();
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
            long elapsed = System.currentTimeMillis() - start;
            return res.statusCode() == 200
                    ? ProbeResult.ok(elapsed)
                    : ProbeResult.failed(LokiSupport.redact("Loki 返回 " + res.statusCode(), context), elapsed);
        } catch (Exception e) {
            String reason = e.getMessage();
            if (reason == null || reason.isBlank()) {
                reason = "无法连接 " + base + "（Loki 未启动或隧道未建立）";
            }
            return ProbeResult.failed(LokiSupport.redact("Loki 不可达: " + reason, context),
                    System.currentTimeMillis() - start);
        }
    }

    @Override
    public String describeQuery(Query.QueryRequest request, ConnectorContext context) {
        try {
            String traceId = request == null ? null : request.traceId();
            if (traceId != null && !traceId.isBlank() && !TRACE_ID.matcher(traceId.trim()).matches()) {
                return "";
            }
            return LokiSupport.buildTraceLogQl(job(context), LokiSupport.extraSelector(context), traceId);
        } catch (Exception e) {
            return "";
        }
    }

    @Override
    public Query.QueryResult execute(Query.QueryRequest request, ConnectorContext context) {
        String base = LokiSupport.baseUrl(context);
        if (base == null) {
            return Query.QueryResult.failure(TYPE, false, "未配置 Loki 地址");
        }
        String traceId = request == null ? null : trimToNull(request.traceId());
        if (traceId != null && !TRACE_ID.matcher(traceId).matches()) {
            return Query.QueryResult.failure(TYPE, false, "traceId 格式非法: " + traceId);
        }
        String logQl;
        try {
            logQl = LokiSupport.buildTraceLogQl(job(context), LokiSupport.extraSelector(context), traceId);
        } catch (IllegalArgumentException e) {
            return Query.QueryResult.failure(TYPE, false, e.getMessage());
        }
        LocalDateTime end = request != null && request.end() != null
                ? request.end() : LocalDateTime.now();
        LocalDateTime start = request != null && request.start() != null
                ? request.start() : end.minus(LokiConnectorAdapter.DEFAULT_LOOKBACK);
        if (end.isBefore(start)) {
            return Query.QueryResult.failure(TYPE, false, "结束时间早于开始时间");
        }
        int maxLines = maxLines();
        try {
            List<String> lines = new ArrayList<>();
            boolean hitMaxLines = false;
            long cursor = LokiSupport.toEpochNanosLong(start);
            long endNanos = LokiSupport.toEpochNanosLong(end);
            while (cursor <= endNanos) {
                int pageSize = Math.min(PAGE_LIMIT, maxLines - lines.size());
                if (pageSize <= 0) {
                    hitMaxLines = true;
                    break;
                }
                String url = base + "/loki/api/v1/query_range?query=" + LokiSupport.enc(logQl)
                        + "&start=" + cursor + "&end=" + endNanos
                        + "&limit=" + pageSize + "&direction=forward";
                JsonNode root = fetchJson(url, base, context);
                List<Entry> page = entries(root.path("data"));
                if (page.isEmpty()) {
                    break;
                }
                for (Entry e : page) {
                    lines.add(e.line());
                }
                long maxTs = page.stream().mapToLong(Entry::tsNanos).max().orElse(cursor);
                if (lines.size() >= maxLines) {
                    if (page.size() < pageSize) {
                        break;
                    }
                    hitMaxLines = true;
                    break;
                }
                if (page.size() < pageSize || maxTs >= endNanos) {
                    break;
                }
                cursor = maxTs + 1;
            }

            String serviceFilter = request == null ? null : trimToNull(request.service());
            List<Query.TraceEntry> rebuilt = LokiTraceRebuilder.rebuild(lines, traceId, serviceFilter);
            int total = rebuilt.size();
            int limit = request == null ? MAX_TRACES : request.effectiveLimit(MAX_TRACES);
            List<Query.TraceEntry> out = total > limit
                    ? new ArrayList<>(rebuilt.subList(0, limit)) : rebuilt;
            boolean truncated = hitMaxLines || total > limit;
            Query.QueryResult result = new Query.QueryResult(TYPE, false, List.of(), List.of(),
                    out, List.of(), List.of(), total, truncated, null);
            if (hitMaxLines) {
                result = result.withProvenance(new Query.Provenance(TYPE, null, null, null,
                        null, null, false, 0, true,
                        "达到 trace.maxLines 行数上限: " + maxLines, null));
            }
            return result;
        } catch (Exception e) {
            return Query.QueryResult.failure(TYPE, false,
                    LokiSupport.redact("Loki 调用链查询失败: " + e.getMessage(), context));
        }
    }

    private int maxLines() {
        int value = projectConfig == null ? DEFAULT_MAX_LINES : projectConfig.traceMaxLines();
        return value <= 0 ? DEFAULT_MAX_LINES : value;
    }

    private static String job(ConnectorContext context) {
        String job = context == null ? null : context.value("job", DEFAULT_JOB);
        return job == null || job.isBlank() ? DEFAULT_JOB : job.trim();
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private List<Entry> entries(JsonNode data) {
        List<Entry> out = new ArrayList<>();
        JsonNode result = data.path("result");
        if (!result.isArray()) {
            return out;
        }
        for (JsonNode stream : result) {
            JsonNode values = stream.path("values");
            if (!values.isArray()) {
                continue;
            }
            for (JsonNode pair : values) {
                if (!pair.isArray() || pair.size() < 2) {
                    continue;
                }
                long tsNanos;
                try {
                    tsNanos = Long.parseLong(pair.get(0).asText().trim());
                } catch (NumberFormatException e) {
                    continue;
                }
                out.add(new Entry(tsNanos, pair.get(1).asText("")));
            }
        }
        out.sort(Comparator.comparingLong(Entry::tsNanos));
        return out;
    }

    private JsonNode fetchJson(String url, String base, ConnectorContext context)
            throws IOException, InterruptedException {
        HttpRequest req = LokiSupport.requestBuilder(url, context)
                .timeout(Duration.ofSeconds(10)).GET().build();
        HttpResponse<String> res;
        try {
            res = http.send(req, HttpResponse.BodyHandlers.ofString());
        } catch (ConnectException e) {
            throw new IOException("无法连接 " + base + "（Loki 未启动或隧道未建立）");
        } catch (HttpTimeoutException e) {
            throw new IOException("连接 " + base + " 超时");
        }
        if (res.statusCode() != 200) {
            throw new IOException("Loki 返回 HTTP " + res.statusCode()
                    + "，响应: " + LokiSupport.truncate(res.body(), 200));
        }
        JsonNode root = mapper.readTree(res.body());
        if (!"success".equals(root.path("status").asText())) {
            String err = root.path("error").asText("");
            throw new IOException(err.isBlank() ? "Loki 返回失败" : err);
        }
        return root;
    }

    private record Entry(long tsNanos, String line) {
    }
}
