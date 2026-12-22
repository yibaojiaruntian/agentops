package com.ecut.agentops.connector;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/** Loki 适配器：用本机 HTTP stub 验证真实请求路径、请求头、参数与响应归一化。 */
class LokiConnectorAdapterTest {

    private HttpServer server;
    private final LokiConnectorAdapter adapter = new LokiConnectorAdapter();

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
            server = null;
        }
    }

    private String startStub(int status, String body, AtomicReference<String> path,
                             AtomicReference<Map<String, List<String>>> headers,
                             AtomicReference<String> rawQuery) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", (HttpExchange ex) -> {
            if (path != null) {
                path.set(ex.getRequestURI().getPath());
            }
            if (headers != null) {
                headers.set(new LinkedHashMap<>(ex.getRequestHeaders()));
            }
            if (rawQuery != null) {
                rawQuery.set(ex.getRequestURI().getRawQuery());
            }
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(status, bytes.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(bytes);
            }
        });
        server.start();
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private ConnectorContext ctx(String base, Map<String, String> extra) {
        Map<String, String> cfg = new LinkedHashMap<>();
        if (base != null) {
            cfg.put("baseUrl", base);
        }
        cfg.putAll(extra);
        return new ConnectorContext(1L, 21L, "Loki 日志", "loki", cfg);
    }

    private static List<String> header(Map<String, List<String>> headers, String name) {
        if (headers == null) {
            return null;
        }
        for (Map.Entry<String, List<String>> e : headers.entrySet()) {
            if (e.getKey().equalsIgnoreCase(name)) {
                return e.getValue();
            }
        }
        return null;
    }

    private static Map<String, String> decodeQuery(String raw) {
        Map<String, String> out = new LinkedHashMap<>();
        if (raw == null) {
            return out;
        }
        for (String pair : raw.split("&")) {
            String[] kv = pair.split("=", 2);
            String k = URLDecoder.decode(kv[0], StandardCharsets.UTF_8);
            String v = kv.length > 1 ? URLDecoder.decode(kv[1], StandardCharsets.UTF_8) : "";
            out.put(k, v);
        }
        return out;
    }

    private static String streamResponse(String... values) {
        // values 为 "tsNanos|line" 形式
        StringBuilder sb = new StringBuilder("{\"status\":\"success\",\"data\":{\"resultType\":\"streams\",\"result\":[");
        sb.append("{\"stream\":{\"service\":\"order-service\",\"filename\":\"app.log\"},\"values\":[");
        for (int i = 0; i < values.length; i++) {
            String[] parts = values[i].split("\\|", 2);
            if (i > 0) {
                sb.append(',');
            }
            sb.append("[\"").append(parts[0]).append("\",\"").append(parts[1].replace("\"", "\\\"")).append("\"]");
        }
        sb.append("]}]}}");
        return sb.toString();
    }

    @Test
    void probeCallsReadyWithTenantAndTokenHeaders() throws Exception {
        AtomicReference<String> path = new AtomicReference<>();
        AtomicReference<Map<String, List<String>>> headers = new AtomicReference<>();
        String base = startStub(200, "ready", path, headers, null);
        ConnectorAdapter.ProbeResult r = adapter.probe(ctx(base, Map.of(
                "tenant", "org-a", "bearerToken", "tok-123")));
        assertTrue(r.available());
        assertEquals("/ready", path.get());
        assertEquals(List.of("org-a"), header(headers.get(), "X-Scope-OrgID"));
        assertEquals(List.of("Bearer tok-123"), header(headers.get(), "Authorization"));
    }

    @Test
    void probeFailureHasReadableReasonWhenConnectionRefused() throws Exception {
        int port;
        try (java.net.ServerSocket socket = new java.net.ServerSocket(0)) {
            port = socket.getLocalPort();
        }
        ConnectorAdapter.ProbeResult r = adapter.probe(ctx("http://127.0.0.1:" + port, Map.of()));
        assertFalse(r.available());
        assertNotNull(r.error());
        assertTrue(r.error().contains("Loki 不可达"), r.error());
        assertTrue(r.error().contains("无法连接"), r.error());
        assertFalse(r.error().contains("null"), r.error());
    }

    @Test
    void probeReturnsFailureWhenNotReady() throws Exception {
        String base = startStub(503, "not ready", null, null, null);
        ConnectorAdapter.ProbeResult r = adapter.probe(ctx(base, Map.of()));
        assertFalse(r.available());
        assertTrue(r.error().contains("503"), r.error());
    }

    @Test
    void querySendsLogQlWindowLimitAndHeaders() throws Exception {
        AtomicReference<String> path = new AtomicReference<>();
        AtomicReference<Map<String, List<String>>> headers = new AtomicReference<>();
        AtomicReference<String> rawQuery = new AtomicReference<>();
        String base = startStub(200, streamResponse(), path, headers, rawQuery);
        LocalDateTime start = LocalDateTime.of(2026, 12, 20, 15, 0);
        LocalDateTime end = LocalDateTime.of(2026, 12, 20, 16, 0);
        Query.QueryResult r = adapter.execute(new Query.QueryRequest(
                "order-service", null, List.of("timeout", "a+b"),
                start, end, 2, null, null),
                ctx(base, Map.of("tenant", "org-a", "bearerToken", "tok-123",
                        "extraSelector", "env=\"prod\"")));
        assertNull(r.error(), r.error());
        assertEquals("loki", r.source());
        assertFalse(r.mock());
        assertEquals("/loki/api/v1/query_range", path.get());
        assertEquals(List.of("org-a"), header(headers.get(), "X-Scope-OrgID"));
        assertEquals(List.of("Bearer tok-123"), header(headers.get(), "Authorization"));

        Map<String, String> q = decodeQuery(rawQuery.get());
        assertTrue(q.get("query").contains("|~ \"(?i)(timeout|a\\\\+b)\""), q.get("query"));
        assertTrue(q.get("query").startsWith("{service=\"order-service\", env=\"prod\"} |~ \""), q.get("query"));
        assertEquals("3", q.get("limit"));
        assertEquals("backward", q.get("direction"));
        long startNanos = Long.parseLong(q.get("start"));
        long endNanos = Long.parseLong(q.get("end"));
        assertEquals(3600L, (endNanos - startNanos) / 1_000_000_000L);
    }

    @Test
    void queryUsesDefaultOneHourLookbackWhenWindowMissing() throws Exception {
        AtomicReference<String> rawQuery = new AtomicReference<>();
        String base = startStub(200, streamResponse(), null, null, rawQuery);
        Query.QueryResult r = adapter.execute(
                new Query.QueryRequest("order-service", null, List.of(), null, null, 10, null, null),
                ctx(base, Map.of()));
        assertNull(r.error(), r.error());
        Map<String, String> q = decodeQuery(rawQuery.get());
        long diff = (Long.parseLong(q.get("end")) - Long.parseLong(q.get("start"))) / 1_000_000_000L;
        assertEquals(3600L, diff);
        assertEquals("11", q.get("limit"));
    }

    @Test
    void keepsLatestTwoInAscendingOrderAndMarksTruncated() throws Exception {
        String body = streamResponse(
                "1700000000000000000|old timeout",
                "1700000002000000000|newest timeout",
                "1700000001000000000|middle timeout");
        String base = startStub(200, body, null, null, null);
        Query.QueryResult r = adapter.execute(new Query.QueryRequest(
                "order-service", null, List.of("timeout"),
                null, null, 2, null, null), ctx(base, Map.of()));
        assertNull(r.error(), r.error());
        assertTrue(r.truncated());
        assertEquals(3, r.matchCount());
        assertEquals(2, r.logs().size());
        assertTrue(r.logs().get(0).message().contains("middle"), r.logs().get(0).message());
        assertTrue(r.logs().get(1).message().contains("newest"), r.logs().get(1).message());
        assertEquals("order-service", r.logs().get(0).service());
        assertEquals("app.log", r.logs().get(0).file());
        assertNotNull(r.logs().get(0).timestamp());
        assertTrue(r.logs().get(0).timestamp().compareTo(r.logs().get(1).timestamp()) <= 0);
    }

    @Test
    void filtersByKeywordCaseInsensitivelyOnClientSideToo() throws Exception {
        String body = streamResponse(
                "1700000000000000000|ERROR Timeout happened",
                "1700000001000000000|normal request ok");
        String base = startStub(200, body, null, null, null);
        Query.QueryResult r = adapter.execute(new Query.QueryRequest(
                "order-service", null, List.of("timeout"),
                null, null, 10, null, null), ctx(base, Map.of()));
        assertNull(r.error(), r.error());
        assertEquals(1, r.logs().size());
        assertTrue(r.logs().get(0).message().contains("Timeout"));
        assertFalse(r.truncated());
    }

    @Test
    void emptyResultReturnsEmptyLogs() throws Exception {
        String base = startStub(200, "{\"status\":\"success\",\"data\":{\"resultType\":\"streams\",\"result\":[]}}",
                null, null, null);
        Query.QueryResult r = adapter.execute(new Query.QueryRequest(
                "order-service", null, List.of(), null, null, 10, null, null), ctx(base, Map.of()));
        assertNull(r.error(), r.error());
        assertTrue(r.logs().isEmpty());
        assertEquals(0, r.matchCount());
        assertFalse(r.truncated());
    }

    @Test
    void httpErrorRedactsBearerToken() throws Exception {
        String base = startStub(500, "server echoes tok-secret-9", null, null, null);
        Query.QueryResult r = adapter.execute(new Query.QueryRequest(
                "order-service", null, List.of(), null, null, 10, null, null),
                ctx(base, Map.of("bearerToken", "tok-secret-9")));
        assertNotNull(r.error());
        assertTrue(r.error().contains("Loki 返回 HTTP 500"), r.error());
        assertFalse(r.error().contains("tok-secret-9"), r.error());
        assertTrue(r.error().contains("***"), r.error());
    }

    @Test
    void lokiStatusErrorReturnsReadableReason() throws Exception {
        String base = startStub(200, "{\"status\":\"error\",\"error\":\"parse error at line 1\"}",
                null, null, null);
        Query.QueryResult r = adapter.execute(new Query.QueryRequest(
                "order-service", null, List.of(), null, null, 10, null, null), ctx(base, Map.of()));
        assertNotNull(r.error());
        assertTrue(r.error().contains("parse error at line 1"), r.error());
    }

    @Test
    void invalidInputsFailBeforeHttpCall() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            calls.incrementAndGet();
            ex.sendResponseHeaders(200, -1);
            ex.close();
        });
        server.start();
        String base = "http://127.0.0.1:" + server.getAddress().getPort();

        Query.QueryResult badService = adapter.execute(Query.QueryRequest.of("bad service", null), ctx(base, Map.of()));
        assertNotNull(badService.error());
        assertTrue(badService.error().contains("不合法"), badService.error());

        Query.QueryResult noBase = adapter.execute(Query.QueryRequest.of("order-service", null), ctx(null, Map.of()));
        assertNotNull(noBase.error());
        assertTrue(noBase.error().contains("未配置 Loki 地址"), noBase.error());
        assertFalse(adapter.probe(ctx(null, Map.of())).available());

        Query.QueryResult badWindow = adapter.execute(new Query.QueryRequest(
                "order-service", null, List.of(),
                LocalDateTime.of(2026, 12, 20, 16, 0), LocalDateTime.of(2026, 12, 20, 15, 0),
                10, null, null), ctx(base, Map.of()));
        assertNotNull(badWindow.error());
        assertTrue(badWindow.error().contains("结束时间早于开始时间"), badWindow.error());

        Query.QueryResult badExtra = adapter.execute(Query.QueryRequest.of("order-service", null),
                ctx(base, Map.of("extraSelector", "env=prod}")));
        assertNotNull(badExtra.error());
        assertTrue(badExtra.error().contains("extraSelector 格式不合法"), badExtra.error());

        Query.QueryResult badLabel = adapter.execute(Query.QueryRequest.of("order-service", null),
                ctx(base, Map.of("serviceLabel", "bad-label")));
        assertNotNull(badLabel.error());
        assertTrue(badLabel.error().contains("serviceLabel 不合法"), badLabel.error());

        assertEquals(0, calls.get(), "校验失败不应发起 HTTP 请求");
    }

    @Test
    void buildLogQlHandlesNoKeywordCustomLabelAndEscaping() {
        assertEquals("{service=\"order-service\"}", LokiConnectorAdapter.buildLogQl(
                "order-service", List.of(), null, null));
        assertEquals("{app=\"gateway-service\", env=\"prod\"} |~ \"(?i)(err\\\\?)\"",
                LokiConnectorAdapter.buildLogQl("gateway-service", List.of("err?"),
                        "app", "env=\"prod\""));
        assertEquals("{service=\"a\\\"b\"}", LokiConnectorAdapter.buildLogQl(
                "a\"b", List.of(), "service", ""));
        assertThrows(IllegalArgumentException.class, () -> LokiConnectorAdapter.buildLogQl(
                "order-service", List.of(), "bad-label", ""));
        assertThrows(IllegalArgumentException.class, () -> LokiConnectorAdapter.buildLogQl(
                "order-service", List.of(), "service", "env=prod"));
    }

    @Test
    void declaresLokiContract() {
        assertEquals("loki", adapter.type());
        assertEquals("Loki", adapter.provider());
        assertTrue(adapter.capabilities().contains(Query.CAP_LOGS));
        assertFalse(adapter.mock());
        assertTrue(adapter.priority() < 10, "auto 路由下 Loki 优先于 ssh-log");
    }
}
