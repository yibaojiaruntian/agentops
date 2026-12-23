package com.ecut.agentops.service;

import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** 默认取证命令执行器：起本机 OpenSSH 进程（Windows 优先系统自带 ssh/scp），超时强杀。 */
@Component
public class OpenSshCaptureCommandRunner implements CaptureCommandRunner {

    private static final String WINDOWS_OPENSSH_DIR = "C:/Windows/System32/OpenSSH/";

    @Override
    public Result run(List<String> command, int timeoutSeconds) {
        if (command == null || command.isEmpty()) {
            return new Result(-1, "命令为空");
        }
        Path tmp = null;
        try {
            tmp = Files.createTempFile("agentops-capture-", ".txt");
            List<String> actual = new ArrayList<>(command);
            actual.set(0, executable(command.get(0)));
            ProcessBuilder pb = new ProcessBuilder(actual);
            pb.redirectErrorStream(true);
            pb.redirectOutput(tmp.toFile());
            Process process = pb.start();
            boolean finished = process.waitFor(Math.max(1, timeoutSeconds), TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                return new Result(-1, "命令超时（" + timeoutSeconds + " 秒）");
            }
            return new Result(process.exitValue(), Files.readString(tmp, StandardCharsets.UTF_8));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Result(-1, "命令被中断");
        } catch (IOException e) {
            return new Result(-1, "命令无法执行: " + e.getMessage());
        } finally {
            if (tmp != null) {
                try {
                    Files.deleteIfExists(tmp);
                } catch (IOException ignored) {
                    // 临时文件清理失败不影响结果
                }
            }
        }
    }

    static String executable(String name) {
        if ("ssh".equals(name) || "scp".equals(name)) {
            String os = System.getProperty("os.name", "");
            if (os.toLowerCase().contains("win")) {
                Path p = Path.of(WINDOWS_OPENSSH_DIR + name + ".exe");
                if (Files.exists(p)) {
                    return p.toString();
                }
            }
        }
        return name;
    }
}
