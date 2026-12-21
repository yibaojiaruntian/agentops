package com.ecut.agentops.web;

import com.ecut.agentops.connector.ConnectorService;
import com.ecut.agentops.connector.Query;
import com.ecut.agentops.model.Incident;
import com.ecut.agentops.service.IncidentService;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** 工具网关并发：不同 X-Incident-Id 按各自事故组织解析连接器配置。 */
class AgentToolConcurrencyTest {

    @Test
    void concurrentToolCallsResolveOrgFromIncidentHeader() throws Exception {
        ConnectorService connectorService = Mockito.mock(ConnectorService.class);
        IncidentService incidentService = Mockito.mock(IncidentService.class);
        Incident a = new Incident();
        a.setId(1L);
        a.setOrgId(10L);
        Incident b = new Incident();
        b.setId(2L);
        b.setOrgId(20L);
        Mockito.when(incidentService.findAnyById(1L)).thenReturn(a);
        Mockito.when(incidentService.findAnyById(2L)).thenReturn(b);

        CyclicBarrier barrier = new CyclicBarrier(2);
        Mockito.when(connectorService.query(Mockito.eq(Query.CAP_LOGS), Mockito.any(), Mockito.anyLong()))
                .thenAnswer(inv -> {
                    long orgId = inv.getArgument(2, Long.class);
                    barrier.await(5, TimeUnit.SECONDS);
                    return Query.QueryResult.ofLogs("logs-org-" + orgId,
                            List.of(new Query.LogHit("svc", "app.log", 1, null, "org=" + orgId)), 1, false);
                });

        AgentToolController controller = new AgentToolController(connectorService, incidentService);
        AgentToolController.ToolRequest request = new AgentToolController.ToolRequest(
                "gateway-service", null, List.of(), null, null, 10, null);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int i = 0; i < 20; i++) {
                Future<ApiResponse<Map<String, Object>>> fa = pool.submit(() ->
                        controller.call("query_logs", request, "1"));
                Future<ApiResponse<Map<String, Object>>> fb = pool.submit(() ->
                        controller.call("query_logs", request, "2"));
                Map<String, Object> da = fa.get(10, TimeUnit.SECONDS).data();
                Map<String, Object> db = fb.get(10, TimeUnit.SECONDS).data();
                assertEquals("logs-org-10", da.get("source"));
                assertEquals("logs-org-20", db.get("source"));
                @SuppressWarnings("unchecked")
                List<Query.LogHit> logsA = (List<Query.LogHit>) da.get("logs");
                @SuppressWarnings("unchecked")
                List<Query.LogHit> logsB = (List<Query.LogHit>) db.get("logs");
                assertEquals("org=10", logsA.get(0).message());
                assertEquals("org=20", logsB.get(0).message());
            }
        } finally {
            pool.shutdownNow();
        }
    }
}
