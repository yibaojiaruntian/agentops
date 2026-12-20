package com.ecut.agentops.connector;

import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.TimeUnit;

/**
 * 基于本机 OpenSSH 的只读命令执行器：BatchMode 免交互、连接与命令超时、临时文件接收输出。
 * 只执行调用方给定的固定命令模板，不写入服务器文件，也不新增服务器常驻组件。
 */
@Component
public class OpenSshCommandExecutor implements SshCommandExecutor {

    private static final Duration TIMEOUT = Duration.ofSeconds(15);
    private static final long MAX_OUTPUT_BYTES = 4L * 1024 * 1024;
    private static final String WINDOWS_SSH = "C:/Windows/System32/OpenSSH/ssh.exe";

    @Override
    public String execute(String target, String remoteCommand) {
        if (target == null || target.isBlank()) {
            throw new IllegalStateException("未配置 SSH 目标");
        }
        if (remoteCommand == null || remoteCommand.isBlank()) {
            throw new IllegalStateException("SSH 命令为空");
        }
        Path tmp = null;
        try {
            tmp = Files.createTempFile("agentops-ssh-", ".txt");
            ProcessBuilder pb = new ProcessBuilder(
                    sshExecutable(), "-o", "BatchMode=yes", "-o", "ConnectTimeout=6",
                    "-o", "LogLevel=ERROR", target.trim(), remoteCommand);
            pb.redirectErrorStream(true);
            pb.redirectOutput(tmp.toFile());
            Process process = pb.start();
            boolean finished = process.waitFor(TIMEOUT.toSeconds(), TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                throw new IllegalStateException("SSH 命令超时（" + TIMEOUT.toSeconds() + " 秒）");
            }
            long size = Files.size(tmp);
            if (size > MAX_OUTPUT_BYTES) {
                throw new IllegalStateException("SSH 命令输出过大（" + size + " 字节，上限 "
                        + MAX_OUTPUT_BYTES + "）");
            }
            String output = Files.readString(tmp, StandardCharsets.UTF_8);
            if (process.exitValue() != 0) {
                String detail = output.replaceAll("\\s+", " ").trim();
                throw new IllegalStateException("SSH 命令失败（退出码 " + process.exitValue() + "）"
                        + (detail.isEmpty() ? "" : ": " + truncate(detail, 200)));
            }
            return output;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("SSH 命令被中断");
        } catch (IOException e) {
            throw new IllegalStateException("SSH 命令无法执行: " + e.getMessage());
        } finally {
            if (tmp != null) {
                try {
                    Files.deleteIfExists(tmp);
                } catch (IOException ignored) {
                    // 临时文件清理失败不影响查询结果
                }
            }
        }
    }

    static String sshExecutable() {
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
