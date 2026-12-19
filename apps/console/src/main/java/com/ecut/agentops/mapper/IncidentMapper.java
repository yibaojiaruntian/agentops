package com.ecut.agentops.mapper;

import com.ecut.agentops.model.Incident;
import com.ecut.agentops.model.IncidentStatus;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface IncidentMapper {

    int insert(Incident incident);

    Incident selectById(@Param("id") Long id);

    List<Incident> selectByFingerprint(@Param("fingerprint") String fingerprint);

    List<Incident> selectByServiceName(@Param("serviceName") String serviceName);

    List<Incident> selectByConditions(@Param("status") IncidentStatus status,
                                      @Param("serviceName") String serviceName);

    int update(Incident incident);

    int updateStatus(@Param("id") Long id,
                     @Param("status") IncidentStatus status,
                     @Param("resolvedAt") LocalDateTime resolvedAt,
                     @Param("updatedAt") LocalDateTime updatedAt);

    int updateReview(@Param("id") Long id,
                     @Param("reviewStatus") String reviewStatus,
                     @Param("reviewNote") String reviewNote,
                     @Param("reviewer") String reviewer,
                     @Param("reviewedAt") LocalDateTime reviewedAt,
                     @Param("updatedAt") LocalDateTime updatedAt);

    long count();
}
