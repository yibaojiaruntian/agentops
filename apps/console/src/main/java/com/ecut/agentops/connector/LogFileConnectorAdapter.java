package com.ecut.agentops.connector;

import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 日志文件检索适配器：按服务、时间窗口与关键字检索本地日志。
 * 无状态：rootDir 只从本次 ConnectorContext 读取。
 */
@Component
public class LogFileConnectorAdapter implements ConnectorAdapter {

    public static final String TYPE = "logfile";
    public static final String PROVIDER = "LogFile";

    /** 日志行首的 ISO 时间戳，如 2026-12-16T18:40:07.016+08:00 */
    private static final Pattern TS_PREFIX = Pattern.compile(
            "^(\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(?:\\.\\d+)?(?:[+-]\\d{2}:?\\d{2}|Z)?)");

    @Override
    public String type() { return TYPE; }

    @Override
    public String provider() { return PROVIDER; }

    @Override
    public String category() { return com.ecut.agentops.model.Connector.CATEGORY_LOG; }

    @Override
    public String displayName() { return "日志文件检索"; }

    @Override
    public String description() { return "检索实验床各服务的 JSON 日志，支持关键字与时间窗口过滤"; }

    @Override
    public Set<String> capabilities() {
        return Set.of(Query.CAP_LOGS);
    }

    @Override
    public boolean mock() { return false; }

    @Override
    public ProbeResult probe(ConnectorContext context) {
        long start = System.currentTimeMillis();
        Path root = logsRoot(context);
        if (root == null) {
            return ProbeResult.failed("未配置日志根目录", 0);
        }
        if (!Files.isDirectory(root)) {
            return ProbeResult.failed("日志根目录不存在: " + root, System.currentTimeMillis() - start);
        }
        try (var dirs = Files.list(root)) {
            long count = dirs.filter(Files::isDirectory).count();
            if (count == 0) {
                return ProbeResult.failed("日志根目录下没有服务目录", System.currentTimeMillis() - start);
            }
            return ProbeResult.ok(System.currentTimeMillis() - start);
        } catch (IOException e) {
            return ProbeResult.failed("日志目录不可读: " + e.getMessage(), System.currentTimeMillis() - start);
        }
    }

    @Override
    public String describeQuery(Query.QueryRequest request, ConnectorContext context) {
        java.nio.file.Path root = logsRoot(context);
        String service = request == null ? null : request.service();
        return "本地日志文件检索 rootDir=" + (root == null ? "(未配置)" : root)
                + (service == null || service.isBlank() ? "" : " service=" + service);
    }

    @Override
    public Query.QueryResult execute(Query.QueryRequest request, ConnectorContext context) {
        Path root = logsRoot(context);
        if (root == null) {
            return Query.QueryResult.failure(TYPE, false, "未配置日志根目录");
        }
        if (!Files.isDirectory(root)) {
            return Query.QueryResult.failure(TYPE, false, "日志根目录不存在: " + root);
        }
        String service = request.service() == null ? null : request.service().trim();
        Path serviceDir = service == null || service.isEmpty() ? root : root.resolve(service);
        if (!Files.isDirectory(serviceDir)) {
            // 服务不存在：返回空结果而非错误
            return Query.QueryResult.ofLogs(TYPE, List.of(), 0, false);
        }

        List<String> keywords = request.keywords().stream()
                .filter(k -> k != null && !k.isBlank())
                .map(k -> k.toLowerCase(Locale.ROOT))
                .toList();

        int limit = request.effectiveLimit(Query.DEFAULT_LIMIT);
        List<Query.LogHit> hits = new ArrayList<>();
        long matchCount = 0;
        boolean truncated = false;

        try {
            List<Path> files = listLogFiles(serviceDir);
            for (Path file : files) {
                try (BufferedReader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                    String line;
                    long lineNo = 0;
                    while ((line = reader.readLine()) != null) {
                        lineNo++;
                        LocalDateTime ts = parseTimestamp(line);
                        if (!inWindow(ts, request.start(), request.end())) {
                            continue;
                        }
                        boolean hit;
                        if (keywords.isEmpty()) {
                            hit = true;
                        } else {
                            String lower = line.toLowerCase(Locale.ROOT);
                            hit = keywords.stream().anyMatch(lower::contains);
                        }
                        if (!hit) {
                            continue;
                        }
                        matchCount++;
                        if (hits.size() < limit) {
                            hits.add(new Query.LogHit(
                                    service == null || service.isEmpty() ? file.getParent().getFileName().toString() : service,
                                    file.getFileName().toString(),
                                    lineNo,
                                    ts == null ? null : ts.toString(),
                                    truncate(line, 500)));
                        } else {
                            truncated = true;
                        }
                    }
                }
            }
        } catch (IOException e) {
            return Query.QueryResult.failure(TYPE, false, "日志读取失败: " + e.getMessage());
        }
        return Query.QueryResult.ofLogs(TYPE, hits, matchCount, truncated);
    }

    /** 列出服务目录下的日志文件，按文件名排序（app.log 优先，其余按日期）。 */
    List<Path> listLogFiles(Path serviceDir) throws IOException {
        try (var stream = Files.list(serviceDir)) {
            return stream
                    .filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().endsWith(".log"))
                    .sorted(Comparator.comparing(p -> p.getFileName().toString()))
                    .toList();
        }
    }

    /**
     * 解析日志行的时间戳。
     * 实验床日志为 JSON 行，时间戳在 timestamp 字段内；同时兼容行首 ISO 时间戳的纯文本日志。
     */
    static LocalDateTime parseTimestamp(String line) {
        if (line == null || line.isEmpty()) {
            return null;
        }
        String trimmed = line.trim();
        if (trimmed.startsWith("{")) {
            LocalDateTime fromJson = parseJsonTimestamp(trimmed);
            if (fromJson != null) {
                return fromJson;
            }
        }
        var m = TS_PREFIX.matcher(trimmed);
        if (!m.find()) {
            return null;
        }
        return parseIso(m.group(1));
    }

    /** 解析 JSON 日志行中的 timestamp 字段（不引入 JSON 库，用轻量字符串扫描）。 */
    static LocalDateTime parseJsonTimestamp(String json) {
        int idx = json.indexOf("\"timestamp\"");
        if (idx < 0) {
            return null;
        }
        int colon = json.indexOf(':', idx);
        if (colon < 0) {
            return null;
        }
        int q1 = json.indexOf('"', colon + 1);
        if (q1 < 0) {
            return null;
        }
        int q2 = json.indexOf('"', q1 + 1);
        if (q2 < 0) {
            return null;
        }
        return parseIso(json.substring(q1 + 1, q2));
    }

    /** 解析 ISO 时间戳，兼容带时区与不带时区。 */
    private static LocalDateTime parseIso(String raw) {
        try {
            return java.time.OffsetDateTime.parse(raw).toLocalDateTime();
        } catch (DateTimeParseException ignored) {
            // 尝试无时区格式
        }
        try {
            return LocalDateTime.parse(raw);
        } catch (DateTimeParseException ignored) {
            return null;
        }
    }

    /** 时间窗口判定：解析失败的行按「无时间」处理，不参与窗口过滤。 */
    static boolean inWindow(LocalDateTime ts, LocalDateTime start, LocalDateTime end) {
        if (ts == null) {
            return start == null && end == null;
        }
        if (start != null && ts.isBefore(start)) {
            return false;
        }
        return end == null || !ts.isAfter(end);
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max) + "...";
    }

    /** 从上下文读取日志根目录；缺失或非法返回 null。 */
    Path logsRoot(ConnectorContext context) {
        if (context == null) {
            return null;
        }
        String raw = context.value("rootDir", "");
        if (raw.isBlank()) {
            return null;
        }
        try {
            return Path.of(raw.trim());
        } catch (Exception e) {
            return null;
        }
    }
}
