package com.ecut.agentops.connector;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 标签映射在选择器构造上的生效与回退：有映射按映射拼选择器，无映射行为逐字不变。
 */
class LabelSelectorMappingTest {

    @Test
    void prometheusSelectorUsesMappingWhenPresentAndStaysLegacyOtherwise() {
        PrometheusConnectorAdapter adapter = new PrometheusConnectorAdapter();
        Query.QueryRequest request = new Query.QueryRequest("order-service", "up",
                List.of(), null, null, null, null, null);
        ConnectorContext noMapping = ConnectorContext.fromJson(1L, 1L, "Prometheus 指标",
                "prometheus", "{\"baseUrl\":\"http://x\"}");
        assertEquals("up{service=\"order-service\"}", adapter.buildPromQl(request, noMapping.labels()),
                "无映射时行为与变更前逐字一致");

        ConnectorContext mapped = ConnectorContext.fromJson(1L, 1L, "Prometheus 指标", "prometheus",
                "{\"baseUrl\":\"http://x\"}", Map.of("app", "order", "namespace", "prod"));
        String promql = adapter.buildPromQl(request, mapped.labels());
        assertTrue(promql.contains("app=\"order\""), promql);
        assertTrue(promql.contains("namespace=\"prod\""), promql);
        assertFalse(promql.contains("service="), "有映射时不再使用默认 service 标签");
        // describeQuery 反映换算后的选择器且不含配置值
        String described = adapter.describeQuery(request, mapped);
        assertTrue(described.contains("app=\"order\""), described);
        assertFalse(described.contains("http://x"), described);
    }

    @Test
    void prometheusEscapesLabelValues() {
        PrometheusConnectorAdapter adapter = new PrometheusConnectorAdapter();
        Query.QueryRequest request = new Query.QueryRequest("order-service", "up",
                List.of(), null, null, null, null, null);
        ConnectorContext mapped = ConnectorContext.fromJson(1L, 1L, "Prometheus 指标", "prometheus",
                "{}", Map.of("path", "a\\b\"c"));
        String promql = adapter.buildPromQl(request, mapped.labels());
        assertTrue(promql.contains("\\\\"), promql);
        assertTrue(promql.contains("\\\""), promql);
    }

    @Test
    void lokiSelectorUsesMappingWhenPresentAndStaysLegacyOtherwise() {
        Query.QueryRequest request = new Query.QueryRequest("order-service", null,
                List.of("error"), null, null, 10, null, null);
        String legacy = LokiConnectorAdapter.buildLogQl("order-service", request.keywords(),
                "service", "", Map.of());
        assertTrue(legacy.contains("service=\"order-service\""), legacy);

        String mapped = LokiConnectorAdapter.buildLogQl("order-service", request.keywords(),
                "service", "", Map.of("namespace", "prod", "app", "order"));
        assertTrue(mapped.contains("namespace=\"prod\""), mapped);
        assertTrue(mapped.contains("app=\"order\""), mapped);
        assertFalse(mapped.contains("service=\"order-service\""), "有映射时不再使用默认服务标签");
        // 关键字过滤仍在
        assertTrue(mapped.contains("|~"), mapped);
    }

    @Test
    void illegalLabelKeyIsRejectedBySelectorBuilders() {
        assertThrows(IllegalArgumentException.class, () -> LokiConnectorAdapter.buildLogQl(
                "order-service", List.of(), "service", "", Map.of("bad key", "v")));
        assertThrows(IllegalArgumentException.class, () -> new PrometheusConnectorAdapter()
                .buildPromQl(new Query.QueryRequest("order-service", "up", List.of(), null, null, null, null, null),
                        Map.of("bad key", "v")));
    }

    @Test
    void contextLabelsAreImmutableAndBlankValuesDropped() {
        ConnectorContext ctx = ConnectorContext.fromJson(1L, 1L, "n", "prometheus", "{}",
                Map.of("app", "order", "blank", "  "));
        assertEquals(Map.of("app", "order"), ctx.labels());
        assertTrue(ctx.hasLabels());
        assertThrows(UnsupportedOperationException.class, () -> ctx.labels().put("x", "y"));
        assertFalse(ConnectorContext.fromJson(1L, 1L, "n", "prometheus", "{}").hasLabels());
    }
}
