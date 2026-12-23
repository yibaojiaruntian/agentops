package com.ecut.agentops.service;

import com.ecut.agentops.config.ProjectConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 远程取证服务：事件窗口、命令参数、成功/失败/禁用。用假执行器，不真连服务器。 */
class RemoteCaptureServiceTest {

    /** 假执行器：记录命令并按脚本返回结果；scp 成功时在目标根下建目录。 */
    static class FakeRunner implements CaptureCommandRunner {
        final List<List<String>> commands = new ArrayList<>();
        int sshExit = 0;
        String sshOutput = "CAPTURE_OK\n";
        int scpExit = 0;
        boolean createLocalDir = true;

        @Override
        public Result run(List<String> command, int timeoutSeconds) {
            commands.add(command);
            if (command.get(0).toLowerCase().contains("scp")) {
                if (createLocalDir) {
                    // 命令末尾是本地根目录，远端源是除可执行文件外第一个带 : 的参数
                    String localRoot = command.get(command.size() - 1);
                    String remote = command.subList(1, command.size() - 1).stream()
                            .filter(a -> a.contains(":")).findFirst().orElse("");
                    String name = remote.substring(remote.lastIndexOf('/') + 1);
                    try {
                        Files.createDirectories(Path.of(localRoot, name));
                    } catch (Exception ignored) {
                    }
                }
                return new Result(scpExit, "");
            }
            return new Result(sshExit, sshOutput);
        }
    }

    private ProjectConfig config(String localRoot, boolean enabled) {
        return new ProjectConfig(Path.of("src/test/resources/test-config")) {
            @Override
            public boolean captureEnabled() {
                return enabled;
            }

            @Override
            public String captureSshTarget() {
                return "root@118.31.111.236";
            }

            @Override
            public String captureRemoteRoot() {
                return "/opt/cascade-fault-lab";
            }

            @Override
            public String captureLocalRoot() {
                return localRoot;
            }
        };
    }

    @Test
    void eventWindowCoversMarginAndCapsLiveTail() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 23, 22, 0, 0);
        LocalDateTime startedAt = LocalDateTime.of(2026, 12, 23, 21, 59, 0);
        RemoteCaptureService svc = new RemoteCaptureService(config(null, true),
                new SampleResolver("."), new FakeRunner());
        RemoteCaptureService.EventWindow w = svc.eventWindow(startedAt, now);
        assertEquals(LocalDateTime.of(2026, 12, 23, 21, 58, 30), w.start());
        assertEquals(LocalDateTime.of(2026, 12, 23, 22, 0, 30), w.end());
        assertEquals("incident_20261223_215830", w.name());

        // 事故开始很早时，窗口起点仍按事故开始前余量，终点按 now + 后余量
        RemoteCaptureService.EventWindow old = svc.eventWindow(
                LocalDateTime.of(2026, 12, 23, 21, 0, 0), now);
        assertEquals(LocalDateTime.of(2026, 12, 23, 22, 0, 30), old.end());
    }

    @Test
    void successRunsSshThenScpAndReturnsLocalDir(@TempDir Path localRoot) {
        FakeRunner runner = new FakeRunner();
        RemoteCaptureService svc = new RemoteCaptureService(config(localRoot.toString(), true),
                new SampleResolver(localRoot.toString()), runner);
        LocalDateTime startedAt = LocalDateTime.of(2026, 12, 23, 21, 59, 0);

        RemoteCaptureService.Result result = svc.captureEvent(startedAt);

        assertTrue(result.ok(), result.error());
        assertEquals(2, runner.commands.size());
        List<String> ssh = runner.commands.get(0);
        assertTrue(ssh.get(0).toLowerCase().endsWith("ssh") || ssh.get(0).toLowerCase().endsWith("ssh.exe"), ssh.get(0));
        assertTrue(ssh.contains("root@118.31.111.236"));
        String remoteCmd = ssh.get(ssh.size() - 1);
        assertTrue(remoteCmd.contains("cd /opt/cascade-fault-lab && bash scripts/capture_window.sh"), remoteCmd);
        assertTrue(remoteCmd.contains("--name incident_"), remoteCmd);
        assertTrue(remoteCmd.contains("--start " + startedAt.minusSeconds(30).atZone(ZoneId.systemDefault()).toEpochSecond()), remoteCmd);
        assertTrue(remoteCmd.contains("--interval 5"), remoteCmd);
        assertTrue(remoteCmd.contains("CAPTURE_OK"), remoteCmd);

        List<String> scp = runner.commands.get(1);
        assertTrue(scp.get(0).toLowerCase().endsWith("scp") || scp.get(0).toLowerCase().endsWith("scp.exe"), scp.get(0));
        assertTrue(scp.contains("-r"));
        assertTrue(scp.stream().anyMatch(a -> a.startsWith("root@118.31.111.236:/opt/cascade-fault-lab/data/incident_")));
        assertTrue(Files.isDirectory(Path.of(result.dir())), result.dir());
        assertEquals("/opt/cascade-fault-lab/data/" + Path.of(result.dir()).getFileName(), result.remote());
    }

    @Test
    void sshFailureReturnsErrorWithoutScp(@TempDir Path localRoot) {
        FakeRunner runner = new FakeRunner();
        runner.sshExit = 255;
        runner.sshOutput = "ssh: connect to host failed";
        RemoteCaptureService svc = new RemoteCaptureService(config(localRoot.toString(), true),
                new SampleResolver(localRoot.toString()), runner);
        RemoteCaptureService.Result result = svc.captureEvent(LocalDateTime.now());
        assertFalse(result.ok());
        assertTrue(result.error().contains("remote capture failed"), result.error());
        assertEquals(1, runner.commands.size());
        assertNull(result.dir());
    }

    @Test
    void sshOkButNoMarkerIsFailure(@TempDir Path localRoot) {
        FakeRunner runner = new FakeRunner();
        runner.sshOutput = "something else";
        RemoteCaptureService svc = new RemoteCaptureService(config(localRoot.toString(), true),
                new SampleResolver(localRoot.toString()), runner);
        RemoteCaptureService.Result result = svc.captureEvent(LocalDateTime.now());
        assertFalse(result.ok());
        assertTrue(result.error().contains("remote capture failed"), result.error());
    }

    @Test
    void scpFailureReturnsError(@TempDir Path localRoot) {
        FakeRunner runner = new FakeRunner();
        runner.scpExit = 1;
        runner.createLocalDir = false;
        RemoteCaptureService svc = new RemoteCaptureService(config(localRoot.toString(), true),
                new SampleResolver(localRoot.toString()), runner);
        RemoteCaptureService.Result result = svc.captureEvent(LocalDateTime.now());
        assertFalse(result.ok());
        assertTrue(result.error().contains("scp failed"), result.error());
    }

    @Test
    void disabledDoesNotRunAnyCommand(@TempDir Path localRoot) {
        FakeRunner runner = new FakeRunner();
        RemoteCaptureService svc = new RemoteCaptureService(config(localRoot.toString(), false),
                new SampleResolver(localRoot.toString()), runner);
        RemoteCaptureService.Result result = svc.captureEvent(LocalDateTime.now());
        assertFalse(result.ok());
        assertEquals("capture disabled", result.error());
        assertTrue(runner.commands.isEmpty());
    }

    @Test
    void localRootFallsBackToSampleResolverRootWhenUnset(@TempDir Path localRoot) {
        FakeRunner runner = new FakeRunner();
        RemoteCaptureService svc = new RemoteCaptureService(config(null, true),
                new SampleResolver(localRoot.toString()), runner);
        RemoteCaptureService.Result result = svc.captureEvent(LocalDateTime.now());
        assertTrue(result.ok(), result.error());
        assertNotNull(result.dir());
        assertTrue(result.dir().startsWith(localRoot.toAbsolutePath().toString()), result.dir());
    }
}
