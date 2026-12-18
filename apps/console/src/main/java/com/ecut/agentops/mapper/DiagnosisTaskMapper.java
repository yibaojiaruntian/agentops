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

    long count();
}
