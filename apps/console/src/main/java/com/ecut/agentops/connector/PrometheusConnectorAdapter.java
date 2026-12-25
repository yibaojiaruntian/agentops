package com.ecut.agentops.connector;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Prometheus 指标适配器：通过 Prometheus HTTP API 查询时序。
 * 无状态：baseUrl 只从每次调用的 ConnectorContext 读取。
 */
@Component
public class PrometheusConnectorAdapter implements ConnectorAdapter {

    public static final String TYPE = "prometheus";
    public static final String PROVIDER = "Prometheus";

    /** 标签键名规则（PromQL 标签名）。 */
    private static final java.util.regex.Pattern LABEL_NAME =
            java.util.regex.Pattern.compile("[A-Za-z_][A-Za-z0-9_]{0,63}");

    /** rate 窗口规则（PromQL 时长，如 30s/1m/5m），避免把任意文本拼进表达式。 */
    private static final java.util.regex.Pattern RATE_WINDOW =
            java.util.regex.Pattern.compile("^[0-9]+[smhd]$");

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3)).build();

    @Override
    public String type() { return TYPE; }

    @Override
    public String provider() { return PROVIDER; }

    @Override
    public String category() { return com.ecut.agentops.model.Connector.CATEGORY_MONITORING; }

    @Override
    public String displayName() { return "Prometheus 指标"; }

    @Override
    public String description() { return "查询实验床 Prometheus 的指标时序，用于判断资源与延迟异常"; }

    @Override
    public Set<String> capabilities() {
        return Set.of(Query.CAP_METRICS);
    }

    @Override
    public boolean mock() { return false; }

    @Override
    public ProbeResult probe(ConnectorContext context) {
        long start = System.currentTimeMillis();
        String base = baseUrl(context);
        if (base == null) {
            return ProbeResult.failed("未配置 Prometheus 地址", 0);
        }
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(base + "/-/healthy"))
                    .timeout(Duration.ofSeconds(3)).GET().build();
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
            long elapsed = System.currentTimeMillis() - start;
            return res.statusCode() == 200
                    ? ProbeResult.ok(elapsed)
                    : ProbeResult.failed("Prometheus 返回 " + res.statusCode(), elapsed);
        } catch (Exception e) {
            return ProbeResult.failed("Prometheus 不可达: " + e.getMessage(),
                    System.currentTimeMillis() - start);
        }
    }

    @Override
    public Query.QueryResult execute(Query.QueryRequest request, ConnectorContext context) {
        if (request.metric() == null || request.metric().isBlank()) {
            return Query.QueryResult.failure(TYPE, false, "缺少指标名");
        }
        if (request.start() != null && request.end() != null && request.end().isBefore(request.start())) {
            return Query.QueryResult.failure(TYPE, false, "结束时间早于开始时间");
        }
        String base = baseUrl(context);
        if (base == null) {
            return Query.QueryResult.failure(TYPE, false, "未配置 Prometheus 地址");
        }
        try {
            List<Query.Series> series = request.start() == null
                    ? instantQuery(request, base, labelsOf(context))
                    : rangeQuery(request, base, labelsOf(context));
            return Query.QueryResult.ofSeries(TYPE, series, false);
        } catch (Exception e) {
            return Query.QueryResult.failure(TYPE, false, "Prometheus 查询失败: " + e.getMessage());
        }
    }

    @Override
    public String describeQuery(Query.QueryRequest request, ConnectorContext context) {
        if (request == null || request.metric() == null || request.metric().isBlank()) {
            return "";
        }
        // 只回显下发的 PromQL（含映射换算后的选择器），不含 baseUrl 或令牌
        return buildPromQl(request, labelsOf(context));
    }

    /** 本次上下文的标签映射（无映射时为空）。 */
    private static java.util.Map<String, String> labelsOf(ConnectorContext context) {
        return context == null ? java.util.Map.of() : context.labels();
    }

    /** 即时查询。 */
    private List<Query.Series> instantQuery(Query.QueryRequest request, String base,
                                            java.util.Map<String, String> labels) throws IOException, InterruptedException {
        String promql = buildPromQl(request, labels);
        String url = base + "/api/v1/query?query=" + enc(promql);
        JsonNode data = fetch(url, base);
        return parseSeries(data);
    }

    /** 区间查询。 */
    private List<Query.Series> rangeQuery(Query.QueryRequest request, String base,
                                          java.util.Map<String, String> labels) throws IOException, InterruptedException {
        String promql = buildPromQl(request, labels);
        long start = request.start().atZone(ZoneId.systemDefault()).toEpochSecond();
        long end = request.end().atZone(ZoneId.systemDefault()).toEpochSecond();
        long step = Math.max(1, (end - start) / 100);
        String url = base + "/api/v1/query_range?query=" + enc(promql)
                + "&start=" + start + "&end=" + end + "&step=" + step;
        JsonNode data = fetch(url, base);
        return parseSeries(data);
    }

    /** 构造 PromQL：指定服务时按标签过滤（有映射用映射，无映射沿用 service 标签）。 */
    String buildPromQl(Query.QueryRequest request) {
        return buildPromQl(request, java.util.Map.of());
    }

    /** 构造 PromQL：有标签映射时按映射拼选择器，无映射时行为与变更前逐字一致。 */
    String buildPromQl(Query.QueryRequest request, java.util.Map<String, String> labels) {
        String metric = request.metric().trim();
        String selector;
        if (request.service() == null || request.service().isBlank()) {
            selector = metric;
        } else if (labels != null && !labels.isEmpty()) {
            StringBuilder scoped = new StringBuilder();
            for (java.util.Map.Entry<String, String> e : labels.entrySet()) {
                if (!LABEL_NAME.matcher(e.getKey()).matches()) {
                    throw new IllegalArgumentException("标签键不合法: " + e.getKey());
                }
                if (scoped.length() > 0) {
                    scoped.append(',');
                }
                scoped.append(e.getKey()).append("=\"").append(escapeLabelValue(e.getValue())).append("\"");
            }
            selector = metric + "{" + scoped + "}";
        } else {
            selector = metric + "{service=\"" + request.service().trim() + "\"}";
        }
        String rateWindow = request.rateWindow();
        if (rateWindow == null) {
            return selector;
        }
        if (!RATE_WINDOW.matcher(rateWindow).matches()) {
            throw new IllegalArgumentException("rate 窗口不合法: " + rateWindow);
        }
        // 累计计数器由 Prometheus 按原始抓取样本计算速率，避免区间查询步长网格把增量压短
        return "rate(" + selector + "[" + rateWindow + "])";
    }

    /** Prometheus 标签值转义：反斜杠、双引号与换行。 */
    static String escapeLabelValue(String raw) {
        if (raw == null) {
            return "";
        }
        return raw.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n");
    }

    private JsonNode fetch(String url, String base) throws IOException, InterruptedException {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(10)).GET().build();
        HttpResponse<String> res;
        try {
            res = http.send(req, HttpResponse.BodyHandlers.ofString());
        } catch (java.net.ConnectException e) {
            throw new IOException("无法连接 " + base + "（Prometheus 未启动或地址不可达）");
        } catch (java.net.http.HttpTimeoutException e) {
            throw new IOException("连接 " + base + " 超时");
        }
        if (res.statusCode() != 200) {
            throw new IOException("Prometheus 返回 HTTP " + res.statusCode()
                    + "，响应: " + truncate(res.body()));
        }
        JsonNode root = objectMapper.readTree(res.body());
        if (!"success".equals(root.path("status").asText())) {
            String err = root.path("error").asText("");
            throw new IOException(err.isBlank() ? "Prometheus 返回失败" : err);
        }
        return root.path("data");
    }

    /** 从配置片段中提取 baseUrl 值；配置为纯地址时原样返回。 */
    static String extractBaseUrl(String raw) {
        if (raw == null) {
            return null;
        }
        String s = raw.trim();
        if (!s.startsWith("{")) {
            return s;
        }
        try {
            JsonNode node = new ObjectMapper().readTree(s);
            JsonNode v = node.path("baseUrl");
            return v.isTextual() ? v.asText() : s;
        } catch (Exception e) {
            return s;
        }
    }

    private static String truncate(String s) {
        if (s == null) {
            return "";
        }
        return s.length() <= 200 ? s : s.substring(0, 200) + "...";
    }

    /** 解析 Prometheus 响应中的时序。 */
    List<Query.Series> parseSeries(JsonNode data) {
        List<Query.Series> out = new ArrayList<>();
        JsonNode result = data.path("result");
        if (!result.isArray()) {
            return out;
        }
        for (JsonNode item : result) {
            Map<String, String> labels = new LinkedHashMap<>();
            JsonNode labelNode = item.path("metric");
            labelNode.fields().forEachRemaining(e -> labels.put(e.getKey(), e.getValue().asText()));
            List<Query.Point> points = new ArrayList<>();
            // 区间查询返回 values 数组；即时查询返回单个 value 对。
            JsonNode values = item.path("values");
            if (values.isArray()) {
                for (JsonNode p : values) {
                    addPoint(points, p);
                }
            }
            JsonNode single = item.path("value");
            if (single.isArray()) {
                addPoint(points, single);
            }
            out.add(new Query.Series(labels.getOrDefault("__name__", ""), labels, points));
        }
        return out;
    }

    /** 解析单个采样点 [timestamp, "value"]；NaN/无穷 值视为无数据，跳过。 */
    private static void addPoint(List<Query.Point> points, JsonNode pair) {
        if (!pair.isArray() || pair.size() < 2) {
            return;
        }
        String raw = pair.get(1).asText();
        double value;
        try {
            value = Double.parseDouble(raw);
        } catch (NumberFormatException e) {
            return;
        }
        if (Double.isNaN(value) || Double.isInfinite(value)) {
            return;
        }
        points.add(new Query.Point(pair.get(0).asLong(), value));
    }

    /** 从上下文读取 baseUrl；缺失返回 null（不读取全局配置）。 */
    String baseUrl(ConnectorContext context) {
        if (context == null) {
            return null;
        }
        String url = context.value("baseUrl", "");
        if (url.isBlank()) {
            return null;
        }
        url = extractBaseUrl(url).trim();
        if (url.isEmpty()) {
            return null;
        }
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    /** 时间戳格式化（供离线解析复用）。 */
    static String formatTs(LocalDateTime t) {
        return t == null ? null : t.toString();
    }
}
