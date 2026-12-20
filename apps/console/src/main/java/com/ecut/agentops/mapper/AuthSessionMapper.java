package com.ecut.agentops.mapper;

import com.ecut.agentops.model.AuthSession;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface AuthSessionMapper {

    int insert(AuthSession session);

    AuthSession selectByTokenHash(@Param("tokenHash") String tokenHash);

    List<AuthSession> selectActiveByUserId(@Param("userId") Long userId, @Param("now") LocalDateTime now);

    int touch(@Param("id") Long id, @Param("lastSeenAt") LocalDateTime lastSeenAt, @Param("expiresAt") LocalDateTime expiresAt);

    int revoke(@Param("id") Long id, @Param("revokedAt") LocalDateTime revokedAt);

    int revokeByUserId(@Param("userId") Long userId, @Param("revokedAt") LocalDateTime revokedAt);

    int updateCurrentOrg(@Param("id") Long id, @Param("orgId") Long orgId);

    int deleteExpired(@Param("now") LocalDateTime now);
}
