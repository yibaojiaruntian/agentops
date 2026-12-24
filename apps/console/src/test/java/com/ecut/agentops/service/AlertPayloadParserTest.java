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
    void parsesAllAggregateAlertsAndConvertsValueByScale() {
        Map<String, Object> first = Map.of(
                "labels", Map.of("alertname", "HighCPU", "service", "product-service",
                        "severity", "high", "metric", "process_cpu_usage",
                        "threshold", "350", "scale", "1000"),
                "annotations", Map.of("value", "0.35", "summary", "CPU 持续高于阈值"),
                "startsAt", "2026-12-18T10:00:00+08:00");
        Map<String, Object> second = Map.of(
                "labels", Map.of("alertname", "HighMemory", "service", "order-service"),
                "startsAt", "2026-12-18T10:01:00+08:00");
        Map<String, Object> payload = Map.of("status", "firing", "alerts", List.of(first, second));

        List<AlertPayloadParser.NormalizedAlert> out =
                AlertPayloadParser.parse(payload, "{}", "alertmanager");

        assertEquals(2, out.size(), "遍历 alerts[] 返回全部条目而非只取第一条");
        AlertPayloadParser.NormalizedAlert a = out.get(0);
        assertEquals("process_cpu_usage", a.metric());
        assertEquals(350.0, a.value(), 0.0001, "value = 原始值 0.35 × scale 1000");
        assertEquals(350.0, a.threshold(), 0.0001, "threshold 不乘 scale");
        assertEquals(1000.0, a.scale(), 0.0001);
        assertEquals("CPU 持续高于阈值", a.summary());
        assertEquals("product-service", a.labels().get("service"));
        assertEquals("HighMemory", out.get(1).alertName());
        assertEquals(1.0, out.get(1).scale(), 0.0001, "scale 缺省为 1");
    }

    @Test
    void endsAtZeroOrBeforeStartsAtIsTreatedAsEmpty() {
        Map<String, Object> zero = Map.of(
                "labels", Map.of("alertname", "A", "service", "svc"),
                "startsAt", "2026-12-18T10:00:00+08:00",
                "endsAt", "0001-01-01T00:00:00Z");
        assertEquals(null, AlertPayloadParser.parse(Map.of("alerts", List.of(zero)), "{}", "alertmanager")
                .get(0).endsAt(), "零值 endsAt 视为空");

        Map<String, Object> before = Map.of(
                "labels", Map.of("alertname", "A", "service", "svc"),
                "startsAt", "2026-12-18T10:00:00+08:00",
                "endsAt", "2026-12-18T09:00:00+08:00");
        assertEquals(null, AlertPayloadParser.parse(Map.of("alerts", List.of(before)), "{}", "alertmanager")
                .get(0).endsAt(), "早于 startsAt 的 endsAt 视为空");

        Map<String, Object> valid = Map.of(
                "labels", Map.of("alertname", "A", "service", "svc"),
                "startsAt", "2026-12-18T10:00:00+08:00",
                "endsAt", "2026-12-18T11:00:00+08:00");
        assertEquals(LocalDateTime.of(2026, 12, 18, 11, 0, 0),
                AlertPayloadParser.parse(Map.of("alerts", List.of(valid)), "{}", "alertmanager")
                        .get(0).endsAt());
    }

    @Test
    void flatFormatKeepsStructuredFieldCompatibility() {
        Map<String, Object> payload = Map.of(
                "alertName", "HighLatency",
                "serviceName", "product-service",
                "status", "firing",
                "metric", "p95_ms",
                "value", 0.35,
                "threshold", 200,
                "scale", 1000,
                "summary", "延迟超阈值",
                "labels", Map.of("team", "core"));
        AlertPayloadParser.NormalizedAlert a =
                AlertPayloadParser.parse(payload, "{}", "manual").get(0);
        assertEquals("p95_ms", a.metric());
        assertEquals(350.0, a.value(), 0.0001);
        assertEquals(200.0, a.threshold(), 0.0001);
        assertEquals(1000.0, a.scale(), 0.0001);
        assertEquals("延迟超阈值", a.summary());
        assertEquals("core", a.labels().get("team"));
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
