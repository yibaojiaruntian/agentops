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

    TopologyVersion selectLatest();

    TopologyVersion selectEffectiveAt(@Param("at") LocalDateTime at);

    TopologyVersion selectEarliest();

    List<TopologyVersion> selectAll();

    long count();
}
