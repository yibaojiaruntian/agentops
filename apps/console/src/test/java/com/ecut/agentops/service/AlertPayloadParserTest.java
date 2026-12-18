package com.ecut.agentops.service;

import org.junit.jupiter.api.Test;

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
