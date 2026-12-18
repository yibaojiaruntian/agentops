package com.ecut.agentops.mapper;

import com.ecut.agentops.model.Connector;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface ConnectorMapper {

    int insert(Connector connector);

    /** 内置清单同步：按名称存在则更新基础字段，否则插入。 */
    int upsert(Connector connector);

    Connector selectById(@Param("id") Long id);

    Connector selectByName(@Param("name") String name);

    List<Connector> selectAll();

    int updateStatus(@Param("id") Long id,
                     @Param("status") String status,
                     @Param("updatedAt") LocalDateTime updatedAt);

    int updateConfig(@Param("id") Long id,
                     @Param("config") String config,
                     @Param("updatedAt") LocalDateTime updatedAt);

    long count();
}
