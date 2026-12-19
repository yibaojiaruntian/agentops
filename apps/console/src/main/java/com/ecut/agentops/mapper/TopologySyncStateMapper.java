package com.ecut.agentops.mapper;

import com.ecut.agentops.model.TopologySyncState;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface TopologySyncStateMapper {

    TopologySyncState select();

    int insert(TopologySyncState state);

    int update(TopologySyncState state);
}
