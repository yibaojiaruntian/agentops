package com.ecut.agentops.connector;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Prometheus 适配器的响应解析验证（用真实采集样本中的指标格式）。
 */
class PrometheusConnectorAdapterTest {

    private final PrometheusConnectorAdapter adapter = new PrometheusConnectorAdapter();

    /** 构造真实 Prometheus query_range 响应形态的 JSON。 */
    private String sampleResponse() {
        return "{\"status\":\"success\",\"data\":{\"resultType\":\"matrix\",\"result\":["
                + "{\"metric\":{\"__name__\":\"http_server_requests_seconds\","
                + "\"service\":\"order-service\",\"quantile\":\"0.95\","
                + "\"status\":\"200\"},\"values\":[[1797417607,\"0.002850816\"],[1797417612,\"0.0031\"]]}"
                + "]}}";
    }

    @Test
    void parsesRealisticMatrixResponse() throws Exception {
        JsonNode data = new ObjectMapper().readTree(sampleResponse()).path("data");
        java.util.List<Query.Series> series = adapter.parseSeries(data);
        assertEquals(1, series.size());
        Query.Series s = series.get(0);
        assertEquals("http_server_requests_seconds", s.metric());
        assertEquals("order-service", s.labels().get("service"));
        assertEquals("0.95", s.labels().get("quantile"));
        assertEquals(2, s.points().size());
        assertEquals(1797417607L, s.points().get(0).timestampEpochSecond());
        assertEquals(0.002850816, s.points().get(0).value(), 1e-9);
    }

    @Test
    void emptyResultYieldsNoSeries() throws Exception {
        JsonNode data = new ObjectMapper()
                .readTree("{\"resultType\":\"matrix\",\"result\":[]}").path("data");
        assertTrue(adapter.parseSeries(data).isEmpty());
    }

    @Test
    void promQlFiltersByServiceWhenGiven() {
        Query.QueryRequest req = new Query.QueryRequest("order-service", "jvm_memory_used_bytes",
                java.util.List.of(), null, null, null);
        assertEquals("jvm_memory_used_bytes{service=\"order-service\"}", adapter.buildPromQl(req));
    }

    @Test
    void promQlWrapsCounterInRateWhenRateWindowGiven() {
        Query.QueryRequest scoped = new Query.QueryRequest("product-service",
                "process_container_cpu_usage_seconds", java.util.List.of(), null, null, null, null, null, null, "1m");
        assertEquals("rate(process_container_cpu_usage_seconds{service=\"product-service\"}[1m])",
                adapter.buildPromQl(scoped));
        Query.QueryRequest all = new Query.QueryRequest(null,
                "process_container_cpu_usage_seconds", java.util.List.of(), null, null, null, null, null, null, "1m");
        assertEquals("rate(process_container_cpu_usage_seconds[1m])", adapter.buildPromQl(all));
    }

    @Test
    void promQlRejectsIllegalRateWindow() {
        Query.QueryRequest bad = new Query.QueryRequest("product-service",
                "process_container_cpu_usage_seconds", java.util.List.of(), null, null, null, null, null, null, "1m]) or up");
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> adapter.buildPromQl(bad));
    }

    @Test
    void promQlWithoutServiceHasNoFilter() {
        Query.QueryRequest req = Query.QueryRequest.of(null, "jvm_memory_used_bytes");
        assertEquals("jvm_memory_used_bytes", adapter.buildPromQl(req));
        assertFalse(adapter.buildPromQl(req).contains("service="));
    }

    /** 即时查询响应形态：单点 value 而不是 values 数组。 */
    private String instantSampleResponse() {
        return "{\"status\":\"success\",\"data\":{\"resultType\":\"vector\",\"result\":["
                + "{\"metric\":{\"__name__\":\"up\",\"service\":\"order-service\",\"job\":\"order-service\"},"
                + "\"value\":[1797651289,\"1\"]}"
                + "]}}";
    }

    @Test
    void parsesInstantVectorValueAsSinglePoint() throws Exception {
        JsonNode data = new ObjectMapper().readTree(instantSampleResponse()).path("data");
        java.util.List<Query.Series> series = adapter.parseSeries(data);
        assertEquals(1, series.size());
        Query.Series s = series.get(0);
        assertEquals("up", s.metric());
        assertEquals(1, s.points().size());
        assertEquals(1797651289L, s.points().get(0).timestampEpochSecond());
        assertEquals(1.0, s.points().get(0).value(), 1e-9);
    }

    @Test
    void skipsNaNValues() throws Exception {
        JsonNode data = new ObjectMapper().readTree(
                "{\"resultType\":\"vector\",\"result\":[{\"metric\":{\"__name__\":\"x\"},"
                        + "\"value\":[100,\"NaN\"]}]}");
        java.util.List<Query.Series> series = adapter.parseSeries(data);
        assertEquals(1, series.size());
        assertTrue(series.get(0).points().isEmpty());
    }

    @Test
    void missingBaseUrlInContextReturnsReadableError() {
        ConnectorContext ctx = new ConnectorContext(1L, 1L, "Prometheus 指标", "prometheus", java.util.Map.of());
        Query.QueryResult r = adapter.execute(Query.QueryRequest.of("order-service", "up"), ctx);
        assertTrue(r.error() != null && r.error().contains("未配置 Prometheus 地址"), r.error());
        assertFalse(adapter.probe(ctx).available());
    }
}
