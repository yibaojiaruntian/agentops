package com.ecut.agentops.service;

import com.ecut.agentops.mapper.DiagnosisReportMapper;
import com.ecut.agentops.model.DiagnosisReport;
import com.ecut.agentops.model.Incident;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 事故取证视图：服务拓扑。
 *
 * <p>拓扑来自真实调用链重建（traces.json）；节点健康状态按"根因 / 直接下游受影响 / 有告警的嫌疑 / 其他健康"标注。
 */
@Service
public class TopologyService {

    /** 节点状态。 */
    public static final String STATUS_ROOT = "root";
    public static final String STATUS_AFFECTED = "affected";
    public static final String STATUS_SUSPECT = "suspect";
    public static final String STATUS_HEALTHY = "healthy";

    private final TraceTopologyService topologyService;
    private final SampleResolver sampleResolver;
    private final DiagnosisReportMapper reportMapper;
    private final IncidentService incidentService;

    public TopologyService(TraceTopologyService topologyService,
                           SampleResolver sampleResolver,
                           DiagnosisReportMapper reportMapper,
                           IncidentService incidentService) {
        this.topologyService = topologyService;
        this.sampleResolver = sampleResolver;
        this.reportMapper = reportMapper;
        this.incidentService = incidentService;
    }

    /** 拓扑节点视图。 */
    public record TopologyNode(String service, String status, long spanCount, double selfDurationMs) {
    }

    /** 拓扑边视图。 */
    public record TopologyEdge(String from, String to, long callCount, double totalDurationMs, double avgDurationMs) {
    }

    /** 拓扑视图。 */
    public record TopologyView(boolean available, String sampleDir, String root,
                               List<TopologyNode> nodes, List<TopologyEdge> edges,
                               int traceCount, int spanCount, String error) {
    }

    /** 计算某事故的服务拓扑。 */
    @Transactional(readOnly = true)
    public TopologyView of(Incident incident, Set<String> alertedServices) {
        DiagnosisReport report = reportMapper.selectLatestByIncident(incident.getId());
        String root = report == null ? null : report.getRootCauseService();

        SampleResolver.Resolution resolution = sampleResolver.resolve(incident);
        if (!resolution.found()) {
            return new TopologyView(false, null, root, List.of(), List.of(), 0, 0, resolution.reason());
        }
        Path tracesFile = resolution.sampleDir().resolve("traces.json");
        TraceTopologyService.Topology topology = topologyService.rebuild(tracesFile);
        if (topology == null) {
            return new TopologyView(false, resolution.sampleName(), root, List.of(), List.of(), 0, 0,
                    "调用链样本解析失败或格式不正确: " + tracesFile);
        }

        Set<String> downstream = new LinkedHashSet<>();
        for (TraceTopologyService.Edge edge : topology.edges()) {
            if (edge.from().equals(root)) {
                downstream.add(edge.to());
            }
        }

        List<TopologyNode> nodes = new ArrayList<>();
        for (TraceTopologyService.Node node : topology.nodes()) {
            nodes.add(new TopologyNode(node.service(),
                    statusOf(node.service(), root, downstream, alertedServices),
                    node.spanCount(), node.selfDurationMs()));
        }
        List<TopologyEdge> edges = new ArrayList<>();
        for (TraceTopologyService.Edge edge : topology.edges()) {
            edges.add(new TopologyEdge(edge.from(), edge.to(), edge.callCount(),
                    edge.totalDurationMs(), edge.avgDurationMs()));
        }
        return new TopologyView(true, resolution.sampleName(), root, nodes, edges,
                topology.traceCount(), topology.spanCount(), null);
    }

    /** 节点状态判定。 */
    private String statusOf(String service, String root, Set<String> downstream, Set<String> alerted) {
        if (root != null && service.equals(root)) {
            return STATUS_ROOT;
        }
        if (downstream.contains(service)) {
            return STATUS_AFFECTED;
        }
        if (alerted != null && alerted.contains(service)) {
            return STATUS_SUSPECT;
        }
        return STATUS_HEALTHY;
    }
}
