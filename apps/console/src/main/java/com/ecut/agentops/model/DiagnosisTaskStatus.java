package com.ecut.agentops.model;

/** 诊断任务状态。 */
public enum DiagnosisTaskStatus {
    PENDING,
    RUNNING,
    COMPLETED,
    FAILED;

    public static boolean isValid(String value) {
        if (value == null) return false;
        for (DiagnosisTaskStatus s : values()) {
            if (s.name().equalsIgnoreCase(value.trim())) return true;
        }
        return false;
    }

    public static DiagnosisTaskStatus parse(String value) {
        return DiagnosisTaskStatus.valueOf(value.trim().toUpperCase());
    }
}
