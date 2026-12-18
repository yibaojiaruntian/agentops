package com.ecut.agentops.model;

/** 诊断方法。 */
public enum DiagnosisMethod {
    rule,
    llm,
    agent;

    public static boolean isValid(String value) {
        if (value == null) return false;
        for (DiagnosisMethod m : values()) {
            if (m.name().equalsIgnoreCase(value.trim())) return true;
        }
        return false;
    }

    public static DiagnosisMethod parse(String value) {
        return DiagnosisMethod.valueOf(value.trim().toLowerCase());
    }
}
