package com.ecut.agentops.web;

import com.ecut.agentops.model.Alert;
import com.ecut.agentops.model.AlertClusterRow;
import com.ecut.agentops.model.Incident;
import com.ecut.agentops.service.AlertFunnelService;
import com.ecut.agentops.service.DiagnosisArtifactService;
import com.ecut.agentops.service.IncidentService;
import com.ecut.agentops.service.TopologyService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 诊断产物与取证视图接口（规格 7.2 报告 / 步骤 / 证据 + M2.5 的拓扑与漏斗）。
 */
@RestController
@RequestMapping("/api")
public class ReportController {

    private final DiagnosisArtifactService artifactService;
    private final TopologyService topologyService;
    private final AlertFunnelService funnelService;
    private final IncidentService incidentService;

    public ReportController(DiagnosisArtifactService artifactService,
                             TopologyService topologyService,
                             AlertFunnelService funnelService,
                             IncidentService incidentService) {
        this.artifactService = artifactService;
        this.topologyService = topologyService;
        this.funnelService = funnelService;
        this.incidentService = incidentService;
    }

    /** 最新诊断报告；无报告时返回 null。 */
    @GetMapping("/incidents/{id}/report")
    public ApiResponse<DiagnosisArtifactService.ReportView> report(@PathVariable Long id) {
        return ApiResponse.ok(artifactService.latestReport(id));
    }

    /** 调查步骤时间线。 */
    @GetMapping("/incidents/{id}/steps")
    public ApiResponse<List<DiagnosisArtifactService.StepView>> steps(@PathVariable Long id) {
        return ApiResponse.ok(artifactService.steps(id));
    }

    /** 证据账本：支持性证据 + 排除项 + 未获取项（扁平整列表，每条带 supports 立场）。 */
    @GetMapping("/incidents/{id}/evidence")
    public ApiResponse<List<DiagnosisArtifactService.EvidenceView>> evidence(@PathVariable Long id) {
        return ApiResponse.ok(artifactService.ledger(id));
    }

    /** 服务拓扑（真实调用链重建）。 */
    @GetMapping("/incidents/{id}/topology")
    public ApiResponse<TopologyService.TopologyView> topology(@PathVariable Long id) {
        Incident incident = incidentService.require(id);
        Set<String> alerted = new LinkedHashSet<>();
        for (AlertClusterRow row : funnelService.clusterAlerts(incident)) {
            if (row.getServiceName() != null) {
                alerted.add(row.getServiceName());
            }
        }
        return ApiResponse.ok(topologyService.of(incident, alerted));
    }

    /** 告警漏斗（同簇告警的次生剥离与候选归并）。 */
    @GetMapping("/incidents/{id}/funnel")
    public ApiResponse<AlertFunnelService.FunnelView> funnel(@PathVariable Long id) {
        Incident incident = incidentService.require(id);
        return ApiResponse.ok(funnelService.build(incident));
    }
}
