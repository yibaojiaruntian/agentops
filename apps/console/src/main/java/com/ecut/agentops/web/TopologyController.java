package com.ecut.agentops.web;

import com.ecut.agentops.service.ManagedTopologyService;
import com.ecut.agentops.auth.RequireRole;
import com.ecut.agentops.service.TopologyCandidateService;
import com.ecut.agentops.service.TopologySyncService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.List;

/**
 * 受管服务拓扑管理接口：当前视图、人工保存、历史版本、服务器部署同步与回滚。
 */
@RestController
@RequestMapping("/api/topology")
public class TopologyController {

    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final ManagedTopologyService managedTopologyService;
    private final TopologySyncService syncService;
    private final TopologyCandidateService candidateService;

    public TopologyController(ManagedTopologyService managedTopologyService, TopologySyncService syncService,
                              TopologyCandidateService candidateService) {
        this.managedTopologyService = managedTopologyService;
        this.syncService = syncService;
        this.candidateService = candidateService;
    }

    /** 当前拓扑与同步状态。 */
    public record CurrentView(ManagedTopologyService.VersionView version,
                              TopologySyncService.SyncStateView sync) {
    }

    /** 人工保存请求体。 */
    public record SaveRequest(List<ManagedTopologyService.NodeInput> nodes,
                              List<ManagedTopologyService.EdgeInput> edges,
                              String note, String effectiveFrom) {
    }

    /** 导入外部候选请求体。 */
    public record CandidateImportRequest(String source, String note,
                                         List<TopologyCandidateService.CandidateNodeInput> nodes,
                                         List<TopologyCandidateService.CandidateEdgeInput> edges) {
    }

    /** 确认应用候选请求体（字段均可选，缺省按默认开关全接受且不排除）。 */
    public record CandidateConfirmRequest(Boolean applyAddedNodes, Boolean applyReactivatedNodes,
                                          Boolean applyDeactivatedNodes, Boolean applyChangedNodes,
                                          Boolean applyAddedEdges, List<String> excludeNodes,
                                          List<String> excludeEdges, String note) {
    }

    @GetMapping("/current")
    public ApiResponse<CurrentView> current() {
        return ApiResponse.ok(new CurrentView(managedTopologyService.currentView(), syncService.state()));
    }

    @RequireRole({"admin", "editor"})
    @PutMapping("/current")
    public ApiResponse<CurrentView> save(@RequestBody(required = false) SaveRequest req) {
        if (req == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        managedTopologyService.saveManual(new ManagedTopologyService.SaveCommand(
                req.nodes(), req.edges(), req.note(), parseEffectiveFrom(req.effectiveFrom())));
        return current();
    }

    @GetMapping("/versions")
    public ApiResponse<List<ManagedTopologyService.VersionView>> versions() {
        return ApiResponse.ok(managedTopologyService.listVersions());
    }

    @RequireRole({"admin", "editor"})
    @PostMapping("/sync")
    public ApiResponse<TopologySyncService.SyncResult> sync() {
        return ApiResponse.ok(syncService.synchronize());
    }

    @RequireRole({"admin"})
    @PostMapping("/versions/{id}/rollback")
    public ApiResponse<CurrentView> rollback(@PathVariable Long id) {
        managedTopologyService.rollback(id);
        return current();
    }

    /* ---------- 外部候选拓扑：导入 → 差异 → 确认/丢弃 ---------- */

    /** 导入外部候选（admin/editor），返回候选与与当前版本的差异。 */
    @RequireRole({"admin", "editor"})
    @PostMapping("/candidates")
    public ApiResponse<TopologyCandidateService.CandidateView> importCandidate(
            @RequestBody(required = false) CandidateImportRequest req) {
        if (req == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        return ApiResponse.ok(candidateService.importCandidate(
                new TopologyCandidateService.ImportCommand(req.source(), req.note(), req.nodes(), req.edges())));
    }

    /** 候选列表（可按 status=pending/applied/discarded 过滤）。 */
    @GetMapping("/candidates")
    public ApiResponse<List<TopologyCandidateService.CandidateView>> candidates(
            @RequestParam(value = "status", required = false) String status) {
        return ApiResponse.ok(candidateService.list(status));
    }

    /** 候选详情（差异按当前最新版本重算）。 */
    @GetMapping("/candidates/{id}")
    public ApiResponse<TopologyCandidateService.CandidateView> candidate(@PathVariable Long id) {
        return ApiResponse.ok(candidateService.detail(id));
    }

    /** 确认应用候选：生成 candidate 新版本并记录候选状态。 */
    @RequireRole({"admin", "editor"})
    @PostMapping("/candidates/{id}/confirm")
    public ApiResponse<TopologyCandidateService.ConfirmResult> confirmCandidate(
            @PathVariable Long id, @RequestBody(required = false) CandidateConfirmRequest req) {
        TopologyCandidateService.ConfirmCommand cmd = req == null
                ? new TopologyCandidateService.ConfirmCommand(null, null, null, null, null,
                        List.of(), List.of(), null)
                : new TopologyCandidateService.ConfirmCommand(req.applyAddedNodes(), req.applyReactivatedNodes(),
                        req.applyDeactivatedNodes(), req.applyChangedNodes(), req.applyAddedEdges(),
                        req.excludeNodes(), req.excludeEdges(), req.note());
        return ApiResponse.ok(candidateService.confirm(id, cmd));
    }

    /** 丢弃候选（仅待确认状态可丢弃）。 */
    @RequireRole({"admin", "editor"})
    @PostMapping("/candidates/{id}/discard")
    public ApiResponse<TopologyCandidateService.CandidateView> discardCandidate(@PathVariable Long id) {
        return ApiResponse.ok(candidateService.discard(id));
    }

    private static LocalDateTime parseEffectiveFrom(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String value = raw.trim();
        try {
            return LocalDateTime.parse(value, FMT);
        } catch (DateTimeParseException ignored) {
            // 继续尝试 ISO 格式
        }
        try {
            return LocalDateTime.parse(value, DateTimeFormatter.ISO_LOCAL_DATE_TIME);
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("生效时间格式不合法（支持 yyyy-MM-dd HH:mm:ss 或 ISO）: " + raw);
        }
    }
}
