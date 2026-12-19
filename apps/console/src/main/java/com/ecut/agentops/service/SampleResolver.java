package com.ecut.agentops.service;

import com.ecut.agentops.model.Incident;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 样本解析：按事故开始时间匹配取证样本目录。
 *
 * <p>样本目录名形如 incident_20261216_132117，与事故开始时间最接近者即为对应样本，
 * 容差 2 分钟（沿用旧原型 SampleResolver 的口径）。
 */
@Service
public class SampleResolver {

    /** 样本目录名中的时间戳。 */
    private static final Pattern DIR_TIME = Pattern.compile("incident_(\\d{8})_(\\d{6})");

    /** 时间匹配容差（分钟）。 */
    private static final int TOLERANCE_MINUTES = 2;

    private final DateTimeFormatter dirFormat = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss");
    private final Path samplesRoot;

    public SampleResolver(@Value("${agentops.samples.root:D:/graduation thesis/server-data-live}") String root) {
        this.samplesRoot = Path.of(root);
    }

    public Path samplesRoot() {
        return samplesRoot;
    }

    /** 解析结果：命中的样本目录，或未命中原因。 */
    public record Resolution(Path sampleDir, String sampleName, String reason) {
        public boolean found() {
            return sampleDir != null;
        }
    }

    /** 为事故寻找对应的取证样本目录。 */
    public Resolution resolve(Incident incident) {
        if (incident == null || incident.getStartedAt() == null) {
            return new Resolution(null, null, "事故没有开始时间，无法匹配取证样本");
        }
        return resolve(incident.getStartedAt());
    }

    /** 按时间点匹配取证样本目录。 */
    public Resolution resolve(LocalDateTime at) {
        if (!Files.isDirectory(samplesRoot)) {
            return new Resolution(null, null, "取证样本根目录不存在: " + samplesRoot);
        }
        LocalDateTime best = null;
        String bestName = null;
        long bestDiff = Long.MAX_VALUE;
        for (Path dir : sampleDirs()) {
            LocalDateTime ts = parseDirTime(dir.getFileName().toString());
            if (ts == null) {
                continue;
            }
            // 取时间上最接近事故时刻的样本，而不是目录名最早的样本
            long diff = Math.abs(Duration.between(at, ts).toSeconds());
            if (diff < bestDiff) {
                bestDiff = diff;
                best = ts;
                bestName = dir.getFileName().toString();
            }
        }
        if (best == null) {
            return new Resolution(null, null, "取证样本根目录下没有可用样本目录: " + samplesRoot);
        }
        long diffMinutes = bestDiff / 60;
        if (diffMinutes > TOLERANCE_MINUTES) {
            return new Resolution(null, null,
                    "未找到与事故时间匹配的取证样本（最近样本 " + bestName + "，相差 " + diffMinutes + " 分钟）");
        }
        return new Resolution(samplesRoot.resolve(bestName), bestName, null);
    }

    /** 列出全部样本目录，按名称排序。 */
    public List<Path> sampleDirs() {
        List<Path> dirs = new ArrayList<>();
        if (!Files.isDirectory(samplesRoot)) {
            return dirs;
        }
        try (var stream = Files.list(samplesRoot)) {
            stream.filter(Files::isDirectory)
                    .filter(p -> DIR_TIME.matcher(p.getFileName().toString()).find())
                    .sorted(Comparator.comparing(p -> p.getFileName().toString()))
                    .forEach(dirs::add);
        } catch (Exception ignored) {
            // 目录不可读时返回空列表，由调用方给出不可用原因
        }
        return dirs;
    }

    private LocalDateTime parseDirTime(String dirName) {
        Matcher m = DIR_TIME.matcher(dirName);
        if (!m.find()) {
            return null;
        }
        try {
            return LocalDateTime.parse(m.group(1) + "_" + m.group(2), dirFormat);
        } catch (Exception e) {
            return null;
        }
    }
}
