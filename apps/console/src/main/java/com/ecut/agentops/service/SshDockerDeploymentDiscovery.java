package com.ecut.agentops.service;

import com.ecut.agentops.config.ProjectConfig;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * 通过本机 OpenSSH 只读执行配置命令（默认 docker ps --format '{{.Names}}'）发现服务器容器。
 * 不向服务器部署任何常驻组件，也不写入服务器文件。
 */
@Component
public class SshDockerDeploymentDiscovery implements DeploymentDiscovery {

    private static final Duration TIMEOUT = Duration.ofSeconds(15);
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_.-]*");
    private static final String WINDOWS_SSH = "C:/Windows/System32/OpenSSH/ssh.exe";

    private final ProjectConfig config;

    public SshDockerDeploymentDiscovery(ProjectConfig config) {
        this.config = config;
    }

    @Override
    public List<String> discover() {
        String target = config.topologySshTarget();
        String remoteCommand = config.topologyRemoteCommand();
        if (target == null || target.isBlank()) {
            throw new IllegalStateException("未配置 topology.discovery.sshTarget");
        }
        if (remoteCommand == null || remoteCommand.isBlank()) {
            throw new IllegalStateException("未配置 topology.discovery.remoteCommand");
        }
        Path tmp = null;
        try {
            tmp = Files.createTempFile("agentops-topology-", ".txt");
            ProcessBuilder pb = new ProcessBuilder(
                    sshExecutable(), "-o", "BatchMode=yes", "-o", "ConnectTimeout=6",
                    "-o", "LogLevel=ERROR", target, remoteCommand);
            pb.redirectErrorStream(true);
            pb.redirectOutput(tmp.toFile());
            Process process = pb.start();
            boolean finished = process.waitFor(TIMEOUT.toSeconds(), TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                throw new IllegalStateException("SSH 发现命令超时（" + TIMEOUT.toSeconds() + " 秒）");
            }
            String output = Files.readString(tmp, StandardCharsets.UTF_8);
            if (process.exitValue() != 0) {
                String detail = output.replaceAll("\\s+", " ").trim();
                throw new IllegalStateException("SSH 发现命令失败（退出码 " + process.exitValue() + "）"
                        + (detail.isEmpty() ? "" : ": " + truncate(detail, 200)));
            }
            return parseNames(output);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("SSH 发现命令被中断");
        } catch (IOException e) {
            throw new IllegalStateException("SSH 发现命令无法执行: " + e.getMessage());
        } finally {
            if (tmp != null) {
                try {
                    Files.deleteIfExists(tmp);
                } catch (IOException ignored) {
                    // 临时文件清理失败不影响同步结果
                }
            }
        }
    }

    static List<String> parseNames(String output) {
        Set<String> names = new LinkedHashSet<>();
        if (output != null) {
            for (String line : output.split("\\r?\\n")) {
                String name = line.trim();
                if (!name.isEmpty() && NAME.matcher(name).matches()) {
                    names.add(name);
                }
            }
        }
        if (names.isEmpty()) {
            throw new IllegalStateException("SSH 发现命令未返回任何容器名称");
        }
        return new ArrayList<>(names);
    }

    private static String sshExecutable() {
        String os = System.getProperty("os.name", "");
        if (os.toLowerCase().contains("win") && Files.exists(Path.of(WINDOWS_SSH))) {
            return WINDOWS_SSH;
        }
        return "ssh";
    }

    private static String truncate(String raw, int max) {
        return raw.length() <= max ? raw : raw.substring(0, max);
    }
}
