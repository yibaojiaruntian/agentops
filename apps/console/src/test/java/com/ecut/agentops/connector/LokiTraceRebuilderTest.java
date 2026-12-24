package com.ecut.agentops.connector;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 纯函数调用链重建：去重、过滤 actuator、聚合、根服务与排序。 */
class LokiTraceRebuilderTest {

    private static String line(String traceId, String spanId, String parentSpanId, String service,
                               String spanName, String timestamp, Object durationMs, String errorType) {
        StringBuilder sb = new StringBuilder("{");
        sb.append("\"traceId\":\"").append(traceId).append("\",");
        sb.append("\"spanId\":\"").append(spanId).append("\",");
        sb.append("\"parentSpanId\":\"").append(parentSpanId == null ? "" : parentSpanId).append("\",");
        sb.append("\"service\":\"").append(service).append("\",");
        sb.append("\"spanName\":\"").append(spanName == null ? "" : spanName).append("\",");
        sb.append("\"timestamp\":\"").append(timestamp).append("\",");
        sb.append("\"durationMs\":");
        if (durationMs == null) {
            sb.append("\"\"");
        } else if (durationMs instanceof Number) {
            sb.append(durationMs);
        } else {
            sb.append("\"").append(durationMs).append("\"");
        }
        sb.append(",\"errorType\":\"").append(errorType == null ? "" : errorType).append("\"}");
        return sb.toString();
    }

    @Test
    void dedupesSpanKeepingFullestInfoAndRebuildsTrace() {
        List<String> lines = List.of(
                line("t1", "s1", "", "gateway-service", "GET /orders", "2026-12-20T12:00:00.000+08:00", 200, ""),
                // 同一 (traceId, spanId) 两行：第一行缺耗时与错误类型，第二行信息更全
                line("t1", "s2", "s1", "order-service", "", "2026-12-20T12:00:01.000+08:00", null, ""),
                line("t1", "s2", "s1", "order-service", "POST /order", "2026-12-20T12:00:01.000+08:00", 80, "DataAccessException"));

        List<Query.TraceEntry> out = LokiTraceRebuilder.rebuild(lines, null, null);

        assertEquals(1, out.size());
        Query.TraceEntry e = out.get(0);
        assertEquals("t1", e.traceId());
        assertEquals(2, e.spanCount(), "同一 span 多行只计一次");
        assertEquals(200, e.durationMs(), "durationMs 取该 trace 最大值");
        assertTrue(e.hasError());
        assertEquals("gateway-service", e.service(), "service 取根 span 所属服务");
    }

    @Test
    void filtersActuatorSpansAndKeepsBusinessTrace() {
        List<String> lines = List.of(
                line("t1", "s1", "", "gateway-service", "GET /actuator/health", "2026-12-20T12:00:00+08:00", 5, ""),
                line("t1", "s2", "", "gateway-service", "GET /orders", "2026-12-20T12:00:01+08:00", 90, ""),
                line("t2", "s3", "", "gateway-service", "GET /actuator/prometheus", "2026-12-20T12:00:02+08:00", 2, ""));

        List<Query.TraceEntry> out = LokiTraceRebuilder.rebuild(lines, null, null);

        assertEquals(1, out.size(), "只有 actuator span 的 trace 被整体过滤");
        assertEquals("t1", out.get(0).traceId());
        assertEquals(1, out.get(0).spanCount());
        assertEquals(90, out.get(0).durationMs());
    }

    @Test
    void filtersByTraceIdAndServiceAfterRebuildAndSortsByDurationDesc() {
        List<String> lines = List.of(
                line("t-short", "s1", "", "gateway-service", "GET /orders", "2026-12-20T12:00:00+08:00", 50, ""),
                line("t-long", "s2", "", "gateway-service", "GET /pay", "2026-12-20T12:00:00+08:00", 300, ""),
                line("t-long", "s3", "s2", "payment-service", "POST /pay", "2026-12-20T12:00:00.100+08:00", 120, ""));

        List<Query.TraceEntry> all = LokiTraceRebuilder.rebuild(lines, null, null);
        assertEquals(2, all.size());
        assertEquals("t-long", all.get(0).traceId(), "按 durationMs 倒序");
        assertEquals("t-short", all.get(1).traceId());
        assertEquals(2, all.get(0).spanCount());
        assertEquals(300, all.get(0).durationMs());

        List<Query.TraceEntry> byService = LokiTraceRebuilder.rebuild(lines, null, "payment-service");
        assertEquals(1, byService.size());
        assertEquals("t-long", byService.get(0).traceId());
        assertEquals("gateway-service", byService.get(0).service(), "过滤不改写条目根服务");

        List<Query.TraceEntry> byTrace = LokiTraceRebuilder.rebuild(lines, "t-short", null);
        assertEquals(1, byTrace.size());
        assertEquals("t-short", byTrace.get(0).traceId());

        List<Query.TraceEntry> none = LokiTraceRebuilder.rebuild(lines, null, "no-such-service");
        assertTrue(none.isEmpty());
    }

    @Test
    void skipsInvalidLinesAndSpansWithoutIds() {
        List<String> lines = List.of(
                "not json",
                "{\"traceId\":\"t1\"}",
                line("t1", "s1", "", "gateway-service", "GET /x", "2026-12-20T12:00:00+08:00", 10, ""));

        List<Query.TraceEntry> out = LokiTraceRebuilder.rebuild(lines, null, null);

        assertEquals(1, out.size());
        assertFalse(out.get(0).hasError());
        assertEquals(10, out.get(0).durationMs());
    }
}
