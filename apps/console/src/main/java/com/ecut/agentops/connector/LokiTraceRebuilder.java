package com.ecut.agentops.connector;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 纯函数调用链重建：解析服务 JSON 日志行为 span，按 (traceId, spanId) 去重并取信息最全的一条，
 * 过滤 /actuator/ 噪声，按 traceId 聚合（spanCount/durationMs/hasError/services 与根 span 服务），
 * 结果按 durationMs 倒序。
 */
final class LokiTraceRebuilder {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private LokiTraceRebuilder() {
    }

    record Span(String traceId, String spanId, String parentSpanId, String service,
                String spanName, String timestamp, Long durationMs, String errorType) {
    }

    static List<Query.TraceEntry> rebuild(List<String> lines, String traceIdFilter, String serviceFilter) {
        Map<String, Span> spans = new LinkedHashMap<>();
        if (lines != null) {
            for (String line : lines) {
                Span span = parseSpan(line);
                if (span == null) {
                    continue;
                }
                if (span.spanName() != null && span.spanName().contains("/actuator/")) {
                    continue;
                }
                String key = span.traceId() + "|" + span.spanId();
                Span previous = spans.get(key);
                if (previous == null || score(span) >= score(previous)) {
                    spans.put(key, span);
                }
            }
        }

        Map<String, List<Span>> grouped = new LinkedHashMap<>();
        for (Span span : spans.values()) {
            if (traceIdFilter != null && !traceIdFilter.isBlank()
                    && !traceIdFilter.equalsIgnoreCase(span.traceId())) {
                continue;
            }
            grouped.computeIfAbsent(span.traceId(), k -> new ArrayList<>()).add(span);
        }

        List<Query.TraceEntry> out = new ArrayList<>();
        for (Map.Entry<String, List<Span>> entry : grouped.entrySet()) {
            List<Span> traceSpans = entry.getValue();
            Set<String> services = new LinkedHashSet<>();
            for (Span span : traceSpans) {
                if (span.service() != null && !span.service().isBlank()) {
                    services.add(span.service());
                }
            }
            if (serviceFilter != null && !serviceFilter.isBlank()
                    && !services.contains(serviceFilter)) {
                continue;
            }
            long durationMs = 0;
            boolean hasError = false;
            for (Span span : traceSpans) {
                if (span.durationMs() != null) {
                    durationMs = Math.max(durationMs, span.durationMs());
                }
                if (span.errorType() != null && !span.errorType().isBlank()) {
                    hasError = true;
                }
            }
            out.add(new Query.TraceEntry(entry.getKey(), rootService(traceSpans),
                    traceSpans.size(), durationMs, hasError));
        }
        out.sort(Comparator.comparingLong(Query.TraceEntry::durationMs).reversed()
                .thenComparing(Query.TraceEntry::traceId));
        return out;
    }

    private static String rootService(List<Span> spans) {
        Set<String> spanIds = new HashSet<>();
        for (Span span : spans) {
            spanIds.add(span.spanId());
        }
        List<Span> roots = new ArrayList<>();
        for (Span span : spans) {
            String parent = span.parentSpanId();
            if (parent == null || parent.isBlank() || parent.equals(span.spanId())
                    || !spanIds.contains(parent)) {
                roots.add(span);
            }
        }
        roots.sort(Comparator.comparing((Span s) -> s.timestamp() == null ? "" : s.timestamp())
                .thenComparing(Span::spanId));
        for (Span root : roots) {
            if (root.service() != null && !root.service().isBlank()) {
                return root.service();
            }
        }
        for (Span span : spans) {
            if (span.service() != null && !span.service().isBlank()) {
                return span.service();
            }
        }
        return "unknown";
    }

    private static Span parseSpan(String line) {
        if (line == null || line.isBlank()) {
            return null;
        }
        try {
            JsonNode node = MAPPER.readTree(line);
            if (node == null || !node.isObject()) {
                return null;
            }
            String traceId = text(node, "traceId");
            String spanId = text(node, "spanId");
            if (traceId.isEmpty() || spanId.isEmpty()) {
                return null;
            }
            return new Span(traceId, spanId, text(node, "parentSpanId"), text(node, "service"),
                    text(node, "spanName"), text(node, "timestamp"),
                    parseDuration(node.get("durationMs")), text(node, "errorType"));
        } catch (Exception e) {
            return null;
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode v = node.get(field);
        return v == null || v.isNull() ? "" : v.asText("").trim();
    }

    private static Long parseDuration(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (node.isNumber()) {
            return node.asLong();
        }
        String text = node.asText("").trim();
        if (text.isEmpty()) {
            return null;
        }
        try {
            return Long.parseLong(text);
        } catch (NumberFormatException ignored) {
            // 继续尝试浮点
        }
        try {
            return (long) Double.parseDouble(text);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** 信息完整度评分：有耗时 > 有错误类型 > 有 spanName。 */
    private static int score(Span span) {
        int score = 0;
        if (span.durationMs() != null) {
            score += 4;
        }
        if (span.errorType() != null && !span.errorType().isBlank()) {
            score += 2;
        }
        if (span.spanName() != null && !span.spanName().isBlank()) {
            score += 1;
        }
        return score;
    }
}
