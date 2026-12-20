package com.ecut.agentops.mapper;

import com.ecut.agentops.model.OrgMember;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
public interface OrgMemberMapper {

    int insert(OrgMember member);

    OrgMember select(@Param("orgId") Long orgId, @Param("userId") Long userId);

    List<OrgMember> selectByOrgId(@Param("orgId") Long orgId);

    List<OrgMember> selectByUserId(@Param("userId") Long userId);

    int updateRole(@Param("orgId") Long orgId, @Param("userId") Long userId, @Param("role") String role);

    int delete(@Param("orgId") Long orgId, @Param("userId") Long userId);

    long countByRole(@Param("orgId") Long orgId, @Param("role") String role);
}
