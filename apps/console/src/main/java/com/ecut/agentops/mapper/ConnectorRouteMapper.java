package com.ecut.agentops.mapper;

import com.ecut.agentops.model.ConnectorRoute;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
public interface ConnectorRouteMapper {

    List<ConnectorRoute> selectByOrg(@Param("orgId") Long orgId);

    ConnectorRoute selectOne(@Param("orgId") Long orgId, @Param("capability") String capability);

    /** 按 (org_id, capability) 插入或更新路由。 */
    int upsert(ConnectorRoute route);
}
