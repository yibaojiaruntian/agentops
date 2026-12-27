package com.ecut.agentops.connector;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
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
    private static final int MAX_SPANS_PER_TRACE = 50;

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
                    traceSpans.size(), durationMs, hasError, buildSpans(traceSpans)));
        }
        out.sort(Comparator.comparingLong(Query.TraceEntry::durationMs).reversed()
                .thenComparing(Query.TraceEntry::traceId));
        return out;
    }

    /**
     * 构造逐 span 明细：自耗时 = 自身 durationMs - 直接子 span durationMs 之和
     * （任一子 span 耗时缺失则不可计算，置 null，不算负值）；startOffsetMs 相对该 trace 最早 span；
     * 按 durationMs 倒序保留前 {@value #MAX_SPANS_PER_TRACE} 个。
     */
    private static List<Query.TraceSpan> buildSpans(List<Span> traceSpans) {
        Map<String, Long> childDurSum = new HashMap<>();
        Set<String> incompleteParents = new HashSet<>();
        for (Span span : traceSpans) {
            String parent = span.parentSpanId();
            if (parent == null || parent.isBlank() || parent.equals(span.spanId())) {
                continue;
            }
            if (span.durationMs() == null) {
                incompleteParents.add(parent);
            } else {
                childDurSum.merge(parent, span.durationMs(), Long::sum);
            }
        }
        Long minTs = null;
        Map<Span, Long> spanTs = new HashMap<>();
        for (Span span : traceSpans) {
            Long ts = parseTimestampMillis(span.timestamp());
            spanTs.put(span, ts);
            if (ts != null && (minTs == null || ts < minTs)) {
                minTs = ts;
            }
        }
        List<Query.TraceSpan> out = new ArrayList<>();
        for (Span span : traceSpans) {
            Long selfTime = null;
            if (span.durationMs() != null && !incompleteParents.contains(span.spanId())) {
                selfTime = Math.max(0L, span.durationMs() - childDurSum.getOrDefault(span.spanId(), 0L));
            }
            Long ts = spanTs.get(span);
            Long offset = ts != null && minTs != null ? Math.max(0L, ts - minTs) : null;
            out.add(new Query.TraceSpan(span.spanId(), span.parentSpanId(), span.service(),
                    span.spanName(), span.durationMs(), selfTime, span.errorType(), offset));
        }
        out.sort(Comparator.comparing((Query.TraceSpan sp) -> sp.durationMs() == null ? -1L : sp.durationMs())
                .reversed().thenComparing(sp -> sp.spanId() == null ? "" : sp.spanId()));
        return out.size() > MAX_SPANS_PER_TRACE
                ? new ArrayList<>(out.subList(0, MAX_SPANS_PER_TRACE)) : out;
    }

    private static Long parseTimestampMillis(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String trimmed = text.trim();
        try {
            return OffsetDateTime.parse(trimmed).toInstant().toEpochMilli();
        } catch (Exception ignored) {
            // 尝试无偏移的本地时间
        }
        try {
            return LocalDateTime.parse(trimmed).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
        } catch (Exception ignored) {
            return null;
        }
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
