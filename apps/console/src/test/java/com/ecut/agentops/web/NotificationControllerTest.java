package com.ecut.agentops.web;

import com.ecut.agentops.service.NotificationService;
import com.ecut.agentops.web.dto.Dto;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.mockito.ArgumentMatchers.eq;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 通知记录接口层测试。 */
class NotificationControllerTest {

    private final NotificationService notificationService = Mockito.mock(NotificationService.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders
                .standaloneSetup(new NotificationController(notificationService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void listReturnsEnvelopeWithNotifications() throws Exception {
        Mockito.when(notificationService.list(eq(42L))).thenReturn(List.of(
                new Dto.NotificationView(1L, 42L, "mock", "mock", "Investigation Started",
                        "**告警标题**：HighCPU", "mock", "2026-12-16 13:21:17")));

        mvc.perform(get("/api/notifications").param("incidentId", "42"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.notifications.length()").value(1))
                .andExpect(jsonPath("$.data.notifications[0].channel").value("mock"))
                .andExpect(jsonPath("$.data.notifications[0].status").value("mock"))
                .andExpect(jsonPath("$.data.notifications[0].title").value("Investigation Started"));
    }

    @Test
    void listWithoutIncidentIdReturnsAll() throws Exception {
        Mockito.when(notificationService.list(null)).thenReturn(List.of());
        mvc.perform(get("/api/notifications"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.notifications.length()").value(0));
    }
}
