package com.ecut.agentops.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 调用链重建：从真实 traces.json 还原服务依赖边、节点自耗时与调用统计。
 *
 * <p>取代 M2 的 Mock 骨架。口径与实验床 trace_rebuild.py / context_builder.py 一致：
 * 自耗时 = span 总耗时 - 直接子 span 耗时之和；只有 span 及其子 span 耗时都存在时才可计算。
 */
@Service
public class TraceTopologyService {

    private final ObjectMapper mapper = new ObjectMapper();

    /** 服务依赖边。 */
    public record Edge(String from, String to, long callCount, double totalDurationMs, double avgDurationMs) {
    }

    /** 服务节点统计。 */
    public record Node(String service, long spanCount, double selfDurationMs, boolean hasError) {
    }

    /** 重建结果：节点 + 边 + 参与的 trace 数。 */
    public record Topology(List<Node> nodes, List<Edge> edges, int traceCount, int spanCount) {
    }

    /**
     * 从 traces.json 重建拓扑。
     *
     * @param tracesFile traces.json 文件路径
     * @return 拓扑；文件不存在或解析失败时返回 null
     */
    public Topology rebuild(Path tracesFile) {
        if (tracesFile == null || !Files.isRegularFile(tracesFile)) {
            return null;
        }
        JsonNode root;
        try {
            root = mapper.readTree(Files.readString(tracesFile));
        } catch (IOException e) {
            return null;
        }
        JsonNode traces = root.path("traces");
        if (!traces.isObject() && !traces.isArray()) {
            return null;
        }

        // 服务 -> span 数 / 可计算自耗时合计 / 是否出现错误
        Map<String, Long> spanCounts = new LinkedHashMap<>();
        Map<String, Double> selfTotals = new LinkedHashMap<>();
        Set<String> errorServices = new LinkedHashSet<>();
        // 边 -> [调用次数] 与 边 -> 子 span 耗时合计
        Map<String, long[]> edgeCalls = new LinkedHashMap<>();
        Map<String, Double> edgeDurations = new LinkedHashMap<>();
        int traceCount = 0;
        int spanCount = 0;

        for (JsonNode trace : iterable(traces)) {
            traceCount++;
            JsonNode spans = trace.path("spans");
            for (JsonNode span : iterable(spans)) {
                spanCount += collectSpan(span, spanCounts, selfTotals, errorServices, edgeCalls, edgeDurations);
            }
        }

        List<Node> nodes = new ArrayList<>();
        for (Map.Entry<String, Long> e : spanCounts.entrySet()) {
            nodes.add(new Node(e.getKey(), e.getValue(),
                    round(selfTotals.getOrDefault(e.getKey(), 0.0)),
                    errorServices.contains(e.getKey())));
        }
        nodes.sort(Comparator.comparingLong(Node::spanCount).reversed()
                .thenComparing(Node::service));

        List<Edge> edges = new ArrayList<>();
        for (Map.Entry<String, long[]> e : edgeCalls.entrySet()) {
            long calls = e.getValue()[0];
            double total = edgeDurations.getOrDefault(e.getKey(), 0.0);
            int sep = e.getKey().indexOf("->");
            edges.add(new Edge(e.getKey().substring(0, sep), e.getKey().substring(sep + 2),
                    calls, round(total), round(calls == 0 ? 0 : total / calls)));
        }
        edges.sort(Comparator.comparingLong(Edge::callCount).reversed()
                .thenComparing(Edge::from).thenComparing(Edge::to));

        return new Topology(nodes, edges, traceCount, spanCount);
    }

    /**
     * 递归收集一个 span 及其子 span，返回该子树包含的 span 数。
     */
    private int collectSpan(JsonNode span,
                            Map<String, Long> spanCounts,
                            Map<String, Double> selfTotals,
                            Set<String> errorServices,
                            Map<String, long[]> edgeCalls,
                            Map<String, Double> edgeDurations) {
        String service = span.path("service").asText("");
        if (service.isBlank()) {
            return 0;
        }
        int count = 1;
        spanCounts.merge(service, 1L, Long::sum);
        if (!span.path("errorType").asText("").isBlank()) {
            errorServices.add(service);
        }

        List<JsonNode> childList = iterable(span.path("children"));
        // 自耗时 = 总耗时 - 直接子 span 耗时之和；子 span 耗时缺失则不可计算
        Double self = null;
        if (span.hasNonNull("durationMs")) {
            double childSum = 0;
            boolean allPresent = true;
            for (JsonNode child : childList) {
                if (!child.hasNonNull("durationMs")) {
                    allPresent = false;
                    break;
                }
                childSum += child.get("durationMs").asDouble();
            }
            if (allPresent) {
                self = span.get("durationMs").asDouble() - childSum;
            }
        }
        if (self != null && self >= 0) {
            selfTotals.merge(service, self, Double::sum);
        }

        // 边：父 span 服务 -> 子 span 服务
        for (JsonNode child : childList) {
            String childService = child.path("service").asText("");
            if (childService.isBlank() || childService.equals(service)) {
                continue;
            }
            String key = service + "->" + childService;
            edgeCalls.computeIfAbsent(key, k -> new long[]{0})[0]++;
            if (child.hasNonNull("durationMs")) {
                edgeDurations.merge(key, child.get("durationMs").asDouble(), Double::sum);
            }
            count += collectSpan(child, spanCounts, selfTotals, errorServices, edgeCalls, edgeDurations);
        }
        return count;
    }

    /** Jackson 的 ObjectNode / ArrayNode 统一遍历。 */
    private List<JsonNode> iterable(JsonNode node) {
        List<JsonNode> out = new ArrayList<>();
        if (node == null || node.isMissingNode() || node.isNull()) {
            return out;
        }
        if (node.isArray()) {
            node.forEach(out::add);
        } else if (node.isObject()) {
            node.elements().forEachRemaining(out::add);
        }
        return out;
    }

    private static double round(double v) {
        return Math.round(v * 100.0) / 100.0;
    }
}
