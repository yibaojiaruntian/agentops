package com.ecut.agentops.mapper;

import com.ecut.agentops.model.DiagnosisTask;
import com.ecut.agentops.model.DiagnosisTaskStatus;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
public interface DiagnosisTaskMapper {

    int insert(DiagnosisTask task);

    DiagnosisTask selectById(@Param("id") Long id);

    List<DiagnosisTask> selectByIncidentId(@Param("incidentId") Long incidentId);

    int updateStatus(@Param("id") Long id,
                     @Param("status") DiagnosisTaskStatus status,
                     @Param("updatedAt") java.time.LocalDateTime updatedAt);

    /** 更新任务的外部引用与错误信息（派发/失败时写）。 */
    int updateExternalRef(@Param("id") Long id,
                          @Param("externalRef") String externalRef,
                          @Param("error") String error,
                          @Param("updatedAt") java.time.LocalDateTime updatedAt);

    long count();

    /** 组织内进行中的诊断任务数（PENDING / RUNNING）。 */
    long countActiveByOrg(@Param("orgId") Long orgId);
}
