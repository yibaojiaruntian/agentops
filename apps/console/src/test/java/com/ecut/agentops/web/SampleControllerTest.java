package com.ecut.agentops.web;

import com.ecut.agentops.service.SampleCatalogService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 样本列表接口层测试：只返回元数据，不返回根因标注。 */
class SampleControllerTest {

    private final SampleCatalogService sampleCatalogService = Mockito.mock(SampleCatalogService.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders
                .standaloneSetup(new SampleController(sampleCatalogService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void listReturnsEnvelopeWithSamplesAndWindows() throws Exception {
        var sample = new SampleCatalogService.SampleView(
                "exp_20261214_230015_L3_cpu_product-service",
                "D:/samples/batch1",
                true,
                List.of(),
                "2026-12-14 23:00:25",
                "2026-12-14 23:01:48");
        Mockito.when(sampleCatalogService.list()).thenReturn(new SampleCatalogService.CatalogView(
                List.of("D:/samples/batch1"),
                List.of(),
                List.of(sample)));

        mvc.perform(get("/api/samples"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.roots.length()").value(1))
                .andExpect(jsonPath("$.data.missingRoots.length()").value(0))
                .andExpect(jsonPath("$.data.samples.length()").value(1))
                .andExpect(jsonPath("$.data.samples[0].name")
                        .value("exp_20261214_230015_L3_cpu_product-service"))
                .andExpect(jsonPath("$.data.samples[0].complete").value(true))
                .andExpect(jsonPath("$.data.samples[0].windowStart").value("2026-12-14 23:00:25"))
                .andExpect(jsonPath("$.data.samples[0].windowEnd").value("2026-12-14 23:01:48"));
    }
}
