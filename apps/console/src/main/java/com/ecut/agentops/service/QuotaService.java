package com.ecut.agentops.service;

import com.ecut.agentops.config.ProjectConfig;
import com.ecut.agentops.mapper.DiagnosisReportMapper;
import com.ecut.agentops.mapper.DiagnosisTaskMapper;
import com.ecut.agentops.web.BusinessException;
import com.ecut.agentops.web.ErrorCode;
import org.springframework.stereotype.Service;

/**
 * 资源限制：组织并发诊断上限与每日 LLM 预算上限。
 * 登录失败限流与单用户会话上限在 AuthService 中处理。
 */
@Service
public class QuotaService {

    private final DiagnosisTaskMapper taskMapper;
    private final DiagnosisReportMapper reportMapper;
    private final ProjectConfig config;

    public QuotaService(DiagnosisTaskMapper taskMapper,
                        DiagnosisReportMapper reportMapper,
                        ProjectConfig config) {
        this.taskMapper = taskMapper;
        this.reportMapper = reportMapper;
        this.config = config;
    }

    /** 组织同时进行中的诊断任务（PENDING / RUNNING）不得超过上限。 */
    public void checkDiagnosisQuota(Long orgId) {
        int limit = config.quotaMaxConcurrentDiagnosis();
        long running = taskMapper.countActiveByOrg(orgId);
        if (running >= limit) {
            throw new BusinessException(ErrorCode.TOO_MANY_REQUESTS,
                    "组织同时进行中的诊断任务已达上限（" + limit + "），请等待完成后再提交");
        }
        double budget = config.quotaDailyBudgetYuan();
        double todayCost = reportMapper.sumCostTodayByOrg(orgId);
        if (todayCost >= budget) {
            throw new BusinessException(ErrorCode.TOO_MANY_REQUESTS,
                    "组织今日诊断预算已达上限（" + budget + " 元），请明日再试");
        }
    }
}
