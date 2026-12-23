package com.ecut.agentops.service;

import com.ecut.agentops.config.ProjectConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * 新事故自动取证：按事故事件窗口在数据面跑 scripts/capture_window.sh 抓取
 * metrics.csv / docker_stats.csv / traces.json，再 scp 回控制面样本根，供 SampleResolver 按时间窗命中。
 *
 * <p>仅在 capture.enabled=true 且 SSH 可达时启用；失败只记录日志，不阻断告警入库。
 */
@Service
public class RemoteCaptureService {

    private static final Logger log = LoggerFactory.getLogger(RemoteCaptureService.class);
    private static final DateTimeFormatter NAME_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss");
    private static final String WINDOWS_SSH = "C:/Windows/System32/OpenSSH/ssh.exe";
    private static final String WINDOWS_SCP = "C:/Windows/System32/OpenSSH/scp.exe";

    private final ProjectConfig config;
    private final SampleResolver sampleResolver;
    private final CaptureCommandRunner runner;
    private final ExecutorService pool = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "remote-capture");
        t.setDaemon(true);
        return t;
    });

    public RemoteCaptureService(ProjectConfig config, SampleResolver sampleResolver,
                                CaptureCommandRunner runner) {
        this.config = config;
        this.sampleResolver = sampleResolver;
        this.runner = runner;
    }

    /** 取证结果：本地样本目录、远端目录或错误原因。 */
    public record Result(String dir, String remote, String error) {
        public boolean ok() {
            return error == null;
        }
    }

    /** 事件窗口：按事故开始时间前后余量与当前时刻计算 [start, end]。 */
    public record EventWindow(LocalDateTime start, LocalDateTime end, String name) {
    }

    /** 按事故开始时间计算事件窗口与样本目录名。 */
    public EventWindow eventWindow(LocalDateTime startedAt, LocalDateTime now) {
        LocalDateTime base = startedAt == null ? now : startedAt;
        LocalDateTime start = base.minusSeconds(config.capturePreMarginSeconds());
        LocalDateTime end = now.plusSeconds(config.capturePostMarginSeconds());
        LocalDateTime maxEnd = now.plusSeconds(config.captureMaxLiveTailSeconds());
        if (end.isAfter(maxEnd)) {
            end = maxEnd;
        }
        return new EventWindow(start, end, "incident_" + start.format(NAME_FORMAT));
    }

    /** 异步取证：不阻塞告警入库线程。 */
    public void captureEventAsync(LocalDateTime startedAt, Consumer<Result> onDone) {
        pool.submit(() -> {
            Result result = captureEvent(startedAt);
            if (onDone != null) {
                try {
                    onDone.accept(result);
                } catch (Exception e) {
                    log.warn("取证回调异常: {}", e.getMessage());
                }
            }
        });
    }

    /** 同步取证：返回本地样本目录或错误原因，不抛出异常。 */
    public Result captureEvent(LocalDateTime startedAt) {
        if (!config.captureEnabled()) {
            return new Result(null, null, "capture disabled");
        }
        String target = config.captureSshTarget();
        if (target == null || target.isBlank()) {
            return new Result(null, null, "未配置取证 SSH 目标");
        }
        LocalDateTime now = LocalDateTime.now();
        EventWindow window = eventWindow(startedAt, now);
        String remoteRoot = config.captureRemoteRoot();
        String remoteDir = remoteRoot + "/data/" + window.name();
        String localRoot = config.captureLocalRoot() != null
                ? config.captureLocalRoot() : String.valueOf(sampleResolver.samplesRoot());
        try {
            long startEpoch = window.start().atZone(ZoneId.systemDefault()).toEpochSecond();
            long endEpoch = window.end().atZone(ZoneId.systemDefault()).toEpochSecond();
            List<String> ssh = new ArrayList<>(List.of(
                    sshExecutable(), "-o", "BatchMode=yes", "-o", "ConnectTimeout=10", target,
                    "cd " + remoteRoot + " && bash scripts/capture_window.sh"
                            + " --name " + window.name()
                            + " --start " + startEpoch
                            + " --end " + endEpoch
                            + " --interval " + config.captureIntervalSeconds()
                            + " >/dev/null 2>&1 && echo CAPTURE_OK"));
            CaptureCommandRunner.Result sshResult = runner.run(ssh,
                    config.captureTimeoutSeconds() + config.captureMaxLiveTailSeconds());
            if (sshResult.exitCode() != 0 || !sshResult.output().contains("CAPTURE_OK")) {
                String error = "remote capture failed: " + tail(sshResult.output());
                log.warn("取证失败: {}", error);
                return new Result(null, remoteDir, error);
            }
            Path localRootDir = Path.of(localRoot);
            Files.createDirectories(localRootDir);
            List<String> scp = new ArrayList<>(List.of(
                    scpExecutable(), "-r", "-o", "BatchMode=yes", target + ":" + remoteDir,
                    localRootDir.toAbsolutePath().toString()));
            CaptureCommandRunner.Result scpResult = runner.run(scp, 120);
            Path localDir = localRootDir.resolve(window.name());
            if (scpResult.exitCode() != 0 || !Files.isDirectory(localDir)) {
                String error = "capture scp failed: " + tail(scpResult.output());
                log.warn("取证回传失败: {}", error);
                return new Result(null, remoteDir, error);
            }
            log.info("取证完成: {} -> {}", remoteDir, localDir);
            return new Result(localDir.toAbsolutePath().toString(), remoteDir, null);
        } catch (Exception e) {
            String error = e.getClass().getSimpleName() + ": " + e.getMessage();
            log.warn("取证异常: {}", error);
            return new Result(null, remoteDir, error);
        }
    }

    /** 当前时间（epoch 秒），便于测试与日志。 */
    static long epochSeconds(LocalDateTime at) {
        return at.atZone(ZoneId.systemDefault()).toEpochSecond();
    }

    static String sshExecutable() {
        return osExecutable("ssh", WINDOWS_SSH);
    }

    static String scpExecutable() {
        return osExecutable("scp", WINDOWS_SCP);
    }

    private static String osExecutable(String name, String windowsPath) {
        String os = System.getProperty("os.name", "");
        if (os.toLowerCase().contains("win") && Files.exists(Path.of(windowsPath))) {
            return windowsPath;
        }
        return name;
    }

    private static String tail(String s) {
        if (s == null) return "";
        String t = s.replaceAll("\\s+", " ").trim();
        return t.length() <= 300 ? t : t.substring(t.length() - 300);
    }
}
