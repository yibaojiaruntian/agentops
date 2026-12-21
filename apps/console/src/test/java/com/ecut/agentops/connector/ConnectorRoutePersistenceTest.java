package com.ecut.agentops.connector;

import com.ecut.agentops.config.ProjectConfig;
import com.ecut.agentops.mapper.ConnectorRouteMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** 路由按组织隔离、重启保持、非法修改不生效、内置同步不覆盖用户路由。 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class ConnectorRoutePersistenceTest {

    @Autowired
    private ConnectorService connectorService;
    @Autowired
    private ConnectorRoutingService routingService;
    @Autowired
    private ConnectorRegistry registry;
    @Autowired
    private ProjectConfig projectConfig;
    @Autowired
    private ConnectorRouteMapper routeMapper;

    @Test
    void routesArePerOrgAndSurviveServiceRestart() {
        connectorService.syncBuiltins(2L);
        connectorService.syncBuiltins(3L);

        routingService.update(2L, Map.of(Query.CAP_LOGS, "logfile"));
        routingService.update(3L, Map.of(Query.CAP_LOGS, "ssh-log"));

        assertEquals("logfile", routingService.route(2L, Query.CAP_LOGS));
        assertEquals("ssh-log", routingService.route(3L, Query.CAP_LOGS));

        // 模拟重启：新建服务实例，不依赖任何进程内可变 Map
        ConnectorRoutingService restarted = new ConnectorRoutingService(registry, projectConfig, routeMapper);
        assertEquals("logfile", restarted.route(2L, Query.CAP_LOGS));
        assertEquals("ssh-log", restarted.route(3L, Query.CAP_LOGS));
        assertEquals("logfile", restarted.view(2L).routes().get(Query.CAP_LOGS));
    }

    @Test
    void illegalRouteIsRejectedAndOriginalPreserved() {
        connectorService.syncBuiltins(2L);
        routingService.update(2L, Map.of(Query.CAP_LOGS, "logfile"));

        assertThrows(IllegalArgumentException.class,
                () -> routingService.update(2L, Map.of(Query.CAP_LOGS, "prometheus")));
        assertThrows(IllegalArgumentException.class,
                () -> routingService.update(2L, Map.of(Query.CAP_LOGS, "no-such-adapter")));
        assertThrows(IllegalArgumentException.class,
                () -> routingService.update(2L, Map.of("no.such.cap", "logfile")));

        assertEquals("logfile", routingService.route(2L, Query.CAP_LOGS));
    }

    @Test
    void lokiAdapterIsRegisteredAndSelectableAsLogRoute() {
        connectorService.syncBuiltins(2L);
        assertTrue(routingService.view(2L).available().get(Query.CAP_LOGS).contains("loki"));
        assertTrue(connectorService.list(2L).stream().anyMatch(v -> "loki".equals(v.getAdapterType())));

        routingService.update(2L, Map.of(Query.CAP_LOGS, "loki"));
        assertEquals("loki", routingService.route(2L, Query.CAP_LOGS));
        assertEquals("loki", new ConnectorRoutingService(registry, projectConfig, routeMapper)
                .route(2L, Query.CAP_LOGS));
    }

    @Test
    void builtinSyncDoesNotOverwriteUserRoute() {
        connectorService.syncBuiltins(2L);
        routingService.update(2L, Map.of(Query.CAP_LOGS, "logfile"));
        connectorService.syncBuiltins(2L);
        assertEquals("logfile", routingService.route(2L, Query.CAP_LOGS));
    }
}
