package com.ecut.agentops.service;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 飞书发送器 HTTP 行为测试（本机回环假 Webhook）。 */
class HttpFeishuCardSenderTest {

    private HttpServer server(int status, String body, AtomicReference<String> requestBody,
                              AtomicInteger hits) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/hook", exchange -> {
            hits.incrementAndGet();
            requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] out = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, out.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(out);
            }
        });
        server.start();
        return server;
    }

    @Test
    void successWhenHttp2xxAndCodeZero() throws Exception {
        AtomicReference<String> req = new AtomicReference<>();
        AtomicInteger hits = new AtomicInteger();
        HttpServer server = server(200, "{\"code\":0,\"msg\":\"success\"}", req, hits);
        try {
            String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/hook";
            FeishuCardSender.SendResult result = new HttpFeishuCardSender()
                    .send(url, Map.of("msg_type", "interactive"));
            assertTrue(result.ok());
            assertEquals(1, hits.get());
            assertTrue(req.get().contains("interactive"));
            assertFalse(result.detail().contains(url));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void successWhenLegacyStatusCodeZero() throws Exception {
        AtomicReference<String> req = new AtomicReference<>();
        AtomicInteger hits = new AtomicInteger();
        HttpServer server = server(200, "{\"StatusCode\":0,\"StatusMessage\":\"success\"}", req, hits);
        try {
            String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/hook";
            assertTrue(new HttpFeishuCardSender().send(url, Map.of()).ok());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void failureWhenFeishuCodeNonZeroOrHttpError() throws Exception {
        AtomicReference<String> req = new AtomicReference<>();
        AtomicInteger hits = new AtomicInteger();
        HttpServer server = server(200, "{\"code\":19021,\"msg\":\"sign match fail\"}", req, hits);
        try {
            String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/hook";
            FeishuCardSender.SendResult result = new HttpFeishuCardSender().send(url, Map.of());
            assertFalse(result.ok());
            assertTrue(result.detail().contains("19021"));
        } finally {
            server.stop(0);
        }
        AtomicReference<String> req2 = new AtomicReference<>();
        AtomicInteger hits2 = new AtomicInteger();
        HttpServer server2 = server(500, "oops", req2, hits2);
        try {
            String url = "http://127.0.0.1:" + server2.getAddress().getPort() + "/hook";
            FeishuCardSender.SendResult result = new HttpFeishuCardSender().send(url, Map.of());
            assertFalse(result.ok());
            assertTrue(result.detail().contains("500"));
        } finally {
            server2.stop(0);
        }
    }
}
