package com.ecut.agentops.service;

import com.ecut.agentops.mapper.IncidentMapper;
import com.ecut.agentops.model.Incident;
import com.ecut.agentops.model.IncidentSource;
import com.ecut.agentops.model.TopologyEdge;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class IncidentCorrelationServiceTest {

    private final IncidentMapper incidentMapper = Mockito.mock(IncidentMapper.class);
    private final ManagedTopologyService topologyService = Mockito.mock(ManagedTopologyService.class);
    private IncidentCorrelationService service;

    private static List<TopologyEdge> seedEdges() {
        return List.of(
                edge("gateway-service", "user-service"),
                edge("gateway-service", "product-service"),
                edge("gateway-service", "order-service"),
                edge("order-service", "product-service"),
                edge("order-service", "payment-service"),
                edge("order-service", "notify-service"),
                edge("payment-service", "product-service"));
    }

    private static TopologyEdge edge(String from, String to) {
        TopologyEdge e = new TopologyEdge();
        e.setFromService(from);
        e.setToService(to);
        e.setSource("seed");
        return e;
    }

    private static Incident incident(long id, String service, String title, LocalDateTime startedAt) {
        Incident i = new Incident();
        i.setId(id);
        i.setOrgId(1L);
        i.setServiceName(service);
        i.setTitle(title);
        i.setSource(IncidentSource.webhook);
        i.setStartedAt(startedAt);
        return i;
    }

    @BeforeEach
    void setUp() {
        service = new IncidentCorrelationService(incidentMapper, topologyService);
        ManagedTopologyService.TopologySnapshot snapshot =
                new ManagedTopologyService.TopologySnapshot(null, List.of(), seedEdges());
        when(topologyService.resolveForIncident(any())).thenReturn(snapshot);
        when(topologyService.activeEdges(any())).thenReturn(seedEdges());
        when(incidentMapper.selectByGroup(anyLong(), anyString())).thenReturn(List.of());
        when(incidentMapper.updateGroup(anyLong(), anyString(), any(), any())).thenReturn(1);
    }

    @Test
    void upstreamSymptomJoinsDownstreamRoot() {
        LocalDateTime t0 = LocalDateTime.of(2026, 12, 25, 12, 0, 0);
        Incident product = incident(100L, "product-service", "ServiceCpuHigh", t0);
        Incident gateway = incident(101L, "gateway-service", "ServiceP95LatencyHigh", t0.plusSeconds(30));
        when(incidentMapper.selectAlertIncidentsBetween(eq(1L), any(), any())).thenReturn(List.of(product));

        IncidentCorrelationService.LinkResult result = service.linkNewIncident(gateway);

        assertTrue(result.grouped());
        assertEquals("GRP-100", result.incidentGroup());
        assertEquals(100L, result.rootIncidentId());
        assertEquals(100L, result.parentIncidentId());
        assertEquals("GRP-100", product.getIncidentGroup());
        assertNull(product.getParentIncidentId());
        assertEquals("GRP-100", gateway.getIncidentGroup());
        assertEquals(100L, gateway.getParentIncidentId());
        verify(incidentMapper).updateGroup(eq(100L), eq("GRP-100"), isNull(), any());
        verify(incidentMapper).updateGroup(eq(101L), eq("GRP-100"), eq(100L), any());
    }

    @Test
    void newDownstreamIncidentBecomesRootAndReparentsExistingSymptom() {
        LocalDateTime t0 = LocalDateTime.of(2026, 12, 25, 12, 0, 0);
        Incident gateway = incident(200L, "gateway-service", "ServiceP95LatencyHigh", t0);
        Incident product = incident(201L, "product-service", "ServiceCpuHigh", t0.plusSeconds(30));
        when(incidentMapper.selectAlertIncidentsBetween(eq(1L), any(), any())).thenReturn(List.of(gateway));

        IncidentCorrelationService.LinkResult result = service.linkNewIncident(product);

        assertEquals("GRP-200", result.incidentGroup());
        assertEquals(201L, result.rootIncidentId());
        assertNull(result.parentIncidentId());
        assertEquals(201L, gateway.getParentIncidentId());
        assertNull(product.getParentIncidentId());
        verify(incidentMapper).updateGroup(eq(200L), eq("GRP-200"), eq(201L), any());
        verify(incidentMapper).updateGroup(eq(201L), eq("GRP-200"), isNull(), any());
    }

    @Test
    void candidateOutsideClusterWindowIsNotGrouped() {
        LocalDateTime t0 = LocalDateTime.of(2026, 12, 25, 12, 0, 0);
        Incident payment = incident(300L, "payment-service", "ServiceCpuHigh", t0.minusMinutes(6));
        Incident gateway = incident(301L, "gateway-service", "ServiceP95LatencyHigh", t0);
        when(incidentMapper.selectAlertIncidentsBetween(eq(1L), any(), any())).thenReturn(List.of(payment));

        IncidentCorrelationService.LinkResult result = service.linkNewIncident(gateway);

        assertFalse(result.grouped());
        verify(incidentMapper, never()).updateGroup(anyLong(), anyString(), any(), any());
    }

    @Test
    void servicesWithoutDirectedPathAreNotGrouped() {
        LocalDateTime t0 = LocalDateTime.of(2026, 12, 25, 12, 0, 0);
        Incident user = incident(400L, "user-service", "ServiceP95LatencyHigh", t0);
        Incident notify = incident(401L, "notify-service", "ServiceP95LatencyHigh", t0.plusSeconds(20));
        when(incidentMapper.selectAlertIncidentsBetween(eq(1L), any(), any())).thenReturn(List.of(user));

        IncidentCorrelationService.LinkResult result = service.linkNewIncident(notify);

        assertFalse(result.grouped());
        verify(incidentMapper, never()).updateGroup(anyLong(), anyString(), any(), any());
    }

    @Test
    void manualIncidentAndSameServiceCandidateAreIgnored() {
        LocalDateTime t0 = LocalDateTime.of(2026, 12, 25, 12, 0, 0);
        Incident manual = incident(500L, "product-service", "ServiceCpuHigh", t0);
        manual.setSource(IncidentSource.manual);
        Incident sameSvc = incident(501L, "gateway-service", "ServiceCpuHigh", t0);
        Incident gateway = incident(502L, "gateway-service", "ServiceP95LatencyHigh", t0.plusSeconds(10));
        when(incidentMapper.selectAlertIncidentsBetween(eq(1L), any(), any()))
                .thenReturn(List.of(manual, sameSvc));

        IncidentCorrelationService.LinkResult result = service.linkNewIncident(gateway);

        assertFalse(result.grouped());
    }

    @Test
    void resourceAlertPreferredOverLatencyWhenDownstreamTie() {
        LocalDateTime t0 = LocalDateTime.of(2026, 12, 25, 12, 0, 0);
        Incident notify = incident(600L, "notify-service", "ServiceP95LatencyHigh", t0);
        Incident product = incident(601L, "product-service", "ServiceCpuHigh", t0.plusSeconds(10));
        Incident root = IncidentCorrelationService.pickRoot(List.of(notify, product), List.of());
        assertEquals(601L, root.getId());
    }

    @Test
    void reachabilityIsDirectedAcrossMultipleHops() {
        var related = IncidentCorrelationService.relatedServices("gateway-service", seedEdges());
        assertTrue(related.contains("product-service"));
        assertTrue(related.contains("payment-service"));
        assertTrue(related.contains("notify-service"));
        assertFalse(related.contains("gateway-service"));
        var productRelated = IncidentCorrelationService.relatedServices("product-service", seedEdges());
        assertFalse(productRelated.contains("notify-service"));
        assertTrue(productRelated.contains("gateway-service"));
    }
}
