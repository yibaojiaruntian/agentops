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

    Incident selectByIdAndOrg(@Param("id") Long id, @Param("orgId") Long orgId);

    List<Incident> selectByFingerprint(@Param("fingerprint") String fingerprint, @Param("orgId") Long orgId);

    List<Incident> selectByServiceName(@Param("serviceName") String serviceName, @Param("orgId") Long orgId);

    /** 最近同指纹事故（不限状态与是否已恢复），仅用于 resolved 告警收口。 */
    List<Incident> selectLatestByFingerprint(@Param("fingerprint") String fingerprint, @Param("orgId") Long orgId);

    /** 最近同服务事故（不限状态与是否已恢复），仅用于 resolved 告警收口。 */
    List<Incident> selectLatestByServiceName(@Param("serviceName") String serviceName, @Param("orgId") Long orgId);

    List<Incident> selectByConditions(@Param("status") IncidentStatus status,
                                      @Param("serviceName") String serviceName,
                                      @Param("orgId") Long orgId);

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

    /** 按组织与开始时间窗口取告警类事故（不含 manual），用于告警轻量关联。 */
    List<Incident> selectAlertIncidentsBetween(@Param("orgId") Long orgId,
                                               @Param("from") LocalDateTime from,
                                               @Param("to") LocalDateTime to);

    /** 同组织同事故组的全部事故。 */
    List<Incident> selectByGroup(@Param("orgId") Long orgId,
                                 @Param("incidentGroup") String incidentGroup);

    /** 更新事故组与父事故（根因事故 parentIncidentId 为 null）。 */
    int updateGroup(@Param("id") Long id,
                    @Param("incidentGroup") String incidentGroup,
                    @Param("parentIncidentId") Long parentIncidentId,
                    @Param("updatedAt") LocalDateTime updatedAt);

    long count();

    long countByOrg(@Param("orgId") Long orgId);
}
