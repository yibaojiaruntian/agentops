package com.ecut.agentops.connector;

import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LogFileConnectorAdapterTest {

    @Test
    void parsesIsoTimestampAtLineStart() {
        String line = "2026-12-16T18:40:07.016+08:00 [main] INFO order-service - started";
        LocalDateTime ts = LogFileConnectorAdapter.parseTimestamp(line);
        assertNotNull(ts);
        assertTrue(ts.getYear() == 2026);
    }

    @Test
    void returnsNullWhenNoTimestamp() {
        assertNull(LogFileConnectorAdapter.parseTimestamp("plain log line without ts"));
    }

    @Test
    void windowFilterExcludesOutOfRange() {
        LocalDateTime ts = LocalDateTime.of(2026, 12, 16, 18, 40, 0);
        assertFalse(LogFileConnectorAdapter.inWindow(ts,
                LocalDateTime.of(2026, 12, 16, 19, 0, 0), null));
        assertTrue(LogFileConnectorAdapter.inWindow(ts,
                LocalDateTime.of(2026, 12, 16, 18, 0, 0), null));
        assertTrue(LogFileConnectorAdapter.inWindow(ts, null, LocalDateTime.of(2026, 12, 16, 19, 0, 0)));
    }
}
