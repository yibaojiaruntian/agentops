package com.ecut.agentops.service;

import com.ecut.agentops.mapper.DiagnosisReportMapper;
import com.ecut.agentops.model.DiagnosisReport;
import com.ecut.agentops.model.Incident;
import com.ecut.agentops.model.TopologyEdge;
import com.ecut.agentops.model.TopologyNode;
import com.ecut.agentops.model.TopologyVersion;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/** 事故拓扑改用受管拓扑：不可用原因、active 过滤与根因/下游标注、版本字段。 */
class TopologyServiceTest {

    private final ManagedTopologyService managedTopologyService = Mockito.mock(ManagedTopologyService.class);
    private final DiagnosisReportMapper reportMapper = Mockito.mock(DiagnosisReportMapper.class);
    private final TopologyService service = new TopologyService(managedTopologyService, reportMapper);

    private Incident incident() {
        Incident incident = new Incident();
        incident.setId(9007L);
        incident.setStartedAt(LocalDateTime.of(2026, 12, 19, 20, 44, 0));
        return incident;
    }

    @Test
    void returnsUnavailableReasonWhenNoManagedVersionExists() {
        when(reportMapper.selectLatestByIncident(9007L)).thenReturn(null);
        when(managedTopologyService.resolveForIncident(any(Incident.class))).thenReturn(null);

        TopologyService.TopologyView view = service.of(incident(), Set.of());

        assertFalse(view.available());
        assertEquals(TopologyService.UNAVAILABLE_NO_TOPOLOGY, view.error());
        assertTrue(view.nodes().isEmpty());
        assertTrue(view.edges().isEmpty());
        assertNull(view.versionNo());
    }

    @Test
    void usesManagedVersionFiltersInactiveAndOverlaysStatuses() {
        DiagnosisReport report = new DiagnosisReport();
        report.setRootCauseService("product-service");
        when(reportMapper.selectLatestByIncident(9007L)).thenReturn(report);

        TopologyVersion version = new TopologyVersion();
        version.setId(21L);
        version.setVersionNo(7);
        version.setSource("manual");
        version.setEffectiveFrom(LocalDateTime.of(2026, 12, 19, 10, 0, 0));
        ManagedTopologyService.TopologySnapshot snapshot = new ManagedTopologyService.TopologySnapshot(
                version,
                List.of(node("product-service", "商品", "business", true),
                        node("payment-service", null, "business", true),
                        node("gateway-service", null, "business", true),
                        node("user-service", null, "business", true),
                        node("order-service", null, "business", false)),
                List.of(edge("product-service", "payment-service", "seed"),
                        edge("product-service", "order-service", "manual"),
                        edge("gateway-service", "product-service", "trace")));
        when(managedTopologyService.resolveForIncident(any(Incident.class))).thenReturn(snapshot);

        TopologyService.TopologyView view = service.of(incident(), Set.of("gateway-service"));

        assertTrue(view.available());
        assertEquals(7, view.versionNo());
        assertEquals("manual", view.versionSource());
        assertEquals("2026-12-19 10:00:00", view.effectiveFrom());
        assertEquals("product-service", view.root());
        assertEquals(4, view.nodes().size());
        assertEquals(2, view.edges().size());
        assertEquals("root", statusOf(view, "product-service"));
        assertEquals("affected", statusOf(view, "payment-service"));
        assertEquals("suspect", statusOf(view, "gateway-service"));
        assertEquals("healthy", statusOf(view, "user-service"));
        assertTrue(view.nodes().stream().noneMatch(n -> "order-service".equals(n.service())));
        assertTrue(view.nodes().stream().allMatch(n -> n.spanCount() == 0 && n.selfDurationMs() == 0.0));
        assertTrue(view.edges().stream().noneMatch(e -> "order-service".equals(e.to())));
        assertEquals("seed", view.edges().stream()
                .filter(e -> "product-service".equals(e.from()) && "payment-service".equals(e.to()))
                .findFirst().orElseThrow().source());
        assertEquals(0, view.traceCount());
        assertEquals(0, view.spanCount());
    }

    private String statusOf(TopologyService.TopologyView view, String service) {
        return view.nodes().stream().filter(n -> service.equals(n.service()))
                .findFirst().orElseThrow().status();
    }

    private TopologyNode node(String name, String displayName, String kind, boolean active) {
        TopologyNode n = new TopologyNode();
        n.setServiceName(name);
        n.setDisplayName(displayName);
        n.setKind(kind);
        n.setSource("seed");
        n.setActive(active);
        return n;
    }

    private TopologyEdge edge(String from, String to, String source) {
        TopologyEdge e = new TopologyEdge();
        e.setFromService(from);
        e.setToService(to);
        e.setSource(source);
        return e;
    }
}
