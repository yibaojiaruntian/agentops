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
import static org.junit.jupiter.api.Assertions.assertNotNull;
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
}
