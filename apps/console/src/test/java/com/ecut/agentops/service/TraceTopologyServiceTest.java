package com.ecut.agentops.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 调用链重建的单元测试：用真实 traces.json 形态的样本验证边聚合与自耗时口径。
 */
class TraceTopologyServiceTest {

    private final TraceTopologyService service = new TraceTopologyService();

    /** 构造两条 trace 的最小样本：gateway -> order -> product，product -> payment。 */
    private String sampleTraces() {
        return """
            {
              "traces": {
                "t1": {
                  "traceId": "t1",
                  "durationMs": 400,
                  "spans": [
                    {
                      "service": "gateway-service", "spanId": "s1", "durationMs": 400,
                      "children": [
                        {
                          "service": "order-service", "spanId": "s2", "durationMs": 300,
                          "children": [
                            {
                              "service": "product-service", "spanId": "s3", "durationMs": 200,
                              "children": [
                                {
                                  "service": "payment-service", "spanId": "s4", "durationMs": 50,
                                  "children": []
                                }
                              ]
                            }
                          ]
                        }
                      ]
                    }
                  ]
                }
              }
            }
            """;
    }

    @Test
    void rebuildsServiceEdgesFromRealTraceTree(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("traces.json");
        Files.writeString(file, sampleTraces());

        TraceTopologyService.Topology topology = service.rebuild(file);
        assertNotNull(topology);
        assertEquals(1, topology.traceCount());
        assertEquals(4, topology.spanCount());

        List<String> edges = topology.edges().stream()
                .map(e -> e.from() + "->" + e.to()).sorted().toList();
        assertTrue(edges.contains("gateway-service->order-service"), edges.toString());
        assertTrue(edges.contains("order-service->product-service"), edges.toString());
        assertTrue(edges.contains("product-service->payment-service"), edges.toString());
    }

    @Test
    void computesSelfDurationAsSpanMinusChildren(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("traces.json");
        Files.writeString(file, sampleTraces());

        TraceTopologyService.Topology topology = service.rebuild(file);
        assertNotNull(topology);
        // gateway 400 - order 300 = 100
        double gatewaySelf = topology.nodes().stream()
                .filter(n -> "gateway-service".equals(n.service()))
                .findFirst().orElseThrow().selfDurationMs();
        assertEquals(100.0, gatewaySelf, 0.01);
        // product 200 - payment 50 = 150
        double productSelf = topology.nodes().stream()
                .filter(n -> "product-service".equals(n.service()))
                .findFirst().orElseThrow().selfDurationMs();
        assertEquals(150.0, productSelf, 0.01);
    }

    @Test
    void countsCallsPerEdge(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("traces.json");
        Files.writeString(file, sampleTraces());

        TraceTopologyService.Topology topology = service.rebuild(file);
        assertNotNull(topology);
        long gatewayToOrder = topology.edges().stream()
                .filter(e -> "gateway-service".equals(e.from()) && "order-service".equals(e.to()))
                .findFirst().orElseThrow().callCount();
        assertEquals(1L, gatewayToOrder);
    }

    @Test
    void missingFileReturnsNull(@TempDir Path dir) {
        assertNull(service.rebuild(dir.resolve("nope.json")));
    }
}
