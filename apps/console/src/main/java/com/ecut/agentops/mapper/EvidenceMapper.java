package com.ecut.agentops.mapper;

import com.ecut.agentops.model.Evidence;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
public interface EvidenceMapper {

    int insert(Evidence evidence);

    /** 按事故查询证据，id 升序即写入顺序。 */
    List<Evidence> selectByIncident(@Param("incidentId") Long incidentId);

    /** 按报告查询证据。 */
    List<Evidence> selectByReport(@Param("reportId") Long reportId);
}
