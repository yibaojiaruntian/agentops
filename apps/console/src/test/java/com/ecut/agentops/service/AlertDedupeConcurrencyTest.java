package com.ecut.agentops.service;

import com.ecut.agentops.web.dto.Dto;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** 并发 webhook 去重：同服务两个不同规则同时到达，只能创建一条事故。 */
@SpringBootTest
@ActiveProfiles("test")
class AlertDedupeConcurrencyTest {

    private static final String SERVICE = "dedupe-concurrency-test";

    @Autowired
    private AlertService alertService;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    @AfterEach
    void cleanup() {
        jdbcTemplate.update("DELETE FROM notification WHERE incident_id IN (SELECT id FROM incident WHERE service_name = ?)",
                SERVICE);
        jdbcTemplate.update("DELETE FROM alert WHERE incident_id IN (SELECT id FROM incident WHERE service_name = ?)",
                SERVICE);
        jdbcTemplate.update("DELETE FROM incident WHERE service_name = ?", SERVICE);
    }

    @Test
    void concurrentSameServiceAlertsCreateSingleIncident() throws Exception {
        LocalDateTime now = LocalDateTime.now();
        AlertPayloadParser.NormalizedAlert a = new AlertPayloadParser.NormalizedAlert(
                "alertmanager", "ConcurrentHighCPU", SERVICE, "high", "firing", now, "{}");
        AlertPayloadParser.NormalizedAlert b = new AlertPayloadParser.NormalizedAlert(
                "alertmanager", "ConcurrentHighMemory", SERVICE, "high", "firing", now, "{}");

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Dto.AlertIngestView> f1 = pool.submit(() -> {
                ready.countDown();
                go.await(5, TimeUnit.SECONDS);
                return alertService.ingest(a);
            });
            Future<Dto.AlertIngestView> f2 = pool.submit(() -> {
                ready.countDown();
                go.await(5, TimeUnit.SECONDS);
                return alertService.ingest(b);
            });
            ready.await(5, TimeUnit.SECONDS);
            go.countDown();
            Dto.AlertIngestView v1 = f1.get(10, TimeUnit.SECONDS);
            Dto.AlertIngestView v2 = f2.get(10, TimeUnit.SECONDS);

            assertEquals(v1.incidentId(), v2.incidentId());
            Integer incidents = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM incident WHERE service_name = ?", Integer.class, SERVICE);
            Integer alerts = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM alert WHERE incident_id IN (SELECT id FROM incident WHERE service_name = ?)",
                    Integer.class, SERVICE);
            assertEquals(1, incidents);
            assertEquals(2, alerts);
        } finally {
            pool.shutdownNow();
        }
    }
}
