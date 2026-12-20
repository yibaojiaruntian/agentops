package com.ecut.agentops.service;

import com.ecut.agentops.mapper.TopologyVersionMapper;
import com.ecut.agentops.model.Incident;
import com.ecut.agentops.model.TopologyNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 受管拓扑服务：种子、人工保存校验、版本选择与回滚。 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class ManagedTopologyServiceTest {

    @Autowired
    private ManagedTopologyService service;
    @Autowired
    private TopologyVersionMapper versionMapper;

    @Test
    void ensureSeedCreatesVersionOneWithSixServicesAndKnownEdges() {
        ManagedTopologyService.TopologySnapshot snapshot = service.ensureSeed();

        assertEquals(1, snapshot.version().getVersionNo());
        assertEquals("seed", snapshot.version().getSource());
        assertEquals(6, snapshot.nodes().size());
        assertEquals(7, snapshot.edges().size());
        assertTrue(snapshot.nodes().stream().allMatch(TopologyNode::isActive));
        assertTrue(snapshot.nodes().stream().anyMatch(n -> "gateway-service".equals(n.getServiceName())));
        assertTrue(snapshot.edges().stream().anyMatch(e ->
                "order-service".equals(e.getFromService()) && "payment-service".equals(e.getToService())));

        ManagedTopologyService.TopologySnapshot again = service.ensureSeed();
        assertEquals(1, again.version().getVersionNo());
        assertEquals(1L, versionMapper.count(1L));
    }

    @Test
    void saveManualCreatesNewVersionAndInheritsOldMetadata() {
        service.ensureSeed();
        LocalDateTime effective = LocalDateTime.of(2026, 12, 19, 22, 0, 0);
        ManagedTopologyService.TopologySnapshot saved = service.saveManual(new ManagedTopologyService.SaveCommand(
                List.of(
                        new ManagedTopologyService.NodeInput("gateway-service", "网关", "business", true, true),
                        new ManagedTopologyService.NodeInput("product-service", null, "business", false, true),
                        new ManagedTopologyService.NodeInput("custom-db", "外部库", "external", false, true)),
                List.of(new ManagedTopologyService.EdgeInput("gateway-service", "product-service", true)),
                "新增外部库", effective));

        assertEquals(2, saved.version().getVersionNo());
        assertEquals("manual", saved.version().getSource());
        assertEquals("新增外部库", saved.version().getNote());
        assertEquals(effective, saved.version().getEffectiveFrom());
        TopologyNode gateway = saved.nodes().stream()
                .filter(n -> "gateway-service".equals(n.getServiceName())).findFirst().orElseThrow();
        assertEquals("网关", gateway.getDisplayName());
        assertEquals("seed", gateway.getSource());
        assertTrue(gateway.isLocked());
        assertTrue(gateway.isActive());
        TopologyNode db = saved.nodes().stream()
                .filter(n -> "custom-db".equals(n.getServiceName())).findFirst().orElseThrow();
        assertEquals("manual", db.getSource());
        assertEquals("external", db.getKind());
        assertTrue(saved.edges().get(0).isLocked());
        assertEquals("seed", saved.edges().get(0).getSource());

        ManagedTopologyService.VersionView v1 = service.listVersions().stream()
                .filter(v -> v.versionNo() == 1).findFirst().orElseThrow();
        assertEquals(6, v1.nodes().size());
        assertEquals(7, v1.edges().size());
    }

    @Test
    void invalidDraftsAreRejectedWithoutCreatingVersion() {
        service.ensureSeed();
        LocalDateTime now = LocalDateTime.now();
        List<ManagedTopologyService.NodeInput> oneNode = List.of(
                new ManagedTopologyService.NodeInput("gateway-service", null, "business", false, true));

        assertThrows(IllegalArgumentException.class, () -> service.saveManual(
                new ManagedTopologyService.SaveCommand(List.of(), List.of(), null, now)));
        assertThrows(IllegalArgumentException.class, () -> service.saveManual(
                new ManagedTopologyService.SaveCommand(List.of(
                        new ManagedTopologyService.NodeInput("a", null, "business", false, true),
                        new ManagedTopologyService.NodeInput("a", null, "business", false, true)),
                        List.of(), null, now)));
        assertThrows(IllegalArgumentException.class, () -> service.saveManual(
                new ManagedTopologyService.SaveCommand(oneNode,
                        List.of(new ManagedTopologyService.EdgeInput("gateway-service", "ghost", false)), null, now)));
        assertThrows(IllegalArgumentException.class, () -> service.saveManual(
                new ManagedTopologyService.SaveCommand(oneNode,
                        List.of(new ManagedTopologyService.EdgeInput("gateway-service", "gateway-service", false)),
                        null, now)));
        assertThrows(IllegalArgumentException.class, () -> service.saveManual(
                new ManagedTopologyService.SaveCommand(oneNode,
                        List.of(new ManagedTopologyService.EdgeInput("gateway-service", "gateway-service", false),
                                new ManagedTopologyService.EdgeInput("gateway-service", "gateway-service", false)),
                        null, now)));
        assertThrows(IllegalArgumentException.class, () -> service.saveManual(
                new ManagedTopologyService.SaveCommand(List.of(
                        new ManagedTopologyService.NodeInput("gateway-service", null, "unknown", false, true)),
                        List.of(), null, now)));
        assertThrows(IllegalArgumentException.class, () -> service.saveManual(
                new ManagedTopologyService.SaveCommand(List.of(
                        new ManagedTopologyService.NodeInput("bad name", null, "business", false, true)),
                        List.of(), null, now)));
        assertEquals(1L, versionMapper.count(1L));
    }

    @Test
    void resolvesVersionByIncidentStartTimeAndFallsBackToEarliest() {
        ManagedTopologyService.TopologySnapshot seed = service.ensureSeed();
        LocalDateTime base = LocalDateTime.now();
        service.saveManual(new ManagedTopologyService.SaveCommand(
                List.of(new ManagedTopologyService.NodeInput("gateway-service", null, "business", false, true)),
                List.of(), "未来版本", base.plusMinutes(10)));

        Incident beforeAll = new Incident();
        beforeAll.setStartedAt(base.minusDays(1));
        ManagedTopologyService.TopologySnapshot earliest = service.resolveForIncident(beforeAll);
        assertNotNull(earliest);
        assertEquals(1, earliest.version().getVersionNo());

        Incident between = new Incident();
        between.setStartedAt(base.plusMinutes(5));
        assertEquals(1, service.resolveForIncident(between).version().getVersionNo());

        Incident after = new Incident();
        after.setStartedAt(base.plusMinutes(15));
        assertEquals(2, service.resolveForIncident(after).version().getVersionNo());
        assertNotNull(seed);
    }

    @Test
    void rollbackCopiesTargetVersionIntoNewVersion() {
        ManagedTopologyService.TopologySnapshot seed = service.ensureSeed();
        service.saveManual(new ManagedTopologyService.SaveCommand(
                List.of(new ManagedTopologyService.NodeInput("gateway-service", null, "business", false, true)),
                List.of(), "缩到单节点", LocalDateTime.now()));

        ManagedTopologyService.TopologySnapshot rolled = service.rollback(seed.version().getId());

        assertEquals(3, rolled.version().getVersionNo());
        assertEquals("rollback", rolled.version().getSource());
        assertTrue(rolled.version().getNote().contains("回滚到版本 v1"));
        assertEquals(6, rolled.nodes().size());
        assertEquals(7, rolled.edges().size());
        assertEquals(3, service.listVersions().size());
        assertEquals(3, service.currentView().versionNo());
    }

    @Test
    void saveWithoutAnyVersionSeedsFirstThenCreatesManualVersion() {
        assertNull(versionMapper.selectLatest(1L));
        ManagedTopologyService.TopologySnapshot saved = service.saveManual(new ManagedTopologyService.SaveCommand(
                List.of(new ManagedTopologyService.NodeInput("gateway-service", null, "business", false, true)),
                List.of(), "首个版本", LocalDateTime.now()));
        assertEquals(2, saved.version().getVersionNo());
        assertEquals("manual", saved.version().getSource());
        List<ManagedTopologyService.VersionView> versions = service.listVersions();
        assertEquals(2, versions.size());
        assertFalse(versions.get(1).nodes().isEmpty());
    }
}
