package com.ecut.agentops.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class AlertFingerprintTest {

    @Test
    void sameTripleProducesSameFingerprint() {
        assertEquals(
                AlertFingerprint.of("alertmanager", "HighCPU", "order-service"),
                AlertFingerprint.of("alertmanager", "HighCPU", "order-service"));
    }

    @Test
    void differentServiceProducesDifferentFingerprint() {
        assertNotEquals(
                AlertFingerprint.of("alertmanager", "HighCPU", "order-service"),
                AlertFingerprint.of("alertmanager", "HighCPU", "product-service"));
    }

    @Test
    void differentSourceProducesDifferentFingerprint() {
        assertNotEquals(
                AlertFingerprint.of("alertmanager", "HighCPU", "order-service"),
                AlertFingerprint.of("pagerduty", "HighCPU", "order-service"));
    }

    @Test
    void differentAlertNameProducesDifferentFingerprint() {
        assertNotEquals(
                AlertFingerprint.of("alertmanager", "HighCPU", "order-service"),
                AlertFingerprint.of("alertmanager", "HighMemory", "order-service"));
    }
}
