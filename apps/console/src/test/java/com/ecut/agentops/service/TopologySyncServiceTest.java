package com.ecut.agentops.service;

import com.ecut.agentops.config.ProjectConfig;
import com.ecut.agentops.mapper.TopologySyncStateMapper;
import com.ecut.agentops.model.TopologyEdge;
import com.ecut.agentops.model.TopologyNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

/** 部署同步：新增/下线/恢复/锁定保护/无变化/失败留痕。 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class TopologySyncServiceTest {

    @Autowired
    private ManagedTopologyService managedTopologyService;
    @Autowired
    private TopologySyncStateMapper stateMapper;

    private final AtomicReference<List<String>> discovered = new AtomicReference<>(List.of());
    private ProjectConfig config;
    private TopologySyncService syncService;

    @BeforeEach
    void setUp() {
        config = Mockito.mock(ProjectConfig.class);
        when(config.topologyDiscoveryEnabled()).thenReturn(true);
        when(config.topologyExcludeNames()).thenReturn(List.of("mysql", "redis", "rabbitmq", "prometheus"));
        DeploymentDiscovery discovery = () -> discovered.get();
        syncService = new TopologySyncService(discovery, managedTopologyService, stateMapper, config);
        managedTopologyService.ensureSeed();
    }

    @Test
    void discoversNewServiceAndFiltersMiddleware() {
        discovered.set(List.of("gateway-service", "user-service", "product-service",
                "order-service", "payment-service", "notify-service", "new-service", "mysql"));

        TopologySyncService.SyncResult result = syncService.synchronize();

        assertTrue(result.changed());
        assertEquals(1, result.added());
        assertEquals(0, result.deactivated());
        assertTrue(result.discovered().contains("new-service"));
        assertFalse(result.discovered().contains("mysql"));
        assertEquals(2, managedTopologyService.current().version().getVersionNo());
        assertEquals("deploy_sync", managedTopologyService.current().version().getSource());
        TopologyNode added = managedTopologyService.current().nodes().stream()
                .filter(n -> "new-service".equals(n.getServiceName())).findFirst().orElseThrow();
        assertEquals("discovered", added.getSource());
        assertTrue(added.isActive());
        assertFalse(added.isLocked());
        assertNotNull(added.getFirstSeenAt());
        assertEquals("success", stateMapper.select().getLastStatus());
        assertNotNull(stateMapper.select().getLastSuccessAt());

        TopologySyncService.SyncResult second = syncService.synchronize();
        assertFalse(second.changed());
        assertEquals(2, managedTopologyService.current().version().getVersionNo());
        assertTrue(stateMapper.select().getLastMessage().contains("无结构变化"));
    }

    @Test
    void deactivatesMissingNodeButKeepsLockedAndManualNodes() {
        ManagedTopologyService.TopologySnapshot base = managedTopologyService.current();
        List<ManagedTopologyService.NodeInput> inputs = new ArrayList<>();
        for (TopologyNode n : base.nodes()) {
            inputs.add(new ManagedTopologyService.NodeInput(n.getServiceName(), n.getDisplayName(), n.getKind(),
                    "notify-service".equals(n.getServiceName()) || "rabbitmq".equals(n.getServiceName()), true));
        }
        inputs.add(new ManagedTopologyService.NodeInput("manual-svc", null, "business", false, true));
        List<ManagedTopologyService.EdgeInput> edgeInputs = new ArrayList<>();
        for (TopologyEdge e : base.edges()) {
            edgeInputs.add(new ManagedTopologyService.EdgeInput(e.getFromService(), e.getToService(), e.isLocked()));
        }
        managedTopologyService.saveManual(new ManagedTopologyService.SaveCommand(
                inputs, edgeInputs, "锁定 notify 并加手动节点", java.time.LocalDateTime.now()));
        assertEquals(2, managedTopologyService.current().version().getVersionNo());

        discovered.set(List.of("gateway-service", "product-service", "order-service", "payment-service"));
        TopologySyncService.SyncResult result = syncService.synchronize();

        assertTrue(result.changed());
        assertEquals(1, result.deactivated());
        ManagedTopologyService.TopologySnapshot current = managedTopologyService.current();
        assertEquals(3, current.version().getVersionNo());
        assertFalse(node(current, "user-service").isActive());
        assertTrue(node(current, "notify-service").isActive());
        assertTrue(node(current, "manual-svc").isActive());
        assertTrue(current.edges().size() >= 7);
    }

    @Test
    void rediscoversInactiveNodeAndReactivatesIt() {
        ManagedTopologyService.TopologySnapshot base = managedTopologyService.current();
        List<ManagedTopologyService.NodeInput> inputs = new ArrayList<>();
        for (TopologyNode n : base.nodes()) {
            inputs.add(new ManagedTopologyService.NodeInput(n.getServiceName(), n.getDisplayName(), n.getKind(),
                    false, !"user-service".equals(n.getServiceName())));
        }
        managedTopologyService.saveManual(new ManagedTopologyService.SaveCommand(
                inputs, List.of(), "先下线 user", java.time.LocalDateTime.now()));

        discovered.set(List.of("gateway-service", "user-service", "product-service",
                "order-service", "payment-service", "notify-service"));
        TopologySyncService.SyncResult result = syncService.synchronize();

        assertTrue(result.changed());
        assertEquals(1, result.reactivated());
        assertEquals(0, result.added());
        assertTrue(node(managedTopologyService.current(), "user-service").isActive());
    }

    @Test
    void failureRecordsStateAndKeepsExistingTopology() {
        DeploymentDiscovery broken = () -> {
            throw new IllegalStateException("SSH 发现命令超时（15 秒）");
        };
        syncService = new TopologySyncService(broken, managedTopologyService, stateMapper, config);

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> syncService.synchronize());

        assertTrue(error.getMessage().contains("部署同步失败"));
        assertTrue(error.getMessage().contains("超时"));
        assertEquals(1, managedTopologyService.current().version().getVersionNo());
        assertEquals("failed", stateMapper.select().getLastStatus());
        assertTrue(stateMapper.select().getLastMessage().contains("超时"));
        assertNotNull(stateMapper.select().getLastAttemptAt());
    }

    @Test
    void disabledDiscoveryRecordsFailure() {
        when(config.topologyDiscoveryEnabled()).thenReturn(false);

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> syncService.synchronize());

        assertTrue(error.getMessage().contains("停用"));
        assertEquals("failed", stateMapper.select().getLastStatus());
        assertEquals(1, managedTopologyService.current().version().getVersionNo());
    }

    private TopologyNode node(ManagedTopologyService.TopologySnapshot snapshot, String name) {
        return snapshot.nodes().stream()
                .filter(n -> name.equals(n.getServiceName())).findFirst().orElseThrow();
    }
}
