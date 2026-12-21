package com.ecut.agentops.mapper;

import com.ecut.agentops.model.OrgInvite;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface OrgInviteMapper {

    int insert(OrgInvite invite);

    OrgInvite selectByCodeHash(@Param("codeHash") String codeHash);

    OrgInvite selectById(@Param("id") Long id);

    List<OrgInvite> selectByOrgId(@Param("orgId") Long orgId);

    int incrementUsed(@Param("id") Long id);

    int revoke(@Param("id") Long id, @Param("revokedAt") LocalDateTime revokedAt);
}
