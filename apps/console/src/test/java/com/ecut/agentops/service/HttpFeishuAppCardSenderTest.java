package com.ecut.agentops.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 飞书自建应用发送器 HTTP 行为测试（本机回环假飞书接口）。 */
class HttpFeishuAppCardSenderTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final class FakeFeishu implements AutoCloseable {
        final HttpServer server;
        final AtomicInteger tokenHits = new AtomicInteger();
        final AtomicInteger sendHits = new AtomicInteger();
        final AtomicReference<String> tokenBody = new AtomicReference<>("");
        final AtomicReference<String> sendBody = new AtomicReference<>("");
        final AtomicReference<String> sendAuth = new AtomicReference<>("");
        final AtomicReference<String> sendQuery = new AtomicReference<>("");
        volatile int tokenStatus = 200;
        volatile String tokenResponse =
                "{\"code\":0,\"msg\":\"ok\",\"tenant_access_token\":\"t-test-token\",\"expire\":7200}";
        volatile int sendStatus = 200;
        volatile String sendResponse =
                "{\"code\":0,\"msg\":\"success\",\"data\":{\"message_id\":\"om_1\"}}";

        FakeFeishu() throws Exception {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/auth/v3/tenant_access_token/internal", exchange -> {
                tokenHits.incrementAndGet();
                tokenBody.set(read(exchange));
                respond(exchange, tokenStatus, tokenResponse);
            });
            server.createContext("/im/v1/messages", exchange -> {
                sendHits.incrementAndGet();
                sendQuery.set(exchange.getRequestURI().getQuery());
                sendAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
                sendBody.set(read(exchange));
                respond(exchange, sendStatus, sendResponse);
            });
            server.start();
        }

        private static String read(HttpExchange exchange) throws java.io.IOException {
            return new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        }

        private static void respond(HttpExchange exchange, int status, String body) throws java.io.IOException {
            byte[] out = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, out.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(out);
            }
        }

        String baseUrl() {
            return "http://127.0.0.1:" + server.getAddress().getPort();
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }

    private HttpFeishuAppCardSender client(FakeFeishu fake) {
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
        return new HttpFeishuAppCardSender(http, MAPPER, fake.baseUrl());
    }

    private Map<String, Object> card() {
        return Map.of(
                "config", Map.of("wide_screen_mode", true),
                "header", Map.of("title", Map.of("tag", "plain_text", "content", "Investigation Started")),
                "elements", List.of());
    }

    @Test
    void fetchTokenAndSendInteractiveCardToChat() throws Exception {
        try (FakeFeishu fake = new FakeFeishu()) {
            HttpFeishuAppCardSender.SendResult result =
                    client(fake).sendCard("cli_app", "secret-value", "oc_chat_1", card());

            assertTrue(result.ok());
            assertFalse(result.detail().contains("secret-value"));
            assertFalse(result.detail().contains("t-test-token"));
            assertEquals(1, fake.tokenHits.get());
            assertEquals(1, fake.sendHits.get());

            JsonNode tokenReq = MAPPER.readTree(fake.tokenBody.get());
            assertEquals("cli_app", tokenReq.path("app_id").asText());
            assertEquals("secret-value", tokenReq.path("app_secret").asText());

            assertEquals("Bearer t-test-token", fake.sendAuth.get());
            assertTrue(fake.sendQuery.get().contains("receive_id_type=chat_id"));
            JsonNode sendReq = MAPPER.readTree(fake.sendBody.get());
            assertEquals("oc_chat_1", sendReq.path("receive_id").asText());
            assertEquals("interactive", sendReq.path("msg_type").asText());
            JsonNode content = MAPPER.readTree(sendReq.path("content").asText());
            assertEquals("Investigation Started",
                    content.path("header").path("title").path("content").asText());
        }
    }

    @Test
    void cachesTenantTokenAcrossSends() throws Exception {
        try (FakeFeishu fake = new FakeFeishu()) {
            HttpFeishuAppCardSender client = client(fake);
            assertTrue(client.sendCard("cli_app", "secret-value", "oc_chat_1", card()).ok());
            assertTrue(client.sendCard("cli_app", "secret-value", "oc_chat_2", card()).ok());
            assertEquals(1, fake.tokenHits.get());
            assertEquals(2, fake.sendHits.get());
        }
    }

    @Test
    void tokenFailureReturnsFailedWithoutSecret() throws Exception {
        try (FakeFeishu fake = new FakeFeishu()) {
            fake.tokenResponse = "{\"code\":10003,\"msg\":\"invalid param\"}";
            HttpFeishuAppCardSender.SendResult result =
                    client(fake).sendCard("cli_app", "secret-value", "oc_chat_1", card());
            assertFalse(result.ok());
            assertTrue(result.detail().contains("10003"));
            assertFalse(result.detail().contains("secret-value"));
            assertEquals(0, fake.sendHits.get());
        }
        try (FakeFeishu fake = new FakeFeishu()) {
            fake.tokenStatus = 500;
            fake.tokenResponse = "oops";
            HttpFeishuAppCardSender.SendResult result =
                    client(fake).sendCard("cli_app", "secret-value", "oc_chat_1", card());
            assertFalse(result.ok());
            assertTrue(result.detail().contains("500"));
            assertFalse(result.detail().contains("secret-value"));
        }
    }

    @Test
    void missingTokenInResponseFails() throws Exception {
        try (FakeFeishu fake = new FakeFeishu()) {
            fake.tokenResponse = "{\"code\":0,\"msg\":\"ok\",\"expire\":7200}";
            HttpFeishuAppCardSender.SendResult result =
                    client(fake).sendCard("cli_app", "secret-value", "oc_chat_1", card());
            assertFalse(result.ok());
            assertTrue(result.detail().contains("tenant_access_token"));
            assertEquals(0, fake.sendHits.get());
        }
    }

    @Test
    void sendFailureNonZeroCodeOrHttpError() throws Exception {
        try (FakeFeishu fake = new FakeFeishu()) {
            fake.sendResponse = "{\"code\":230002,\"msg\":\"bot not in chat\"}";
            HttpFeishuAppCardSender.SendResult result =
                    client(fake).sendCard("cli_app", "secret-value", "oc_chat_1", card());
            assertFalse(result.ok());
            assertTrue(result.detail().contains("230002"));
            assertFalse(result.detail().contains("t-test-token"));
            assertFalse(result.detail().contains("secret-value"));
        }
        try (FakeFeishu fake = new FakeFeishu()) {
            fake.sendStatus = 500;
            fake.sendResponse = "oops";
            HttpFeishuAppCardSender.SendResult result =
                    client(fake).sendCard("cli_app", "secret-value", "oc_chat_1", card());
            assertFalse(result.ok());
            assertTrue(result.detail().contains("500"));
        }
    }

    @Test
    void missingChatIdFailsWithoutNetwork() throws Exception {
        try (FakeFeishu fake = new FakeFeishu()) {
            HttpFeishuAppCardSender.SendResult result =
                    client(fake).sendCard("cli_app", "secret-value", "", card());
            assertFalse(result.ok());
            assertEquals(0, fake.tokenHits.get());
            assertEquals(0, fake.sendHits.get());
        }
    }
}
