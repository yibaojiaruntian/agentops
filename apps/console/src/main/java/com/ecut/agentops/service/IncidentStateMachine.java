package com.ecut.agentops.service;

import com.ecut.agentops.model.DiagnosisTaskStatus;
import com.ecut.agentops.model.IncidentStatus;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * 事故与诊断任务的状态机（规格 9.2）。
 * 非法跳转由调用方拒绝并抛出业务冲突异常。
 */
public final class IncidentStateMachine {

    private static final Map<IncidentStatus, Set<IncidentStatus>> INCIDENT_TRANSITIONS = Map.of(
            IncidentStatus.NEW, EnumSet.of(IncidentStatus.TRIAGED, IncidentStatus.INVESTIGATING),
            IncidentStatus.TRIAGED, EnumSet.of(IncidentStatus.INVESTIGATING),
            IncidentStatus.INVESTIGATING, EnumSet.of(IncidentStatus.COMPLETED, IncidentStatus.FAILED),
            IncidentStatus.COMPLETED, EnumSet.noneOf(IncidentStatus.class),
            IncidentStatus.FAILED, EnumSet.noneOf(IncidentStatus.class)
    );

    private static final Map<DiagnosisTaskStatus, Set<DiagnosisTaskStatus>> TASK_TRANSITIONS = Map.of(
            DiagnosisTaskStatus.PENDING, EnumSet.of(DiagnosisTaskStatus.RUNNING),
            DiagnosisTaskStatus.RUNNING, EnumSet.of(DiagnosisTaskStatus.COMPLETED, DiagnosisTaskStatus.FAILED),
            DiagnosisTaskStatus.COMPLETED, EnumSet.noneOf(DiagnosisTaskStatus.class),
            DiagnosisTaskStatus.FAILED, EnumSet.noneOf(DiagnosisTaskStatus.class)
    );

    private IncidentStateMachine() {
    }

    public static boolean canTransit(IncidentStatus from, IncidentStatus to) {
        if (from == null || to == null) return false;
        return INCIDENT_TRANSITIONS.getOrDefault(from, Set.of()).contains(to);
    }

    public static Set<IncidentStatus> allowedTargets(IncidentStatus from) {
        return INCIDENT_TRANSITIONS.getOrDefault(from, Set.of());
    }

    public static boolean canTransit(DiagnosisTaskStatus from, DiagnosisTaskStatus to) {
        if (from == null || to == null) return false;
        return TASK_TRANSITIONS.getOrDefault(from, Set.of()).contains(to);
    }

    public static Set<DiagnosisTaskStatus> allowedTargets(DiagnosisTaskStatus from) {
        return TASK_TRANSITIONS.getOrDefault(from, Set.of());
    }
}
