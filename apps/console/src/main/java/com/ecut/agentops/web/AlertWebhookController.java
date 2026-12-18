package com.ecut.agentops.web;

import com.ecut.agentops.service.AlertPayloadParser;
import com.ecut.agentops.service.AlertService;
import com.ecut.agentops.web.dto.Dto;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** 告警接入接口。 */
@RestController
@RequestMapping("/api")
public class AlertWebhookController {

    private final AlertService alertService;
    private final ObjectMapper objectMapper;

    public AlertWebhookController(AlertService alertService, ObjectMapper objectMapper) {
        this.alertService = alertService;
        this.objectMapper = objectMapper;
    }

    /** 接收外部告警（Alertmanager 聚合或扁平格式）。 */
    @PostMapping(value = "/webhook/alertmanager", consumes = MediaType.ALL_VALUE)
    public ApiResponse<Dto.AlertIngestView> receive(@RequestBody Map<String, Object> payload) {
        String rawJson;
        try {
            rawJson = objectMapper.writeValueAsString(payload);
        } catch (Exception e) {
            rawJson = String.valueOf(payload);
        }
        List<AlertPayloadParser.NormalizedAlert> normalized =
                AlertPayloadParser.parse(payload, rawJson, "alertmanager");
        Dto.AlertIngestView last = null;
        for (AlertPayloadParser.NormalizedAlert n : normalized) {
            last = alertService.ingest(n);
        }
        return ApiResponse.ok(last);
    }

    /** 按事故查询原始告警；不存在事故返回空列表。 */
    @GetMapping("/alerts")
    public ApiResponse<Map<String, Object>> list(@RequestParam(required = false) Long incidentId) {
        List<Dto.AlertView> alerts = alertService.listByIncident(incidentId);
        return ApiResponse.ok(Map.of("alerts", alerts));
    }
}
