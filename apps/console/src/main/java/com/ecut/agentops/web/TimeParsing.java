package com.ecut.agentops.web;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;

/**
 * 请求时间解析：支持带偏移 ISO-8601（Z / +08:00）并按服务器时区归一为本地时间，
 * 也支持无偏移本地时间（允许用空格代替 T）；空白返回 null，非法格式抛出可读异常（映射为 400）。
 */
final class TimeParsing {

    private TimeParsing() {
    }

    static LocalDateTime parseTime(String raw, String field) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String text = raw.trim().replace(" ", "T");
        try {
            return OffsetDateTime.parse(text)
                    .atZoneSameInstant(ZoneId.systemDefault())
                    .toLocalDateTime();
        } catch (DateTimeParseException ignored) {
            // 无偏移的本地时间走下方分支
        }
        try {
            return LocalDateTime.parse(text);
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("非法时间格式: " + field + "=" + raw);
        }
    }

    /** 校验区间顺序与未来时间：start>end 或任一端晚于当前 60 秒以上即拒绝。 */
    static void validateRange(LocalDateTime start, LocalDateTime end) {
        if (start != null && end != null && end.isBefore(start)) {
            throw new IllegalArgumentException("结束时间早于开始时间");
        }
        LocalDateTime limit = LocalDateTime.now().plusSeconds(60);
        if (start != null && start.isAfter(limit)) {
            throw new IllegalArgumentException("开始时间晚于当前时间超过 60 秒");
        }
        if (end != null && end.isAfter(limit)) {
            throw new IllegalArgumentException("结束时间晚于当前时间超过 60 秒");
        }
    }
}
