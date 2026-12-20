package com.ecut.agentops.web;

import com.ecut.agentops.service.ManagedTopologyService;
import com.ecut.agentops.auth.RequireRole;
import com.ecut.agentops.service.TopologySyncService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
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

    public TopologyController(ManagedTopologyService managedTopologyService, TopologySyncService syncService) {
        this.managedTopologyService = managedTopologyService;
        this.syncService = syncService;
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
