package com.ecut.agentops.mapper;

import com.ecut.agentops.model.TopologyNode;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
public interface TopologyNodeMapper {

    int insert(TopologyNode node);

    List<TopologyNode> selectByVersionId(@Param("versionId") Long versionId);

    long count();
}
