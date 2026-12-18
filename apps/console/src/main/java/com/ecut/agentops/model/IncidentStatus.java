package com.ecut.agentops.model;

/** 事故状态机取值。 */
public enum IncidentStatus {
    NEW,
    TRIAGED,
    INVESTIGATING,
    COMPLETED,
    FAILED;

    public static boolean isValid(String value) {
        if (value == null) return false;
        for (IncidentStatus s : values()) {
            if (s.name().equalsIgnoreCase(value.trim())) return true;
        }
        return false;
    }

    public static IncidentStatus parse(String value) {
        return IncidentStatus.valueOf(value.trim().toUpperCase());
    }
}
