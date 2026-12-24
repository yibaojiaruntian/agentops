package com.ecut.agentops.service;

import com.ecut.agentops.mapper.AlertMapper;
import com.ecut.agentops.mapper.DiagnosisReportMapper;
import com.ecut.agentops.model.AlertClusterRow;
import com.ecut.agentops.model.DiagnosisReport;
import com.ecut.agentops.model.Incident;
import com.ecut.agentops.model.TopologyEdge;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * 告警漏斗的单元测试：数量守恒、下游剥离、无报告不剥离、同服务合并计数。
 */
class AlertFunnelServiceTest {

    private final AlertMapper alertMapper = Mockito.mock(AlertMapper.class);
    private final DiagnosisReportMapper reportMapper = Mockito.mock(DiagnosisReportMapper.class);
    private final ManagedTopologyService managedTopologyService = Mockito.mock(ManagedTopologyService.class);

    private AlertFunnelService service() {
        return new AlertFunnelService(alertMapper, reportMapper, managedTopologyService);
    }

    private Incident incident() {
        Incident incident = new Incident();
        incident.setId(9002L);
        incident.setServiceName("product-service");
        incident.setStartedAt(LocalDateTime.of(2026, 12, 16, 13, 21, 17));
        return incident;
    }

    private AlertClusterRow row(long id, String service) {
        AlertClusterRow row = new AlertClusterRow();
        row.setId(id);
        row.setIncidentId(9002L);
        row.setServiceName(service);
        row.setAlertName("http_p95");
        row.setRawPayload("{\"metric\":\"p95_ms\",\"value\":350.22,\"threshold\":200}");
        row.setStatus("resolved");
        row.setReceivedAt(LocalDateTime.of(2026, 12, 16, 13, 21, 17));
        return row;
    }

    private void withTopology(String from, String to) {
        ManagedTopologyService.TopologySnapshot snapshot =
                new ManagedTopologyService.TopologySnapshot(null, List.of(), List.of());
        when(managedTopologyService.resolveForIncident(any(Incident.class))).thenReturn(snapshot);
        TopologyEdge edge = new TopologyEdge();
        edge.setFromService(from);
        edge.setToService(to);
        edge.setSource("seed");
        when(managedTopologyService.activeEdges(snapshot)).thenReturn(List.of(edge));
    }

    @Test
    void countsAreConservedWhenRootKnown() {
        when(reportMapper.selectLatestByIncident(9002L)).thenReturn(report("product-service"));
        when(alertMapper.selectCluster(any(), any(), any())).thenReturn(List.of(
                row(1, "gateway-service"),
                row(2, "product-service"),
                row(3, "payment-service"),
                row(4, "order-service")));
        withTopology("product-service", "payment-service");

        AlertFunnelService.FunnelView funnel = service().build(incident());

        assertEquals(4, funnel.stages().raw());
        assertEquals(1, funnel.stages().stripped());
        assertEquals(1, funnel.stages().candidate());
        assertEquals(2, funnel.stages().pending());
        assertEquals(1, funnel.stages().candidateServices());
        assertTrue(funnel.conserved());
        assertEquals(4, funnel.stages().stripped() + funnel.stages().candidate()
                + funnel.stages().pending());
    }

    @Test
    void downstreamAlertIsStripped() {
        when(reportMapper.selectLatestByIncident(9002L)).thenReturn(report("product-service"));
        when(alertMapper.selectCluster(any(), any(), any())).thenReturn(List.of(
                row(1, "product-service"), row(2, "payment-service")));
        withTopology("product-service", "payment-service");

        AlertFunnelService.FunnelView funnel = service().build(incident());

        AlertFunnelService.FunnelItem stripped = funnel.items().stream()
                .filter(i -> "payment-service".equals(i.service())).findFirst().orElseThrow();
        assertEquals(AlertFunnelService.DECISION_STRIPPED, stripped.decision());
        assertTrue(stripped.reason().contains("下游"), stripped.reason());
    }

    @Test
    void withoutReportNothingIsStripped() {
        when(reportMapper.selectLatestByIncident(9002L)).thenReturn(null);
        when(alertMapper.selectCluster(any(), any(), any())).thenReturn(List.of(
                row(1, "gateway-service"), row(2, "product-service")));

        AlertFunnelService.FunnelView funnel = service().build(incident());

        assertEquals(2, funnel.stages().raw());
        assertEquals(0, funnel.stages().stripped());
        assertEquals(0, funnel.stages().candidate());
        assertEquals(2, funnel.stages().pending());
        assertTrue(funnel.conserved());
    }

    @Test
    void sameServiceAlertsCountAsOneCandidateService() {
        when(reportMapper.selectLatestByIncident(9002L)).thenReturn(report("product-service"));
        List<AlertClusterRow> rows = new ArrayList<>();
        rows.add(row(1, "product-service"));
        rows.add(row(2, "product-service"));
        when(alertMapper.selectCluster(any(), any(), any())).thenReturn(rows);
        withTopology("product-service", "payment-service");

        AlertFunnelService.FunnelView funnel = service().build(incident());

        assertEquals(2, funnel.stages().candidate());
        assertEquals(1, funnel.stages().candidateServices());
        assertTrue(funnel.conserved());
    }

    @Test
    void extractsMetricValueAndThresholdFromPayload() {
        when(reportMapper.selectLatestByIncident(9002L)).thenReturn(report("product-service"));
        when(alertMapper.selectCluster(any(), any(), any())).thenReturn(List.of(row(1, "product-service")));
        withTopology("product-service", "payment-service");

        AlertFunnelService.FunnelView funnel = service().build(incident());

        AlertFunnelService.FunnelItem item = funnel.items().get(0);
        assertEquals("p95_ms", item.metric());
        assertEquals(350.22, item.value(), 0.001);
        assertEquals(200.0, item.threshold(), 0.001);
    }

    @Test
    void clusterAlertsScopedToIncidentOrgAndFallsBackToDefaultOrg() {
        when(alertMapper.selectCluster(any(), any(), any())).thenReturn(List.of());
        Incident scoped = incident();
        scoped.setOrgId(7L);
        service().clusterAlerts(scoped);
        Mockito.verify(alertMapper).selectCluster(Mockito.eq(7L), any(), any());

        Mockito.clearInvocations(alertMapper);
        Incident legacy = incident();
        legacy.setOrgId(null);
        service().clusterAlerts(legacy);
        Mockito.verify(alertMapper).selectCluster(
                Mockito.eq(com.ecut.agentops.auth.AuthContext.DEFAULT_ORG_ID), any(), any());
    }

    private DiagnosisReport report(String root) {
        DiagnosisReport r = new DiagnosisReport();
        r.setId(1L);
        r.setIncidentId(9002L);
        r.setMethod("agent");
        r.setVerdict("likely");
        r.setConfidence("moderate");
        r.setRootCauseService(root);
        r.setFaultType("cpu");
        return r;
    }
}
