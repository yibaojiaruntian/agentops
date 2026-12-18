package com.ecut.agentops.model;

/** 严重等级。 */
public enum Severity {
    high,
    medium,
    low;

    public static boolean isValid(String value) {
        if (value == null) return false;
        for (Severity s : values()) {
            if (s.name().equalsIgnoreCase(value.trim())) return true;
        }
        return false;
    }

    public static Severity parse(String value) {
        return Severity.valueOf(value.trim().toLowerCase());
    }
}
