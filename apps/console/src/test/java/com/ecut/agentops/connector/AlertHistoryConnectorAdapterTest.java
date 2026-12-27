package com.ecut.agentops.connector;

import com.ecut.agentops.mapper.AlertMapper;
import com.ecut.agentops.model.AlertClusterRow;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 告警历史适配器：组织隔离、服务过滤、截断与探活。
 */
class AlertHistoryConnectorAdapterTest {

    private final AlertMapper alertMapper = Mockito.mock(AlertMapper.class);
    private final AlertHistoryConnectorAdapter adapter = new AlertHistoryConnectorAdapter(alertMapper);

    private AlertClusterRow row(long id, String service, String alertName) {
        return row(id, service, alertName, 9002L);
    }

    private AlertClusterRow row(long id, String service, String alertName, long incidentId) {
        AlertClusterRow row = new AlertClusterRow();
        row.setId(id);
        row.setIncidentId(incidentId);
        row.setServiceName(service);
        row.setAlertName(alertName);
        row.setRawPayload("{\"status\":\"firing\"}");
        row.setStatus("firing");
        row.setReceivedAt(LocalDateTime.of(2026, 12, 16, 13, 21, 17));
        return row;
    }

    @Test
    void executeScopesQueryToContextOrgAndFiltersByService() {
        when(alertMapper.selectCluster(eq(7L), any(), any())).thenReturn(List.of(
                row(1, "product-service", "http_p95"),
                row(2, "payment-service", "http_p95")));
        ConnectorContext ctx = new ConnectorContext(7L, 1L, "告警历史", "alert-history", Map.of());
        Query.QueryRequest req = new Query.QueryRequest(
                "product-service", null, List.of(), null, null, 10, null, null);

        Query.QueryResult result = adapter.execute(req, ctx);

        assertNotNull(result);
        assertFalse(result.mock());
        assertEquals("alert-history", result.source());
        assertEquals(1, result.alerts().size());
        assertEquals("product-service", result.alerts().get(0).service());
        assertFalse(result.truncated());
        ArgumentCaptor<LocalDateTime> from = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(alertMapper).selectCluster(eq(7L), from.capture(), any());
        assertNotNull(from.getValue());
    }

    @Test
    void executeFiltersToRequestIncidentWhenProvided() {
        when(alertMapper.selectCluster(eq(7L), any(), any())).thenReturn(List.of(
                row(1, "product-service", "http_p95", 9002L),
                row(2, "product-service", "http_p95", 9017L)));
        ConnectorContext ctx = new ConnectorContext(7L, 1L, "告警历史", "alert-history", Map.of());
        Query.QueryRequest req = new Query.QueryRequest(
                "product-service", null, List.of(), null, null, 10, null, 9017L);

        Query.QueryResult result = adapter.execute(req, ctx);

        assertEquals(1, result.alerts().size());
        assertEquals("alert-2", result.alerts().get(0).fingerprint());
        assertEquals("9017", result.alerts().get(0).labels().get("incidentId"));
    }

    @Test
    void executeFallsBackToDefaultOrgWhenContextOrgMissing() {
        when(alertMapper.selectCluster(
                eq(com.ecut.agentops.auth.AuthContext.DEFAULT_ORG_ID), any(), any()))
                .thenReturn(List.of());
        ConnectorContext ctx = new ConnectorContext(null, null, null, "alert-history", Map.of());

        Query.QueryResult result = adapter.execute(
                new Query.QueryRequest(null, null, List.of(), null, null, null, null, null), ctx);

        assertTrue(result.alerts().isEmpty());
        assertFalse(result.mock());
    }

    @Test
    void executeTruncatesAtLimit() {
        when(alertMapper.selectCluster(eq(7L), any(), any())).thenReturn(List.of(
                row(1, "product-service", "a"),
                row(2, "product-service", "b")));
        ConnectorContext ctx = new ConnectorContext(7L, 1L, "告警历史", "alert-history", Map.of());

        Query.QueryResult result = adapter.execute(
                new Query.QueryRequest(null, null, List.of(), null, null, 1, null, null), ctx);

        assertEquals(1, result.alerts().size());
        assertTrue(result.truncated());
    }

    @Test
    void probeUsesCountAndReportsFailure() {
        ConnectorContext ctx = new ConnectorContext(7L, 1L, "告警历史", "alert-history", Map.of());
        when(alertMapper.count()).thenReturn(5L);
        assertTrue(adapter.probe(ctx).available());
        when(alertMapper.count()).thenThrow(new RuntimeException("db down"));
        assertFalse(adapter.probe(ctx).available());
    }

    @Test
    void executeMapsStructuredFieldsFromAggregatedAlertmanagerPayload() {
        AlertClusterRow product = row(11, "product-service", "ServiceP95LatencyHigh", 9002L);
        product.setRawPayload("""
                {"status":"firing","alerts":[
                  {"status":"firing","labels":{"alertname":"ServiceP95LatencyHigh","service":"payment-service","severity":"high","rule":"http_latency","metric":"p95_ms","scale":"1000","threshold":"200"},"annotations":{"summary":"payment p95","value":"0.25"},"startsAt":"2026-12-16T13:20:01Z","endsAt":"2026-12-16T13:30:00Z"},
                  {"status":"firing","labels":{"alertname":"ServiceP95LatencyHigh","service":"product-service","severity":"high","rule":"http_latency","metric":"p95_ms","scale":"1000","threshold":"200"},"annotations":{"summary":"product p95 延迟超过 200ms","value":"0.35"},"startsAt":"2026-12-16T13:20:02Z","endsAt":"2026-12-16T13:30:00Z"}
                ]}
                """);
        when(alertMapper.selectCluster(eq(7L), any(), any())).thenReturn(List.of(product));
        ConnectorContext ctx = new ConnectorContext(7L, 1L, "告警历史", "alert-history", Map.of());

        Query.QueryResult result = adapter.execute(
                new Query.QueryRequest("product-service", null, List.of(), null, null, 10, null, null), ctx);

        Query.AlertItem item = result.alerts().get(0);
        assertEquals("alert-11", item.fingerprint());
        assertEquals("high", item.severity());
        assertEquals("http_latency", item.rule());
        assertEquals("p95_ms", item.metric());
        assertEquals(350.0, item.value(), 1e-9);
        assertEquals(200.0, item.threshold(), 1e-9);
        assertEquals(1000.0, item.scale(), 1e-9);
        assertEquals("product p95 延迟超过 200ms", item.summary());
        assertNotNull(item.startsAt());
        assertTrue(item.startsAt().startsWith("2026-12-16T"));
        assertNotEquals("2026-12-16T13:21:17", item.startsAt());
        assertNotNull(item.endsAt());
        assertTrue(item.endsAt().startsWith("2026-12-16T"));
        assertEquals("http_latency", item.labels().get("rule"));
        assertEquals("product-service", item.labels().get("service"));
        assertEquals("9002", item.labels().get("incidentId"));
    }

    @Test
    void executeMapsStructuredFieldsFromFlatPayload() {
        AlertClusterRow cpu = row(12, "product-service", "ServiceCpuHigh", 9002L);
        cpu.setRawPayload("{\"alertName\":\"ServiceCpuHigh\",\"serviceName\":\"product-service\","
                + "\"status\":\"firing\",\"severity\":\"high\",\"startsAt\":\"2026-12-16T13:21:00Z\","
                + "\"metric\":\"container_cpu_saturation_percent\",\"scale\":\"1\",\"threshold\":\"80\","
                + "\"value\":\"91.5\",\"summary\":\"容器 CPU 饱和\"}");
        when(alertMapper.selectCluster(eq(7L), any(), any())).thenReturn(List.of(cpu));
        ConnectorContext ctx = new ConnectorContext(7L, 1L, "告警历史", "alert-history", Map.of());

        Query.QueryResult result = adapter.execute(
                new Query.QueryRequest("product-service", null, List.of(), null, null, 10, null, null), ctx);

        Query.AlertItem item = result.alerts().get(0);
        assertEquals("high", item.severity());
        assertEquals("container_cpu_saturation_percent", item.metric());
        assertEquals(91.5, item.value(), 1e-9);
        assertEquals(80.0, item.threshold(), 1e-9);
        assertEquals(1.0, item.scale(), 1e-9);
        assertNull(item.rule());
        assertNull(item.endsAt());
        assertEquals("容器 CPU 饱和", item.summary());
    }

    @Test
    void executeFallsBackToLegacyFieldsWhenRawPayloadIsInvalid() {
        AlertClusterRow broken = row(13, "product-service", "ServiceCpuHigh", 9002L);
        broken.setRawPayload("not-json");
        when(alertMapper.selectCluster(eq(7L), any(), any())).thenReturn(List.of(broken));
        ConnectorContext ctx = new ConnectorContext(7L, 1L, "告警历史", "alert-history", Map.of());

        Query.QueryResult result = adapter.execute(
                new Query.QueryRequest("product-service", null, List.of(), null, null, 10, null, null), ctx);

        Query.AlertItem item = result.alerts().get(0);
        assertNull(item.severity());
        assertNull(item.metric());
        assertNull(item.rule());
        assertNull(item.endsAt());
        assertEquals("not-json", item.summary());
        assertEquals("2026-12-16T13:21:17", item.startsAt());
        assertEquals("product-service", item.labels().get("service"));
        assertEquals("9002", item.labels().get("incidentId"));
    }

    @Test
    void executeTreatsGoZeroEndsAtAsNull() {
        AlertClusterRow goZero = row(14, "product-service", "ServiceCpuHigh", 9002L);
        goZero.setRawPayload("{\"status\":\"firing\",\"alerts\":[{\"status\":\"firing\","
                + "\"labels\":{\"alertname\":\"ServiceCpuHigh\",\"service\":\"product-service\","
                + "\"severity\":\"high\",\"rule\":\"container_cpu\",\"metric\":\"container_cpu_saturation_percent\","
                + "\"scale\":\"1\",\"threshold\":\"80\"},\"annotations\":{\"summary\":\"cpu\",\"value\":\"90\"},"
                + "\"startsAt\":\"2026-12-16T13:21:00Z\",\"endsAt\":\"0001-01-01T00:00:00Z\"}]}");
        when(alertMapper.selectCluster(eq(7L), any(), any())).thenReturn(List.of(goZero));
        ConnectorContext ctx = new ConnectorContext(7L, 1L, "告警历史", "alert-history", Map.of());

        Query.QueryResult result = adapter.execute(
                new Query.QueryRequest("product-service", null, List.of(), null, null, 10, null, null), ctx);

        Query.AlertItem item = result.alerts().get(0);
        assertEquals("container_cpu_saturation_percent", item.metric());
        assertEquals(90.0, item.value(), 1e-9);
        assertNull(item.endsAt());
        assertEquals("container_cpu", item.rule());
    }
}
