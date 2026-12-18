package com.ecut.agentops.model;

/** 事故 / 告警来源。 */
public enum IncidentSource {
    pagerduty,
    manual,
    webhook,
    mock;

    public static boolean isValid(String value) {
        if (value == null) return false;
        for (IncidentSource s : values()) {
            if (s.name().equalsIgnoreCase(value.trim())) return true;
        }
        return false;
    }

    public static IncidentSource parse(String value) {
        return IncidentSource.valueOf(value.trim().toLowerCase());
    }
}
