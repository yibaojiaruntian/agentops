package com.ecut.agentops.service;

import com.ecut.agentops.mapper.AlertMapper;
import com.ecut.agentops.mapper.DiagnosisReportMapper;
import com.ecut.agentops.model.AlertClusterRow;
import com.ecut.agentops.model.DiagnosisReport;
import com.ecut.agentops.model.Incident;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 告警漏斗：把同簇告警划分为根因候选、次生剥离与待核查三档。
 *
 * <p>判据沿用旧原型已验证的口径：
 * <ul>
 *   <li>同簇 = 事件窗口前后 5 分钟内的告警；</li>
 *   <li>调用链上位于根因服务<strong>直接下游</strong>的告警判为次生剥离；</li>
 *   <li>根因服务的告警归入根因候选（同服务合并计为 1 个候选服务）；</li>
 *   <li>其余为待核查；</li>
 *   <li>数量守恒：原始 = 剥离 + 候选 + 待核查。</li>
 * </ul>
 * 没有诊断报告时不做剥离，全部归入待核查。
 */
@Service
public class AlertFunnelService {

    /** 同簇时间窗（分钟）。 */
    public static final int CLUSTER_MINUTES = 5;

    /** 判定档位。 */
    public static final String DECISION_CANDIDATE = "candidate";
    public static final String DECISION_STRIPPED = "stripped";
    public static final String DECISION_PENDING = "pending";

    private final AlertMapper alertMapper;
    private final DiagnosisReportMapper reportMapper;
    private final TraceTopologyService topologyService;
    private final SampleResolver sampleResolver;

    public AlertFunnelService(AlertMapper alertMapper,
                               DiagnosisReportMapper reportMapper,
                               TraceTopologyService topologyService,
                               SampleResolver sampleResolver) {
        this.alertMapper = alertMapper;
        this.reportMapper = reportMapper;
        this.topologyService = topologyService;
        this.sampleResolver = sampleResolver;
    }

    /** 漏斗中的单条告警。 */
    public record FunnelItem(Long id, Long incidentId, String service, String metric,
                              Double value, Double threshold, String status, String receivedAt,
                              String decision, String reason) {
    }

    /** 各级数量。 */
    public record FunnelStages(int raw, int stripped, int candidate, int candidateServices, int pending) {
    }

    /** 漏斗结果。 */
    public record FunnelView(FunnelStages stages, List<FunnelItem> items, boolean conserved) {
    }

    /**
     * 计算某事故的告警漏斗。
     *
     * @param incident 事故
     */
    @Transactional(readOnly = true)
    public FunnelView build(Incident incident) {
        List<AlertClusterRow> alerts = clusterAlerts(incident);
        DiagnosisReport report = reportMapper.selectLatestByIncident(incident.getId());
        String root = report == null ? null : report.getRootCauseService();

        if (root == null || root.isBlank()) {
            // 未执行诊断：只统计原始告警，不做剥离与候选判定
            List<FunnelItem> items = new ArrayList<>();
            for (AlertClusterRow a : alerts) {
                items.add(toItem(a, DECISION_PENDING, "尚未执行诊断，无法判定次生告警"));
            }
            int raw = items.size();
            return new FunnelView(new FunnelStages(raw, 0, 0, 0, raw), items, true);
        }

        Set<String> downstream = downstreamServices(incident, root);

        List<FunnelItem> items = new ArrayList<>();
        for (AlertClusterRow a : alerts) {
            String service = a.getServiceName();
            if (service != null && service.equals(root)) {
                items.add(toItem(a, DECISION_CANDIDATE,
                        "与诊断根因服务一致（该服务告警合并计为 1 个候选）"));
            } else if (downstream.contains(service)) {
                items.add(toItem(a, DECISION_STRIPPED, "调用链上位于根因服务下游，判为次生告警"));
            } else {
                items.add(toItem(a, DECISION_PENDING, "不在根因服务及其下游，待核查"));
            }
        }
        int stripped = count(items, DECISION_STRIPPED);
        int candidate = count(items, DECISION_CANDIDATE);
        int pending = count(items, DECISION_PENDING);
        Set<String> candidateServices = new LinkedHashSet<>();
        for (FunnelItem item : items) {
            if (DECISION_CANDIDATE.equals(item.decision()) && item.service() != null) {
                candidateServices.add(item.service());
            }
        }
        int raw = items.size();
        boolean conserved = raw == stripped + candidate + pending;
        return new FunnelView(
                new FunnelStages(raw, stripped, candidate, candidateServices.size(), pending),
                items, conserved);
    }

    /** 取事故的同簇告警：事件窗口前后 CLUSTER_MINUTES 分钟。 */
    @Transactional(readOnly = true)
    public List<AlertClusterRow> clusterAlerts(Incident incident) {
        LocalDateTime anchor = incident.getStartedAt();
        if (anchor == null) {
            return List.of();
        }
        return alertMapper.selectCluster(
                anchor.minusMinutes(CLUSTER_MINUTES),
                anchor.plusMinutes(CLUSTER_MINUTES));
    }

    /** 根因服务的直接下游服务集合（来自真实调用链重建）。 */
    private Set<String> downstreamServices(Incident incident, String root) {
        Set<String> out = new LinkedHashSet<>();
        SampleResolver.Resolution resolution = sampleResolver.resolve(incident);
        if (!resolution.found()) {
            return out;
        }
        TraceTopologyService.Topology topology = topologyService.rebuild(
                resolution.sampleDir().resolve("traces.json"));
        if (topology == null) {
            return out;
        }
        for (TraceTopologyService.Edge edge : topology.edges()) {
            if (edge.from().equals(root)) {
                out.add(edge.to());
            }
        }
        return out;
    }

    private int count(List<FunnelItem> items, String decision) {
        int n = 0;
        for (FunnelItem item : items) {
            if (decision.equals(item.decision())) {
                n++;
            }
        }
        return n;
    }

    private FunnelItem toItem(AlertClusterRow a, String decision, String reason) {
        Double value = null;
        Double threshold = null;
        String metric = null;
        // 原始 payload 里的指标名与数值用于漏斗展示；解析失败时留空，不影响判定
        String payload = a.getRawPayload();
        if (payload != null && payload.contains("p95_ms")) {
            metric = "p95_ms";
            value = extractNumber(payload, "value");
            threshold = extractNumber(payload, "threshold");
        }
        return new FunnelItem(a.getId(), a.getIncidentId(), a.getServiceName(),
                metric != null ? metric : a.getAlertName(),
                value, threshold, a.getStatus(),
                com.ecut.agentops.web.dto.Dto.fmt(a.getReceivedAt()),
                decision, reason);
    }

    /** 从 JSON 文本中取出字段的数值。 */
    private Double extractNumber(String json, String field) {
        int idx = json.indexOf("\"" + field + "\"");
        if (idx < 0) {
            return null;
        }
        int colon = json.indexOf(':', idx);
        if (colon < 0) {
            return null;
        }
        int end = colon + 1;
        while (end < json.length() && Character.isWhitespace(json.charAt(end))) {
            end++;
        }
        int start = end;
        while (end < json.length()
                && (Character.isDigit(json.charAt(end)) || json.charAt(end) == '.'
                    || json.charAt(end) == '-' || json.charAt(end) == '+'
                    || json.charAt(end) == 'E' || json.charAt(end) == 'e')) {
            end++;
        }
        try {
            return Double.parseDouble(json.substring(start, end));
        } catch (Exception e) {
            return null;
        }
    }
}
