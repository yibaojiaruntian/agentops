package com.ecut.agentops.web;

import com.ecut.agentops.service.ManagedTopologyService;
import com.ecut.agentops.service.TopologyCandidateService;
import com.ecut.agentops.service.TopologySyncService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 拓扑管理接口：信封、参数校验错误码、同步与回滚。 */
class TopologyControllerTest {

    private final ManagedTopologyService managedTopologyService = Mockito.mock(ManagedTopologyService.class);
    private final TopologySyncService syncService = Mockito.mock(TopologySyncService.class);
    private final TopologyCandidateService candidateService = Mockito.mock(TopologyCandidateService.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders
                .standaloneSetup(new TopologyController(managedTopologyService, syncService, candidateService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void currentReturnsVersionAndSyncState() throws Exception {
        Mockito.when(managedTopologyService.currentView()).thenReturn(versionView(1, 1, "seed", 2, 1));
        Mockito.when(syncService.state()).thenReturn(new TopologySyncService.SyncStateView(
                "2026-12-19 21:00:00", "2026-12-19 21:00:00", "success", "部署无结构变化（发现 6 个服务）"));

        mvc.perform(get("/api/topology/current"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.version.versionNo").value(1))
                .andExpect(jsonPath("$.data.version.nodes[0].serviceName").value("gateway-service"))
                .andExpect(jsonPath("$.data.version.edges[0].fromService").value("gateway-service"))
                .andExpect(jsonPath("$.data.sync.lastStatus").value("success"))
                .andExpect(jsonPath("$.data.sync.lastMessage").value("部署无结构变化（发现 6 个服务）"));
    }

    @Test
    void savePassesDraftCommandAndReturnsNewCurrent() throws Exception {
        Mockito.when(managedTopologyService.currentView()).thenReturn(versionView(2, 2, "manual", 1, 0));
        Mockito.when(syncService.state()).thenReturn(new TopologySyncService.SyncStateView(null, null, null, null));

        mvc.perform(put("/api/topology/current")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nodes\":[{\"serviceName\":\"gateway-service\",\"displayName\":\"网关\","
                                + "\"kind\":\"business\",\"locked\":true,\"active\":true}],"
                                + "\"edges\":[],\"note\":\"手工维护\",\"effectiveFrom\":\"2026-12-19 21:30:00\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.version.versionNo").value(2))
                .andExpect(jsonPath("$.data.version.source").value("manual"));

        ArgumentCaptor<ManagedTopologyService.SaveCommand> captor =
                ArgumentCaptor.forClass(ManagedTopologyService.SaveCommand.class);
        Mockito.verify(managedTopologyService).saveManual(captor.capture());
        ManagedTopologyService.SaveCommand cmd = captor.getValue();
        assertEquals(1, cmd.nodes().size());
        assertEquals("gateway-service", cmd.nodes().get(0).serviceName());
        assertEquals("网关", cmd.nodes().get(0).displayName());
        assertEquals(Boolean.TRUE, cmd.nodes().get(0).locked());
        assertEquals("手工维护", cmd.note());
        assertEquals(LocalDateTime.of(2026, 12, 19, 21, 30, 0), cmd.effectiveFrom());
    }

    @Test
    void saveAcceptsIsoEffectiveFromAndMissingNote() throws Exception {
        Mockito.when(managedTopologyService.currentView()).thenReturn(versionView(2, 2, "manual", 1, 0));
        Mockito.when(syncService.state()).thenReturn(new TopologySyncService.SyncStateView(null, null, null, null));

        mvc.perform(put("/api/topology/current")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nodes\":[{\"serviceName\":\"gateway-service\"}],"
                                + "\"effectiveFrom\":\"2026-12-19T21:30:00\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        ArgumentCaptor<ManagedTopologyService.SaveCommand> captor =
                ArgumentCaptor.forClass(ManagedTopologyService.SaveCommand.class);
        Mockito.verify(managedTopologyService).saveManual(captor.capture());
        assertEquals(LocalDateTime.of(2026, 12, 19, 21, 30, 0), captor.getValue().effectiveFrom());
        assertNull(captor.getValue().note());
    }

    @Test
    void invalidDraftReturns40001() throws Exception {
        Mockito.when(managedTopologyService.saveManual(Mockito.any()))
                .thenThrow(new IllegalArgumentException("拓扑至少需要一个服务节点"));

        mvc.perform(put("/api/topology/current")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nodes\":[],\"edges\":[]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(40001))
                .andExpect(jsonPath("$.message").value("拓扑至少需要一个服务节点"));
    }

    @Test
    void invalidEffectiveFromReturns40001() throws Exception {
        mvc.perform(put("/api/topology/current")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nodes\":[{\"serviceName\":\"gateway-service\"}],\"effectiveFrom\":\"bogus\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(40001));
    }

    @Test
    void versionsReturnsHistoryList() throws Exception {
        Mockito.when(managedTopologyService.listVersions()).thenReturn(List.of(
                versionView(2, 2, "manual", 1, 0), versionView(1, 1, "seed", 1, 0)));

        mvc.perform(get("/api/topology/versions"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].versionNo").value(2))
                .andExpect(jsonPath("$.data[1].source").value("seed"));
    }

    @Test
    void syncReturnsResultAndMapsFailureTo400() throws Exception {
        Mockito.when(syncService.synchronize()).thenReturn(new TopologySyncService.SyncResult(
                true, 1, 0, 0, List.of("gateway-service", "new-service"), "部署同步：发现 2 个服务，新增 1"));

        mvc.perform(post("/api/topology/sync"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.changed").value(true))
                .andExpect(jsonPath("$.data.added").value(1))
                .andExpect(jsonPath("$.data.discovered[1]").value("new-service"));

        Mockito.when(syncService.synchronize())
                .thenThrow(new IllegalArgumentException("部署同步失败：SSH 发现命令超时（15 秒）"));
        mvc.perform(post("/api/topology/sync"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(40001))
                .andExpect(jsonPath("$.message").value("部署同步失败：SSH 发现命令超时（15 秒）"));
    }

    @Test
    void rollbackReturnsNewCurrentAndMissingVersion404() throws Exception {
        Mockito.when(managedTopologyService.currentView()).thenReturn(versionView(3, 3, "rollback", 1, 0));
        Mockito.when(syncService.state()).thenReturn(new TopologySyncService.SyncStateView(null, null, null, null));

        mvc.perform(post("/api/topology/versions/1/rollback"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version.versionNo").value(3))
                .andExpect(jsonPath("$.data.version.source").value("rollback"));
        Mockito.verify(managedTopologyService).rollback(1L);

        Mockito.when(managedTopologyService.rollback(99L)).thenThrow(new NotFoundException("拓扑版本不存在: 99"));
        mvc.perform(post("/api/topology/versions/99/rollback"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(40401));
    }

    /* ---------- 外部候选拓扑端点 ---------- */

    private static TopologyCandidateService.CandidateView candidateView(long id, String status) {
        TopologyCandidateService.CandidateDiff diff = new TopologyCandidateService.CandidateDiff(
                List.of(new TopologyCandidateService.NodeDiff("search-service", "搜索", "business", null, "新增服务")),
                List.of(), List.of(),
                List.of(new TopologyCandidateService.NodeDiff("notify-service", null, "business", "business", "候选未包含，建议下线")),
                List.of(),
                List.of(new TopologyCandidateService.EdgeDiff("order-service", "search-service")),
                List.of(new TopologyCandidateService.EdgeDiff("gateway-service", "user-service")));
        return new TopologyCandidateService.CandidateView(id, "kubernetes", "集群探测", status, null,
                "2026-12-23 10:00:00", diff, 1);
    }

    @Test
    void importCandidatePassesCommandAndReturnsDiff() throws Exception {
        Mockito.when(candidateService.importCandidate(Mockito.any()))
                .thenReturn(candidateView(7L, "pending"));

        mvc.perform(post("/api/topology/candidates")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"source\":\"Kubernetes\",\"note\":\"集群探测\","
                                + "\"nodes\":[{\"serviceName\":\"order-service\",\"kind\":\"business\"},"
                                + "{\"serviceName\":\"search-service\",\"displayName\":\"搜索\"}],"
                                + "\"edges\":[{\"fromService\":\"order-service\",\"toService\":\"search-service\"}]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.id").value(7))
                .andExpect(jsonPath("$.data.status").value("pending"))
                .andExpect(jsonPath("$.data.diff.addedNodes[0].serviceName").value("search-service"))
                .andExpect(jsonPath("$.data.diff.deactivatedNodes[0].serviceName").value("notify-service"))
                .andExpect(jsonPath("$.data.diff.addedEdges[0].fromService").value("order-service"))
                .andExpect(jsonPath("$.data.diff.retainedEdges[0].toService").value("user-service"));

        ArgumentCaptor<TopologyCandidateService.ImportCommand> captor =
                ArgumentCaptor.forClass(TopologyCandidateService.ImportCommand.class);
        Mockito.verify(candidateService).importCandidate(captor.capture());
        TopologyCandidateService.ImportCommand cmd = captor.getValue();
        assertEquals("Kubernetes", cmd.source());
        assertEquals("集群探测", cmd.note());
        assertEquals(2, cmd.nodes().size());
        assertEquals("search-service", cmd.nodes().get(1).serviceName());
        assertEquals(1, cmd.edges().size());
        assertEquals("order-service", cmd.edges().get(0).fromService());
    }

    @Test
    void importCandidateMissingBodyReturns40001() throws Exception {
        mvc.perform(post("/api/topology/candidates").contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(40001))
                .andExpect(jsonPath("$.message").value("请求体不能为空"));
    }

    @Test
    void importCandidateInvalidInputReturns40001() throws Exception {
        Mockito.when(candidateService.importCandidate(Mockito.any()))
                .thenThrow(new IllegalArgumentException("依赖边端点不存在: ghost"));

        mvc.perform(post("/api/topology/candidates")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"source\":\"k8s\",\"nodes\":[{\"serviceName\":\"order-service\"}],"
                                + "\"edges\":[{\"fromService\":\"order-service\",\"toService\":\"ghost\"}]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(40001))
                .andExpect(jsonPath("$.message").value("依赖边端点不存在: ghost"));
    }

    @Test
    void candidatesListPassesStatusAndReturnsEnvelope() throws Exception {
        Mockito.when(candidateService.list("pending")).thenReturn(List.of(candidateView(7L, "pending")));

        mvc.perform(get("/api/topology/candidates").param("status", "pending"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].source").value("kubernetes"));
        Mockito.verify(candidateService).list("pending");
    }

    @Test
    void candidateDetailReturnsViewAndMissingMapsTo404() throws Exception {
        Mockito.when(candidateService.detail(7L)).thenReturn(candidateView(7L, "pending"));
        mvc.perform(get("/api/topology/candidates/7"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(7))
                .andExpect(jsonPath("$.data.baselineVersionNo").value(1));

        Mockito.when(candidateService.detail(99L)).thenThrow(new NotFoundException("候选拓扑不存在: 99"));
        mvc.perform(get("/api/topology/candidates/99"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(40401));
    }

    @Test
    void confirmCandidatePassesSwitchesAndExcludes() throws Exception {
        Mockito.when(candidateService.confirm(Mockito.eq(7L), Mockito.any()))
                .thenReturn(new TopologyCandidateService.ConfirmResult(candidateView(7L, "applied"),
                        versionView(2, 2, "candidate", 2, 1)));

        mvc.perform(post("/api/topology/candidates/7/confirm")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"applyAddedNodes\":true,\"applyDeactivatedNodes\":false,"
                                + "\"excludeNodes\":[\"notify-service\"],\"excludeEdges\":[\"order-service->search-service\"],"
                                + "\"note\":\"只加不改\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.candidate.status").value("applied"))
                .andExpect(jsonPath("$.data.version.source").value("candidate"));

        ArgumentCaptor<TopologyCandidateService.ConfirmCommand> captor =
                ArgumentCaptor.forClass(TopologyCandidateService.ConfirmCommand.class);
        Mockito.verify(candidateService).confirm(Mockito.eq(7L), captor.capture());
        TopologyCandidateService.ConfirmCommand cmd = captor.getValue();
        assertEquals(Boolean.TRUE, cmd.applyAddedNodes());
        assertEquals(Boolean.FALSE, cmd.applyDeactivatedNodes());
        assertNull(cmd.applyChangedNodes());
        assertEquals(List.of("notify-service"), cmd.excludeNodes());
        assertEquals(List.of("order-service->search-service"), cmd.excludeEdges());
        assertEquals("只加不改", cmd.note());
    }

    @Test
    void confirmCandidateWithoutBodyUsesDefaults() throws Exception {
        Mockito.when(candidateService.confirm(Mockito.eq(7L), Mockito.any()))
                .thenReturn(new TopologyCandidateService.ConfirmResult(candidateView(7L, "applied"),
                        versionView(2, 2, "candidate", 2, 1)));

        mvc.perform(post("/api/topology/candidates/7/confirm"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.candidate.status").value("applied"));

        ArgumentCaptor<TopologyCandidateService.ConfirmCommand> captor =
                ArgumentCaptor.forClass(TopologyCandidateService.ConfirmCommand.class);
        Mockito.verify(candidateService).confirm(Mockito.eq(7L), captor.capture());
        assertNull(captor.getValue().applyAddedNodes(), "缺省由服务按全接受处理");
        assertEquals(List.of(), captor.getValue().excludeNodes());
        assertEquals(List.of(), captor.getValue().excludeEdges());
    }

    @Test
    void confirmNoChangesOrTerminalReturns40001() throws Exception {
        Mockito.when(candidateService.confirm(Mockito.eq(7L), Mockito.any()))
                .thenThrow(new IllegalArgumentException("没有可应用的候选变更"));
        mvc.perform(post("/api/topology/candidates/7/confirm"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(40001))
                .andExpect(jsonPath("$.message").value("没有可应用的候选变更"));

        Mockito.when(candidateService.confirm(Mockito.eq(8L), Mockito.any()))
                .thenThrow(new IllegalArgumentException("候选已处理（discarded），不能再次确认"));
        mvc.perform(post("/api/topology/candidates/8/confirm"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(40001));
    }

    @Test
    void discardCandidateReturnsDiscardedAndMissing404() throws Exception {
        Mockito.when(candidateService.discard(7L)).thenReturn(candidateView(7L, "discarded"));
        mvc.perform(post("/api/topology/candidates/7/discard"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("discarded"));

        Mockito.when(candidateService.discard(99L)).thenThrow(new NotFoundException("候选拓扑不存在: 99"));
        mvc.perform(post("/api/topology/candidates/99/discard"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(40401));
    }

    private ManagedTopologyService.VersionView versionView(long id, int versionNo, String source,
                                                             int nodeCount, int edgeCount) {
        List<ManagedTopologyService.NodeView> nodes = nodeCount > 0 ? List.of(
                new ManagedTopologyService.NodeView("gateway-service", null, "business", "seed",
                        false, true, "2026-12-19 20:00:00", null)) : List.of();
        List<ManagedTopologyService.EdgeView> edges = edgeCount > 0 ? List.of(
                new ManagedTopologyService.EdgeView("gateway-service", "product-service", "seed", false)) : List.of();
        return new ManagedTopologyService.VersionView(id, versionNo, "2026-12-19 20:00:00", source,
                "初始拓扑", "2026-12-19 20:00:00", nodes, edges);
    }
}
