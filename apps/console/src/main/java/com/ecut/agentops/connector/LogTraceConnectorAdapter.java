package com.ecut.agentops.connector;

import com.ecut.agentops.mapper.IncidentMapper;
import com.ecut.agentops.model.Incident;
import com.ecut.agentops.service.SampleResolver;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 真实调用链适配器（log-trace）：读取事故样本目录中由服务日志重建的 traces.json。
 * 事故上下文用于定位样本；找不到样本时返回原因，不读取其他事故样本冒充。
 */
@Component
public class LogTraceConnectorAdapter implements ConnectorAdapter {

    public static final String TYPE = "log-trace";
    public static final String PROVIDER = "LogTrace";
    static final int MAX_TRACES = 50;

    private final SampleResolver sampleResolver;
    private final IncidentMapper incidentMapper;
    private final ObjectMapper mapper = new ObjectMapper();

    public LogTraceConnectorAdapter(SampleResolver sampleResolver, IncidentMapper incidentMapper) {
        this.sampleResolver = sampleResolver;
        this.incidentMapper = incidentMapper;
    }

    @Override public String type() { return TYPE; }
    @Override public String provider() { return PROVIDER; }
    @Override public String category() { return com.ecut.agentops.model.Connector.CATEGORY_MONITORING; }
    @Override public String displayName() { return "调用链重建"; }
    @Override public String description() { return "从事故样本 traces.json（服务日志重建）查询调用链，支持 traceId 与服务过滤"; }
    @Override public Set<String> capabilities() { return Set.of(Query.CAP_TRACE); }
    @Override public boolean mock() { return false; }
    @Override public int priority() { return 10; }

    @Override
    public ProbeResult probe(ConnectorContext context) {
        long start = System.currentTimeMillis();
        Path root = sampleResolver.samplesRoot();
        if (root == null || !Files.isDirectory(root)) {
            return ProbeResult.failed("样本根目录不存在: " + root, System.currentTimeMillis() - start);
        }
        for (Path dir : sampleResolver.sampleDirs()) {
            if (Files.isRegularFile(dir.resolve("traces.json"))) {
                return ProbeResult.ok(System.currentTimeMillis() - start);
            }
        }
        return ProbeResult.failed("样本目录中没有 traces.json", System.currentTimeMillis() - start);
    }

    @Override
    public String describeQuery(Query.QueryRequest request, ConnectorContext context) {
        String traceId = request == null ? null : request.traceId();
        String service = request == null ? null : request.service();
        return "事故取证样本 traces.json"
                + (traceId == null || traceId.isBlank() ? "" : " traceId=" + traceId)
                + (service == null || service.isBlank() ? "" : " service=" + service);
    }

    @Override
    public Query.QueryResult execute(Query.QueryRequest request, ConnectorContext context) {
        try {
            SampleResolution resolution = resolveSample(request);
            if (resolution.error != null) {
                return Query.QueryResult.failure(TYPE, false, resolution.error);
            }
            Path tracesFile = resolution.dir.resolve("traces.json");
            if (!Files.isRegularFile(tracesFile)) {
                return Query.QueryResult.failure(TYPE, false,
                        "样本缺少 traces.json: " + resolution.dir.getFileName());
            }
            List<Query.TraceEntry> matched = readTraces(tracesFile, request);
            int limit = request.effectiveLimit(MAX_TRACES);
            matched.sort(Comparator.comparingLong(Query.TraceEntry::durationMs)
                    .reversed().thenComparing(Query.TraceEntry::traceId));
            int total = matched.size();
            List<Query.TraceEntry> page = total > limit ? new ArrayList<>(matched.subList(0, limit)) : matched;
            return new Query.QueryResult(TYPE, false, List.of(), List.of(), page, List.of(),
                    List.of(), total, total > limit, null);
        } catch (Exception e) {
            return Query.QueryResult.failure(TYPE, false, "调用链查询失败: " + e.getMessage());
        }
    }

    private record SampleResolution(Path dir, String error) {
    }

    private SampleResolution resolveSample(Query.QueryRequest request) {
        if (request.incidentId() != null) {
            Incident incident = incidentMapper.selectById(request.incidentId());
            if (incident == null) {
                return new SampleResolution(null, "事故不存在: " + request.incidentId());
            }
            SampleResolver.Resolution r = sampleResolver.resolve(incident);
            if (!r.found()) {
                return new SampleResolution(null, "未找到事故取证样本: " + r.reason());
            }
            return new SampleResolution(r.sampleDir(), null);
        }
        if (request.start() != null) {
            SampleResolver.Resolution r = sampleResolver.resolve(request.start());
            if (!r.found()) {
                return new SampleResolution(null, "未找到时间匹配的取证样本: " + r.reason());
            }
            return new SampleResolution(r.sampleDir(), null);
        }
        List<Path> dirs = sampleResolver.sampleDirs();
        for (int i = dirs.size() - 1; i >= 0; i--) {
            Path dir = dirs.get(i);
            if (Files.isRegularFile(dir.resolve("traces.json"))) {
                return new SampleResolution(dir, null);
            }
        }
        return new SampleResolution(null, "没有包含 traces.json 的取证样本");
    }

    private List<Query.TraceEntry> readTraces(Path file, Query.QueryRequest request) throws IOException {
        JsonNode root = mapper.readTree(Files.readString(file));
        JsonNode traces = root.path("traces");
        List<JsonNode> nodes = new ArrayList<>();
        if (traces.isArray()) {
            traces.forEach(nodes::add);
        } else if (traces.isObject()) {
            traces.fields().forEachRemaining(e -> nodes.add(e.getValue()));
        }
        String traceId = request.traceId() == null ? "" : request.traceId().trim();
        String service = request.service() == null ? "" : request.service().trim();
        List<Query.TraceEntry> out = new ArrayList<>();
        for (JsonNode t : nodes) {
            String id = t.path("traceId").asText("");
            if (!traceId.isEmpty() && !traceId.equalsIgnoreCase(id)) {
                continue;
            }
            Set<String> services = new LinkedHashSet<>();
            boolean[] hasError = {t.path("hasError").asBoolean(false)};
            int[] spanCount = {0};
            String[] primary = {t.path("service").asText("")};
            collectSpans(t.path("spans"), services, hasError, spanCount, primary);
            JsonNode topServices = t.path("services");
            if (topServices.isArray()) {
                topServices.forEach(s -> {
                    if (s.isTextual() && !s.asText().isBlank()) {
                        services.add(s.asText());
                    }
                });
            }
            if (!service.isEmpty() && !services.contains(service)) {
                continue;
            }
            String shown = service.isEmpty() ? primary[0] : service;
            if (shown == null || shown.isBlank()) {
                shown = services.isEmpty() ? "unknown" : services.iterator().next();
            }
            long duration = t.path("durationMs").asLong(0);
            int spans = spanCount[0] > 0 ? spanCount[0] : t.path("spanCount").asInt(0);
            out.add(new Query.TraceEntry(id.isEmpty() ? "unknown" : id, shown, spans, duration, hasError[0]));
        }
        return out;
    }

    private static void collectSpans(JsonNode spans, Set<String> services, boolean[] hasError,
                                     int[] spanCount, String[] primary) {
        if (spans == null || !spans.isArray()) {
            return;
        }
        for (JsonNode span : spans) {
            spanCount[0]++;
            String svc = span.path("service").asText("");
            if (!svc.isBlank()) {
                services.add(svc);
                if (primary[0] == null || primary[0].isBlank()) {
                    primary[0] = svc;
                }
            }
            if (!span.path("errorType").asText("").isBlank() || span.path("hasError").asBoolean(false)) {
                hasError[0] = true;
            }
            collectSpans(span.path("children"), services, hasError, spanCount, primary);
        }
    }
}
