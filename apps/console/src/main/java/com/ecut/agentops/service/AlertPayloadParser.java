package com.ecut.agentops.service;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 告警负载归一化：兼容 Alertmanager 聚合格式与站内扁平格式。
 */
public final class AlertPayloadParser {

    private static final DateTimeFormatter RFC3339 = DateTimeFormatter.ISO_OFFSET_DATE_TIME;

    private AlertPayloadParser() {
    }

    /** 归一化后的单条告警（含结构化语义字段）。 */
    public record NormalizedAlert(
            String source,
            String alertName,
            String serviceName,
            String severity,
            String status,
            LocalDateTime startsAt,
            String rawJson,
            String metric,
            Double value,
            Double threshold,
            Double scale,
            LocalDateTime endsAt,
            String summary,
            Map<String, String> labels
    ) {
        /** 兼容既有 7 参构造：结构化字段缺省。 */
        public NormalizedAlert(String source, String alertName, String serviceName, String severity,
                               String status, LocalDateTime startsAt, String rawJson) {
            this(source, alertName, serviceName, severity, status, startsAt, rawJson,
                    null, null, null, 1.0, null, null, Map.of());
        }

        public NormalizedAlert {
            Map<String, String> copy = new java.util.LinkedHashMap<>();
            if (labels != null) {
                labels.forEach((k, v) -> {
                    if (k != null && v != null) {
                        copy.put(k, v);
                    }
                });
            }
            labels = java.util.Collections.unmodifiableMap(copy);
        }
    }

    /**
     * 解析告警负载，支持两种形态：
     * 1) Alertmanager 聚合：{status, alerts:[{labels:{alertname,service}, startsAt, status}]}
     * 2) 扁平：{alertName|alertname, serviceName|service, status, startsAt, severity}
     */
    public static List<NormalizedAlert> parse(Map<String, Object> payload, String rawJson, String defaultSource) {
        if (payload == null || payload.isEmpty()) {
            throw new IllegalArgumentException("告警负载不能为空");
        }
        Object alertsObj = payload.get("alerts");
        if (alertsObj instanceof List<?> list && !list.isEmpty()) {
            List<NormalizedAlert> out = new ArrayList<>();
            String outerStatus = str(payload.get("status"));
            for (Object item : list) {
                if (item instanceof Map<?, ?> m) {
                    out.add(fromAlertmanagerMap(m, outerStatus, defaultSource, rawJson));
                }
            }
            if (out.isEmpty()) {
                throw new IllegalArgumentException("告警负载缺少有效的 alerts 条目");
            }
            return out;
        }
        return List.of(fromFlatMap(payload, defaultSource, rawJson));
    }

    private static NormalizedAlert fromAlertmanagerMap(Map<?, ?> m, String outerStatus,
                                                       String defaultSource, String rawJson) {
        Object labelsObj = m.get("labels");
        Map<?, ?> labels = labelsObj instanceof Map<?, ?> lm ? lm : Map.of();
        Object annotationsObj = m.get("annotations");
        Map<?, ?> annotations = annotationsObj instanceof Map<?, ?> am ? am : Map.of();
        String alertName = firstNonBlank(
                str(labels.get("alertname")),
                str(labels.get("alert_name")),
                str(m.get("alertName")));
        String serviceName = firstNonBlank(
                str(labels.get("service")),
                str(labels.get("service_name")),
                str(labels.get("job")),
                str(m.get("service")));
        String status = firstNonBlank(str(m.get("status")), outerStatus, "firing");
        String severity = firstNonBlank(str(labels.get("severity")), str(m.get("severity")), "medium");
        LocalDateTime startsAt = parseTime(firstNonBlank(str(m.get("startsAt")), str(m.get("starts_at"))));
        LocalDateTime endsAt = validEnd(
                parseTime(firstNonBlank(str(m.get("endsAt")), str(m.get("ends_at")))), startsAt);
        String metric = firstNonBlank(str(labels.get("metric")), str(annotations.get("metric")),
                str(m.get("metric")));
        Double scale = parseNumber(firstNonBlank(str(labels.get("scale")), str(annotations.get("scale")),
                str(m.get("scale"))));
        if (scale == null) {
            scale = 1.0;
        }
        Double rawValue = firstNumber(annotations.get("value"), labels.get("value"), m.get("value"));
        Double threshold = firstNumber(labels.get("threshold"), annotations.get("threshold"),
                m.get("threshold"));
        Double value = rawValue == null ? null : rawValue * scale;
        String summary = firstNonBlank(str(annotations.get("summary")), str(annotations.get("description")),
                str(m.get("summary")));
        return new NormalizedAlert(defaultSource, requireName(alertName), requireName(serviceName),
                severity, status, startsAt, rawJson, metric, value, threshold, scale, endsAt, summary,
                labelMap(labels));
    }

    private static NormalizedAlert fromFlatMap(Map<?, ?> payload, String defaultSource, String rawJson) {
        String alertName = firstNonBlank(str(payload.get("alertName")), str(payload.get("alertname")),
                str(payload.get("title")));
        String serviceName = firstNonBlank(str(payload.get("serviceName")), str(payload.get("service")),
                str(payload.get("service_name")));
        String status = firstNonBlank(str(payload.get("status")), "firing");
        String severity = firstNonBlank(str(payload.get("severity")), "medium");
        LocalDateTime startsAt = parseTime(firstNonBlank(str(payload.get("startsAt")), str(payload.get("startedAt"))));
        LocalDateTime endsAt = validEnd(
                parseTime(firstNonBlank(str(payload.get("endsAt")), str(payload.get("ends_at")))), startsAt);
        String metric = firstNonBlank(str(payload.get("metric")));
        Double scale = parseNumber(str(payload.get("scale")));
        if (scale == null) {
            scale = 1.0;
        }
        Double rawValue = firstNumber(payload.get("value"));
        Double threshold = firstNumber(payload.get("threshold"));
        Double value = rawValue == null ? null : rawValue * scale;
        String summary = firstNonBlank(str(payload.get("summary")), str(payload.get("description")));
        Object labelsObj = payload.get("labels");
        Map<?, ?> labels = labelsObj instanceof Map<?, ?> lm ? lm : Map.of();
        return new NormalizedAlert(defaultSource, requireName(alertName), requireName(serviceName),
                severity, status, startsAt, rawJson, metric, value, threshold, scale, endsAt, summary,
                labelMap(labels));
    }

    /** endsAt 早于 2000 年（如 Go 零值 0001-01-01）或早于 startsAt 时视为空。 */
    private static LocalDateTime validEnd(LocalDateTime endsAt, LocalDateTime startsAt) {
        if (endsAt == null) {
            return null;
        }
        if (endsAt.getYear() < 2000) {
            return null;
        }
        if (startsAt != null && endsAt.isBefore(startsAt)) {
            return null;
        }
        return endsAt;
    }

    private static Map<String, String> labelMap(Map<?, ?> labels) {
        Map<String, String> out = new java.util.LinkedHashMap<>();
        if (labels != null) {
            for (Map.Entry<?, ?> e : labels.entrySet()) {
                if (e.getKey() != null && e.getValue() != null) {
                    out.put(String.valueOf(e.getKey()), String.valueOf(e.getValue()));
                }
            }
        }
        return out;
    }

    private static Double firstNumber(Object... values) {
        for (Object v : values) {
            Double n = parseNumberObj(v);
            if (n != null) {
                return n;
            }
        }
        return null;
    }

    private static Double parseNumberObj(Object v) {
        if (v == null) {
            return null;
        }
        if (v instanceof Number n) {
            return n.doubleValue();
        }
        return parseNumber(String.valueOf(v));
    }

    private static Double parseNumber(String v) {
        if (v == null || v.isBlank()) {
            return null;
        }
        try {
            return Double.parseDouble(v.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String requireName(String v) {
        if (v == null || v.isBlank()) {
            throw new IllegalArgumentException("告警负载缺少 alertName 或 serviceName");
        }
        return v.trim();
    }

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) return v.trim();
        }
        return null;
    }

    private static LocalDateTime parseTime(String v) {
        if (v == null || v.isBlank()) return null;
        String s = v.trim();
        try {
            // 带偏移的时间（Alertmanager 的 UTC startsAt 或 +08:00）必须按系统时区换算成本地时间，
            // 直接 toLocalDateTime 会丢掉偏移，事故 started_at 与取证样本时间窗对不上
            return java.time.OffsetDateTime.parse(s, RFC3339)
                    .atZoneSameInstant(java.time.ZoneId.systemDefault()).toLocalDateTime();
        } catch (Exception ignored) {
            // 继续尝试其他格式
        }
        try {
            return LocalDateTime.parse(s.replace(" ", "T"));
        } catch (Exception ignored) {
            // 继续尝试其他格式
        }
        try {
            return LocalDateTime.parse(s, DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
        } catch (Exception ignored) {
            return null;
        }
    }
}
