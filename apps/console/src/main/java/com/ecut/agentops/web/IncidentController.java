package com.ecut.agentops.web;

import com.ecut.agentops.model.DiagnosisMethod;
import com.ecut.agentops.auth.RequireRole;
import com.ecut.agentops.model.Incident;
import com.ecut.agentops.model.IncidentSource;
import com.ecut.agentops.model.IncidentStatus;
import com.ecut.agentops.model.Severity;
import com.ecut.agentops.service.AlertFingerprint;
import com.ecut.agentops.service.DiagnosisRunService;
import com.ecut.agentops.service.IncidentService;
import com.ecut.agentops.web.dto.Dto;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.Map;

/** 事故域接口。 */
@RestController
@RequestMapping("/api")
public class IncidentController {

    private final IncidentService incidentService;
    private final DiagnosisRunService diagnosisRunService;

    public IncidentController(IncidentService incidentService,
                              DiagnosisRunService diagnosisRunService) {
        this.incidentService = incidentService;
        this.diagnosisRunService = diagnosisRunService;
    }

    /** 手动录入请求体。 */
    public record CreateIncidentRequest(
            String title,
            String severity,
            String urgency,
            String priority,
            String serviceName,
            String summary
    ) {
    }

    public record StatusRequest(String status) {
    }

    public record SummaryRequest(String summary, String rootCause, String nextSteps) {
    }

    public record CreateTaskRequest(String method) {
    }

    @GetMapping("/incidents")
    public ApiResponse<Dto.IncidentListView> list(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String service) {
        IncidentStatus st = null;
        if (status != null && !status.isBlank()) {
            if (!IncidentStatus.isValid(status)) {
                throw new IllegalArgumentException("非法状态参数: " + status);
            }
            st = IncidentStatus.parse(status);
        }
        return ApiResponse.ok(incidentService.listGrouped(st, service));
    }

    @GetMapping("/incidents/{id}")
    public ApiResponse<Dto.IncidentDetailView> detail(@PathVariable Long id) {
        return ApiResponse.ok(incidentService.detail(id));
    }

    /** 事故组：根因事故在前，症状事故在后；未成组时只返回自身。 */
    @GetMapping("/incidents/{id}/group")
    public ApiResponse<Dto.IncidentGroupView> group(@PathVariable Long id) {
        return ApiResponse.ok(incidentService.groupView(id));
    }

    /** 手动录入告警 / 事故（原型 09 表单）。 */
    @RequireRole({"admin", "editor"})
    @PostMapping("/incidents")
    public ApiResponse<Dto.IncidentView> create(@RequestBody CreateIncidentRequest req) {
        if (req == null || req.title() == null || req.title().isBlank()) {
            throw new IllegalArgumentException("标题不能为空");
        }
        if (req.serviceName() == null || req.serviceName().isBlank()) {
            throw new IllegalArgumentException("影响服务不能为空");
        }
        if (req.severity() == null || !Severity.isValid(req.severity())) {
            throw new IllegalArgumentException("严重等级非法: " + req.severity());
        }
        String fingerprint = AlertFingerprint.of(IncidentSource.manual.name(),
                req.title().trim(), req.serviceName().trim());
        Incident incident = incidentService.createOrReuse(
                req.title().trim(),
                Severity.parse(req.severity().toLowerCase()),
                req.urgency(),
                req.priority(),
                req.serviceName().trim(),
                IncidentSource.manual,
                fingerprint,
                LocalDateTime.now());
        if (req.summary() != null && !req.summary().isBlank()) {
            incident = incidentService.updateSummary(incident.getId(), req.summary(), null, null);
        }
        return ApiResponse.ok(Dto.IncidentView.of(incident));
    }

    @RequireRole({"admin", "editor"})
    @PatchMapping("/incidents/{id}/status")
    public ApiResponse<Dto.IncidentView> updateStatus(@PathVariable Long id, @RequestBody StatusRequest req) {
        if (req == null || req.status() == null || !IncidentStatus.isValid(req.status())) {
            throw new IllegalArgumentException("非法状态参数: " + (req == null ? null : req.status()));
        }
        Incident incident = incidentService.transit(id, IncidentStatus.parse(req.status()));
        return ApiResponse.ok(Dto.IncidentView.of(incident));
    }

    @RequireRole({"admin", "editor"})
    @PatchMapping("/incidents/{id}/summary")
    public ApiResponse<Dto.IncidentView> updateSummary(@PathVariable Long id, @RequestBody SummaryRequest req) {
        if (req == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        Incident incident = incidentService.updateSummary(id, req.summary(), req.rootCause(), req.nextSteps());
        return ApiResponse.ok(Dto.IncidentView.of(incident));
    }

    /**
     * 提交诊断：建任务并派发到 Python 诊断引擎（M3）。
     *
     * <p>Python 不可达时任务与事故置 FAILED 并记录错误；此时返回带 error 的任务视图，
     * 由调用方根据 status=FAILED 判断失败。
     */
    @RequireRole({"admin", "editor"})
    @PostMapping("/incidents/{id}/diagnoses")
    public ApiResponse<Dto.TaskView> createTask(@PathVariable Long id, @RequestBody(required = false) CreateTaskRequest req) {
        String method = req == null || req.method() == null ? "agent" : req.method();
        if (!DiagnosisMethod.isValid(method)) {
            throw new IllegalArgumentException("非法诊断方法: " + method);
        }
        DiagnosisRunService.DispatchOutcome outcome = diagnosisRunService.submit(
                id, DiagnosisMethod.parse(method.toLowerCase()));
        return ApiResponse.ok(Dto.TaskView.of(outcome.task()));
    }
}
