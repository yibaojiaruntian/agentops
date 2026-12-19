package com.ecut.agentops.mapper;

import com.ecut.agentops.model.DiagnosisStep;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
public interface DiagnosisStepMapper {

    int insert(DiagnosisStep step);

    /** 按事故查询步骤，轮次升序。 */
    List<DiagnosisStep> selectByIncident(@Param("incidentId") Long incidentId);
}
