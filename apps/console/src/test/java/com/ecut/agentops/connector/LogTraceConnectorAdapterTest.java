package com.ecut.agentops.connector;

import com.ecut.agentops.mapper.IncidentMapper;
import com.ecut.agentops.service.SampleResolver;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class LogTraceConnectorAdapterTest {

    private static final String TRACES = """
            {
              "traces": {
                "t1": {
                  "traceId": "t1",
                  "durationMs": 120,
                  "services": ["gateway-service", "order-service"],
                  "spans": [
                    {
                      "service": "gateway-service",
                      "durationMs": 120,
                      "children": [
                        {"service": "order-service", "durationMs": 80, "errorType": "DataAccessException", "children": []}
                      ]
                    }
                  ]
                },
                "t2": {
                  "traceId": "t2",
                  "durationMs": 30,
                  "services": ["gateway-service"],
                  "spans": [
                    {"service": "gateway-service", "durationMs": 30, "children": []}
                  ]
                }
              }
            }
            """;

    private ConnectorContext ctx() {
        return new ConnectorContext(1L, 5L, "调用链重建", "log-trace", Map.of());
    }

    private LogTraceConnectorAdapter adapter(Path root) throws Exception {
        Path dir = root.resolve("incident_20261220_120000");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("traces.json"), TRACES);
        return new LogTraceConnectorAdapter(new SampleResolver(root.toString()),
                Mockito.mock(IncidentMapper.class));
    }

    @Test
    void queriesByServiceAndTime(@TempDir Path root) throws Exception {
        LogTraceConnectorAdapter adapter = adapter(root);
        Query.QueryResult r = adapter.execute(new Query.QueryRequest(
                "order-service", null, List.of(),
                LocalDateTime.of(2026, 12, 20, 12, 0), LocalDateTime.of(2026, 12, 20, 12, 2),
                10, null, null), ctx());
        assertFalse(r.mock());
        assertEquals("log-trace", r.source());
        assertEquals(1, r.traces().size());
        Query.TraceEntry e = r.traces().get(0);
        assertEquals("t1", e.traceId());
        assertEquals(2, e.spanCount());
        assertEquals(120, e.durationMs());
        assertTrue(e.hasError());
    }

    @Test
    void queriesByTraceId(@TempDir Path root) throws Exception {
        LogTraceConnectorAdapter adapter = adapter(root);
        Query.QueryResult r = adapter.execute(new Query.QueryRequest(
                null, null, List.of(), null, null, null, "t2", null), ctx());
        assertEquals(1, r.traces().size());
        assertEquals("t2", r.traces().get(0).traceId());
        assertFalse(r.traces().get(0).hasError());
    }

    @Test
    void missingIncidentSampleReturnsErrorWithoutOtherSample(@TempDir Path root) throws Exception {
        LogTraceConnectorAdapter adapter = adapter(root);
        IncidentMapper mapper = Mockito.mock(IncidentMapper.class);
        LogTraceConnectorAdapter withMapper = new LogTraceConnectorAdapter(
                new SampleResolver(root.toString()), mapper);
        Mockito.when(mapper.selectById(999L)).thenReturn(null);
        Query.QueryResult r = withMapper.execute(new Query.QueryRequest(
                "order-service", null, List.of(), null, null, null, null, 999L), ctx());
        assertTrue(r.mock() == false);
        assertNotNull(r.error());
        assertTrue(r.error().contains("事故不存在"), r.error());
    }

    @Test
    void noTracesFileReturnsError(@TempDir Path root) throws Exception {
        Path dir = root.resolve("incident_20261220_120000");
        Files.createDirectories(dir);
        LogTraceConnectorAdapter adapter = new LogTraceConnectorAdapter(
                new SampleResolver(root.toString()), Mockito.mock(IncidentMapper.class));
        Query.QueryResult r = adapter.execute(new Query.QueryRequest(
                "order-service", null, List.of(),
                LocalDateTime.of(2026, 12, 20, 12, 0), null, null, null, null), ctx());
        assertNotNull(r.error());
        assertTrue(r.error().contains("traces.json"), r.error());
        assertFalse(adapter.probe(ctx()).available());
    }
}
