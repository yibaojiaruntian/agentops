package com.ecut.agentops.connector;

import com.ecut.agentops.auth.AuthContext;
import com.ecut.agentops.model.Connector;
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
 * 连接器实例模型与实例路由（H2 集成）：
 * 多实例创建与校验、路由绑定实例、按实例执行查询、跨组织拒绝与预检。
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class ConnectorInstanceRoutingTest {

    @Autowired
    private ConnectorService connectorService;
    @Autowired
    private ConnectorRoutingService routingService;

    private void runAs(long orgId, Runnable action) {
        AuthContext.set(new AuthContext.Principal(1L, "tester", "tester", orgId, "admin"));
        try {
            action.run();
        } finally {
            AuthContext.clear();
        }
    }

    private ConnectorService.ConnectorView instance(long orgId, String name) {
        return connectorService.list(orgId).stream()
                .filter(c -> name.equals(c.getName()))
                .findFirst().orElseThrow();
    }

    @Test
    void builtinSyncWritesExplicitAdapterTypeAndEnvironment() {
        connectorService.syncBuiltins(2L);
        ConnectorService.ConnectorView loki = instance(2L, "Loki 日志");
        assertEquals("loki", loki.getAdapterType());
        assertEquals("default", loki.getEnvironment());
        ConnectorService.ConnectorView prom = instance(2L, "Prometheus 指标");
        assertEquals("prometheus", prom.getAdapterType());
        assertEquals("default", prom.getEnvironment());
    }

    @Test
    void syncBuiltinsKeepsExistingEnvironmentAndConfig() {
        connectorService.syncBuiltins(2L);
        Long id = instance(2L, "Loki 日志").getId();
        runAs(2L, () -> connectorService.saveConfig(id, "{\"baseUrl\":\"http://custom:13100\"}"));
        connectorService.syncBuiltins(2L);
        ConnectorService.ConnectorView reloaded = instance(2L, "Loki 日志");
        assertEquals("default", reloaded.getEnvironment(), "同步不得覆盖已有环境");
        assertEquals("loki", reloaded.getAdapterType());
    }

    @Test
    void createsSecondInstanceOfSameAdapterType() {
        connectorService.syncBuiltins(2L);
        ConnectorService.ConnectorView created;
        AuthContext.set(new AuthContext.Principal(1L, "tester", "tester", 2L, "admin"));
        try {
            created = connectorService.createInstance("Loki 预发", "loki", "staging", null);
        } finally {
            AuthContext.clear();
        }
        assertEquals("loki", created.getAdapterType());
        assertEquals("staging", created.getEnvironment());
        assertEquals("Loki 预发", created.getName());
        assertTrue(created.getConfig().contains("baseUrl"), created.getConfig());
        // 与内置实例并存，配置互不影响
        List<ConnectorService.ConnectorView> lokis = connectorService.list(2L).stream()
                .filter(c -> "loki".equals(c.getAdapterType())).toList();
        assertEquals(2, lokis.size());
        assertFalse(lokis.get(0).getId().equals(lokis.get(1).getId()));
    }

    @Test
    void createInstanceValidatesNameAdapterEnvironmentAndConfig() {
        connectorService.syncBuiltins(2L);
        runAs(2L, () -> {
            IllegalArgumentException blankName = assertThrows(IllegalArgumentException.class,
                    () -> connectorService.createInstance("  ", "loki", null, null));
            assertTrue(blankName.getMessage().contains("名称不能为空"), blankName.getMessage());

            IllegalArgumentException dup = assertThrows(IllegalArgumentException.class,
                    () -> connectorService.createInstance("Loki 日志", "loki", null, null));
            assertTrue(dup.getMessage().contains("名称已存在"), dup.getMessage());

            IllegalArgumentException badAdapter = assertThrows(IllegalArgumentException.class,
                    () -> connectorService.createInstance("未知适配器实例", "no-such-adapter", null, null));
            assertTrue(badAdapter.getMessage().contains("适配器不存在"), badAdapter.getMessage());

            IllegalArgumentException badJson = assertThrows(IllegalArgumentException.class,
                    () -> connectorService.createInstance("坏配置实例", "loki", null, "not-json"));
            assertTrue(badJson.getMessage().contains("配置不是合法 JSON"), badJson.getMessage());

            IllegalArgumentException notObject = assertThrows(IllegalArgumentException.class,
                    () -> connectorService.createInstance("数组配置实例", "loki", null, "[1,2]"));
            assertTrue(notObject.getMessage().contains("JSON 对象"), notObject.getMessage());

            IllegalArgumentException longEnv = assertThrows(IllegalArgumentException.class,
                    () -> connectorService.createInstance("长环境实例", "loki", "e".repeat(33), null));
            assertTrue(longEnv.getMessage().contains("环境标识过长"), longEnv.getMessage());
        });
        // 校验失败不得写入任何实例
        assertEquals(0, connectorService.list(2L).stream()
                .filter(c -> c.getName().startsWith("未知") || c.getName().startsWith("坏")
                        || c.getName().startsWith("数组") || c.getName().startsWith("长")).count());
    }

    @Test
    void routeBindsInstanceAndQueryUsesThatInstanceConfig() {
        connectorService.syncBuiltins(2L);
        Long builtinId = instance(2L, "Loki 日志").getId();
        Long secondId;
        AuthContext.set(new AuthContext.Principal(1L, "tester", "tester", 2L, "admin"));
        try {
            secondId = connectorService.createInstance("Loki 预发", "loki", "staging",
                    "{\"baseUrl\":\"http://127.0.0.1:19999\"}").getId();
            connectorService.saveConfig(builtinId, "{\"baseUrl\":\"http://127.0.0.1:13100\"}");
            routingService.update(2L, Map.of(Query.CAP_LOGS, ConnectorRoutingService.INSTANCE_PREFIX + secondId));
        } finally {
            AuthContext.clear();
        }
        assertEquals(ConnectorRoutingService.INSTANCE_PREFIX + secondId, routingService.route(2L, Query.CAP_LOGS));

        Query.QueryResult result = connectorService.query(Query.CAP_LOGS,
                Query.QueryRequest.of("product-service", null), 2L);
        assertNotNull(result.error(), "目标实例不可达时应返回真实错误");
        assertTrue(result.error().contains("19999"), result.error());
        assertFalse(result.error().contains("13100"), "不得回退到同适配器的另一个实例");
    }

    @Test
    void routeRejectsMissingOrCrossOrgInstance() {
        connectorService.syncBuiltins(2L);
        connectorService.syncBuiltins(3L);
        Long otherOrgId = instance(3L, "Loki 日志").getId();
        String before = routingService.route(2L, Query.CAP_LOGS);
        runAs(2L, () -> {
            IllegalArgumentException crossOrg = assertThrows(IllegalArgumentException.class,
                    () -> routingService.update(2L,
                            Map.of(Query.CAP_LOGS, ConnectorRoutingService.INSTANCE_PREFIX + otherOrgId)));
            assertTrue(crossOrg.getMessage().contains("实例不存在"), crossOrg.getMessage());

            IllegalArgumentException missing = assertThrows(IllegalArgumentException.class,
                    () -> routingService.update(2L,
                            Map.of(Query.CAP_LOGS, ConnectorRoutingService.INSTANCE_PREFIX + "99999999")));
            assertTrue(missing.getMessage().contains("实例不存在"), missing.getMessage());

            IllegalArgumentException badId = assertThrows(IllegalArgumentException.class,
                    () -> routingService.update(2L,
                            Map.of(Query.CAP_LOGS, ConnectorRoutingService.INSTANCE_PREFIX + "abc")));
            assertTrue(badId.getMessage().contains("实例不存在"), badId.getMessage());
        });
        assertEquals(before, routingService.route(2L, Query.CAP_LOGS), "非法实例不得改变原路由");
    }

    @Test
    void routesViewExposesInstancesWithDefaultMarker() {
        connectorService.syncBuiltins(2L);
        Long secondId;
        AuthContext.set(new AuthContext.Principal(1L, "tester", "tester", 2L, "admin"));
        try {
            secondId = connectorService.createInstance("Loki 预发", "loki", "staging", null).getId();
        } finally {
            AuthContext.clear();
        }
        ConnectorRoutingService.RoutesView view = routingService.view(2L);
        List<ConnectorRoutingService.RouteInstanceView> logs = view.instances().get(Query.CAP_LOGS);
        assertNotNull(logs);
        assertEquals(2, logs.stream().filter(i -> "loki".equals(i.adapterType())).count());
        ConnectorRoutingService.RouteInstanceView def = logs.stream()
                .filter(i -> "loki".equals(i.adapterType()) && i.isDefault()).findFirst().orElseThrow();
        assertEquals("loki", def.value(), "默认实例沿用适配器类型值以兼容既有路由");
        assertEquals("default", def.environment());
        ConnectorRoutingService.RouteInstanceView staging = logs.stream()
                .filter(i -> i.connectorId().equals(secondId)).findFirst().orElseThrow();
        assertFalse(staging.isDefault());
        assertEquals(ConnectorRoutingService.INSTANCE_PREFIX + secondId, staging.value());
        assertEquals("staging", staging.environment());
        assertEquals("Loki 预发", staging.name());
        // 既有字段保持
        assertEquals(routingService.route(2L, Query.CAP_LOGS), view.routes().get(Query.CAP_LOGS));
        assertTrue(view.available().get(Query.CAP_LOGS).contains("loki"));
    }

    @Test
    void preflightOnInstanceTargetReportsInstanceInfo() {
        connectorService.syncBuiltins(2L);
        Long secondId;
        AuthContext.set(new AuthContext.Principal(1L, "tester", "tester", 2L, "admin"));
        try {
            secondId = connectorService.createInstance("Loki 预发", "loki", "staging",
                    "{\"baseUrl\":\"http://127.0.0.1:19999\"}").getId();
        } finally {
            AuthContext.clear();
        }
        String before = routingService.route(2L, Query.CAP_LOGS);
        ConnectorService.RoutePreflight preflight = connectorService.preflightRoute(2L, Query.CAP_LOGS,
                ConnectorRoutingService.INSTANCE_PREFIX + secondId, null);
        assertEquals("loki", preflight.target().adapterType());
        assertEquals(secondId, preflight.target().connectorId());
        assertEquals("staging", preflight.target().environment());
        assertEquals("Loki 预发", preflight.target().name());
        assertTrue(preflight.target().configured());
        assertFalse(preflight.switchable(), "目标不可达时不得可切换");
        assertNotNull(preflight.blockingReason());
        assertEquals(before, routingService.route(2L, Query.CAP_LOGS), "预检不得改变路由");
    }

    @Test
    void explicitInstanceRouteSurvivesServiceRestart() {
        connectorService.syncBuiltins(2L);
        Long secondId;
        AuthContext.set(new AuthContext.Principal(1L, "tester", "tester", 2L, "admin"));
        try {
            secondId = connectorService.createInstance("Loki 预发", "loki", "staging", null).getId();
            routingService.update(2L, Map.of(Query.CAP_LOGS, ConnectorRoutingService.INSTANCE_PREFIX + secondId));
        } finally {
            AuthContext.clear();
        }
        // 重新同步（模拟重启后的内置清单同步）不得覆盖用户路由
        connectorService.syncBuiltins(2L);
        assertEquals(ConnectorRoutingService.INSTANCE_PREFIX + secondId,
                routingService.route(2L, Query.CAP_LOGS));
    }

    @Test
    void adapterTypeRouteStillResolvesDefaultInstance() {
        connectorService.syncBuiltins(2L);
        Long builtinId = instance(2L, "Loki 日志").getId();
        Long secondId;
        AuthContext.set(new AuthContext.Principal(1L, "tester", "tester", 2L, "admin"));
        try {
            secondId = connectorService.createInstance("Loki 预发", "loki", "staging",
                    "{\"baseUrl\":\"http://127.0.0.1:19999\"}").getId();
            connectorService.saveConfig(builtinId, "{\"baseUrl\":\"http://127.0.0.1:13100\"}");
            routingService.update(2L, Map.of(Query.CAP_LOGS, "loki"));
        } finally {
            AuthContext.clear();
        }
        ConnectorContext ctx = connectorService.requireContext(2L, "loki");
        assertEquals(builtinId, ctx.connectorId(), "适配器类型路由解析默认（id 最小）实例");
        assertFalse(ctx.connectorId().equals(secondId));
        assertEquals("http://127.0.0.1:13100", ctx.value("baseUrl", ""));
    }

    @Test
    void instanceViewDoesNotLeakSecrets() {
        connectorService.syncBuiltins(2L);
        Long id;
        AuthContext.set(new AuthContext.Principal(1L, "tester", "tester", 2L, "admin"));
        try {
            id = connectorService.createInstance("Loki 预发", "loki", "staging",
                    "{\"baseUrl\":\"http://127.0.0.1:19999\",\"apiToken\":\"instance-secret\"}").getId();
        } finally {
            AuthContext.clear();
        }
        ConnectorService.ConnectorView view = connectorService.list(2L).stream()
                .filter(c -> id.equals(c.getId())).findFirst().orElseThrow();
        assertTrue(view.getConfig().contains("***"));
        assertFalse(view.getConfig().contains("instance-secret"));
        assertEquals("staging", view.getEnvironment());
        // 库内保留原值，仅视图脱敏
        Connector stored = connectorService.require(id, 2L);
        assertTrue(stored.getConfig().contains("instance-secret"));
    }
}
