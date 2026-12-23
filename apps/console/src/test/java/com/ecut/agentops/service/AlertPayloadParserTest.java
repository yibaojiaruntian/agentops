package com.ecut.agentops.service;

import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AlertPayloadParserTest {

    @Test
    void parsesAlertmanagerAggregateFormat() {
        Map<String, Object> payload = Map.of(
                "status", "firing",
                "alerts", List.of(Map.of(
                        "labels", Map.of("alertname", "HighCPU", "service", "order-service", "severity", "high"),
                        "startsAt", "2026-12-18T10:00:00+08:00")));
        List<AlertPayloadParser.NormalizedAlert> out =
                AlertPayloadParser.parse(payload, "{}", "alertmanager");
        assertEquals(1, out.size());
        AlertPayloadParser.NormalizedAlert a = out.get(0);
        assertEquals("HighCPU", a.alertName());
        assertEquals("order-service", a.serviceName());
        assertEquals("firing", a.status());
        assertEquals("high", a.severity());
        assertEquals("alertmanager", a.source());
        // 带本地偏移的时间按原时刻保留
        assertEquals(LocalDateTime.of(2026, 12, 18, 10, 0, 0), a.startsAt());
    }

    @Test
    void normalizesUtcStartsAtToSystemZone() {
        // Alertmanager 的 startsAt 是 UTC（Z 结尾）：必须换算成本地时间，
        // 否则事故 started_at 会比本地时间少 8 小时，SampleResolver 按 2 分钟容差永远匹配不到刚取的证
        Map<String, Object> payload = Map.of(
                "status", "firing",
                "alerts", List.of(Map.of(
                        "labels", Map.of("alertname", "ServiceP95LatencyHigh", "service", "order-service"),
                        "startsAt", "2026-12-22T00:57:07.488Z")));
        List<AlertPayloadParser.NormalizedAlert> out =
                AlertPayloadParser.parse(payload, "{}", "alertmanager");
        LocalDateTime expected = java.time.OffsetDateTime.parse("2026-12-22T00:57:07.488Z")
                .atZoneSameInstant(java.time.ZoneId.systemDefault()).toLocalDateTime();
        assertEquals(expected, out.get(0).startsAt());
        // 东八区下应为 08:57:07
        if (java.time.ZoneId.systemDefault().equals(java.time.ZoneId.of("Asia/Shanghai"))) {
            assertEquals(LocalDateTime.of(2026, 12, 22, 8, 57, 7, 488_000_000), out.get(0).startsAt());
        }
    }

    @Test
    void parsesFlatFormat() {
        Map<String, Object> payload = Map.of(
                "alertName", "HighMemory",
                "serviceName", "product-service",
                "status", "resolved",
                "severity", "medium");
        List<AlertPayloadParser.NormalizedAlert> out =
                AlertPayloadParser.parse(payload, "{}", "manual");
        assertEquals(1, out.size());
        assertEquals("HighMemory", out.get(0).alertName());
        assertEquals("product-service", out.get(0).serviceName());
        assertEquals("resolved", out.get(0).status());
        assertEquals("manual", out.get(0).source());
    }

    @Test
    void rejectsPayloadWithoutAlertName() {
        Map<String, Object> payload = Map.of("serviceName", "order-service");
        assertThrows(IllegalArgumentException.class,
                () -> AlertPayloadParser.parse(payload, "{}", "alertmanager"));
    }

    @Test
    void rejectsEmptyPayload() {
        assertThrows(IllegalArgumentException.class,
                () -> AlertPayloadParser.parse(Map.of(), "{}", "alertmanager"));
    }
}
