package com.ecut.agentops.mapper;

import com.ecut.agentops.model.DiagnosisReport;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
public interface DiagnosisReportMapper {

    int insert(DiagnosisReport report);

    /** 该事故的最新一份报告（按创建时间倒序取第一条）。 */
    DiagnosisReport selectLatestByIncident(@Param("incidentId") Long incidentId);

    List<DiagnosisReport> selectByIncident(@Param("incidentId") Long incidentId);

    /** 组织当天诊断报告费用合计（元）。 */
    double sumCostTodayByOrg(@Param("orgId") Long orgId);
}
