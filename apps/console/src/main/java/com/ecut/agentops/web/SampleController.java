package com.ecut.agentops.web;

import com.ecut.agentops.service.SampleCatalogService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 评测样本列表接口（规格 7.2）。只读元数据，不返回根因标注。 */
@RestController
@RequestMapping("/api")
public class SampleController {

    private final SampleCatalogService sampleCatalogService;

    public SampleController(SampleCatalogService sampleCatalogService) {
        this.sampleCatalogService = sampleCatalogService;
    }

    @GetMapping("/samples")
    public ApiResponse<SampleCatalogService.CatalogView> list() {
        return ApiResponse.ok(sampleCatalogService.list());
    }
}
