package com.ecut.agentops.connector;

import com.ecut.agentops.config.ProjectConfig;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class SshLogConnectorAdapterTest {

    private ProjectConfig config() {
        ProjectConfig cfg = Mockito.mock(ProjectConfig.class);
        Mockito.when(cfg.logsSshTarget()).thenReturn("root@test");
        Mockito.when(cfg.logsRemoteRoot()).thenReturn("/opt/cascade-fault-lab/logs");
        return cfg;
    }

    @Test
    void filtersRemoteLinesByWindow() {
        String lines = "{\"timestamp\":\"2026-12-20T15:41:53\",\"message\":\"boom in window\"}\n"
                + "{\"timestamp\":\"2026-12-20T16:30:00\",\"message\":\"boom out of window\"}\n";
        AtomicReference<String> cmd = new AtomicReference<>();
        SshCommandExecutor ssh = (target, command) -> {
            cmd.set(command);
            return lines;
        };
        SshLogConnectorAdapter adapter = new SshLogConnectorAdapter(config(), ssh);
        Query.QueryResult r = adapter.execute(new Query.QueryRequest(
                "gateway-service", null, List.of("boom"),
                LocalDateTime.of(2026, 12, 20, 15, 0), LocalDateTime.of(2026, 12, 20, 16, 0),
                10, null, null));
        assertFalse(r.mock());
        assertEquals("ssh-log", r.source());
        assertEquals(1, r.logs().size());
        assertEquals(1, r.matchCount());
        assertTrue(cmd.get().startsWith("grep -h -F"), cmd.get());
        assertTrue(cmd.get().contains("gateway-service"), cmd.get());
    }

    @Test
    void keepsLatestLinesWhenLimited() {
        String lines = "{\"timestamp\":\"2026-12-20T15:41:53\",\"message\":\"m1\"}\n"
                + "{\"timestamp\":\"2026-12-20T15:41:54\",\"message\":\"m2\"}\n"
                + "{\"timestamp\":\"2026-12-20T15:41:55\",\"message\":\"m3\"}\n";
        SshLogConnectorAdapter adapter = new SshLogConnectorAdapter(config(), (t, c) -> lines);
        Query.QueryResult r = adapter.execute(new Query.QueryRequest(
                "gateway-service", null, List.of(), null, null, 2, null, null));
        assertEquals(3, r.matchCount());
        assertTrue(r.truncated());
        assertEquals(2, r.logs().size());
        assertTrue(r.logs().get(0).message().contains("m2"));
        assertTrue(r.logs().get(1).message().contains("m3"));
    }

    @Test
    void buildsEscapedCommand() {
        String cmd = SshLogConnectorAdapter.buildCommand("/opt/logs", "gateway-service",
                List.of("error", "a'b"));
        assertTrue(cmd.contains("-e 'error'"), cmd);
        assertTrue(cmd.contains("-e 'a'\\''b'"), cmd);
        String tail = SshLogConnectorAdapter.buildCommand("/opt/logs", "gateway-service", List.of());
        assertTrue(tail.startsWith("tail -n 2000"), tail);
    }

    @Test
    void invalidServiceOrSshFailureReturnsError() {
        SshLogConnectorAdapter adapter = new SshLogConnectorAdapter(config(), (t, c) -> "x");
        Query.QueryResult bad = adapter.execute(Query.QueryRequest.of("bad service", null));
        assertNotNull(bad.error());
        assertTrue(bad.error().contains("不合法"), bad.error());

        SshLogConnectorAdapter broken = new SshLogConnectorAdapter(config(), (t, c) -> {
            throw new IllegalStateException("SSH 命令超时");
        });
        Query.QueryResult r = broken.execute(Query.QueryRequest.of("gateway-service", null));
        assertFalse(r.mock());
        assertNotNull(r.error());
        assertTrue(r.error().contains("远程日志查询失败"), r.error());
    }

    @Test
    void probeUsesRemoteDirectoryCheck() {
        SshLogConnectorAdapter adapter = new SshLogConnectorAdapter(config(), (t, c) -> "ok\n");
        assertTrue(adapter.probe().available());
    }
}
