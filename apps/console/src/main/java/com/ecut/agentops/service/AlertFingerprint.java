package com.ecut.agentops.service;

/**
 * 告警指纹：来源 + 告警名 + 服务名（规格 9.3）。
 * 相同组合生成相同指纹，不同组合生成不同指纹。
 */
public final class AlertFingerprint {

    private AlertFingerprint() {
    }

    public static String of(String source, String alertName, String serviceName) {
        return norm(source) + "|" + norm(alertName) + "|" + norm(serviceName);
    }

    private static String norm(String v) {
        return v == null ? "" : v.trim();
    }
}
