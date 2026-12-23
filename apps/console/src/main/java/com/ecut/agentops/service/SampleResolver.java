package com.ecut.agentops.service;

import com.ecut.agentops.model.Incident;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 样本解析：按事故开始时间匹配取证样本目录。
 *
 * <p>匹配口径（M5 起按事件窗口）：
 * 1) 样本目录含 label.json 的 inject_time / recover_time 时，事故时间落在事件窗口 ±2 分钟内即命中；
 * 2) 否则回退到目录名时间戳（incident_yyyyMMdd_HHmmss 或 exp_yyyyMMdd_HHmmss）±2 分钟；
 * 取距离最近者。
 */
@Service
public class SampleResolver {

    /** 样本目录名中的时间戳（兼容 incident_ 与 exp_ 前缀）。 */
    private static final Pattern DIR_TIME = Pattern.compile("(?:incident|exp)_(\\d{8})_(\\d{6})");

    /** 时间匹配容差（分钟）。 */
    private static final int TOLERANCE_MINUTES = 2;
    private static final long TOLERANCE_SECONDS = TOLERANCE_MINUTES * 60L;

    private static final ObjectMapper MAPPER = new ObjectMapper();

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
        String bestName = null;
        long bestDiff = Long.MAX_VALUE;
        for (Path dir : sampleDirs()) {
            long diff = distanceSeconds(dir, at);
            // 取时间上最接近的样本，距离相同按名称稳定
            if (diff < bestDiff) {
                bestDiff = diff;
                bestName = dir.getFileName().toString();
            }
        }
        if (bestName == null) {
            return new Resolution(null, null, "取证样本根目录下没有可用样本目录: " + samplesRoot);
        }
        if (bestDiff > TOLERANCE_SECONDS) {
            long diffMinutes = bestDiff / 60;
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

    /** 样本目录到 at 的距离（秒）：优先事件窗口，缺失时回退目录名时间戳。 */
    private long distanceSeconds(Path dir, LocalDateTime at) {
        LocalDateTime[] window = eventWindow(dir);
        if (window != null) {
            LocalDateTime start = window[0];
            LocalDateTime end = window[1];
            if (at.isBefore(start)) {
                return Duration.between(at, start).getSeconds();
            }
            if (at.isAfter(end)) {
                return Duration.between(end, at).getSeconds();
            }
            return 0;
        }
        LocalDateTime ts = parseDirTime(dir.getFileName().toString());
        if (ts == null) {
            return Long.MAX_VALUE;
        }
        return Math.abs(Duration.between(at, ts).getSeconds());
    }

    /** 读取样本 label.json 的事件窗口 [inject_time, recover_time]；缺失或非法返回 null。 */
    private LocalDateTime[] eventWindow(Path dir) {
        Path label = dir.resolve("label.json");
        if (!Files.isRegularFile(label)) {
            return null;
        }
        try {
            JsonNode node = MAPPER.readTree(Files.readString(label));
            LocalDateTime start = parseIsoTime(node.path("inject_time").asText(null));
            LocalDateTime end = parseIsoTime(node.path("recover_time").asText(null));
            if (start == null || end == null || end.isBefore(start)) {
                return null;
            }
            return new LocalDateTime[]{start, end};
        } catch (Exception e) {
            return null;
        }
    }

    static LocalDateTime parseIsoTime(String v) {
        if (v == null || v.isBlank()) {
            return null;
        }
        String s = v.trim();
        try {
            // 与告警时间同一口径：带偏移的时间按系统时区换算成本地时间
            return OffsetDateTime.parse(s).atZoneSameInstant(java.time.ZoneId.systemDefault()).toLocalDateTime();
        } catch (Exception ignored) {
            // 继续尝试本地时间格式
        }
        try {
            return LocalDateTime.parse(s.replace(" ", "T"));
        } catch (Exception ignored) {
            return null;
        }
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
