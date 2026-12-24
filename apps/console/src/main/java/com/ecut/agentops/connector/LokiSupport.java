package com.ecut.agentops.connector;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Loki 适配器共享辅助：请求头（租户/令牌）、LogQL 构造与错误消息脱敏。
 * 只读 ConnectorContext，不保存配置；任何输出与错误消息都不包含令牌明文或 baseUrl。
 */
final class LokiSupport {

    static final Pattern LABEL_NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");
    static final Pattern EXTRA_SELECTOR = Pattern.compile(
            "\\s*[A-Za-z_][A-Za-z0-9_]*\\s*(=~|!~|!=|=)\\s*\"(?:[^\"\\\\]|\\\\.)*\""
                    + "(?:\\s*,\\s*[A-Za-z_][A-Za-z0-9_]*\\s*(=~|!~|!=|=)\\s*\"(?:[^\"\\\\]|\\\\.)*\")*\\s*");

    private LokiSupport() {
    }

    static String baseUrl(ConnectorContext context) {
        if (context == null) {
            return null;
        }
        String base = context.value("baseUrl", "");
        if (base == null || base.isBlank()) {
            return null;
        }
        base = base.trim();
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        return base.isEmpty() ? null : base;
    }

    static String serviceLabel(ConnectorContext context) {
        String label = context == null ? null : context.value("serviceLabel", "service");
        return label == null || label.isBlank() ? "service" : label.trim();
    }

    static String extraSelector(ConnectorContext context) {
        String extra = context == null ? null : context.value("extraSelector", "");
        return extra == null ? "" : extra.trim();
    }

    static HttpRequest.Builder requestBuilder(String url, ConnectorContext context) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
                .header("Accept", "application/json");
        String tenant = context == null ? "" : context.value("tenant", "").trim();
        if (!tenant.isEmpty()) {
            builder.header("X-Scope-OrgID", tenant);
        }
        String token = context == null ? "" : context.value("bearerToken", "").trim();
        if (!token.isEmpty()) {
            builder.header("Authorization", "Bearer " + token);
        }
        return builder;
    }

    /** 错误消息脱敏：若包含配置的令牌明文则替换为 ***。 */
    static String redact(String message, ConnectorContext context) {
        String token = context == null ? "" : context.value("bearerToken", "").trim();
        if (message == null || token.isEmpty()) {
            return message;
        }
        return message.replace(token, "***");
    }

    /** 构造 LogQL：服务标签选择器 + 可选附加选择器 + 任一关键字命中的不区分大小写行过滤。 */
    static String buildServiceLogQl(String service, List<String> keywords, String serviceLabel,
                                    String extraSelector, java.util.Map<String, String> labels) {
        StringBuilder sb = new StringBuilder();
        if (labels != null && !labels.isEmpty()) {
            StringBuilder selector = new StringBuilder();
            for (java.util.Map.Entry<String, String> e : labels.entrySet()) {
                if (!LABEL_NAME.matcher(e.getKey()).matches()) {
                    throw new IllegalArgumentException("标签键不合法: " + e.getKey());
                }
                if (selector.length() > 0) {
                    selector.append(", ");
                }
                selector.append(e.getKey()).append("=\"").append(escapeLabelValue(e.getValue())).append('"');
            }
            sb.append('{').append(selector);
        } else {
            String label = serviceLabel == null || serviceLabel.isBlank() ? "service" : serviceLabel.trim();
            if (!LABEL_NAME.matcher(label).matches()) {
                throw new IllegalArgumentException("serviceLabel 不合法: " + label);
            }
            sb.append('{').append(label).append("=\"").append(escapeLabelValue(service)).append('"');
        }
        String extra = extraSelector == null ? "" : extraSelector.trim();
        if (!extra.isEmpty()) {
            if (!EXTRA_SELECTOR.matcher(extra).matches()) {
                throw new IllegalArgumentException("extraSelector 格式不合法");
            }
            sb.append(", ").append(extra);
        }
        sb.append('}');
        List<String> cleaned = normalizeKeywords(keywords);
        if (!cleaned.isEmpty()) {
            List<String> escaped = cleaned.stream().map(LokiSupport::escapeRegex).toList();
            String pattern = "(?i)(" + String.join("|", escaped) + ")";
            sb.append(" |~ \"").append(escapeLogQlString(pattern)).append('"');
        }
        return sb.toString();
    }

    /** 调用链查询的 LogQL：按 job 选择器（默认 job="cascade-fault-lab"）附加 extraSelector 与可选 traceId 行过滤。 */
    static String buildTraceLogQl(String job, String extraSelector, String traceId) {
        String jobValue = job == null || job.isBlank() ? "cascade-fault-lab" : job.trim();
        StringBuilder sb = new StringBuilder("{job=\"").append(escapeLabelValue(jobValue)).append('"');
        String extra = extraSelector == null ? "" : extraSelector.trim();
        if (!extra.isEmpty()) {
            if (!EXTRA_SELECTOR.matcher(extra).matches()) {
                throw new IllegalArgumentException("extraSelector 格式不合法");
            }
            sb.append(", ").append(extra);
        }
        sb.append('}');
        if (traceId != null && !traceId.isBlank()) {
            sb.append(" |= \"").append(escapeLogQlString(traceId.trim())).append('"');
        }
        return sb.toString();
    }

    static List<String> normalizeKeywords(List<String> keywords) {
        if (keywords == null) {
            return List.of();
        }
        Set<String> out = new LinkedHashSet<>();
        for (String kw : keywords) {
            if (kw == null) {
                continue;
            }
            String cleaned = kw.replace("\r", " ").replace("\n", " ").trim();
            if (!cleaned.isEmpty()) {
                out.add(cleaned);
            }
        }
        return new ArrayList<>(out);
    }

    static String escapeRegex(String raw) {
        return raw.replaceAll("([\\\\^$|?*+()\\[\\]{}])", "\\\\$1");
    }

    static String escapeLogQlString(String raw) {
        return raw.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    static String escapeLabelValue(String raw) {
        return raw.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\r", " ").replace("\n", " ");
    }

    static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    static String timestampOf(long tsNanos) {
        Instant instant = Instant.ofEpochSecond(tsNanos / 1_000_000_000L, tsNanos % 1_000_000_000L);
        return LocalDateTime.ofInstant(instant, ZoneId.systemDefault()).toString();
    }

    static String toEpochNanos(LocalDateTime time) {
        Instant instant = time.atZone(ZoneId.systemDefault()).toInstant();
        return String.valueOf(instant.getEpochSecond() * 1_000_000_000L + instant.getNano());
    }

    static long toEpochNanosLong(LocalDateTime time) {
        Instant instant = time.atZone(ZoneId.systemDefault()).toInstant();
        return instant.getEpochSecond() * 1_000_000_000L + instant.getNano();
    }

    static String truncate(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max) + "...";
    }
}
