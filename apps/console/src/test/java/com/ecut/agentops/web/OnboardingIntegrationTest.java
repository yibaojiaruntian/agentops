package com.ecut.agentops.web;

import com.ecut.agentops.connector.ConnectorService;
import com.ecut.agentops.service.ManagedTopologyService;
import com.ecut.agentops.service.OnboardingService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 首次引导集成测试：只读、不触发种子写入、按组织隔离。 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class OnboardingIntegrationTest {

    @Autowired
    private OnboardingService onboardingService;
    @Autowired
    private ManagedTopologyService topologyService;
    @Autowired
    private ConnectorService connectorService;

    @Test
    void newOrgOnboardingIsReadOnlyAndDoesNotSeedTopology() {
        long orgId = 991L;
        assertNull(topologyService.latestViewOrNull(orgId), "前置：新组织没有拓扑版本");

        OnboardingService.OnboardingView view = onboardingService.status(orgId);

        assertNotNull(view);
        assertFalse(view.completed());
        assertFalse(view.connectors().ready());
        assertEquals(0, view.connectors().total());
        assertFalse(view.topology().ready());
        assertEquals(0, view.topology().versionNo());
        assertNull(topologyService.latestViewOrNull(orgId), "读取引导状态不得写入种子拓扑");
    }

    @Test
    void defaultOrgConnectorsComeFromBuiltinsAndSeedTopologyCounts() {
        long defaultOrg = 1L;
        connectorService.syncBuiltins(defaultOrg);
        assertTrue(connectorService.list(defaultOrg).stream()
                .allMatch(c -> c.getConfigSchema() != null));
        topologyService.ensureSeed(defaultOrg);

        OnboardingService.OnboardingView view = onboardingService.status(defaultOrg);

        assertTrue(view.topology().ready(), "默认组织的种子拓扑视为就绪");
        assertEquals("seed", view.topology().source());
        assertTrue(view.topology().nodeCount() > 0);
        assertEquals(connectorService.list(defaultOrg).size(), view.connectors().total());
    }
}
