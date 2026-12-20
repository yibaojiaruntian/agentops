package com.ecut.agentops.mapper;

import com.ecut.agentops.model.TopologyVersion;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface TopologyVersionMapper {

    int insert(TopologyVersion version);

    TopologyVersion selectById(@Param("id") Long id);

    TopologyVersion selectByIdAndOrg(@Param("id") Long id, @Param("orgId") Long orgId);

    TopologyVersion selectLatest(@Param("orgId") Long orgId);

    TopologyVersion selectEffectiveAt(@Param("orgId") Long orgId, @Param("at") LocalDateTime at);

    TopologyVersion selectEarliest(@Param("orgId") Long orgId);

    List<TopologyVersion> selectAll(@Param("orgId") Long orgId);

    long count(@Param("orgId") Long orgId);
}
