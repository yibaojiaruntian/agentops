package com.ecut.agentops.service;

import com.ecut.agentops.model.Alert;
import com.ecut.agentops.model.Incident;
import com.ecut.agentops.web.dto.Dto;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * 飞书通知卡片构造（规格 11.6）：Investigation Started 标题 + 告警标题 / 来源 / 严重度 / 服务 /
 * 开始时间 / 状态 + 跳转事故详情按钮。纯函数，不发网络请求。
 */
public final class FeishuCardBuilder {

    public static final String TITLE = "Investigation Started";

    private FeishuCardBuilder() {
    }

    /** title 为卡片标题，text 为纯文本内容（落库展示），payload 为 Webhook 请求体，card 为卡片本体。 */
    public record Card(String title, String text, Map<String, Object> payload, Map<String, Object> card) {
    }

    public static Card build(Incident incident, Alert alert, String frontendBaseUrl) {
        return build(incident, alert, frontendBaseUrl, List.of());
    }

    public static Card build(Incident incident, Alert alert, String frontendBaseUrl, List<String> mentionOpenIds) {
        LocalDateTime startedAt = incident.getStartedAt() != null
                ? incident.getStartedAt()
                : (alert == null ? null : alert.getReceivedAt());
        String text = String.join("\n",
                "**告警标题**：" + safe(alert == null ? null : alert.getAlertName()),
                "**来源**：" + safe(alert == null ? null : alert.getSource()),
                "**严重度**：" + (incident.getSeverity() == null ? "-" : incident.getSeverity().name()),
                "**服务**：" + safe(incident.getServiceName()),
                "**开始时间**：" + (startedAt == null ? "-" : Dto.fmt(startedAt)),
                "**状态**：" + (incident.getStatus() == null ? "-" : incident.getStatus().name()));

        String base = frontendBaseUrl == null ? "" : frontendBaseUrl.trim();
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        String url = base + "/incidents/" + incident.getId();

        Map<String, Object> headerTitle = new LinkedHashMap<>();
        headerTitle.put("tag", "plain_text");
        headerTitle.put("content", TITLE);

        Map<String, Object> header = new LinkedHashMap<>();
        header.put("template", headerColor(incident));
        header.put("title", headerTitle);

        Map<String, Object> divText = new LinkedHashMap<>();
        divText.put("tag", "lark_md");
        divText.put("content", withMentions(text, mentionOpenIds));

        Map<String, Object> div = new LinkedHashMap<>();
        div.put("tag", "div");
        div.put("text", divText);

        Map<String, Object> buttonText = new LinkedHashMap<>();
        buttonText.put("tag", "plain_text");
        buttonText.put("content", "查看事故");

        Map<String, Object> button = new LinkedHashMap<>();
        button.put("tag", "button");
        button.put("text", buttonText);
        button.put("type", "primary");
        button.put("url", url);

        Map<String, Object> action = new LinkedHashMap<>();
        action.put("tag", "action");
        action.put("actions", List.of(button));

        Map<String, Object> config = new LinkedHashMap<>();
        config.put("wide_screen_mode", true);

        Map<String, Object> card = new LinkedHashMap<>();
        card.put("config", config);
        card.put("header", header);
        card.put("elements", List.of(div, action));

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("msg_type", "interactive");
        payload.put("card", card);

        return new Card(TITLE, text, payload, card);
    }

    /** 在卡片正文前追加负责人 @ 提醒；Card.text 仍保持纯文本，不写入 @ 标记。 */
    private static String withMentions(String text, List<String> mentionOpenIds) {
        if (mentionOpenIds == null || mentionOpenIds.isEmpty()) {
            return text;
        }
        List<String> ids = mentionOpenIds.stream()
                .filter(Objects::nonNull)
                .map(String::trim)
                .filter(id -> id.matches("[A-Za-z0-9_-]{1,128}"))
                .distinct()
                .toList();
        if (ids.isEmpty()) {
            return text;
        }
        String at = ids.stream()
                .map(id -> "<at id=" + id + "></at>")
                .collect(Collectors.joining(" "));
        return at + " 请关注本次告警\n" + text;
    }

    private static String headerColor(Incident incident) {
        String sev = incident.getSeverity() == null ? "" : incident.getSeverity().name().toLowerCase();
        return ("high".equals(sev) || "critical".equals(sev)) ? "red" : "blue";
    }

    private static String safe(String v) {
        return v == null || v.isBlank() ? "-" : v;
    }
}
