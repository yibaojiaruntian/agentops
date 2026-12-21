package com.ecut.agentops.service;

import com.ecut.agentops.auth.AuthContext;
import com.ecut.agentops.connector.ConnectorService;
import com.ecut.agentops.model.Connector;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

/** 首次引导状态就绪规则（只读聚合，不触发种子写入）。 */
class OnboardingServiceTest {

    private final ConnectorService connectorService = Mockito.mock(ConnectorService.class);
    private final ManagedTopologyService topologyService = Mockito.mock(ManagedTopologyService.class);
    private final OnboardingService service = new OnboardingService(connectorService, topologyService);

    @AfterEach
    void clearAuth() {
        AuthContext.clear();
    }

    private static ConnectorService.ConnectorView connector(String status) {
        ConnectorService.ConnectorView view = new ConnectorService.ConnectorView();
        view.setStatus(status);
        return view;
    }

    private static ManagedTopologyService.VersionView version(int versionNo, String source, int nodes, int edges) {
        List<ManagedTopologyService.NodeView> nodeViews = java.util.stream.IntStream.range(0, nodes)
                .mapToObj(i -> new ManagedTopologyService.NodeView("svc" + i, "svc" + i, "business",
                        source, false, true, null, null))
                .toList();
        List<ManagedTopologyService.EdgeView> edgeViews = java.util.stream.IntStream.range(0, edges)
                .mapToObj(i -> new ManagedTopologyService.EdgeView("svc0", "svc1", source, false))
                .toList();
        return new ManagedTopologyService.VersionView(1L, versionNo, null, source, "note",
                null, nodeViews, edgeViews);
    }

    @Test
    void defaultOrgSeedTopologyCountsAsReady() {
        when(connectorService.list(1L)).thenReturn(List.of(
                connector(Connector.STATUS_CONNECTED), connector(Connector.STATUS_DISCONNECTED)));
        when(topologyService.latestViewOrNull(1L)).thenReturn(version(1, ManagedTopologyService.SOURCE_SEED, 6, 7));

        OnboardingService.OnboardingView view = service.status(1L);

        assertTrue(view.completed());
        assertTrue(view.connectors().ready());
        assertEquals(2, view.connectors().total());
        assertEquals(1, view.connectors().connected());
        assertTrue(view.topology().ready());
        assertEquals(1, view.topology().versionNo());
        assertEquals(6, view.topology().nodeCount());
        assertEquals(7, view.topology().edgeCount());
        assertEquals("seed", view.topology().source());
        assertTrue(view.topology().hint().contains("就绪"));
    }

    @Test
    void nonDefaultOrgSeedTopologyIsNotReady() {
        when(connectorService.list(2L)).thenReturn(List.of(connector(Connector.STATUS_CONNECTED)));
        when(topologyService.latestViewOrNull(2L)).thenReturn(version(1, ManagedTopologyService.SOURCE_SEED, 6, 7));

        OnboardingService.OnboardingView view = service.status(2L);

        assertTrue(view.connectors().ready());
        assertFalse(view.topology().ready(), "非默认组织的种子拓扑不算完成");
        assertFalse(view.completed());
        assertTrue(view.topology().hint().contains("种子"));
    }

    @Test
    void nonDefaultOrgManualTopologyIsReady() {
        when(connectorService.list(2L)).thenReturn(List.of(connector(Connector.STATUS_CONNECTED)));
        when(topologyService.latestViewOrNull(2L)).thenReturn(version(2, "manual", 3, 2));

        OnboardingService.OnboardingView view = service.status(2L);

        assertTrue(view.topology().ready());
        assertTrue(view.completed());
    }

    @Test
    void noConnectedConnectorMeansNotReady() {
        when(connectorService.list(1L)).thenReturn(List.of(
                connector(Connector.STATUS_DISCONNECTED), connector(Connector.STATUS_MOCK)));
        when(topologyService.latestViewOrNull(1L)).thenReturn(version(1, "manual", 2, 1));

        OnboardingService.OnboardingView view = service.status(1L);

        assertFalse(view.connectors().ready());
        assertEquals(2, view.connectors().total());
        assertEquals(0, view.connectors().connected(), "Mock 状态不计入已连接");
        assertFalse(view.completed());
        assertTrue(view.connectors().hint().contains("连接"));
    }

    @Test
    void mockOnlyConnectorDoesNotCountAsConnected() {
        when(connectorService.list(1L)).thenReturn(List.of(connector(Connector.STATUS_MOCK)));
        when(topologyService.latestViewOrNull(1L)).thenReturn(version(1, "manual", 1, 0));

        OnboardingService.OnboardingView view = service.status(1L);

        assertFalse(view.connectors().ready());
        assertEquals(1, view.connectors().total());
        assertEquals(0, view.connectors().connected());
    }

    @Test
    void missingTopologyVersionIsNotReady() {
        when(connectorService.list(3L)).thenReturn(List.of(connector(Connector.STATUS_CONNECTED)));
        when(topologyService.latestViewOrNull(3L)).thenReturn(null);

        OnboardingService.OnboardingView view = service.status(3L);

        assertFalse(view.topology().ready());
        assertEquals(0, view.topology().versionNo());
        assertEquals(0, view.topology().nodeCount());
        assertEquals(0, view.topology().edgeCount());
        assertNull(view.topology().source());
        assertFalse(view.completed());
        assertTrue(view.topology().hint().contains("拓扑"));
    }

    @Test
    void emptyTopologyNodesIsNotReady() {
        when(connectorService.list(1L)).thenReturn(List.of(connector(Connector.STATUS_CONNECTED)));
        when(topologyService.latestViewOrNull(1L)).thenReturn(version(3, "manual", 0, 0));

        OnboardingService.OnboardingView view = service.status(1L);

        assertFalse(view.topology().ready());
        assertFalse(view.completed());
    }

    @Test
    void statusUsesAuthContextOrg() {
        AuthContext.set(new AuthContext.Principal(9L, "u", "用户", 5L, AuthContext.ROLE_ADMIN));
        when(connectorService.list(5L)).thenReturn(List.of());
        when(topologyService.latestViewOrNull(5L)).thenReturn(version(1, "manual", 1, 0));

        OnboardingService.OnboardingView view = service.status();

        assertFalse(view.connectors().ready());
        assertEquals(0, view.connectors().total());
        Mockito.verify(connectorService).list(5L);
        Mockito.verify(topologyService).latestViewOrNull(5L);
    }
}
