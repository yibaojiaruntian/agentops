package com.ecut.agentops.web;

import com.ecut.agentops.model.DiagnosisTask;
import com.ecut.agentops.auth.RequireRole;
import com.ecut.agentops.model.DiagnosisTaskStatus;
import com.ecut.agentops.service.IncidentService;
import com.ecut.agentops.web.dto.Dto;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 诊断任务接口。 */
@RestController
@RequestMapping("/api/diagnoses")
public class DiagnosisTaskController {

    private final IncidentService incidentService;

    public DiagnosisTaskController(IncidentService incidentService) {
        this.incidentService = incidentService;
    }

    public record TaskStatusRequest(String status) {
    }

    @RequireRole({"admin", "editor"})
    @PatchMapping("/{id}/status")
    public ApiResponse<Dto.TaskView> updateStatus(@PathVariable Long id, @RequestBody TaskStatusRequest req) {
        if (req == null || req.status() == null || !DiagnosisTaskStatus.isValid(req.status())) {
            throw new IllegalArgumentException("非法任务状态: " + (req == null ? null : req.status()));
        }
        DiagnosisTask task = incidentService.transitTask(id, DiagnosisTaskStatus.parse(req.status()));
        return ApiResponse.ok(Dto.TaskView.of(task));
    }
}
