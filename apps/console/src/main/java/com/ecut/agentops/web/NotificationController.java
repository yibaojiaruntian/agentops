package com.ecut.agentops.web;

import com.ecut.agentops.service.NotificationService;
import com.ecut.agentops.web.dto.Dto;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** 通知记录查询接口（规格 7.2）。 */
@RestController
@RequestMapping("/api")
public class NotificationController {

    private final NotificationService notificationService;

    public NotificationController(NotificationService notificationService) {
        this.notificationService = notificationService;
    }

    @GetMapping("/notifications")
    public ApiResponse<Map<String, Object>> list(@RequestParam(required = false) Long incidentId) {
        List<Dto.NotificationView> notifications = notificationService.list(incidentId);
        return ApiResponse.ok(Map.of("notifications", notifications));
    }
}
