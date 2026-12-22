package com.ecut.agentops.service;

import com.ecut.agentops.auth.AuthContext;
import com.ecut.agentops.connector.ServiceLabelResolver;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 服务目录与标签映射（H2 集成）：目录从受管拓扑派生、映射持久化与校验、
 * 解析器回退、适配器有/无映射的选择器构造。
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class ServiceCatalogLabelMappingTest {

    @Autowired
    private ServiceCatalogService catalogService;
    @Autowired
    private ManagedTopologyService topologyService;
    @Autowired
    private ServiceLabelResolver labelResolver;

    private void runAs(long orgId, Runnable action) {
        AuthContext.set(new AuthContext.Principal(1L, "tester", "tester", orgId, "admin"));
        try {
            action.run();
        } finally {
            AuthContext.clear();
        }
    }

    @Test
    void catalogDerivesFromActiveTopologyNodes() {
        runAs(2L, () -> topologyService.ensureSeed(2L));
        ServiceCatalogService.CatalogView catalog = catalogService.catalog(2L);
        assertNotNull(catalog.versionNo());
        assertEquals("seed", catalog.versionSource());
        assertEquals(6, catalog.services().size(), "种子含 6 个业务服务");
        assertTrue(catalog.services().stream().anyMatch(s -> "gateway-service".equals(s.serviceName())));
        // 无映射时摘要为空
        assertTrue(catalog.services().get(0).mappings().isEmpty());
    }

    @Test
    void catalogWithoutVersionIsEmptyNotFake() {
        // 组织 9 无任何拓扑版本
        ServiceCatalogService.CatalogView catalog = catalogService.catalog(9L);
        assertNotNull(catalog);
        assertTrue(catalog.services().isEmpty(), "无版本时返回空目录，不伪造服务");
        assertEquals(null, catalog.versionNo());
    }

    @Test
    void inactiveNodesAreExcludedFromCatalog() {
        runAs(2L, () -> {
            topologyService.ensureSeed(2L);
            ManagedTopologyService.VersionView current = topologyService.currentView();
            List<ManagedTopologyService.NodeInput> nodes = current.nodes().stream()
                    .map(n -> new ManagedTopologyService.NodeInput(n.serviceName(), n.displayName(), n.kind(),
                            n.locked(), "gateway-service".equals(n.serviceName()) ? Boolean.FALSE : Boolean.TRUE))
                    .toList();
            List<ManagedTopologyService.EdgeInput> edges = current.edges().stream()
                    .map(e -> new ManagedTopologyService.EdgeInput(e.fromService(), e.toService(), e.locked()))
                    .toList();
            topologyService.saveManual(new ManagedTopologyService.SaveCommand(nodes, edges, "下线 gateway", null));
        });
        ServiceCatalogService.CatalogView catalog = catalogService.catalog(2L);
        assertEquals(5, catalog.services().size(), "active=false 的节点不出现在目录");
        assertFalse(catalog.services().stream().anyMatch(s -> "gateway-service".equals(s.serviceName())));
    }

    @Test
    void saveMappingUpsertsByFourColumnKey() {
        runAs(2L, () -> topologyService.ensureSeed(2L));
        runAs(2L, () -> {
            catalogService.saveMapping(new ServiceCatalogService.SaveMappingCommand(
                    "order-service", "prometheus", "app", "order"));
            catalogService.saveMapping(new ServiceCatalogService.SaveMappingCommand(
                    "order-service", "prometheus", "namespace", "prod"));
            // mappingsOf 按当前认证组织解析，必须在同一上下文内读取
            List<ServiceCatalogService.LabelMappingView> rows = catalogService.mappingsOf("order-service");
            assertEquals(2, rows.size(), "同一服务同一适配器可有多个标签");
            // upsert 同键覆盖值
            catalogService.saveMapping(new ServiceCatalogService.SaveMappingCommand(
                    "order-service", "prometheus", "app", "order-v2"));
            List<ServiceCatalogService.LabelMappingView> after = catalogService.mappingsOf("order-service");
            assertEquals(2, after.size(), "同键 upsert 不新增行");
            assertTrue(after.stream().anyMatch(m -> "app".equals(m.labelKey()) && "order-v2".equals(m.labelValue())));
            // 目录摘要带上映射
            ServiceCatalogService.CatalogView catalog = catalogService.catalog(2L);
            ServiceCatalogService.ServiceCatalogEntry order = catalog.services().stream()
                    .filter(s -> "order-service".equals(s.serviceName())).findFirst().orElseThrow();
            assertEquals(2, order.mappings().size());
            assertTrue(catalog.availableAdapters().contains("prometheus"));
        });
    }

    @Test
    void saveMappingRejectsIllegalServiceAdapterKeyAndValue() {
        runAs(2L, () -> topologyService.ensureSeed(2L));
        runAs(2L, () -> {
            IllegalArgumentException badService = assertThrows(IllegalArgumentException.class,
                    () -> catalogService.saveMapping(new ServiceCatalogService.SaveMappingCommand(
                            "bad service!", "prometheus", "app", "order")));
            assertTrue(badService.getMessage().contains("服务名不合法"), badService.getMessage());

            IllegalArgumentException noService = assertThrows(IllegalArgumentException.class,
                    () -> catalogService.saveMapping(new ServiceCatalogService.SaveMappingCommand(
                            "  ", "prometheus", "app", "order")));
            assertTrue(noService.getMessage().contains("缺少服务名"), noService.getMessage());

            IllegalArgumentException noAdapter = assertThrows(IllegalArgumentException.class,
                    () -> catalogService.saveMapping(new ServiceCatalogService.SaveMappingCommand(
                            "order-service", " ", "app", "order")));
            assertTrue(noAdapter.getMessage().contains("缺少适配器类型"), noAdapter.getMessage());

            IllegalArgumentException badKey = assertThrows(IllegalArgumentException.class,
                    () -> catalogService.saveMapping(new ServiceCatalogService.SaveMappingCommand(
                            "order-service", "prometheus", "bad key", "order")));
            assertTrue(badKey.getMessage().contains("标签键不合法"), badKey.getMessage());

            IllegalArgumentException emptyValue = assertThrows(IllegalArgumentException.class,
                    () -> catalogService.saveMapping(new ServiceCatalogService.SaveMappingCommand(
                            "order-service", "prometheus", "app", "  ")));
            assertTrue(emptyValue.getMessage().contains("标签值不能为空"), emptyValue.getMessage());

            IllegalArgumentException quoteValue = assertThrows(IllegalArgumentException.class,
                    () -> catalogService.saveMapping(new ServiceCatalogService.SaveMappingCommand(
                            "order-service", "prometheus", "app", "or\"der")));
            assertTrue(quoteValue.getMessage().contains("不能包含引号"), quoteValue.getMessage());
        });
        runAs(2L, () -> assertEquals(0, catalogService.mappingsOf("order-service").size(), "非法输入不写入"));
    }

    @Test
    void deleteMappingIsOrgScoped() {
        runAs(2L, () -> topologyService.ensureSeed(2L));
        runAs(3L, () -> topologyService.ensureSeed(3L));
        runAs(2L, () -> {
            ServiceCatalogService.LabelMappingView saved = catalogService.saveMapping(
                    new ServiceCatalogService.SaveMappingCommand("order-service", "prometheus", "app", "order"));
            assertNotNull(saved.id());
        });
        // 在组织 2 下取回 id，验证跨组织删除被拒、本组织删除成功
        Long realId = runAsReturn(2L, () -> catalogService.mappingsOf("order-service").get(0).id());
        runAs(3L, () -> {
            com.ecut.agentops.web.NotFoundException notFound = assertThrows(
                    com.ecut.agentops.web.NotFoundException.class,
                    () -> catalogService.deleteMapping(realId));
            assertTrue(notFound.getMessage().contains("不存在"), notFound.getMessage());
        });
        runAs(2L, () -> {
            catalogService.deleteMapping(realId);
            assertEquals(0, catalogService.mappingsOf("order-service").size());
        });
    }

    private <T> T runAsReturn(long orgId, java.util.function.Supplier<T> action) {
        AuthContext.set(new AuthContext.Principal(1L, "tester", "tester", orgId, "admin"));
        try {
            return action.get();
        } finally {
            AuthContext.clear();
        }
    }

    @Test
    void resolverReturnsEmptyWithoutMappingAndValuesWithMapping() {
        runAs(2L, () -> topologyService.ensureSeed(2L));
        assertEquals(Map.of(), labelResolver.resolve(2L, "prometheus", "order-service"));
        runAs(2L, () -> {
            catalogService.saveMapping(new ServiceCatalogService.SaveMappingCommand(
                    "order-service", "prometheus", "app", "order"));
            assertEquals(Map.of("app", "order"), labelResolver.resolve(2L, "prometheus", "order-service"));
        });
        // 不同适配器互不影响
        assertEquals(Map.of(), labelResolver.resolve(2L, "loki", "order-service"));
        // 不同组织互不影响
        assertEquals(Map.of(), labelResolver.resolve(3L, "prometheus", "order-service"));
    }

}
