package com.ecut.agentops.service;

import com.ecut.agentops.mapper.AlertMapper;
import com.ecut.agentops.mapper.DiagnosisTaskMapper;
import com.ecut.agentops.mapper.IncidentMapper;
import com.ecut.agentops.model.Alert;
import com.ecut.agentops.model.DiagnosisMethod;
import com.ecut.agentops.model.DiagnosisTask;
import com.ecut.agentops.model.DiagnosisTaskStatus;
import com.ecut.agentops.model.Incident;
import com.ecut.agentops.model.IncidentSource;
import com.ecut.agentops.model.IncidentStatus;
import com.ecut.agentops.model.Severity;
import com.ecut.agentops.web.BusinessException;
import com.ecut.agentops.web.ErrorCode;
import com.ecut.agentops.web.NotFoundException;
import com.ecut.agentops.web.dto.Dto;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 事故域：创建、列表分组、详情、摘要更新、状态流转、诊断任务建单。
 */
@Service
public class IncidentService {

    private final IncidentMapper incidentMapper;
    private final AlertMapper alertMapper;
    private final DiagnosisTaskMapper taskMapper;

    public IncidentService(IncidentMapper incidentMapper,
                           AlertMapper alertMapper,
                           DiagnosisTaskMapper taskMapper) {
        this.incidentMapper = incidentMapper;
        this.alertMapper = alertMapper;
        this.taskMapper = taskMapper;
    }

    /** 创建事故：同指纹已有活动事故时复用，不新建（当前组织）。 */
    @Transactional
    public Incident createOrReuse(String title, Severity severity, String urgency, String priority,
                                  String serviceName, IncidentSource source, String fingerprint,
                                  LocalDateTime startedAt) {
        return createOrReuse(com.ecut.agentops.auth.AuthContext.orgId(), title, severity, urgency, priority,
                serviceName, source, fingerprint, startedAt);
    }

    /** 按指定组织创建或复用事故（告警 webhook 归默认组织）。 */
    @Transactional
    public Incident createOrReuse(Long orgId, String title, Severity severity, String urgency, String priority,
                                  String serviceName, IncidentSource source, String fingerprint,
                                  LocalDateTime startedAt) {
        long org = orgId == null ? com.ecut.agentops.auth.AuthContext.DEFAULT_ORG_ID : orgId;
        List<Incident> existing = incidentMapper.selectByFingerprint(fingerprint, org);
        if (!existing.isEmpty()) {
            return existing.get(0);
        }
        LocalDateTime now = LocalDateTime.now();
        Incident incident = new Incident();
        incident.setOrgId(org);
        incident.setTitle(title);
        incident.setSeverity(severity);
        incident.setUrgency(urgency);
        incident.setPriority(priority);
        incident.setServiceName(serviceName);
        incident.setSource(source);
        incident.setFingerprint(fingerprint);
        incident.setStatus(IncidentStatus.NEW);
        incident.setStartedAt(startedAt == null ? now : startedAt);
        incident.setReviewStatus("pending");
        incident.setCreatedAt(now);
        incident.setUpdatedAt(now);
        incidentMapper.insert(incident);
        return incident;
    }

    @Transactional(readOnly = true)
    public List<Incident> list(IncidentStatus status, String serviceName) {
        return incidentMapper.selectByConditions(status,
                serviceName == null || serviceName.isBlank() ? null : serviceName.trim(),
                com.ecut.agentops.auth.AuthContext.orgId());
    }

    /** 按状态分组（顺序固定，便于前端渲染）。 */
    @Transactional(readOnly = true)
    public Dto.IncidentListView listGrouped(IncidentStatus status, String serviceName) {
        List<Incident> all = list(status, serviceName);
        Map<IncidentStatus, List<Incident>> buckets = new EnumMap<>(IncidentStatus.class);
        for (IncidentStatus s : IncidentStatus.values()) {
            buckets.put(s, new ArrayList<>());
        }
        for (Incident i : all) {
            buckets.computeIfAbsent(i.getStatus(), k -> new ArrayList<>()).add(i);
        }
        Map<String, List<Dto.IncidentView>> groups = new LinkedHashMap<>();
        for (IncidentStatus s : IncidentStatus.values()) {
            groups.put(s.name(), buckets.get(s).stream().map(Dto.IncidentView::of).toList());
        }
        return new Dto.IncidentListView(all.size(), groups);
    }

    /** 当前组织内要求事故存在，跨组织按不存在处理。 */
    @Transactional(readOnly = true)
    public Incident require(Long id) {
        Incident incident = incidentMapper.selectByIdAndOrg(id, com.ecut.agentops.auth.AuthContext.orgId());
        if (incident == null) {
            throw new NotFoundException("事故不存在: " + id);
        }
        return incident;
    }

    /** 跨组织查找事故（仅内部工具网关按事故解析组织时使用）。 */
    @Transactional(readOnly = true)
    public Incident findAnyById(Long id) {
        return incidentMapper.selectById(id);
    }

    @Transactional(readOnly = true)
    public Dto.IncidentDetailView detail(Long id) {
        Incident incident = require(id);
        List<Alert> alerts = alertMapper.selectByIncidentId(id);
        return new Dto.IncidentDetailView(
                Dto.IncidentView.of(incident),
                alerts.stream().map(Dto.AlertView::of).toList());
    }

    /** 事故组视图：根因事故在前，症状事故按开始时间与 id 排序；未成组时只返回自身。 */
    @Transactional(readOnly = true)
    public Dto.IncidentGroupView groupView(Long id) {
        Incident incident = require(id);
        Long orgId = incident.getOrgId() == null
                ? com.ecut.agentops.auth.AuthContext.DEFAULT_ORG_ID : incident.getOrgId();
        String group = incident.getIncidentGroup();
        if (group == null || group.isBlank()) {
            return new Dto.IncidentGroupView(null, incident.getId(),
                    List.of(Dto.IncidentView.of(incident)));
        }
        List<Incident> all = incidentMapper.selectByGroup(orgId, group);
        Incident root = all.stream()
                .filter(i -> i.getParentIncidentId() == null)
                .findFirst().orElse(incident);
        List<Dto.IncidentView> views = new ArrayList<>();
        views.add(Dto.IncidentView.of(root));
        all.stream()
                .filter(i -> !java.util.Objects.equals(i.getId(), root.getId()))
                .sorted(java.util.Comparator
                        .comparing(Incident::getStartedAt,
                                java.util.Comparator.nullsLast(java.util.Comparator.naturalOrder()))
                        .thenComparing(Incident::getId,
                                java.util.Comparator.nullsLast(java.util.Comparator.naturalOrder())))
                .forEach(i -> views.add(Dto.IncidentView.of(i)));
        return new Dto.IncidentGroupView(group, root.getId(), views);
    }

    /** 写入人工复核结果（结论、备注、复核人、复核时间）。 */
    @Transactional
    public Incident updateReview(Long id, String reviewStatus, String reviewNote,
                                 String reviewer, LocalDateTime reviewedAt) {
        require(id);
        incidentMapper.updateReview(id, reviewStatus, reviewNote, reviewer, reviewedAt, reviewedAt);
        return require(id);
    }

    /** 更新摘要 / 根因 / 建议，不改变状态。 */
    @Transactional
    public Incident updateSummary(Long id, String summary, String rootCause, String nextSteps) {
        Incident incident = require(id);
        if (summary != null) incident.setSummary(summary);
        if (rootCause != null) incident.setRootCause(rootCause);
        if (nextSteps != null) incident.setNextSteps(nextSteps);
        incident.setUpdatedAt(LocalDateTime.now());
        incidentMapper.update(incident);
        return incident;
    }

    /** 状态流转：非法跳转拒绝并抛业务冲突。 */
    @Transactional
    public Incident transit(Long id, IncidentStatus target) {
        Incident incident = require(id);
        IncidentStatus current = incident.getStatus();
        if (!IncidentStateMachine.canTransit(current, target)) {
            throw new BusinessException(ErrorCode.BUSINESS_CONFLICT,
                    "非法状态流转: " + current + " -> " + target
                            + "，允许的目标为 " + IncidentStateMachine.allowedTargets(current));
        }
        LocalDateTime now = LocalDateTime.now();
        boolean terminal = target == IncidentStatus.COMPLETED || target == IncidentStatus.FAILED;
        incidentMapper.updateStatus(id, target, terminal ? now : null, now);
        incident.setStatus(target);
        incident.setUpdatedAt(now);
        if (terminal) {
            incident.setResolvedAt(now);
        }
        return incident;
    }

    /** 为事故建诊断任务（调用 Python 属 M3）。 */
    @Transactional
    public DiagnosisTask createTask(Long incidentId, DiagnosisMethod method) {
        require(incidentId);
        LocalDateTime now = LocalDateTime.now();
        DiagnosisTask task = new DiagnosisTask();
        task.setIncidentId(incidentId);
        task.setMethod(method);
        task.setStatus(DiagnosisTaskStatus.PENDING);
        task.setCreatedAt(now);
        task.setUpdatedAt(now);
        taskMapper.insert(task);
        return task;
    }

    /** 诊断任务状态流转：非法跳转拒绝。 */
    @Transactional
    public DiagnosisTask transitTask(Long taskId, DiagnosisTaskStatus target) {
        DiagnosisTask task = taskMapper.selectById(taskId);
        if (task == null) {
            throw new NotFoundException("诊断任务不存在: " + taskId);
        }
        DiagnosisTaskStatus current = task.getStatus();
        if (!IncidentStateMachine.canTransit(current, target)) {
            throw new BusinessException(ErrorCode.BUSINESS_CONFLICT,
                    "非法任务状态流转: " + current + " -> " + target
                            + "，允许的目标为 " + IncidentStateMachine.allowedTargets(current));
        }
        LocalDateTime now = LocalDateTime.now();
        taskMapper.updateStatus(taskId, target, now);
        task.setStatus(target);
        task.setUpdatedAt(now);
        return task;
    }

    /** 供测试与后续模块使用的计数。 */
    long countAll() {
        return incidentMapper.count();
    }

    Optional<Incident> findActiveByFingerprint(String fingerprint) {
        List<Incident> list = incidentMapper.selectByFingerprint(fingerprint,
                com.ecut.agentops.auth.AuthContext.orgId());
        return list.isEmpty() ? Optional.empty() : Optional.of(list.get(0));
    }

    /** 按组织统计事故数（配额/测试用）。 */
    long countByOrg(Long orgId) {
        return incidentMapper.countByOrg(orgId);
    }
}
