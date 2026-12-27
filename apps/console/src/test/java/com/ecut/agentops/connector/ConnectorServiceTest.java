package com.ecut.agentops.connector;

import com.ecut.agentops.model.Connector;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 连接器服务的集成测试（H2 内存库）。
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class ConnectorServiceTest {

    @Autowired
    private ConnectorService connectorService;
    @Autowired
    private ConnectorRegistry registry;
    @Autowired
    private BuiltinConnectors builtinConnectors;
    @Autowired
    private ConnectorRoutingService routingService;

    @BeforeEach
    void sync() {
        connectorService.syncBuiltins();
    }

    /**
     * 内置清单只覆盖有真实数据的类别。Incident（PagerDuty）、Orchestration（编排执行）、
     * Communication（飞书通知）三类已移除：前者无真实数据，编排与本系统「只读诊断」定位冲突，
     * 通知走 NotificationService 而非连接器抽象。这条断言把该决策变成结构约束，
     * 避免后续误加回 Mock 占位。
     */
    @Test
    void builtinsCoverOnlyCategoriesWithRealSources() {
        connectorService.syncBuiltins();
        List<ConnectorService.ConnectorView> list = connectorService.list();
        assertFalse(list.isEmpty());
        assertTrue(list.stream().anyMatch(c -> "Monitoring".equals(c.getCategory())));
        assertTrue(list.stream().anyMatch(c -> "Log".equals(c.getCategory())));
        assertTrue(list.stream().anyMatch(c -> "Code".equals(c.getCategory())));
        assertFalse(list.stream().anyMatch(c -> "Incident".equals(c.getCategory())),
                "告警类无真实源连接器，不应以内置占位出现");
        assertFalse(list.stream().anyMatch(c -> "Orchestration".equals(c.getCategory())),
                "编排执行与只读定位冲突，不应出现");
        assertFalse(list.stream().anyMatch(c -> "Communication".equals(c.getCategory())),
                "飞书通知走 NotificationService，不经连接器");
    }

    @Test
    void dockerInitialConfigUsesSshTargetFallbackChain() {
        BuiltinConnectors.Definition state = builtinConnectors.findByAdapterType("docker-state");
        BuiltinConnectors.Definition deploy = builtinConnectors.findByAdapterType("docker-deploy");
        assertNotNull(state);
        assertNotNull(deploy);
        String stateCfg = connectorService.initialConfig(state);
        String deployCfg = connectorService.initialConfig(deploy);
        assertTrue(stateCfg.contains("\"sshTarget\":\"root@invalid\""), stateCfg);
        assertTrue(deployCfg.contains("\"sshTarget\":\"root@invalid\""), deployCfg);
        assertFalse(stateCfg.contains("\"sshTarget\":\"\""), stateCfg);
    }

    @Test
    void logTraceInitialConfigUsesLokiBaseUrlAndMergeKeepsExistingKeys() {
        BuiltinConnectors.Definition trace = builtinConnectors.findByAdapterType("log-trace");
        assertNotNull(trace);
        String cfg = connectorService.initialConfig(trace);
        assertTrue(cfg.contains("\"baseUrl\":\"http://127.0.0.1:1\""), cfg);
        String merged = connectorService.mergeMissingConfig(
                "{\"baseUrl\":\"http://custom:9999\",\"tenant\":\"t1\"}", cfg);
        assertTrue(merged.contains("http://custom:9999"), merged);
        assertTrue(merged.contains("t1"), merged);
    }

    @Test
    void builtinCountIsStable() {
        connectorService.syncBuiltins();
        connectorService.syncBuiltins();
        assertEquals(builtinConnectors.definitions().size(), connectorService.list().size());
    }

    @Test
    void registryHasRealAdaptersForMetricsAndLogs() {
        assertFalse(registry.findByCapability(Query.CAP_METRICS).isEmpty());
        assertFalse(registry.findByCapability(Query.CAP_LOGS).isEmpty());
        assertTrue(registry.findByCapability(Query.CAP_METRICS).stream()
                .anyMatch(a -> !a.mock()));
        assertTrue(registry.findByCapability(Query.CAP_LOGS).stream()
                .anyMatch(a -> !a.mock()));
    }

    @Test
    void configSecretIsMaskedOnRead() {
        connectorService.syncBuiltins();
        ConnectorService.ConnectorView target = connectorService.list().stream()
                .filter(c -> "Prometheus 指标".equals(c.getName()))
                .findFirst().orElseThrow();
        connectorService.saveConfig(target.getId(), "{\"baseUrl\":\"http://x\",\"apiToken\":\"secret-value\"}");
        ConnectorService.ConnectorView reloaded = connectorService.detail(target.getId());
        assertTrue(reloaded.getConfig().contains("***"));
        assertFalse(reloaded.getConfig().contains("secret-value"));
    }

    @Test
    void connectorViewExposesConfigSchemaWithoutValues() throws Exception {
        connectorService.syncBuiltins();
        ConnectorService.ConnectorView prom = connectorService.list().stream()
                .filter(c -> "Prometheus 指标".equals(c.getName()))
                .findFirst().orElseThrow();
        connectorService.saveConfig(prom.getId(),
                "{\"baseUrl\":\"http://p:9090\",\"apiToken\":\"schema-secret-xyz\"}");
        ConnectorService.ConnectorView reloaded = connectorService.detail(prom.getId());
        assertNotNull(reloaded.getConfigSchema());
        assertEquals(2, reloaded.getConfigSchema().size());
        ConnectorConfigField baseUrl = reloaded.getConfigSchema().stream()
                .filter(f -> "baseUrl".equals(f.key())).findFirst().orElseThrow();
        assertTrue(baseUrl.required());
        assertFalse(baseUrl.secret());
        assertEquals("text", baseUrl.type());
        ConnectorConfigField token = reloaded.getConfigSchema().stream()
                .filter(f -> "apiToken".equals(f.key())).findFirst().orElseThrow();
        assertTrue(token.secret());
        assertEquals("password", token.type());

        String serialized = new com.fasterxml.jackson.databind.ObjectMapper()
                .writeValueAsString(reloaded.getConfigSchema());
        assertFalse(serialized.contains("schema-secret-xyz"), "schema 不得包含密钥值");
        assertFalse(serialized.contains("http://p:9090"), "schema 不得包含配置值");
        assertTrue(serialized.contains("\"key\":\"apiToken\""));

        ConnectorService.ConnectorView trace = connectorService.list().stream()
                .filter(c -> "调用链重建".equals(c.getName()))
                .findFirst().orElseThrow();
        assertNotNull(trace.getConfigSchema());
        assertEquals(4, trace.getConfigSchema().size(), "log-trace 配置 schema 含 baseUrl/tenant/bearerToken/extraSelector");
        assertTrue(trace.getConfigSchema().stream().anyMatch(f -> "baseUrl".equals(f.key()) && f.required()));
        assertTrue(trace.getConfigSchema().stream().anyMatch(f -> "bearerToken".equals(f.key()) && f.secret()));
        ConnectorService.ConnectorView github = connectorService.list().stream()
                .filter(c -> "代码变更".equals(c.getName()))
                .findFirst().orElseThrow();
        assertTrue(github.getConfigSchema().isEmpty(), "无结构化字段的 Mock 适配器返回空列表");
    }

    @Test
    void maskedValueKeepsOriginalOnSave() {
        connectorService.syncBuiltins();
        ConnectorService.ConnectorView target = connectorService.list().stream()
                .filter(c -> "Prometheus 指标".equals(c.getName()))
                .findFirst().orElseThrow();
        connectorService.saveConfig(target.getId(), "{\"apiToken\":\"real-secret\"}");
        // 前端回传掩码时，库里应保留原值
        connectorService.saveConfig(target.getId(), "{\"apiToken\":\"***\"}");
        ConnectorService.ConnectorView reloaded = connectorService.detail(target.getId());
        assertTrue(reloaded.getConfig().contains("***"));
        assertFalse(reloaded.getConfig().contains("real-secret"));
    }

    @Test
    void invalidJsonConfigIsRejected() {
        connectorService.syncBuiltins();
        ConnectorService.ConnectorView target = connectorService.list().get(0);
        assertThrows(IllegalArgumentException.class,
                () -> connectorService.saveConfig(target.getId(), "{not-json"));
    }

    @Test
    void connectTriggersProbeAndUpdatesStatus() {
        connectorService.syncBuiltins();
        ConnectorService.ConnectorView target = connectorService.list().stream()
                .filter(c -> "调用链重建".equals(c.getName()))
                .findFirst().orElseThrow();
        ConnectorService.ConnectorView after = connectorService.connect(target.getId());
        // 测试模板把 loki 指向不可达地址，真实适配器探测失败后应回写 disconnected 并带错误原因
        assertEquals(Connector.STATUS_DISCONNECTED, after.getStatus());
        assertNotNull(after.getProbeError());
    }

    @Test
    void builtinsExposeRealAdaptersForTraceStateAndDeploy() {
        connectorService.syncBuiltins();
        assertTrue(registry.findByCapability(Query.CAP_TRACE).stream().anyMatch(a -> !a.mock()));
        assertTrue(registry.findByCapability(Query.CAP_SERVICE_STATE).stream().anyMatch(a -> !a.mock()));
        assertTrue(registry.findByCapability(Query.CAP_DEPLOY_HISTORY).stream().anyMatch(a -> !a.mock()));
        assertTrue(registry.findByCapability(Query.CAP_LOGS).stream().anyMatch(a -> "ssh-log".equals(a.type())));
    }

    @Test
    void disconnectSetsDisconnected() {
        connectorService.syncBuiltins();
        ConnectorService.ConnectorView target = connectorService.list().get(0);
        ConnectorService.ConnectorView after = connectorService.disconnect(target.getId());
        assertEquals(Connector.STATUS_DISCONNECTED, after.getStatus());
    }

    @Test
    void removedSkeletonAdaptersCannotBeRouted() {
        connectorService.syncBuiltins();
        assertNull(registry.findOne("trace"), "调用链骨架适配器已移除");
        assertNull(registry.findOne("service-state"), "服务状态骨架适配器已移除");
        assertNull(registry.findOne("deploy-history"), "部署历史骨架适配器已移除");
        assertNull(registry.findOne("alert-source"), "告警源骨架适配器已移除");
        assertThrows(IllegalArgumentException.class,
                () -> routingService.update(Map.of(Query.CAP_TRACE, "trace")),
                "路由不能显式指向已移除的 Mock 骨架适配器");
    }


    @Test
    void newDataSourceCanBeAddedWithoutChangingCallers() {
        connectorService.syncBuiltins();
        int before = registry.findByCapability(Query.CAP_METRICS).size();

        // 模拟「新增一个数据源」：注册一个此前不存在的能力提供者
        registry.register(new ConnectorAdapter() {
            @Override public String type() { return "custom-metrics"; }
            @Override public String provider() { return "Custom"; }
            @Override public String category() { return "Monitoring"; }
            @Override public String displayName() { return "自定义指标源"; }
            @Override public String description() { return "新增数据源"; }
            @Override public Set<String> capabilities() { return Set.of(Query.CAP_METRICS); }
            @Override public boolean mock() { return false; }
            @Override public ProbeResult probe(ConnectorContext context) { return ProbeResult.ok(1); }
            @Override public Query.QueryResult execute(Query.QueryRequest request, ConnectorContext context) {
                return Query.QueryResult.ofSeries("custom-metrics",
                        List.of(new Query.Series("custom", Map.of("service", request.service()), List.of())), false);
            }
        });

        // 调用方代码未做任何修改，按能力检索即可拿到新数据源
        List<ConnectorAdapter> after = registry.findByCapability(Query.CAP_METRICS);
        assertEquals(before + 1, after.size());
        assertTrue(after.stream().anyMatch(a -> "custom-metrics".equals(a.type())));
    }

    @Test
    void connectorConfigChangeTakesEffectOnAdapter() {
        connectorService.syncBuiltins();
        ConnectorService.ConnectorView target = connectorService.list().stream()
                .filter(c -> "Prometheus 指标".equals(c.getName()))
                .findFirst().orElseThrow();
        connectorService.saveConfig(target.getId(), "{\"baseUrl\":\"http://127.0.0.1:19111\"}");
        ConnectorService.ConnectorView reloaded = connectorService.detail(target.getId());
        assertTrue(reloaded.getConfig().contains("19111"));
    }

    @Test
    void unknownCapabilityRaisesNotFound() {
        connectorService.syncBuiltins();
        assertThrows(com.ecut.agentops.web.NotFoundException.class,
                () -> connectorService.query("no.such.capability", Query.QueryRequest.of("x", "y")));
    }

    @Test
    void queryBeyondRetentionReturnsNotObtainedWithoutCallingAdapter() {
        LocalDateTime end = LocalDateTime.now().minusDays(10);
        Query.QueryRequest request = new Query.QueryRequest("product-service", "process_cpu_usage",
                List.of(), end.minusMinutes(5), end, 10, null, null);
        Query.QueryResult result = connectorService.query(Query.CAP_METRICS, request, 1L);
        assertTrue(result.notObtained());
        assertEquals("retention_exceeded", result.notObtainedReason());
        assertTrue(result.error() != null && result.error().contains("保留期"), result.error());
        assertNotNull(result.provenance());
        assertTrue(result.provenance().notObtained());
        assertEquals("retention_exceeded", result.provenance().notObtainedReason());
    }

    @Test
    void provenanceCarriesTimeWindowMetadata() {
        LocalDateTime now = LocalDateTime.now();
        Query.TimeWindow window = Query.TimeWindow.ofModel(now.minusMinutes(5), now.minusMinutes(1));
        Query.QueryRequest request = new Query.QueryRequest("product-service", "process_cpu_usage",
                List.of(), window.effectiveStart(), window.effectiveEnd(), 10, null, null, window);
        Query.QueryResult result = connectorService.query(Query.CAP_METRICS, request, 1L);
        assertNotNull(result.provenance());
        assertEquals(Query.TimeWindow.SOURCE_MODEL, result.provenance().timeRangeSource());
        assertEquals(window.requestedWindowText(), result.provenance().requestedWindow());
        assertEquals(window.effectiveWindowText(), result.provenance().effectiveWindow());
        assertFalse(result.provenance().windowClamped());
        assertFalse(result.notObtained());
    }

    @Test
    void alertsQueryIgnoresRetentionWindow() {
        LocalDateTime old = LocalDateTime.now().minusDays(10);
        Query.QueryRequest request = new Query.QueryRequest("product-service", null, List.of(),
                old.minusMinutes(5), old, 10, null, null);
        Query.QueryResult result = connectorService.query(Query.CAP_ALERTS, request, 1L);
        assertFalse(result.notObtained());
        assertFalse(result.mock());
    }
}
