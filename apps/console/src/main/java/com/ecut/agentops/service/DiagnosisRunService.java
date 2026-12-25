package com.ecut.agentops.service;

import com.ecut.agentops.config.ProjectConfig;
import com.ecut.agentops.mapper.AlertMapper;
import com.ecut.agentops.mapper.DiagnosisReportMapper;
import com.ecut.agentops.mapper.DiagnosisStepMapper;
import com.ecut.agentops.mapper.DiagnosisTaskMapper;
import com.ecut.agentops.mapper.EvidenceMapper;
import com.ecut.agentops.model.Alert;
import com.ecut.agentops.model.DiagnosisMethod;
import com.ecut.agentops.model.DiagnosisReport;
import com.ecut.agentops.model.DiagnosisStep;
import com.ecut.agentops.model.DiagnosisTask;
import com.ecut.agentops.model.DiagnosisTaskStatus;
import com.ecut.agentops.model.Evidence;
import com.ecut.agentops.model.Incident;
import com.ecut.agentops.model.IncidentStatus;
import com.ecut.agentops.web.BusinessException;
import com.ecut.agentops.web.ErrorCode;
import com.ecut.agentops.web.NotFoundException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 诊断编排服务：提交任务 → 调 Python → 步骤/完成回调 → 报告与证据落库。
 *
 * <p>内部令牌一次性：每个任务生成一个随机令牌，存在内存映射里（键为任务 id），
 * 回调时校验；服务重启后内存清空，未完成任务的回调会被拒绝（任务本身已是 RUNNING，
 * 需要人工重新提交）。
 */
@Service
public class DiagnosisRunService {

    private static final Logger log = LoggerFactory.getLogger(DiagnosisRunService.class);

    /** 任务 id → 内部回调令牌。 */
    private final Map<Long, String> tokens = new ConcurrentHashMap<>();

    private final IncidentService incidentService;
    private final DiagnosisTaskMapper taskMapper;
    private final DiagnosisReportMapper reportMapper;
    private final DiagnosisStepMapper stepMapper;
    private final EvidenceMapper evidenceMapper;
    private final AlertMapper alertMapper;
    private final AgentClient agentClient;
    private final ProjectConfig config;
    private final QuotaService quotaService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public DiagnosisRunService(IncidentService incidentService,
                               DiagnosisTaskMapper taskMapper,
                               DiagnosisReportMapper reportMapper,
                               DiagnosisStepMapper stepMapper,
                               EvidenceMapper evidenceMapper,
                               AlertMapper alertMapper,
                               AgentClient agentClient,
                               ProjectConfig config,
                               QuotaService quotaService) {
        this.incidentService = incidentService;
        this.taskMapper = taskMapper;
        this.reportMapper = reportMapper;
        this.stepMapper = stepMapper;
        this.evidenceMapper = evidenceMapper;
        this.alertMapper = alertMapper;
        this.agentClient = agentClient;
        this.config = config;
        this.quotaService = quotaService;
    }

    /** 派发结果：任务 + Python 侧 traceId 或失败原因。 */
    public record DispatchOutcome(DiagnosisTask task, String traceId, String error) {
        public boolean dispatched() {
            return error == null;
        }
    }

    /**
     * 提交并派发诊断：建任务（PENDING）→ 事故 INVESTIGATING → 调 Python → 任务 RUNNING。
     *
     * <p>Python 不可达时任务与事故都置 FAILED 并记录错误，不抛出（返回带 error 的失败结果，
     * 由控制器决定响应形态）。
     */
    @Transactional
    public DispatchOutcome submit(Long incidentId, DiagnosisMethod method) {
        Incident incident = incidentService.require(incidentId);
        if (incident.getParentIncidentId() != null) {
            throw new BusinessException(ErrorCode.BUSINESS_CONFLICT,
                    "该事故是事故组 " + (incident.getIncidentGroup() == null ? "" : incident.getIncidentGroup())
                            + " 的症状事故，诊断只在根因事故 #" + incident.getParentIncidentId() + " 执行");
        }
        Long orgId = incident.getOrgId() == null ? com.ecut.agentops.auth.AuthContext.DEFAULT_ORG_ID : incident.getOrgId();
        quotaService.checkDiagnosisQuota(orgId);
        DiagnosisTask task = incidentService.createTask(incidentId, method);
        // 事故进入诊断中（NEW/TRIAGED → INVESTIGATING；已在 INVESTIGATING 则跳过）
        if (incident.getStatus() != IncidentStatus.INVESTIGATING) {
            try {
                incidentService.transit(incidentId, IncidentStatus.INVESTIGATING);
            } catch (BusinessException e) {
                // 终态事故不允许重新诊断：任务先进入 RUNNING 再置 FAILED（状态机只允许 PENDING→RUNNING→FAILED）
                taskMapper.updateExternalRef(task.getId(), null, e.getMessage(), LocalDateTime.now());
                incidentService.transitTask(task.getId(), DiagnosisTaskStatus.RUNNING);
                incidentService.transitTask(task.getId(), DiagnosisTaskStatus.FAILED);
                throw new BusinessException(ErrorCode.BUSINESS_CONFLICT,
                        "事故处于终态，不能提交诊断: " + incident.getStatus());
            }
        }
        String token = UUID.randomUUID().toString().replace("-", "");
        tokens.put(task.getId(), token);
        try {
            Map<String, Object> payload = buildPayload(task, incident, token);
            AgentClient.DispatchResult result = agentClient.dispatch(payload);
            taskMapper.updateExternalRef(task.getId(), result.traceId(), null, LocalDateTime.now());
            incidentService.transitTask(task.getId(), DiagnosisTaskStatus.RUNNING);
            task.setStatus(DiagnosisTaskStatus.RUNNING);
            task.setExternalRef(result.traceId());
            return new DispatchOutcome(task, result.traceId(), null);
        } catch (AgentClient.AgentUnavailableException e) {
            log.warn("任务 {} 派发失败: {}", task.getId(), e.getMessage());
            taskMapper.updateExternalRef(task.getId(), null, e.getMessage(), LocalDateTime.now());
            // 状态机只允许 PENDING→RUNNING→FAILED：先 RUNNING 再 FAILED
            incidentService.transitTask(task.getId(), DiagnosisTaskStatus.RUNNING);
            incidentService.transitTask(task.getId(), DiagnosisTaskStatus.FAILED);
            task.setStatus(DiagnosisTaskStatus.FAILED);
            task.setError(e.getMessage());
            try {
                incidentService.transit(incidentId, IncidentStatus.FAILED);
            } catch (BusinessException ignore) {
                // 状态已不允许转 FAILED（如已是终态），保持原状态，错误仍记录在任务上
            }
            return new DispatchOutcome(task, null, e.getMessage());
        }
    }

    private Map<String, Object> buildPayload(DiagnosisTask task, Incident incident, String token) {
        Map<String, Object> inc = new LinkedHashMap<>();
        inc.put("id", incident.getId());
        inc.put("title", incident.getTitle());
        inc.put("service_name", incident.getServiceName());
        inc.put("severity", incident.getSeverity() == null ? null : incident.getSeverity().name());
        inc.put("started_at", incident.getStartedAt() == null ? null : incident.getStartedAt().toString());
        inc.put("resolved_at", incident.getResolvedAt() == null ? null : incident.getResolvedAt().toString());
        inc.put("status", incident.getStatus() == null ? null : incident.getStatus().name());

        List<Map<String, Object>> alerts = new ArrayList<>();
        for (Alert a : alertMapper.selectByIncidentId(incident.getId())) {
            AlertPayloadParser.NormalizedAlert structured = matchStructuredAlert(a, incident.getServiceName());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("alert_name", a.getAlertName());
            m.put("service", structured != null && structured.serviceName() != null
                    ? structured.serviceName() : incident.getServiceName());
            m.put("metric", structured == null ? null : structured.metric());
            m.put("value", structured == null ? null : structured.value());
            m.put("threshold", structured == null ? null : structured.threshold());
            m.put("scale", structured == null ? null : structured.scale());
            m.put("starts_at", structured == null || structured.startsAt() == null
                    ? null : structured.startsAt().toString());
            m.put("ends_at", structured == null || structured.endsAt() == null
                    ? null : structured.endsAt().toString());
            m.put("severity", structured == null ? null : structured.severity());
            m.put("status", structured != null && structured.status() != null
                    ? structured.status() : (a.getStatus() == null ? null : a.getStatus().name()));
            m.put("summary", structured == null ? null : structured.summary());
            m.put("labels", structured == null ? Map.of() : structured.labels());
            m.put("received_at", a.getReceivedAt() == null ? null : a.getReceivedAt().toString());
            alerts.add(m);
        }

        String callbackUrl = config.text("server.consoleBaseUrl", "http://localhost:8088")
                + "/api/internal/runs/" + task.getId();
        int maxRounds = config.integer("agent.maxRounds", 8);
        double maxBudget = 0.08;
        try {
            String raw = config.text("llm.maxBudgetYuanPerRun", "");
            if (!raw.isBlank()) maxBudget = Double.parseDouble(raw);
        } catch (Exception ignore) {
            // 配置值非法时用默认 0.08
        }
        String model = config.text("llm.agentModel", config.text("llm.model", "deepseek-chat"));
        return agentClient.buildPayload(task.getId(), incident.getId(), inc, alerts,
                model, maxRounds, maxBudget, callbackUrl, token);
    }

    /**
     * 从告警原始负载解析结构化条目并按「告警名+服务名」→告警名→第一条的优先级匹配。
     * 原始负载不可解析时返回 null，仅保留告警表元信息。
     */
    private AlertPayloadParser.NormalizedAlert matchStructuredAlert(Alert alert, String incidentService) {
        if (alert.getRawPayload() == null || alert.getRawPayload().isBlank()) {
            return null;
        }
        List<AlertPayloadParser.NormalizedAlert> entries;
        try {
            java.util.Map<String, Object> raw = objectMapper.readValue(alert.getRawPayload(),
                    new com.fasterxml.jackson.core.type.TypeReference<java.util.Map<String, Object>>() {
                    });
            String source = alert.getSource() == null || alert.getSource().isBlank()
                    ? "alertmanager" : alert.getSource();
            entries = AlertPayloadParser.parse(raw, alert.getRawPayload(), source);
        } catch (Exception e) {
            return null;
        }
        if (entries.isEmpty()) {
            return null;
        }
        String alertName = alert.getAlertName();
        for (AlertPayloadParser.NormalizedAlert n : entries) {
            if (java.util.Objects.equals(n.alertName(), alertName)
                    && java.util.Objects.equals(n.serviceName(), incidentService)) {
                return n;
            }
        }
        for (AlertPayloadParser.NormalizedAlert n : entries) {
            if (java.util.Objects.equals(n.alertName(), alertName)) {
                return n;
            }
        }
        return entries.get(0);
    }

    /** 校验内部回调令牌；不匹配或缺失直接拒绝。 */
    public void verifyToken(Long taskId, String presented) {
        String expected = tokens.get(taskId);
        if (expected == null || presented == null || !expected.equals(presented)) {
            throw new BusinessException(ErrorCode.AUTH_UNAUTHORIZED, "内部令牌校验失败");
        }
    }

    /** 写一步调查步骤（Agent 回写）。 */
    @Transactional
    public DiagnosisStep recordStep(Long taskId, String token, Map<String, Object> step) {
        verifyToken(taskId, token);
        DiagnosisTask task = requireTask(taskId);
        DiagnosisStep entity = new DiagnosisStep();
        entity.setIncidentId(task.getIncidentId());
        entity.setTaskId(taskId);
        entity.setRound(asInt(step.get("round"), 1));
        entity.setTitle(asString(step.get("title"), "调查步骤"));
        entity.setTool(asString(step.get("tool"), null));
        entity.setSummary(asString(step.get("summary"), null));
        entity.setEvidenceRefs(asString(step.get("evidenceRefs"), null));
        entity.setOrigin("agent");
        entity.setCreatedAt(LocalDateTime.now());
        stepMapper.insert(entity);
        return entity;
    }

    /** 完成回调：落库报告与证据、更新事故摘要与状态、任务置 COMPLETED/FAILED。 */
    @Transactional
    public Map<String, Object> complete(Long taskId, String token, Map<String, Object> body) {
        verifyToken(taskId, token);
        DiagnosisTask task = requireTask(taskId);
        String status = asString(body.get("status"), "COMPLETED");
        // 幂等：已完成或已失败的任务不再重复写入
        if (task.getStatus() == DiagnosisTaskStatus.COMPLETED || task.getStatus() == DiagnosisTaskStatus.FAILED) {
            return Map.of("taskId", taskId, "status", task.getStatus().name(), "idempotent", true);
        }
        Incident incident = incidentService.require(task.getIncidentId());
        if ("FAILED".equalsIgnoreCase(status)) {
            String error = asString(body.get("error"), "诊断引擎执行失败");
            taskMapper.updateExternalRef(taskId, task.getExternalRef(), error, LocalDateTime.now());
            incidentService.transitTask(taskId, DiagnosisTaskStatus.FAILED);
            safeTransitIncident(incident, IncidentStatus.FAILED);
            tokens.remove(taskId);
            return Map.of("taskId", taskId, "status", "FAILED", "error", error);
        }
        Map<String, Object> reportMap = asMap(body.get("report"));
        DiagnosisReport report = buildReport(task, incident, body, reportMap);
        reportMapper.insert(report);
        // 证据：优先用回调带的 evidence 列表（账本），没有则从报告 evidence 数组取
        List<Map<String, Object>> evidenceItems = asList(body.get("evidence"));
        if (evidenceItems.isEmpty()) {
            evidenceItems = asList(reportMap.get("evidence"));
        }
        for (Map<String, Object> ev : evidenceItems) {
            Evidence entity = new Evidence();
            entity.setIncidentId(incident.getId());
            entity.setReportId(report.getId());
            entity.setEvidenceType(asString(ev.get("evidence_type"), "event"));
            entity.setSource(asString(ev.get("source"), "unknown"));
            entity.setLocator(asString(ev.get("locator"), "—"));
            entity.setObservation(asString(ev.get("observation"), ""));
            entity.setSupports(asString(ev.get("supports"), "support"));
            entity.setCreatedAt(LocalDateTime.now());
            evidenceMapper.insert(entity);
        }
        // 事故摘要与根因
        String rootCause = report.getRootCauseService() == null ? null
                : report.getRootCauseService() + (report.getFaultType() == null ? "" : " / " + report.getFaultType());
        String summary = report.getExplanation();
        incidentService.updateSummary(incident.getId(), summary, rootCause, report.getNextSteps());
        incidentService.transitTask(taskId, DiagnosisTaskStatus.COMPLETED);
        safeTransitIncident(incident, IncidentStatus.COMPLETED);
        tokens.remove(taskId);
        return Map.of("taskId", taskId, "reportId", report.getId(), "status", "COMPLETED");
    }

    private DiagnosisReport buildReport(DiagnosisTask task, Incident incident,
                                         Map<String, Object> body, Map<String, Object> reportMap) {
        DiagnosisReport report = new DiagnosisReport();
        report.setIncidentId(incident.getId());
        report.setMethod(task.getMethod() == null ? "agent" : task.getMethod().name().toLowerCase());
        report.setVerdict(asString(reportMap.get("verdict"), "abstain"));
        report.setConfidence(asString(reportMap.get("confidence"), "weak"));
        report.setRootCauseService(asString(reportMap.get("root_cause_service"), null));
        report.setFaultType(asString(reportMap.get("fault_type"), null));
        report.setEvidenceJson(toJson(reportMap.get("evidence")));
        report.setRuledOutJson(toJson(reportMap.get("ruled_out")));
        report.setNotObtainedJson(toJson(reportMap.get("not_obtained")));
        report.setExplanation(asString(reportMap.get("explanation"), ""));
        report.setNextSteps(toJson(reportMap.get("next_steps")));
        report.setModel(asString(body.get("model"), null));
        BigDecimal cost = asDecimal(body.get("cost"));
        report.setCost(cost);
        report.setDurationMs(asLong(body.get("durationMs")));
        report.setSourceNote("实时诊断（" + (report.getModel() == null ? "未知模型" : report.getModel()) + "）");
        report.setCreatedAt(LocalDateTime.now());
        return report;
    }

    private void safeTransitIncident(Incident incident, IncidentStatus target) {
        try {
            incidentService.transit(incident.getId(), target);
        } catch (BusinessException e) {
            log.warn("事故 {} 状态收敛到 {} 被拒绝: {}", incident.getId(), target, e.getMessage());
        }
    }

    private DiagnosisTask requireTask(Long taskId) {
        DiagnosisTask task = taskMapper.selectById(taskId);
        if (task == null) {
            throw new NotFoundException("诊断任务不存在: " + taskId);
        }
        return task;
    }

    private static String asString(Object v, String def) {
        if (v == null) return def;
        String s = String.valueOf(v);
        return s.isBlank() ? def : s;
    }

    private static Integer asInt(Object v, int def) {
        if (v instanceof Number n) return n.intValue();
        try {
            return v == null ? def : Integer.parseInt(String.valueOf(v));
        } catch (Exception e) {
            return def;
        }
    }

    private static Long asLong(Object v) {
        if (v instanceof Number n) return n.longValue();
        try {
            return v == null ? null : Long.parseLong(String.valueOf(v));
        } catch (Exception e) {
            return null;
        }
    }

    private static BigDecimal asDecimal(Object v) {
        if (v instanceof Number n) return BigDecimal.valueOf(n.doubleValue());
        try {
            return v == null ? null : new BigDecimal(String.valueOf(v));
        } catch (Exception e) {
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object v) {
        return v instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> asList(Object v) {
        if (!(v instanceof List<?> list)) return List.of();
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object item : list) {
            if (item instanceof Map<?, ?> m) out.add((Map<String, Object>) m);
        }
        return out;
    }

    private String toJson(Object v) {
        if (v == null) return null;
        try {
            return objectMapper.writeValueAsString(v);
        } catch (Exception e) {
            return null;
        }
    }
}