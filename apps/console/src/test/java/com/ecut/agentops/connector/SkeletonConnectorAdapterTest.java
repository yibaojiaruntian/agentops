package com.ecut.agentops.connector;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SkeletonConnectorAdapterTest {

    @Test
    void traceAdapterReturnsMockMarkedResult() {
        SkeletonConnectorAdapter adapter = new SkeletonConnectorAdapter();
        assertTrue(adapter.mock());
        Query.QueryResult r = adapter.execute(Query.QueryRequest.of("order-service", null));
        assertTrue(r.mock(), "骨架适配器必须标注 mock=true");
        assertFalse(r.traces().isEmpty());
        assertTrue(r.traces().get(0).service().equals("order-service"));
    }

    @Test
    void serviceStateAdapterReturnsMockMarkedResult() {
        SkeletonConnectorAdapter adapter = new SkeletonConnectorAdapter(
                "state", "Actuator", "Monitoring", "服务状态", "服务状态骨架",
                Set.of(Query.CAP_SERVICE_STATE));
        assertTrue(adapter.mock());
        Query.QueryResult r = adapter.execute(Query.QueryRequest.of("order-service", null));
        assertTrue(r.mock());
        assertTrue(r.serviceStates().get(0).mock());
    }

    @Test
    void deployHistoryAdapterReturnsMockMarkedEmptyList() {
        SkeletonConnectorAdapter adapter = new SkeletonConnectorAdapter(
                "deploy-history", "DeployHistory", "Code", "部署历史", "部署历史骨架",
                Set.of(Query.CAP_DEPLOY_HISTORY));
        assertTrue(adapter.mock());
        Query.QueryResult r = adapter.execute(Query.QueryRequest.of("order-service", null));
        assertTrue(r.mock());
        assertTrue(r.deployments().isEmpty());
    }

    @Test
    void probeOfMockAdapterAlwaysSucceeds() {
        SkeletonConnectorAdapter adapter = new SkeletonConnectorAdapter();
        assertTrue(adapter.probe().available());
    }
}
