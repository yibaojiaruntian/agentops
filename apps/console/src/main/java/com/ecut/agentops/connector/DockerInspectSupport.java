package com.ecut.agentops.connector;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.regex.Pattern;

/** Docker inspect 输出解析与只读命令参数校验的公共小工具。 */
final class DockerInspectSupport {

    private static final Pattern SERVICE = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_.-]{0,127}");
    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private DockerInspectSupport() {
    }

    /** 校验并规范化服务/容器名；不合法直接抛 IllegalArgumentException。 */
    static String requireService(String raw) {
        String service = raw == null ? "" : raw.trim();
        if (service.isEmpty()) {
            throw new IllegalArgumentException("缺少服务名");
        }
        if (!SERVICE.matcher(service).matches()) {
            throw new IllegalArgumentException("服务名不合法: " + service);
        }
        return service;
    }

    /** 解析 docker inspect 的 JSON 数组，返回第一个容器对象。 */
    static JsonNode firstContainer(String output, String service) {
        try {
            JsonNode root = MAPPER.readTree(output == null ? "" : output);
            JsonNode item = root;
            if (root != null && root.isArray()) {
                if (root.isEmpty()) {
                    throw new IllegalStateException("docker inspect 未返回容器: " + service);
                }
                item = root.get(0);
            }
            if (item == null || !item.isObject()) {
                throw new IllegalStateException("docker inspect 返回格式异常");
            }
            return item;
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("docker inspect 输出不是合法 JSON");
        }
    }

    /** 把 Docker 的 UTC ISO 时间转为本机时区 yyyy-MM-dd HH:mm:ss；解析失败返回原文。 */
    static String localTime(String raw) {
        if (raw == null || raw.isBlank() || "0001-01-01T00:00:00Z".equals(raw)) {
            return null;
        }
        try {
            OffsetDateTime odt = OffsetDateTime.parse(raw);
            LocalDateTime local = odt.atZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime();
            return FMT.format(local);
        } catch (Exception e) {
            return raw;
        }
    }

    static String truncate(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max);
    }
}
