package com.ecut.agentops.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 飞书自建应用真实发送实现（参考 nami-study feishu.py）：
 * 1) POST /auth/v3/tenant_access_token/internal 用 app_id/app_secret 换票并按 expire 缓存（提前 300 秒刷新）；
 * 2) POST /im/v1/messages?receive_id_type=chat_id，Authorization: Bearer <tenant_access_token>，
 *    body 为 {receive_id, msg_type:"interactive", content: 卡片 JSON 字符串}。
 * 成功条件：换票与发送均 HTTP 2xx 且飞书返回 code=0。detail 只包含状态码/飞书 code/异常类名，不含密钥或 token。
 */
@Component
public class HttpFeishuAppCardSender implements FeishuAppCardSender {

    static final String DEFAULT_BASE_URL = "https://open.feishu.cn/open-apis";

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(3);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(5);
    private static final long REFRESH_AHEAD_SECONDS = 300L;
    private static final long DEFAULT_EXPIRE_SECONDS = 7200L;

    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;
    private final String baseUrl;

    private String cachedAppId;
    private String cachedToken;
    private long cachedTokenExpiresAtMillis;

    public HttpFeishuAppCardSender() {
        this(HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build(), new ObjectMapper(), DEFAULT_BASE_URL);
    }

    HttpFeishuAppCardSender(HttpClient httpClient, ObjectMapper objectMapper, String baseUrl) {
        this.httpClient = httpClient;
        this.objectMapper = objectMapper;
        String b = baseUrl == null || baseUrl.isBlank() ? DEFAULT_BASE_URL : baseUrl.trim();
        while (b.endsWith("/")) {
            b = b.substring(0, b.length() - 1);
        }
        this.baseUrl = b;
    }

    @Override
    public SendResult sendCard(String appId, String appSecret, String chatId, Map<String, Object> card) {
        if (chatId == null || chatId.isBlank()) {
            return new SendResult(false, "missing chatId");
        }
        try {
            TokenResult token = tenantToken(appId, appSecret);
            if (token.error() != null) {
                return new SendResult(false, token.error());
            }
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("receive_id", chatId);
            body.put("msg_type", "interactive");
            body.put("content", objectMapper.writeValueAsString(card));
            HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/im/v1/messages?receive_id_type=chat_id"))
                    .timeout(REQUEST_TIMEOUT)
                    .header("Content-Type", "application/json; charset=utf-8")
                    .header("Authorization", "Bearer " + token.value())
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            int status = response.statusCode();
            JsonNode node = parse(response.body());
            if (status < 200 || status >= 300) {
                return new SendResult(false, "HTTP " + status + codeSuffix(node));
            }
            if (node == null || !node.isObject()) {
                return new SendResult(false, "HTTP " + status + " 响应不是 JSON");
            }
            int code = node.path("code").asInt(Integer.MIN_VALUE);
            if (code == 0) {
                return new SendResult(true, "HTTP " + status + " code=0");
            }
            String codeText = node.has("code") ? node.get("code").asText() : "unknown";
            return new SendResult(false, "HTTP " + status + " code=" + codeText);
        } catch (Exception e) {
            return new SendResult(false, typeName(e));
        }
    }

    /** 换取并缓存 tenant_access_token；错误详情不包含 app_secret 或 token。 */
    private synchronized TokenResult tenantToken(String appId, String appSecret) {
        if (appId == null || appId.isBlank() || appSecret == null || appSecret.isBlank()) {
            return new TokenResult(null, "missing app credentials");
        }
        long now = System.currentTimeMillis();
        if (cachedToken != null && appId.equals(cachedAppId) && now < cachedTokenExpiresAtMillis) {
            return new TokenResult(cachedToken, null);
        }
        try {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("app_id", appId);
            body.put("app_secret", appSecret);
            HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/auth/v3/tenant_access_token/internal"))
                    .timeout(REQUEST_TIMEOUT)
                    .header("Content-Type", "application/json; charset=utf-8")
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            int status = response.statusCode();
            JsonNode node = parse(response.body());
            if (status < 200 || status >= 300) {
                return new TokenResult(null, "token HTTP " + status + codeSuffix(node));
            }
            if (node == null || !node.isObject()) {
                return new TokenResult(null, "token HTTP " + status + " 响应不是 JSON");
            }
            int code = node.path("code").asInt(Integer.MIN_VALUE);
            if (code != 0) {
                String codeText = node.has("code") ? node.get("code").asText() : "unknown";
                return new TokenResult(null, "token HTTP " + status + " code=" + codeText);
            }
            String token = node.path("tenant_access_token").asText("");
            if (token.isBlank()) {
                return new TokenResult(null, "token HTTP " + status + " 缺少 tenant_access_token");
            }
            long expireSeconds = node.path("expire").asLong(DEFAULT_EXPIRE_SECONDS);
            long ttlSeconds = Math.max(60L, expireSeconds - REFRESH_AHEAD_SECONDS);
            cachedAppId = appId;
            cachedToken = token;
            cachedTokenExpiresAtMillis = now + ttlSeconds * 1000L;
            return new TokenResult(token, null);
        } catch (Exception e) {
            return new TokenResult(null, "token " + typeName(e));
        }
    }

    private JsonNode parse(String body) {
        if (body == null || body.isBlank()) return null;
        try {
            return objectMapper.readTree(body);
        } catch (Exception e) {
            return null;
        }
    }

    private static String codeSuffix(JsonNode node) {
        if (node != null && node.has("code")) {
            return " code=" + node.get("code").asText();
        }
        return "";
    }

    private static String typeName(Exception e) {
        if (e instanceof InterruptedException) {
            Thread.currentThread().interrupt();
        }
        return e.getClass().getSimpleName();
    }

    private record TokenResult(String value, String error) {
    }
}
