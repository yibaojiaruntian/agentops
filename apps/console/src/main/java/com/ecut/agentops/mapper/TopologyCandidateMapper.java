package com.ecut.agentops.mapper;

import com.ecut.agentops.model.TopologyCandidate;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface TopologyCandidateMapper {

    int insert(TopologyCandidate candidate);

    TopologyCandidate selectByIdAndOrg(@Param("id") Long id, @Param("orgId") Long orgId);

    /** 当前组织全部候选（创建时间倒序）。 */
    List<TopologyCandidate> selectByOrg(@Param("orgId") Long orgId);

    /** 当前组织最新待确认候选（无则 null）。 */
    TopologyCandidate selectLatestPending(@Param("orgId") Long orgId);

    int updateStatus(@Param("id") Long id, @Param("orgId") Long orgId,
                     @Param("status") String status,
                     @Param("appliedVersionId") Long appliedVersionId,
                     @Param("updatedAt") LocalDateTime updatedAt);
}
