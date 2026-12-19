package com.ecut.agentops.web;

import com.ecut.agentops.service.ManagedTopologyService;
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
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders
                .standaloneSetup(new TopologyController(managedTopologyService, syncService))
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
