package com.ecut.agentops.connector;

import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class SshLogConnectorAdapterTest {

    private ConnectorContext ctx(String target, String root) {
        return new ConnectorContext(1L, 11L, "远程日志检索", "ssh-log",
                Map.of("sshTarget", target, "remoteRoot", root));
    }

    private ConnectorContext defaultCtx() {
        return ctx("root@test", "/opt/cascade-fault-lab/logs");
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
        SshLogConnectorAdapter adapter = new SshLogConnectorAdapter(ssh);
        Query.QueryResult r = adapter.execute(new Query.QueryRequest(
                "gateway-service", null, List.of("boom"),
                LocalDateTime.of(2026, 12, 20, 15, 0), LocalDateTime.of(2026, 12, 20, 16, 0),
                10, null, null), defaultCtx());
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
        SshLogConnectorAdapter adapter = new SshLogConnectorAdapter((t, c) -> lines);
        Query.QueryResult r = adapter.execute(new Query.QueryRequest(
                "gateway-service", null, List.of(), null, null, 2, null, null), defaultCtx());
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
        SshLogConnectorAdapter adapter = new SshLogConnectorAdapter((t, c) -> "x");
        Query.QueryResult bad = adapter.execute(Query.QueryRequest.of("bad service", null), defaultCtx());
        assertNotNull(bad.error());
        assertTrue(bad.error().contains("不合法"), bad.error());

        SshLogConnectorAdapter broken = new SshLogConnectorAdapter((t, c) -> {
            throw new IllegalStateException("SSH 命令超时");
        });
        Query.QueryResult r = broken.execute(Query.QueryRequest.of("gateway-service", null), defaultCtx());
        assertFalse(r.mock());
        assertNotNull(r.error());
        assertTrue(r.error().contains("远程日志查询失败"), r.error());
    }

    @Test
    void probeUsesRemoteDirectoryCheckAndContextTarget() {
        AtomicReference<String> target = new AtomicReference<>();
        SshLogConnectorAdapter adapter = new SshLogConnectorAdapter((t, c) -> {
            target.set(t);
            return "ok\n";
        });
        assertTrue(adapter.probe(ctx("root@host-a", "/var/log/a")).available());
        assertEquals("root@host-a", target.get());
        assertFalse(adapter.probe(ctx("", "/var/log/a")).available());
    }
}
