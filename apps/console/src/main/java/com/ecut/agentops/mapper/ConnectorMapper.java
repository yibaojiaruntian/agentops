package com.ecut.agentops.mapper;

import com.ecut.agentops.model.Connector;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface ConnectorMapper {

    int insert(Connector connector);

    /** 内置清单同步：按 (org_id, name) 存在则更新基础字段，否则插入。 */
    int upsert(Connector connector);

    Connector selectById(@Param("id") Long id);

    Connector selectByIdAndOrg(@Param("id") Long id, @Param("orgId") Long orgId);

    Connector selectByName(@Param("orgId") Long orgId, @Param("name") String name);

    List<Connector> selectAll(@Param("orgId") Long orgId);

    /** 按组织 + 显式适配器类型列出实例（按 id 升序，首条/内置名称为默认实例）。 */
    List<Connector> selectByAdapterType(@Param("orgId") Long orgId, @Param("adapterType") String adapterType);

    int updateStatus(@Param("id") Long id,
                     @Param("status") String status,
                     @Param("updatedAt") LocalDateTime updatedAt);

    int updateConfig(@Param("id") Long id,
                     @Param("config") String config,
                     @Param("updatedAt") LocalDateTime updatedAt);

    long count();
}
