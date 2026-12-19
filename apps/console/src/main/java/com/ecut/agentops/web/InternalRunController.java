package com.ecut.agentops.web;

import com.ecut.agentops.model.DiagnosisStep;
import com.ecut.agentops.service.DiagnosisRunService;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 内部回调接口（仅 Python 诊断引擎调用）：步骤回写与完成/失败通知。
 *
 * <p>令牌通过请求头 X-Internal-Token 传递；缺失或不匹配一律拒绝。
 */
@RestController
@RequestMapping("/api/internal/runs")
public class InternalRunController {

    private final DiagnosisRunService runService;

    public InternalRunController(DiagnosisRunService runService) {
        this.runService = runService;
    }

    @PostMapping("/{taskId}/steps")
    public ApiResponse<Map<String, Object>> addStep(@PathVariable Long taskId,
                                                    @RequestHeader(value = "X-Internal-Token", required = false) String token,
                                                    @RequestBody Map<String, Object> step) {
        DiagnosisStep saved = runService.recordStep(taskId, token, step);
        return ApiResponse.ok(Map.of("stepId", saved.getId(), "round", saved.getRound()));
    }

    @PostMapping("/{taskId}/complete")
    public ApiResponse<Map<String, Object>> complete(@PathVariable Long taskId,
                                                     @RequestHeader(value = "X-Internal-Token", required = false) String token,
                                                     @RequestBody Map<String, Object> body) {
        return ApiResponse.ok(runService.complete(taskId, token, body));
    }
}