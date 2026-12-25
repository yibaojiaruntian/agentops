package com.ecut.agentops.service;

import com.ecut.agentops.mapper.AlertMapper;
import com.ecut.agentops.mapper.IncidentMapper;
import com.ecut.agentops.model.Incident;
import com.ecut.agentops.model.IncidentSource;
import com.ecut.agentops.web.dto.Dto;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 告警接入必须按组织串行：不同服务并发到达时后一个事务要能看见前一个已提交事故。 */
class AlertIngestLockTest {

    private AlertPayloadParser.NormalizedAlert firing(String service, LocalDateTime at) {
        return new AlertPayloadParser.NormalizedAlert("alertmanager", "ServiceP95LatencyHigh",
                service, "high", "firing", at, "{}");
    }

    private Incident incident(long id, String service, LocalDateTime at) {
        Incident i = new Incident();
        i.setId(id);
        i.setOrgId(1L);
        i.setServiceName(service);
        i.setSource(IncidentSource.webhook);
        i.setStartedAt(at);
        i.setCreatedAt(at);
        i.setUpdatedAt(at);
        return i;
    }

    @Test
    void differentServicesAreSerializedPerOrg() throws Exception {
        IncidentMapper incidentMapper = mock(IncidentMapper.class);
        AlertMapper alertMapper = mock(AlertMapper.class);
        IncidentService incidentService = mock(IncidentService.class);
        NotificationService notificationService = mock(NotificationService.class);
        when(incidentMapper.selectByFingerprint(anyString(), anyLong())).thenReturn(List.of());
        when(incidentMapper.selectByServiceName(anyString(), anyLong())).thenReturn(List.of());
        when(alertMapper.insert(any())).thenReturn(1);
        when(alertMapper.countByIncidentId(anyLong())).thenReturn(1L);

        LocalDateTime now = LocalDateTime.now();
        CountDownLatch enteredFirst = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        CountDownLatch enteredSecond = new CountDownLatch(1);
        when(incidentService.createOrReuse(anyLong(), anyString(), any(), any(), any(), anyString(),
                any(), anyString(), any(LocalDateTime.class))).thenAnswer(inv -> {
            String svc = inv.getArgument(5);
            if ("gateway-service".equals(svc)) {
                enteredFirst.countDown();
                releaseFirst.await(5, TimeUnit.SECONDS);
                return incident(1L, svc, now.minusMinutes(2));
            }
            enteredSecond.countDown();
            return incident(2L, svc, now.minusMinutes(2));
        });

        AlertService service = new AlertService(incidentMapper, alertMapper, incidentService,
                notificationService, 120, null, null);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Dto.AlertIngestView> first = pool.submit(() ->
                    service.ingest(firing("gateway-service", now.minusMinutes(2))));
            assertTrue(enteredFirst.await(5, TimeUnit.SECONDS), "第一个服务的告警应进入建单");
            Future<Dto.AlertIngestView> second = pool.submit(() ->
                    service.ingest(firing("product-service", now.minusMinutes(2))));
            // 不同服务也必须等前一个组织的接入事务结束，否则后一个事务看不到前一个事故
            assertFalse(enteredSecond.await(400, TimeUnit.MILLISECONDS),
                    "不同服务并发告警未被组织级锁串行");
            releaseFirst.countDown();
            first.get(5, TimeUnit.SECONDS);
            second.get(5, TimeUnit.SECONDS);
            assertTrue(enteredSecond.await(5, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }
    }
}
