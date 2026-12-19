package com.ecut.agentops.service;

import com.ecut.agentops.mapper.DiagnosisReportMapper;
import com.ecut.agentops.model.DiagnosisReport;
import com.ecut.agentops.model.Incident;
import com.ecut.agentops.model.TopologyVersion;
import com.ecut.agentops.web.dto.Dto;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 事故取证视图：服务拓扑。
 *
 * <p>拓扑来自控制面持久化的受管拓扑版本（按事故开始时间选择生效版本）；
 * 节点健康状态按“根因 / 直接下游受影响 / 有告警的嫌疑 / 其他健康”实时叠加。
 * 样本调用链不再作为拓扑可用性的先决条件。
 */
@Service
public class TopologyService {

    /** 节点状态。 */
    public static final String STATUS_ROOT = "root";
    public static final String STATUS_AFFECTED = "affected";
    public static final String STATUS_SUSPECT = "suspect";
    public static final String STATUS_HEALTHY = "healthy";

    /** 无任何拓扑版本时的不可用原因。 */
    public static final String UNAVAILABLE_NO_TOPOLOGY =
            "尚未配置服务拓扑，请在服务拓扑页维护或同步服务器部署";

    private final ManagedTopologyService managedTopologyService;
    private final DiagnosisReportMapper reportMapper;

    public TopologyService(ManagedTopologyService managedTopologyService,
                           DiagnosisReportMapper reportMapper) {
        this.managedTopologyService = managedTopologyService;
        this.reportMapper = reportMapper;
    }

    /** 拓扑节点视图（spanCount/selfDurationMs 保留字段但受管拓扑下恒为 0）。 */
    public record TopologyNode(String service, String status, long spanCount, double selfDurationMs,
                               String displayName, String kind, boolean active) {
        public TopologyNode(String service, String status, long spanCount, double selfDurationMs) {
            this(service, status, spanCount, selfDurationMs, null, null, true);
        }
    }

    /** 拓扑边视图（调用统计字段在受管拓扑下恒为 0，来源标记区分 seed/manual/trace）。 */
    public record TopologyEdge(String from, String to, long callCount, double totalDurationMs,
                               double avgDurationMs, String source) {
        public TopologyEdge(String from, String to, long callCount, double totalDurationMs, double avgDurationMs) {
            this(from, to, callCount, totalDurationMs, avgDurationMs, null);
        }
    }

    /** 拓扑视图：携带生效版本号、来源与生效时间。 */
    public record TopologyView(boolean available, String sampleDir, String root,
                               List<TopologyNode> nodes, List<TopologyEdge> edges,
                               int traceCount, int spanCount, String error,
                               Integer versionNo, String versionSource, String effectiveFrom) {
        public TopologyView(boolean available, String sampleDir, String root,
                            List<TopologyNode> nodes, List<TopologyEdge> edges,
                            int traceCount, int spanCount, String error) {
            this(available, sampleDir, root, nodes, edges, traceCount, spanCount, error, null, null, null);
        }
    }

    /** 计算某事故的服务拓扑（受管拓扑版本 + 诊断/告警叠加）。 */
    @Transactional(readOnly = true)
    public TopologyView of(Incident incident, Set<String> alertedServices) {
        DiagnosisReport report = reportMapper.selectLatestByIncident(incident.getId());
        String root = report == null ? null : report.getRootCauseService();

        ManagedTopologyService.TopologySnapshot snapshot = managedTopologyService.resolveForIncident(incident);
        if (snapshot == null) {
            return new TopologyView(false, null, root, List.of(), List.of(), 0, 0, UNAVAILABLE_NO_TOPOLOGY);
        }
        TopologyVersion version = snapshot.version();

        List<com.ecut.agentops.model.TopologyNode> activeNodes = new ArrayList<>();
        Set<String> activeNames = new LinkedHashSet<>();
        for (com.ecut.agentops.model.TopologyNode node : snapshot.nodes()) {
            if (node.isActive()) {
                activeNodes.add(node);
                activeNames.add(node.getServiceName());
            }
        }
        List<com.ecut.agentops.model.TopologyEdge> activeEdges = new ArrayList<>();
        Set<String> downstream = new LinkedHashSet<>();
        for (com.ecut.agentops.model.TopologyEdge edge : snapshot.edges()) {
            if (!activeNames.contains(edge.getFromService()) || !activeNames.contains(edge.getToService())) {
                continue;
            }
            activeEdges.add(edge);
            if (root != null && edge.getFromService().equals(root)) {
                downstream.add(edge.getToService());
            }
        }

        List<TopologyNode> nodes = new ArrayList<>();
        for (com.ecut.agentops.model.TopologyNode node : activeNodes) {
            nodes.add(new TopologyNode(node.getServiceName(),
                    statusOf(node.getServiceName(), root, downstream, alertedServices),
                    0L, 0.0, node.getDisplayName(), node.getKind(), true));
        }
        List<TopologyEdge> edges = new ArrayList<>();
        for (com.ecut.agentops.model.TopologyEdge edge : activeEdges) {
            edges.add(new TopologyEdge(edge.getFromService(), edge.getToService(),
                    0L, 0.0, 0.0, edge.getSource()));
        }
        return new TopologyView(true, null, root, nodes, edges, 0, 0, null,
                version == null ? null : version.getVersionNo(),
                version == null ? null : version.getSource(),
                version == null ? null : Dto.fmt(version.getEffectiveFrom()));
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
