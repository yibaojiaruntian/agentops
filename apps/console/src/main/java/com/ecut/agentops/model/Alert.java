package com.ecut.agentops.model;

import java.time.LocalDateTime;

/**
 * 原始告警（规格 6.3）。MyBatis POJO，字段与 alert 表一一对应。
 */
public class Alert {

    private Long id;
    private Long incidentId;
    private String source;
    private String alertName;
    private String rawPayload;
    private AlertStatus status;
    private LocalDateTime receivedAt;
    private LocalDateTime resolvedAt;
    private String fingerprint;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getIncidentId() { return incidentId; }
    public void setIncidentId(Long incidentId) { this.incidentId = incidentId; }
    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }
    public String getAlertName() { return alertName; }
    public void setAlertName(String alertName) { this.alertName = alertName; }
    public String getRawPayload() { return rawPayload; }
    public void setRawPayload(String rawPayload) { this.rawPayload = rawPayload; }
    public AlertStatus getStatus() { return status; }
    public void setStatus(AlertStatus status) { this.status = status; }
    public LocalDateTime getReceivedAt() { return receivedAt; }
    public void setReceivedAt(LocalDateTime receivedAt) { this.receivedAt = receivedAt; }
    public LocalDateTime getResolvedAt() { return resolvedAt; }
    public void setResolvedAt(LocalDateTime resolvedAt) { this.resolvedAt = resolvedAt; }
    public String getFingerprint() { return fingerprint; }
    public void setFingerprint(String fingerprint) { this.fingerprint = fingerprint; }
}
