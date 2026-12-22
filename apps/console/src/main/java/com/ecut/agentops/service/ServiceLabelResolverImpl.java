package com.ecut.agentops.service;

import com.ecut.agentops.connector.ServiceLabelResolver;
import com.ecut.agentops.mapper.ServiceLabelMappingMapper;
import com.ecut.agentops.model.ServiceLabelMapping;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 服务标签映射解析：按组织 + 适配器类型 + 规范服务名返回实际标签键值。
 * 只读、无副作用；无映射时返回空 Map，适配器沿用既有默认口径。
 */
@Service
public class ServiceLabelResolverImpl implements ServiceLabelResolver {

    private final ServiceLabelMappingMapper mapper;

    public ServiceLabelResolverImpl(ServiceLabelMappingMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    @Transactional(readOnly = true)
    public Map<String, String> resolve(Long orgId, String adapterType, String serviceName) {
        if (mapper == null || orgId == null || adapterType == null || adapterType.isBlank()
                || serviceName == null || serviceName.isBlank()) {
            return Map.of();
        }
        List<ServiceLabelMapping> rows = mapper.selectByService(orgId, serviceName.trim(),
                adapterType.trim().toLowerCase(java.util.Locale.ROOT));
        if (rows == null || rows.isEmpty()) {
            return Map.of();
        }
        Map<String, String> out = new LinkedHashMap<>();
        for (ServiceLabelMapping row : rows) {
            if (row.getLabelKey() != null && row.getLabelValue() != null) {
                out.put(row.getLabelKey(), row.getLabelValue());
            }
        }
        return out;
    }
}
