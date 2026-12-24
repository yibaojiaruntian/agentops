package com.ecut.agentops.connector;

import com.ecut.agentops.config.ProjectConfig;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 调用链适配器（LogTrace）：Loki 请求、分页、重建过滤、截断标注、探活与脱敏。 */
class LogTraceConnectorAdapterTest {

    private HttpServer server;
    private final ProjectConfig projectConfig = Mockito.mock(ProjectConfig.class);
    private final ObjectMapper mapper = new ObjectMapper();
    private final List<String> paths = Collections.synchronizedList(new ArrayList<>());
    private final List<String> rawQueries = Collections.synchronizedList(new ArrayList<>());
    private final List<String> authHeaders = Collections.synchronizedList(new ArrayList<>());
    private final List<String> tenantHeaders = Collections.synchronizedList(new ArrayList<>());
    private final AtomicInteger queryCount = new AtomicInteger();

    record StubResponse(int status, String body) {
    }

    @BeforeEach
    void setUp() {
        Mockito.when(projectConfig.traceMaxLines()).thenReturn(20000);
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
            server = null;
        }
    }

    private LogTraceConnectorAdapter adapter() {
        return new LogTraceConnectorAdapter(projectConfig);
    }

    private String startStub(Function<HttpExchange, StubResponse> responder) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", (HttpExchange ex) -> {
            String path = ex.getRequestURI().getPath();
            paths.add(path);
            rawQueries.add(ex.getRequestURI().getRawQuery());
            authHeaders.add(ex.getRequestHeaders().getFirst("Authorization"));
            tenantHeaders.add(ex.getRequestHeaders().getFirst("X-Scope-OrgID"));
            if ("/loki/api/v1/query_range".equals(path)) {
                queryCount.incrementAndGet();
            }
            StubResponse res = responder.apply(ex);
            byte[] bytes = res.body().getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(res.status(), bytes.length);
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
        cfg.put("tenant", "tenant-a");
        cfg.put("bearerToken", "secret-token-123");
        cfg.putAll(extra);
        return new ConnectorContext(1L, 5L, "调用链重建", "log-trace", cfg);
    }

    private static String spanLine(String traceId, String spanId, String parentSpanId, String service,
                                   String spanName, long durationMs, String errorType, String timestamp) {
        return "{\"traceId\":\"" + traceId + "\",\"spanId\":\"" + spanId + "\",\"parentSpanId\":\""
                + (parentSpanId == null ? "" : parentSpanId) + "\",\"service\":\"" + service
                + "\",\"spanName\":\"" + spanName + "\",\"timestamp\":\"" + timestamp
                + "\",\"durationMs\":" + durationMs + ",\"errorType\":\"" + (errorType == null ? "" : errorType)
                + "\"}";
    }

    private static String lokiResponse(List<String> lines, long startTsNanos) {
        StringBuilder sb = new StringBuilder(
                "{\"status\":\"success\",\"data\":{\"resultType\":\"streams\",\"result\":[{\"stream\":{\"job\":\"cascade-fault-lab\"},\"values\":[");
        for (int i = 0; i < lines.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append("[\"").append(startTsNanos + i * 1000L).append("\",\"")
                    .append(lines.get(i).replace("\\", "\\\\").replace("\"", "\\\""))
                    .append("\"]");
        }
        sb.append("]}]}}");
        return sb.toString();
    }

    private static String decodedQuery(String raw) {
        return URLDecoder.decode(raw == null ? "" : raw, StandardCharsets.UTF_8);
    }

    private Query.QueryRequest request(String service, String traceId, Integer limit) {
        LocalDateTime end = LocalDateTime.now().minusMinutes(1);
        return new Query.QueryRequest(service, null, List.of(), end.minusMinutes(10), end, limit, traceId, null);
    }

    @Test
    void rebuildsTracesFromLokiLogsAndSendsTenantTokenHeaders() throws Exception {
        long baseTs = 1_765_000_000_000_000_000L;
        List<String> lines = List.of(
                spanLine("t1", "s1", "", "gateway-service", "GET /orders", 200, "",
                        "2026-12-20T12:00:00.000+08:00"),
                spanLine("t1", "s2", "s1", "order-service", "POST /order", 90, "DataAccessException",
                        "2026-12-20T12:00:00.100+08:00"),
                spanLine("t2", "s3", "", "gateway-service", "GET /other", 30, "",
                        "2026-12-20T12:00:01.000+08:00"));
        String base = startStub(ex -> "/ready".equals(ex.getRequestURI().getPath())
                ? new StubResponse(200, "ready")
                : new StubResponse(200, lokiResponse(lines, baseTs)));

        Query.QueryResult r = adapter().execute(request("order-service", null, 10), ctx(base, Map.of()));

        assertNotNull(r, "结果非空");
        assertNull(r.error(), r.error());
        assertFalse(r.mock());
        assertEquals("log-trace", r.source());
        assertEquals(1, r.traces().size(), "service 过滤在重建后应用");
        Query.TraceEntry e = r.traces().get(0);
        assertEquals("t1", e.traceId());
        assertEquals(2, e.spanCount());
        assertEquals(200, e.durationMs());
        assertTrue(e.hasError());
        assertEquals("gateway-service", e.service(), "条目服务为根 span 服务");

        assertEquals(List.of("/loki/api/v1/query_range"), paths);
        String q = decodedQuery(rawQueries.get(0));
        assertTrue(q.contains("{job=\"cascade-fault-lab\"}"), q);
        assertTrue(q.contains("direction=forward"), q);
        assertTrue(q.contains("limit=5000"), q);
        assertFalse(q.contains("service="), "LogQL 不按 service 收窄");
        assertEquals("tenant-a", tenantHeaders.get(0));
        assertEquals("Bearer secret-token-123", authHeaders.get(0));
    }

    @Test
    void traceIdIsValidatedAndAppendedAsLineFilter() throws Exception {
        String base = startStub(ex -> new StubResponse(200, lokiResponse(List.of(), 1L)));
        Query.QueryResult ok = adapter().execute(request(null, "abc-123", 10), ctx(base, Map.of()));
        assertNull(ok.error(), ok.error());
        assertTrue(ok.traces().isEmpty());
        assertFalse(ok.mock());
        String q = decodedQuery(rawQueries.get(0));
        assertTrue(q.contains("|= \"abc-123\""), q);

        rawQueries.clear();
        queryCount.set(0);
        Query.QueryResult bad = adapter().execute(request(null, "bad id!", 10), ctx(base, Map.of()));
        assertNotNull(bad.error());
        assertTrue(bad.error().contains("traceId 格式非法"), bad.error());
        assertEquals(0, queryCount.get(), "非法 traceId 不发起 Loki 请求");
    }

    @Test
    void paginatesWithLastTimestampCursorAndMergesPages() throws Exception {
        long baseTs = 1_765_000_000_000_000_000L;
        StringBuilder big = new StringBuilder();
        List<String> page1 = new ArrayList<>();
        for (int i = 0; i < 5000; i++) {
            page1.add(spanLine("t-page1", "s" + i, "", "gateway-service", "GET /x", 10, "",
                    "2026-12-20T12:00:00+08:00"));
        }
        List<String> page2 = List.of(spanLine("t-page2", "p1", "", "order-service", "POST /y", 50, "",
                "2026-12-20T12:00:05+08:00"));
        String base = startStub(ex -> {
            String raw = ex.getRequestURI().getRawQuery();
            if (queryCount.get() == 1) {
                return new StubResponse(200, lokiResponse(page1, baseTs));
            }
            return new StubResponse(200, lokiResponse(page2, baseTs + 5000L * 1000L + 7L));
        });

        Query.QueryResult r = adapter().execute(request(null, null, 10), ctx(base, Map.of()));

        assertNull(r.error(), r.error());
        assertEquals(2, queryCount.get(), "超过单页上限后按游标翻页");
        assertEquals(2, r.traces().size());
        assertEquals("t-page2", r.traces().get(0).traceId(), "按 durationMs 倒序");
        assertEquals(5000, r.traces().get(1).spanCount());
        long expectedCursorAfterPage1 = baseTs + 4999L * 1000L + 1L;
        String second = decodedQuery(rawQueries.get(1));
        assertTrue(second.contains("start=" + expectedCursorAfterPage1), second);
    }

    @Test
    void reachingTraceMaxLinesStopsPaginationAndMarksPartial() throws Exception {
        Mockito.when(projectConfig.traceMaxLines()).thenReturn(2);
        long baseTs = 1_765_000_000_000_000_000L;
        List<String> lines = List.of(
                spanLine("t1", "s1", "", "gateway-service", "GET /a", 10, "", "2026-12-20T12:00:00+08:00"),
                spanLine("t1", "s2", "", "gateway-service", "GET /b", 20, "", "2026-12-20T12:00:01+08:00"));
        String base = startStub(ex -> new StubResponse(200, lokiResponse(lines, baseTs)));

        Query.QueryResult r = adapter().execute(request(null, null, 10), ctx(base, Map.of()));

        assertNull(r.error(), r.error());
        assertEquals(1, queryCount.get());
        assertTrue(decodedQuery(rawQueries.get(0)).contains("limit=2"));
        assertTrue(r.truncated(), "达到 maxLines 时标注 truncated");
        assertNotNull(r.provenance());
        assertTrue(r.provenance().partial());
        assertTrue(r.provenance().partialReason().contains("trace.maxLines"), r.provenance().partialReason());
    }

    @Test
    void emptyLokiResultReturnsEmptyListWithoutMock() throws Exception {
        String base = startStub(ex -> new StubResponse(200, lokiResponse(List.of(), 1L)));
        Query.QueryResult r = adapter().execute(request(null, null, 10), ctx(base, Map.of()));
        assertNull(r.error(), r.error());
        assertTrue(r.traces().isEmpty());
        assertFalse(r.mock());
        assertEquals("log-trace", r.source());
    }

    @Test
    void http500AndMissingBaseUrlReturnReadableRedactedFailure() throws Exception {
        String base = startStub(ex -> new StubResponse(500, "boom secret-token-123 tail"));
        Query.QueryResult r = adapter().execute(request(null, null, 10), ctx(base, Map.of()));
        assertNotNull(r.error());
        assertTrue(r.error().contains("Loki 返回 HTTP 500"), r.error());
        assertFalse(r.error().contains("secret-token-123"), r.error());
        assertTrue(r.error().contains("***"), r.error());

        Query.QueryResult missing = adapter().execute(request(null, null, 10), ctx(null, Map.of()));
        assertNotNull(missing.error());
        assertEquals("未配置 Loki 地址", missing.error());
    }

    @Test
    void probeChecksReadyEndpointAndMissingBaseUrl() throws Exception {
        String base = startStub(ex -> "/ready".equals(ex.getRequestURI().getPath())
                ? new StubResponse(200, "ready")
                : new StubResponse(404, "no"));
        assertTrue(adapter().probe(ctx(base, Map.of())).available());
        assertTrue(paths.contains("/ready"));

        server.stop(0);
        server = null;
        paths.clear();
        String failing = startStub(ex -> new StubResponse(503, "not ready"));
        ConnectorAdapter.ProbeResult bad = adapter().probe(ctx(failing, Map.of()));
        assertFalse(bad.available());
        assertTrue(bad.error().contains("Loki 返回 503"), bad.error());

        ConnectorAdapter.ProbeResult missing = adapter().probe(ctx(null, Map.of()));
        assertFalse(missing.available());
        assertEquals("未配置 Loki 地址", missing.error());
    }
}
