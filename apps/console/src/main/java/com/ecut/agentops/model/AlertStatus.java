package com.ecut.agentops.model;

/** 原始告警状态。 */
public enum AlertStatus {
    firing,
    resolved;

    public static boolean isValid(String value) {
        if (value == null) return false;
        for (AlertStatus s : values()) {
            if (s.name().equalsIgnoreCase(value.trim())) return true;
        }
        return false;
    }

    public static AlertStatus parse(String value) {
        return AlertStatus.valueOf(value.trim().toLowerCase());
    }
}
