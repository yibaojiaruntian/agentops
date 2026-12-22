package com.ecut.agentops.mapper;

import com.ecut.agentops.model.ServiceLabelMapping;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface ServiceLabelMappingMapper {

    /** 按组织 + 服务 + 适配器列出映射（按标签键升序）。 */
    List<ServiceLabelMapping> selectByService(@Param("orgId") Long orgId,
                                              @Param("serviceName") String serviceName,
                                              @Param("adapterType") String adapterType);

    /** 按组织 + 服务列出全部映射（跨适配器）。 */
    List<ServiceLabelMapping> selectByOrgAndService(@Param("orgId") Long orgId,
                                                    @Param("serviceName") String serviceName);

    /** 按组织列出全部映射（供目录摘要）。 */
    List<ServiceLabelMapping> selectByOrg(@Param("orgId") Long orgId);

    ServiceLabelMapping selectByIdAndOrg(@Param("id") Long id, @Param("orgId") Long orgId);

    /** 按四列唯一键 upsert。 */
    int upsert(ServiceLabelMapping mapping);

    int deleteByIdAndOrg(@Param("id") Long id, @Param("orgId") Long orgId,
                         @Param("updatedAt") LocalDateTime updatedAt);

    long count();
}
