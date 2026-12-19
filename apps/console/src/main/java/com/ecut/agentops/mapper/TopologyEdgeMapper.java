package com.ecut.agentops.mapper;

import com.ecut.agentops.model.TopologyEdge;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
public interface TopologyEdgeMapper {

    int insert(TopologyEdge edge);

    List<TopologyEdge> selectByVersionId(@Param("versionId") Long versionId);

    long count();
}
