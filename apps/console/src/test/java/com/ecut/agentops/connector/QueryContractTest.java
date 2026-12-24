package com.ecut.agentops.connector;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 查询契约兼容性与新字段序列化：时间窗元数据、溯源扩展、未获取标注。
 */
class QueryContractTest {

    @Test
    void legacyConstructorsKeepDefaultValues() {
        Query.QueryRequest request8 = new Query.QueryRequest("svc", "m", null,
                null, null, 5, "t-1", 9L);
        assertNull(request8.timeWindow());
        Query.QueryRequest request6 = new Query.QueryRequest("svc", "m", null, null, null, 5);
        assertNull(request6.incidentId());
        assertNull(request6.timeWindow());

        Query.Provenance p11 = new Query.Provenance("loki", 1L, "Loki", "default",
                "q", "默认窗口", true, 12, false, null, "2026-12-22T10:00:00");
        assertNull(p11.timeRangeSource());
        assertFalse(p11.windowClamped());
        assertFalse(p11.notObtained());
        assertTrue(p11.labelsApplied().isEmpty());

        Query.Provenance p12 = new Query.Provenance("loki", 1L, "Loki", "default",
                "q", "默认窗口", true, 12, false, null, "2026-12-22T10:00:00", null);
        assertTrue(p12.labelsApplied().isEmpty());
        assertFalse(p12.windowClamped());

        Query.QueryResult r10 = new Query.QueryResult("loki", false, null, null, null,
                null, null, 0, false, null);
        assertFalse(r10.notObtained());
        assertNull(r10.notObtainedReason());
        assertNull(r10.provenance());
    }

    @Test
    void timeWindowBuildsRequestedAndEffectiveText() {
        LocalDateTime start = LocalDateTime.of(2026, 12, 22, 8, 56, 7);
        LocalDateTime requestedEnd = LocalDateTime.of(2026, 12, 22, 9, 30, 7);
        LocalDateTime effectiveEnd = LocalDateTime.of(2026, 12, 22, 9, 8, 7);
        Query.TimeWindow window = Query.TimeWindow.ofIncident(start, requestedEnd, start, effectiveEnd,
                true, Query.TimeWindow.CLAMP_MAX_WINDOW);

        assertEquals(Query.TimeWindow.SOURCE_INCIDENT, window.source());
        assertTrue(window.clamped());
        assertEquals("max_window", window.clampReason());
        assertEquals("2026-12-22T08:56:07 ~ 2026-12-22T09:30:07", window.requestedWindowText());
        assertEquals("2026-12-22T08:56:07 ~ 2026-12-22T09:08:07", window.effectiveWindowText());

        Query.TimeWindow model = Query.TimeWindow.ofModel(start, effectiveEnd);
        assertEquals(Query.TimeWindow.SOURCE_MODEL, model.source());
        assertFalse(model.clamped());
        assertNull(model.clampReason());
        Query.TimeWindow dflt = Query.TimeWindow.ofDefault(null, null);
        assertEquals(Query.TimeWindow.SOURCE_DEFAULT, dflt.source());
        assertNull(dflt.effectiveWindowText());
    }

    @Test
    void notObtainedFactoryAndWithProvenancePreserveFlags() {
        Query.QueryResult r = Query.QueryResult.notObtained("prometheus", "retention_exceeded",
                "查询时间窗超出数据源保留期（保留最近 168 小时）");
        assertTrue(r.notObtained());
        assertEquals("retention_exceeded", r.notObtainedReason());
        assertFalse(r.mock());
        assertNotNull(r.error());
        assertNull(r.provenance());

        Query.Provenance prov = new Query.Provenance("prometheus", 1L, "Prometheus", "default",
                "up", "默认窗口", true, 3, false, null, "2026-12-22T10:00:00", java.util.Map.of(),
                Query.TimeWindow.SOURCE_INCIDENT, "a ~ b", "a ~ c", true, "max_window", true, "retention_exceeded");
        Query.QueryResult withProv = r.withProvenance(prov);
        assertTrue(withProv.notObtained());
        assertEquals("retention_exceeded", withProv.notObtainedReason());
        assertNotNull(withProv.provenance());
        assertEquals("retention_exceeded", withProv.provenance().notObtainedReason());

        Query.QueryResult flipped = withProv.withNotObtained(false, null);
        assertFalse(flipped.notObtained());
        assertNotNull(flipped.provenance());
    }

    @Test
    void provenanceJsonCarriesNewFields() throws Exception {
        Query.Provenance prov = new Query.Provenance("loki", 21L, "Loki 日志", "default",
                "service=\"product-service\"", "2026-12-22T08:56:07 ~ 2026-12-22T09:08:07",
                false, 37, true, "部分失败", "2026-12-22T09:08:08",
                java.util.Map.of("service", "product-service"),
                Query.TimeWindow.SOURCE_INCIDENT, "2026-12-22T08:56:07 ~ 2026-12-22T09:30:07",
                "2026-12-22T08:56:07 ~ 2026-12-22T09:08:07", true, "max_window", true, "retention_exceeded");
        Query.QueryResult result = Query.QueryResult.ofLogs("loki", java.util.List.of(), 0, false)
                .withProvenance(prov)
                .withNotObtained(true, "retention_exceeded");

        JsonNode json = new ObjectMapper().valueToTree(result);
        assertTrue(json.get("notObtained").asBoolean());
        assertEquals("retention_exceeded", json.get("notObtainedReason").asText());
        JsonNode p = json.get("provenance");
        assertEquals("incident", p.get("timeRangeSource").asText());
        assertEquals("2026-12-22T08:56:07 ~ 2026-12-22T09:30:07", p.get("requestedWindow").asText());
        assertEquals("2026-12-22T08:56:07 ~ 2026-12-22T09:08:07", p.get("effectiveWindow").asText());
        assertTrue(p.get("windowClamped").asBoolean());
        assertEquals("max_window", p.get("clampReason").asText());
        assertTrue(p.get("notObtained").asBoolean());
        assertEquals("retention_exceeded", p.get("notObtainedReason").asText());
    }
}
