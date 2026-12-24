package com.ecut.agentops.connector;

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
import java.util.Locale;
import java.util.Set;

/**
 * Loki 日志适配器：通过 Loki HTTP API 按服务标签、关键字与时间窗口检索日志。
 * 无状态：baseUrl / tenant / bearerToken / serviceLabel / extraSelector 只从本次 ConnectorContext 读取。
 */
@Component
public class LokiConnectorAdapter implements ConnectorAdapter {

    public static final String TYPE = "loki";
    public static final String PROVIDER = "Loki";

    static final int MAX_QUERY_LIMIT = 5000;
    static final Duration DEFAULT_LOOKBACK = Duration.ofHours(1);

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3)).build();

    @Override public String type() { return TYPE; }
    @Override public String provider() { return PROVIDER; }
    @Override public String category() { return com.ecut.agentops.model.Connector.CATEGORY_LOG; }
    @Override public String displayName() { return "Loki 日志"; }
    @Override public String description() {
        return "通过 Loki HTTP API 集中检索结构化日志（按服务标签、关键字与时间窗），支持多租户与令牌";
    }
    @Override public Set<String> capabilities() { return Set.of(Query.CAP_LOGS); }
    @Override public boolean mock() { return false; }
    @Override public int priority() { return 5; }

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
            return ProbeResult.failed(
                    LokiSupport.redact("Loki 不可达: " + reason, context),
                    System.currentTimeMillis() - start);
        }
    }

    @Override
    public String describeQuery(Query.QueryRequest request, ConnectorContext context) {
        try {
            String service = DockerInspectSupport.requireService(request.service());
            // 只回显下发的 LogQL 选择器，不含 baseUrl、tenant 或令牌
            return buildLogQl(service, request.keywords(), LokiSupport.serviceLabel(context),
                    LokiSupport.extraSelector(context), labelsOf(context));
        } catch (Exception e) {
            return "";
        }
    }

    @Override
    public Query.QueryResult execute(Query.QueryRequest request, ConnectorContext context) {
        String service;
        try {
            service = DockerInspectSupport.requireService(request.service());
        } catch (Exception e) {
            return Query.QueryResult.failure(TYPE, false, e.getMessage());
        }
        String base = LokiSupport.baseUrl(context);
        if (base == null) {
            return Query.QueryResult.failure(TYPE, false, "未配置 Loki 地址");
        }
        try {
            String serviceLabel = LokiSupport.serviceLabel(context);
            String extraSelector = LokiSupport.extraSelector(context);
            String logQl = buildLogQl(service, request.keywords(), serviceLabel, extraSelector, labelsOf(context));
            LocalDateTime end = request.end() == null ? LocalDateTime.now() : request.end();
            LocalDateTime start = request.start() == null ? end.minus(DEFAULT_LOOKBACK) : request.start();
            if (end.isBefore(start)) {
                return Query.QueryResult.failure(TYPE, false, "结束时间早于开始时间");
            }
            int limit = request.effectiveLimit(Query.DEFAULT_LIMIT);
            int fetch = Math.min(limit + 1, MAX_QUERY_LIMIT);
            String url = base + "/loki/api/v1/query_range?query=" + LokiSupport.enc(logQl)
                    + "&start=" + LokiSupport.toEpochNanos(start) + "&end=" + LokiSupport.toEpochNanos(end)
                    + "&limit=" + fetch + "&direction=backward";
            JsonNode root = fetchJson(url, base, context);
            return parseResult(root.path("data"), service, request.keywords(), limit);
        } catch (Exception e) {
            return Query.QueryResult.failure(TYPE, false,
                    LokiSupport.redact("Loki 查询失败: " + e.getMessage(), context));
        }
    }

    /** 构造 LogQL：服务标签选择器 + 可选附加选择器 + 任一关键字命中的不区分大小写行过滤。 */
    static String buildLogQl(String service, List<String> keywords, String serviceLabel, String extraSelector) {
        return buildLogQl(service, keywords, serviceLabel, extraSelector, java.util.Map.of());
    }

    /**
     * 构造 LogQL。有服务标签映射时按映射拼选择器（多标签），无映射时沿用 serviceLabel（行为与变更前一致）。
     */
    static String buildLogQl(String service, List<String> keywords, String serviceLabel, String extraSelector,
                             java.util.Map<String, String> labels) {
        return LokiSupport.buildServiceLogQl(service, keywords, serviceLabel, extraSelector, labels);
    }

    /** 解析 Loki query_range 的 data 节点，保留最新 limit 条并按时间正序返回。 */
    Query.QueryResult parseResult(JsonNode data, String service, List<String> keywords, int limit) {
        List<RawEntry> entries = new ArrayList<>();
        JsonNode result = data.path("result");
        if (result.isArray()) {
            long seq = 0;
            for (JsonNode stream : result) {
                JsonNode labels = stream.path("stream");
                String file = streamFile(labels);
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
                    String line = pair.get(1).asText("");
                    entries.add(new RawEntry(tsNanos, seq++, line, file));
                }
            }
        }
        List<String> kws = LokiSupport.normalizeKeywords(keywords).stream()
                .map(k -> k.toLowerCase(Locale.ROOT)).toList();
        List<RawEntry> matched = entries.stream()
                .filter(e -> kws.isEmpty()
                        || kws.stream().anyMatch(e.line().toLowerCase(Locale.ROOT)::contains))
                .sorted(Comparator.comparingLong(RawEntry::tsNanos).reversed()
                        .thenComparing(Comparator.comparingLong(RawEntry::seq).reversed()))
                .toList();
        long matchCount = matched.size();
        boolean truncated = matched.size() > limit;
        List<RawEntry> newest = matched.size() > limit ? matched.subList(0, limit) : matched;
        List<Query.LogHit> hits = new ArrayList<>(newest.size());
        for (int i = newest.size() - 1; i >= 0; i--) {
            RawEntry e = newest.get(i);
            hits.add(new Query.LogHit(
                    service,
                    e.file(),
                    hits.size() + 1L,
                    LokiSupport.timestampOf(e.tsNanos()),
                    DockerInspectSupport.truncate(e.line(), 500)));
        }
        return Query.QueryResult.ofLogs(TYPE, hits, matchCount, truncated);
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
        JsonNode root = objectMapper.readTree(res.body());
        if (!"success".equals(root.path("status").asText())) {
            String err = root.path("error").asText("");
            throw new IOException(err.isBlank() ? "Loki 返回失败" : err);
        }
        return root;
    }

    /** 本次上下文的标签映射（无映射时为空）。 */
    private static java.util.Map<String, String> labelsOf(ConnectorContext context) {
        return context == null ? java.util.Map.of() : context.labels();
    }

    private static String streamFile(JsonNode labels) {
        if (labels != null && labels.isObject()) {
            for (String key : List.of("filename", "path", "file")) {
                JsonNode v = labels.path(key);
                if (v.isTextual() && !v.asText().isBlank()) {
                    return v.asText();
                }
            }
        }
        return "loki";
    }

    private record RawEntry(long tsNanos, long seq, String line, String file) {
    }
}
