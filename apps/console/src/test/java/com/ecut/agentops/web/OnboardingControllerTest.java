package com.ecut.agentops.web;

import com.ecut.agentops.service.OnboardingService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 首次引导接口：信封与字段。 */
class OnboardingControllerTest {

    private final OnboardingService onboardingService = Mockito.mock(OnboardingService.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders
                .standaloneSetup(new OnboardingController(onboardingService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void statusReturnsEnvelopeWithBothSteps() throws Exception {
        OnboardingService.OnboardingView view = new OnboardingService.OnboardingView(
                false,
                new OnboardingService.ConnectorStep(false, 10, 0, "请先配置连接器"),
                new OnboardingService.TopologyStep(false, 1, 6, 7, "seed", "种子拓扑待确认"));
        when(onboardingService.status()).thenReturn(view);

        mvc.perform(get("/api/onboarding"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.completed").value(false))
                .andExpect(jsonPath("$.data.connectors.ready").value(false))
                .andExpect(jsonPath("$.data.connectors.total").value(10))
                .andExpect(jsonPath("$.data.connectors.connected").value(0))
                .andExpect(jsonPath("$.data.connectors.hint").value("请先配置连接器"))
                .andExpect(jsonPath("$.data.topology.ready").value(false))
                .andExpect(jsonPath("$.data.topology.versionNo").value(1))
                .andExpect(jsonPath("$.data.topology.nodeCount").value(6))
                .andExpect(jsonPath("$.data.topology.edgeCount").value(7))
                .andExpect(jsonPath("$.data.topology.source").value("seed"))
                .andExpect(jsonPath("$.data.topology.hint").value("种子拓扑待确认"));
    }

    @Test
    void statusReturnsCompletedWhenBothReady() throws Exception {
        when(onboardingService.status()).thenReturn(new OnboardingService.OnboardingView(
                true,
                new OnboardingService.ConnectorStep(true, 10, 1, "连接器已就绪"),
                new OnboardingService.TopologyStep(true, 2, 3, 2, "manual", "服务拓扑已就绪")));

        mvc.perform(get("/api/onboarding"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.completed").value(true))
                .andExpect(jsonPath("$.data.connectors.connected").value(1))
                .andExpect(jsonPath("$.data.topology.ready").value(true));
    }
}
