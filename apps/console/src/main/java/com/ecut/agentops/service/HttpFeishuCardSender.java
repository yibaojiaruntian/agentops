package com.ecut.agentops.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;

/**
 * 飞书自定义机器人 Webhook 真实发送实现。
 * 成功条件：HTTP 2xx 且飞书返回 code=0 或 StatusCode=0。detail 不包含 Webhook 地址。
 */
@Component
public class HttpFeishuCardSender implements FeishuCardSender {

    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;

    public HttpFeishuCardSender() {
        this(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build(), new ObjectMapper());
    }

    HttpFeishuCardSender(HttpClient httpClient, ObjectMapper objectMapper) {
        this.httpClient = httpClient;
        this.objectMapper = objectMapper;
    }

    @Override
    public SendResult send(String webhookUrl, Map<String, Object> payload) {
        try {
            String body = objectMapper.writeValueAsString(payload);
            HttpRequest request = HttpRequest.newBuilder(URI.create(webhookUrl))
                    .timeout(Duration.ofSeconds(5))
                    .header("Content-Type", "application/json; charset=utf-8")
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            int status = response.statusCode();
            if (status < 200 || status >= 300) {
                return new SendResult(false, "HTTP " + status);
            }
            JsonNode node;
            try {
                node = objectMapper.readTree(response.body() == null ? "" : response.body());
            } catch (Exception e) {
                return new SendResult(false, "HTTP " + status + " 响应不是 JSON");
            }
            boolean codeZero = node.has("code") && node.get("code").asInt(-1) == 0;
            boolean statusZero = node.has("StatusCode") && node.get("StatusCode").asInt(-1) == 0;
            if (codeZero || statusZero) {
                return new SendResult(true, "HTTP " + status + " code=0");
            }
            String code = node.has("code") ? node.get("code").asText()
                    : (node.has("StatusCode") ? node.get("StatusCode").asText() : "unknown");
            return new SendResult(false, "HTTP " + status + " code=" + code);
        } catch (Exception e) {
            return new SendResult(false, typeName(e));
        }
    }

    private static String typeName(Exception e) {
        if (e instanceof InterruptedException) {
            Thread.currentThread().interrupt();
        }
        return e.getClass().getSimpleName();
    }
}
