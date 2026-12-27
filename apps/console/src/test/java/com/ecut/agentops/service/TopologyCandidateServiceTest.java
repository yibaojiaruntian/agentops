package com.ecut.agentops.service;

import com.ecut.agentops.auth.AuthContext;
import com.ecut.agentops.model.TopologyCandidate;
import com.ecut.agentops.web.NotFoundException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 外部候选拓扑（H2 集成）：导入校验、差异分组与保护规则、确认应用生成 candidate 版本、
 * 开关与排除清单、无变化拒绝、终态不可重复操作、跨组织隔离。
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class TopologyCandidateServiceTest {

    @Autowired
    private TopologyCandidateService candidateService;
    @Autowired
    private ManagedTopologyService topologyService;

    private void runAs(long orgId, Runnable action) {
        AuthContext.set(new AuthContext.Principal(1L, "tester", "tester", orgId, "admin"));
        try {
            action.run();
        } finally {
            AuthContext.clear();
        }
    }

    private <T> T runAsReturn(long orgId, java.util.function.Supplier<T> action) {
        AuthContext.set(new AuthContext.Principal(1L, "tester", "tester", orgId, "admin"));
        try {
            return action.get();
        } finally {
            AuthContext.clear();
        }
    }

    private static TopologyCandidateService.CandidateNodeInput node(String name) {
        return new TopologyCandidateService.CandidateNodeInput(name, null, "business");
    }

    private static TopologyCandidateService.CandidateEdgeInput edge(String from, String to) {
        return new TopologyCandidateService.CandidateEdgeInput(from, to);
    }

    /** 种子 6 业务服务 + rabbitmq 中间件 + 9 边的完整候选（与当前版本一致，无差异）。 */
    private static List<TopologyCandidateService.CandidateNodeInput> seedNodes() {
        return new ArrayList<>(List.of(
                node("gateway-service"), node("user-service"), node("product-service"),
                node("order-service"), node("payment-service"), node("notify-service"),
                new TopologyCandidateService.CandidateNodeInput("rabbitmq", null, "middleware")));
    }

    private static List<TopologyCandidateService.CandidateEdgeInput> seedEdges() {
        return new ArrayList<>(List.of(
                edge("gateway-service", "user-service"),
                edge("gateway-service", "product-service"),
                edge("gateway-service", "order-service"),
                edge("order-service", "product-service"),
                edge("order-service", "payment-service"),
                edge("order-service", "notify-service"),
                edge("payment-service", "product-service"),
                edge("order-service", "rabbitmq"),
                edge("rabbitmq", "notify-service")));
    }

    private static TopologyCandidateService.ConfirmCommand acceptAll() {
        return new TopologyCandidateService.ConfirmCommand(null, null, null, null, null,
                List.of(), List.of(), null);
    }

    /* ---------- 导入校验 ---------- */

    @Test
    void importRejectsInvalidInput() {
        runAs(2L, () -> {
            topologyService.ensureSeed(2L);
            assertThrows(IllegalArgumentException.class, () -> candidateService.importCandidate(
                    new TopologyCandidateService.ImportCommand(null, null, seedNodes(), seedEdges())));
            assertThrows(IllegalArgumentException.class, () -> candidateService.importCandidate(
                    new TopologyCandidateService.ImportCommand("bad source!", null, seedNodes(), seedEdges())));
            assertThrows(IllegalArgumentException.class, () -> candidateService.importCandidate(
                    new TopologyCandidateService.ImportCommand("k8s", null, List.of(), seedEdges())));
            assertThrows(IllegalArgumentException.class, () -> candidateService.importCandidate(
                    new TopologyCandidateService.ImportCommand("k8s", null,
                            List.of(node("gateway-service"), node("gateway-service")), List.of())));
            assertThrows(IllegalArgumentException.class, () -> candidateService.importCandidate(
                    new TopologyCandidateService.ImportCommand("k8s", null,
                            List.of(new TopologyCandidateService.CandidateNodeInput("bad service!", null, "business")),
                            List.of())));
            assertThrows(IllegalArgumentException.class, () -> candidateService.importCandidate(
                    new TopologyCandidateService.ImportCommand("k8s", null,
                            List.of(node("gateway-service")), List.of(edge("gateway-service", "ghost")))));
            assertThrows(IllegalArgumentException.class, () -> candidateService.importCandidate(
                    new TopologyCandidateService.ImportCommand("k8s", null,
                            List.of(node("gateway-service")), List.of(edge("gateway-service", "gateway-service")))));
            assertThrows(IllegalArgumentException.class, () -> candidateService.importCandidate(
                    new TopologyCandidateService.ImportCommand("k8s", null,
                            List.of(node("gateway-service"), node("order-service")),
                            List.of(edge("gateway-service", "order-service"), edge("gateway-service", "order-service")))));
            assertThrows(IllegalArgumentException.class, () -> candidateService.importCandidate(
                    new TopologyCandidateService.ImportCommand("k8s", null,
                            List.of(new TopologyCandidateService.CandidateNodeInput("x-service", null, "bogus")),
                            List.of())));
            // 非法输入不落库
            assertEquals(0, candidateService.list(null).size());
        });
    }

    /* ---------- 差异计算 ---------- */

    @Test
    void diffGroupsAddedChangedDeactivatedAddedEdgesAndRetainedEdges() {
        runAs(2L, () -> {
            topologyService.ensureSeed(2L);
            // 候选：去掉 user-service/notify-service，新增 search-service，kind 变 order-service -> middleware，
            // 只带 gateway->order 边（其余现有边为 retained）
            List<TopologyCandidateService.CandidateNodeInput> nodes = List.of(
                    node("gateway-service"),
                    node("product-service"),
                    new TopologyCandidateService.CandidateNodeInput("order-service", null, "middleware"),
                    node("payment-service"),
                    new TopologyCandidateService.CandidateNodeInput("rabbitmq", null, "middleware"),
                    new TopologyCandidateService.CandidateNodeInput("search-service", "搜索", "business"));
            List<TopologyCandidateService.CandidateEdgeInput> edges = List.of(
                    edge("gateway-service", "order-service"),
                    edge("search-service", "product-service"));

            TopologyCandidateService.CandidateView view = candidateService.importCandidate(
                    new TopologyCandidateService.ImportCommand("Kubernetes", "集群探测", nodes, edges));

            assertEquals(TopologyCandidate.STATUS_PENDING, view.status());
            assertEquals("kubernetes", view.source(), "来源统一小写");
            assertEquals(1, view.baselineVersionNo(), "基线为当前最新版本");
            TopologyCandidateService.CandidateDiff diff = view.diff();
            assertEquals(List.of("search-service"), diff.addedNodes().stream()
                    .map(TopologyCandidateService.NodeDiff::serviceName).toList());
            assertEquals(List.of("order-service"), diff.changedNodes().stream()
                    .map(TopologyCandidateService.NodeDiff::serviceName).toList());
            assertEquals("middleware", diff.changedNodes().get(0).kind());
            assertEquals("business", diff.changedNodes().get(0).baselineKind());
            assertTrue(diff.reactivatedNodes().isEmpty());
            assertEquals(java.util.Set.of("user-service", "notify-service"), diff.deactivatedNodes().stream()
                    .map(TopologyCandidateService.NodeDiff::serviceName).collect(java.util.stream.Collectors.toSet()));
            assertTrue(diff.blockedNodes().isEmpty(), "种子节点未锁定且非 manual，无受保护项");
            assertEquals(List.of("search-service->product-service"), diff.addedEdges().stream()
                    .map(TopologyCandidateService.EdgeDiff::key).toList(),
                    "gateway->order 已存在不算新增");
            assertEquals(8, diff.retainedEdges().size(), "候选未包含的既有边只展示不删除");
        });
    }

    @Test
    void blockedNodesProtectLockedAndManualNodes() {
        runAs(2L, () -> {
            topologyService.ensureSeed(2L);
            // 人工保存：锁定 gateway-service，并新增一个人工维护节点 custom-service（source=manual）
            ManagedTopologyService.VersionView cur = topologyService.currentView();
            List<ManagedTopologyService.NodeInput> nodes = new ArrayList<>(cur.nodes().stream()
                    .map(n -> new ManagedTopologyService.NodeInput(n.serviceName(), n.displayName(), n.kind(),
                            "gateway-service".equals(n.serviceName()) ? Boolean.TRUE : n.locked(), n.active()))
                    .toList());
            nodes.add(new ManagedTopologyService.NodeInput("custom-service", "人工节点", "business", false, true));
            List<ManagedTopologyService.EdgeInput> edges = cur.edges().stream()
                    .map(e -> new ManagedTopologyService.EdgeInput(e.fromService(), e.toService(), e.locked()))
                    .toList();
            topologyService.saveManual(new ManagedTopologyService.SaveCommand(nodes, edges, "锁定网关并新增人工节点", null));

            // 候选只包含 order-service：锁定的 gateway 与 manual 来源的 custom-service 应进入 blockedNodes
            TopologyCandidateService.CandidateView view = candidateService.importCandidate(
                    new TopologyCandidateService.ImportCommand("k8s", null, List.of(node("order-service")), List.of()));
            TopologyCandidateService.CandidateDiff diff = view.diff();
            List<String> blocked = diff.blockedNodes().stream()
                    .map(TopologyCandidateService.NodeDiff::serviceName).toList();
            assertTrue(blocked.contains("gateway-service"), "锁定节点必须进入受保护组");
            assertTrue(blocked.contains("custom-service"), "人工维护节点必须进入受保护组");
            assertFalse(diff.deactivatedNodes().stream()
                    .anyMatch(d -> "gateway-service".equals(d.serviceName()) || "custom-service".equals(d.serviceName())),
                    "受保护节点不进入可下线组");

            // 确认后：受保护节点仍 active；其余候选未包含的 seed 节点按建议下线
            TopologyCandidateService.ConfirmResult result = candidateService.confirm(view.id(), acceptAll());
            ManagedTopologyService.VersionView after = topologyService.currentView();
            assertEquals("candidate", after.source());
            assertTrue(after.nodes().stream().anyMatch(n -> "gateway-service".equals(n.serviceName()) && n.active()));
            assertTrue(after.nodes().stream().anyMatch(n -> "custom-service".equals(n.serviceName()) && n.active()));
            assertFalse(after.nodes().stream().anyMatch(n -> "product-service".equals(n.serviceName()) && n.active()),
                    "非受保护的 seed 节点按候选建议下线");
            assertNotNull(result.version().id());
        });
    }

    /* ---------- 确认应用 ---------- */

    @Test
    void confirmAppliesSelectedGroupsAndMarksCandidateApplied() {
        runAs(2L, () -> {
            topologyService.ensureSeed(2L);
            List<TopologyCandidateService.CandidateNodeInput> nodes = new ArrayList<>(seedNodes());
            nodes.add(new TopologyCandidateService.CandidateNodeInput("search-service", "搜索服务", "business"));
            List<TopologyCandidateService.CandidateEdgeInput> edges = new ArrayList<>(seedEdges());
            edges.add(edge("order-service", "search-service"));

            TopologyCandidateService.CandidateView view = candidateService.importCandidate(
                    new TopologyCandidateService.ImportCommand("k8s", "新增搜索", nodes, edges));

            // 按组开关：只应用新增节点与新增边，不应用其它组（此候选只剩这两组差异）
            TopologyCandidateService.ConfirmResult result = candidateService.confirm(view.id(),
                    new TopologyCandidateService.ConfirmCommand(Boolean.TRUE, null, null, null, Boolean.TRUE,
                            List.of(), List.of(), "确认搜索服务"));

            assertEquals(TopologyCandidate.STATUS_APPLIED, result.candidate().status());
            assertEquals(result.version().id(), result.candidate().appliedVersionId());
            assertEquals("candidate", result.version().source());
            assertEquals("确认搜索服务", result.version().note());
            assertEquals(2, result.version().versionNo(), "生成新版本");

            ManagedTopologyService.VersionView after = topologyService.currentView();
            ManagedTopologyService.NodeView search = after.nodes().stream()
                    .filter(n -> "search-service".equals(n.serviceName())).findFirst().orElseThrow();
            assertEquals("external", search.source(), "候选新增节点来源 external");
            assertTrue(search.active());
            assertFalse(search.locked());
            assertEquals("搜索服务", search.displayName());
            assertTrue(after.edges().stream().anyMatch(e -> "order-service".equals(e.fromService())
                    && "search-service".equals(e.toService()) && "external".equals(e.source())));
            assertEquals(8, after.nodes().size(), "既有节点均保留");
            assertEquals(10, after.edges().size());

            // 终态不可重复确认或丢弃
            assertThrows(IllegalArgumentException.class, () -> candidateService.confirm(view.id(), acceptAll()));
            assertThrows(IllegalArgumentException.class, () -> candidateService.discard(view.id()));
        });
    }

    @Test
    void confirmHonorsExcludeListAndSwitches() {
        runAs(2L, () -> {
            topologyService.ensureSeed(2L);
            List<TopologyCandidateService.CandidateNodeInput> nodes = new ArrayList<>(seedNodes());
            nodes.add(node("search-service"));
            nodes.add(node("report-service"));
            List<TopologyCandidateService.CandidateEdgeInput> edges = new ArrayList<>(seedEdges());
            edges.add(edge("order-service", "search-service"));
            edges.add(edge("order-service", "report-service"));

            TopologyCandidateService.CandidateView view = candidateService.importCandidate(
                    new TopologyCandidateService.ImportCommand("k8s", null, nodes, edges));

            // 排除 report-service，且只应用节点不加边
            candidateService.confirm(view.id(), new TopologyCandidateService.ConfirmCommand(
                    Boolean.TRUE, null, null, null, Boolean.FALSE,
                    List.of("report-service"), List.of(), "部分应用"));

            ManagedTopologyService.VersionView after = topologyService.currentView();
            assertTrue(after.nodes().stream().anyMatch(n -> "search-service".equals(n.serviceName())));
            assertFalse(after.nodes().stream().anyMatch(n -> "report-service".equals(n.serviceName())),
                    "被排除的节点不进入新版本");
            assertEquals(9, after.edges().size(), "关闭新增边开关，边不增加");
        });
    }

    @Test
    void confirmWithoutChangesRejectedAndVersionNotCreated() {
        runAs(2L, () -> {
            topologyService.ensureSeed(2L);
            // 候选与当前版本完全一致
            TopologyCandidateService.CandidateView view = candidateService.importCandidate(
                    new TopologyCandidateService.ImportCommand("k8s", null, seedNodes(), seedEdges()));
            IllegalArgumentException err = assertThrows(IllegalArgumentException.class,
                    () -> candidateService.confirm(view.id(), acceptAll()));
            assertTrue(err.getMessage().contains("没有可应用的候选变更"), err.getMessage());
            assertEquals(1, topologyService.listVersions().size(), "无变化不生成新版本");
            assertEquals(TopologyCandidate.STATUS_PENDING, candidateService.detail(view.id()).status(),
                    "失败后候选仍为 pending，可调整选择重试");

            // 全部开关关闭同样拒绝
            assertThrows(IllegalArgumentException.class, () -> candidateService.confirm(view.id(),
                    new TopologyCandidateService.ConfirmCommand(Boolean.FALSE, Boolean.FALSE, Boolean.FALSE,
                            Boolean.FALSE, Boolean.FALSE, List.of(), List.of(), null)));
            assertEquals(1, topologyService.listVersions().size());
        });
    }

    @Test
    void confirmReactivatesInactiveNode() {
        runAs(2L, () -> {
            topologyService.ensureSeed(2L);
            // 人工把 notify-service 置为非活跃（保留为 manual 以便后续候选恢复）
            ManagedTopologyService.VersionView cur = topologyService.currentView();
            List<ManagedTopologyService.NodeInput> nodes = cur.nodes().stream()
                    .map(n -> new ManagedTopologyService.NodeInput(n.serviceName(), n.displayName(), n.kind(),
                            n.locked(), "notify-service".equals(n.serviceName()) ? Boolean.FALSE : n.active()))
                    .toList();
            List<ManagedTopologyService.EdgeInput> edges = cur.edges().stream()
                    .map(e -> new ManagedTopologyService.EdgeInput(e.fromService(), e.toService(), e.locked()))
                    .toList();
            topologyService.saveManual(new ManagedTopologyService.SaveCommand(nodes, edges, "临时下线", null));

            TopologyCandidateService.CandidateView view = candidateService.importCandidate(
                    new TopologyCandidateService.ImportCommand("k8s", null, seedNodes(), seedEdges()));
            assertEquals(List.of("notify-service"), view.diff().reactivatedNodes().stream()
                    .map(TopologyCandidateService.NodeDiff::serviceName).toList());

            candidateService.confirm(view.id(), new TopologyCandidateService.ConfirmCommand(
                    null, Boolean.TRUE, null, null, null, List.of(), List.of(), "恢复"));
            assertTrue(topologyService.currentView().nodes().stream()
                    .anyMatch(n -> "notify-service".equals(n.serviceName()) && n.active()));
        });
    }

    /* ---------- 列表/详情/丢弃/组织隔离 ---------- */

    @Test
    void listFiltersByStatusAndDetailUsesLatestBaseline() {
        runAs(2L, () -> {
            topologyService.ensureSeed(2L);
            List<TopologyCandidateService.CandidateNodeInput> nodes = new ArrayList<>(seedNodes());
            nodes.add(node("search-service"));
            TopologyCandidateService.CandidateView pending = candidateService.importCandidate(
                    new TopologyCandidateService.ImportCommand("k8s", null, nodes, seedEdges()));

            // 第二次导入同样的候选然后丢弃
            TopologyCandidateService.CandidateView toDiscard = candidateService.importCandidate(
                    new TopologyCandidateService.ImportCommand("k8s", null, nodes, seedEdges()));
            candidateService.discard(toDiscard.id());

            assertEquals(2, candidateService.list(null).size());
            assertEquals(1, candidateService.list("pending").size());
            assertEquals(1, candidateService.list("discarded").size());
            assertEquals("pending", candidateService.list("pending").get(0).status());

            // 丢弃的候选不能再确认
            assertThrows(IllegalArgumentException.class, () -> candidateService.confirm(toDiscard.id(), acceptAll()));

            // 确认 pending 后，再查详情：差异已随新基线重算（search-service 已在基线中，不再新增）
            candidateService.confirm(pending.id(), acceptAll());
            TopologyCandidateService.CandidateView afterApply = candidateService.detail(pending.id());
            assertEquals("applied", afterApply.status());
            assertNotNull(afterApply.appliedVersionId());
            assertTrue(afterApply.diff().addedNodes().isEmpty(), "详情按当前最新版本重算，已应用节点不再是新增");
        });
    }

    @Test
    void candidatesAreOrgScoped() {
        runAs(2L, () -> {
            topologyService.ensureSeed(2L);
            List<TopologyCandidateService.CandidateNodeInput> nodes = new ArrayList<>(seedNodes());
            nodes.add(node("search-service"));
            TopologyCandidateService.CandidateView view = candidateService.importCandidate(
                    new TopologyCandidateService.ImportCommand("k8s", null, nodes, seedEdges()));
            assertNotNull(view.id());

            runAs(3L, () -> {
                topologyService.ensureSeed(3L);
                assertTrue(candidateService.list(null).isEmpty(), "组织 3 看不到组织 2 的候选");
                assertThrows(NotFoundException.class, () -> candidateService.detail(view.id()));
                assertThrows(NotFoundException.class, () -> candidateService.confirm(view.id(), acceptAll()));
                assertThrows(NotFoundException.class, () -> candidateService.discard(view.id()));
            });
        });
    }

    @Test
    void confirmGeneratesVersionVisibleToServiceCatalog() {
        runAs(2L, () -> {
            topologyService.ensureSeed(2L);
            List<TopologyCandidateService.CandidateNodeInput> nodes = new ArrayList<>(seedNodes());
            nodes.add(new TopologyCandidateService.CandidateNodeInput("search-service", "搜索服务", "business"));
            TopologyCandidateService.CandidateView view = candidateService.importCandidate(
                    new TopologyCandidateService.ImportCommand("k8s", null, nodes, seedEdges()));
            candidateService.confirm(view.id(), acceptAll());

            ManagedTopologyService.VersionView latest = topologyService.currentView();
            assertEquals("candidate", latest.source());
            assertTrue(latest.nodes().stream().anyMatch(n -> "search-service".equals(n.serviceName())));
            assertNotNull(latest.nodes().stream().filter(n -> "search-service".equals(n.serviceName()))
                    .findFirst().orElseThrow().firstSeenAt(), "新增节点记录首次发现时间");
        });
    }
}
