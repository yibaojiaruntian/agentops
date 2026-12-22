package com.ecut.agentops.web;

import com.ecut.agentops.auth.RequireRole;
import com.ecut.agentops.service.ServiceCatalogService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 服务目录与标签映射接口：目录只读（来自受管拓扑 active 节点），映射按组织持久化。
 */
@RestController
@RequestMapping("/api/service-catalog")
public class ServiceCatalogController {

    private final ServiceCatalogService serviceCatalogService;

    public ServiceCatalogController(ServiceCatalogService serviceCatalogService) {
        this.serviceCatalogService = serviceCatalogService;
    }

    /** 保存映射请求体。 */
    public record SaveMappingRequest(String serviceName, String adapterType, String labelKey, String labelValue) {
    }

    /** 当前组织服务目录（含各服务已有的标签映射摘要与目录来源版本）。 */
    @GetMapping
    public ApiResponse<ServiceCatalogService.CatalogView> catalog() {
        return ApiResponse.ok(serviceCatalogService.catalog());
    }

    /** 某服务的全部标签映射。 */
    @GetMapping("/services/{serviceName}/mappings")
    public ApiResponse<List<ServiceCatalogService.LabelMappingView>> mappings(
            @PathVariable String serviceName) {
        return ApiResponse.ok(serviceCatalogService.mappingsOf(serviceName));
    }

    /** 保存映射（upsert，按 组织+服务+适配器+标签键 唯一）。 */
    @RequireRole({"admin", "editor"})
    @PostMapping("/mappings")
    public ApiResponse<ServiceCatalogService.LabelMappingView> save(
            @RequestBody(required = false) SaveMappingRequest req) {
        if (req == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        return ApiResponse.ok(serviceCatalogService.saveMapping(
                new ServiceCatalogService.SaveMappingCommand(req.serviceName(), req.adapterType(),
                        req.labelKey(), req.labelValue())));
    }

    /** 删除映射（仅管理员）。 */
    @RequireRole({"admin"})
    @DeleteMapping("/mappings/{id}")
    public ApiResponse<Void> delete(@PathVariable Long id) {
        serviceCatalogService.deleteMapping(id);
        return ApiResponse.ok(null);
    }
}
