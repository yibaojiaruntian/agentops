package com.ecut.agentops.service;

import com.ecut.agentops.model.Alert;
import com.ecut.agentops.model.DiagnosisMethod;
import com.ecut.agentops.model.DiagnosisTask;
import com.ecut.agentops.model.DiagnosisTaskStatus;
import com.ecut.agentops.model.Incident;
import com.ecut.agentops.model.IncidentSource;
import com.ecut.agentops.model.IncidentStatus;
import com.ecut.agentops.model.Severity;
import com.ecut.agentops.repo.AlertRepository;
import com.ecut.agentops.repo.DiagnosisTaskRepository;
import com.ecut.agentops.repo.IncidentRepository;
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

    private final IncidentRepository incidentRepository;
    private final AlertRepository alertRepository;
    private final DiagnosisTaskRepository taskRepository;

    public IncidentService(IncidentRepository incidentRepository,
                           AlertRepository alertRepository,
                           DiagnosisTaskRepository taskRepository) {
        this.incidentRepository = incidentRepository;
        this.alertRepository = alertRepository;
        this.taskRepository = taskRepository;
    }

    /** 创建事故：同指纹已有活动事故时复用，不新建。 */
    @Transactional
    public Incident createOrReuse(String title, Severity severity, String urgency, String priority,
                                  String serviceName, IncidentSource source, String fingerprint,
                                  LocalDateTime startedAt) {
        Optional<Incident> existing = incidentRepository.findActiveByFingerprint(fingerprint).stream().findFirst();
        if (existing.isPresent()) {
            return existing.get();
        }
        Incident incident = new Incident();
        incident.setTitle(title);
        incident.setSeverity(severity);
        incident.setUrgency(urgency);
        incident.setPriority(priority);
        incident.setServiceName(serviceName);
        incident.setSource(source);
        incident.setFingerprint(fingerprint);
        incident.setStatus(IncidentStatus.NEW);
        incident.setStartedAt(startedAt == null ? LocalDateTime.now() : startedAt);
        incident.setReviewStatus("pending");
        return incidentRepository.save(incident);
    }

    @Transactional(readOnly = true)
    public List<Incident> list(IncidentStatus status, String serviceName) {
        return incidentRepository.search(status, serviceName == null || serviceName.isBlank() ? null : serviceName.trim());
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

    @Transactional(readOnly = true)
    public Incident require(Long id) {
        return incidentRepository.findById(id)
                .orElseThrow(() -> new NotFoundException("事故不存在: " + id));
    }

    @Transactional(readOnly = true)
    public Dto.IncidentDetailView detail(Long id) {
        Incident incident = require(id);
        List<Alert> alerts = alertRepository.findByIncidentIdOrderByIdDesc(id);
        return new Dto.IncidentDetailView(
                Dto.IncidentView.of(incident),
                alerts.stream().map(Dto.AlertView::of).toList());
    }

    /** 更新摘要 / 根因 / 建议，不改变状态。 */
    @Transactional
    public Incident updateSummary(Long id, String summary, String rootCause, String nextSteps) {
        Incident incident = require(id);
        if (summary != null) incident.setSummary(summary);
        if (rootCause != null) incident.setRootCause(rootCause);
        if (nextSteps != null) incident.setNextSteps(nextSteps);
        return incidentRepository.save(incident);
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
        incident.setStatus(target);
        if (target == IncidentStatus.COMPLETED || target == IncidentStatus.FAILED) {
            incident.setResolvedAt(LocalDateTime.now());
        }
        return incidentRepository.save(incident);
    }

    /** 为事故建诊断任务（调用 Python 属 M3）。 */
    @Transactional
    public DiagnosisTask createTask(Long incidentId, DiagnosisMethod method) {
        require(incidentId);
        DiagnosisTask task = new DiagnosisTask();
        task.setIncidentId(incidentId);
        task.setMethod(method);
        task.setStatus(DiagnosisTaskStatus.PENDING);
        return taskRepository.save(task);
    }

    /** 诊断任务状态流转：非法跳转拒绝。 */
    @Transactional
    public DiagnosisTask transitTask(Long taskId, DiagnosisTaskStatus target) {
        DiagnosisTask task = taskRepository.findById(taskId)
                .orElseThrow(() -> new NotFoundException("诊断任务不存在: " + taskId));
        DiagnosisTaskStatus current = task.getStatus();
        if (!IncidentStateMachine.canTransit(current, target)) {
            throw new BusinessException(ErrorCode.BUSINESS_CONFLICT,
                    "非法任务状态流转: " + current + " -> " + target
                            + "，允许的目标为 " + IncidentStateMachine.allowedTargets(current));
        }
        task.setStatus(target);
        return taskRepository.save(task);
    }
}
