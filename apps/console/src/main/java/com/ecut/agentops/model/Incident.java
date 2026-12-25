package com.ecut.agentops.model;

import java.time.LocalDateTime;

/**
 * 事故（规格 6.2）。MyBatis POJO，字段与 incident 表一一对应。
 */
public class Incident {

    private Long id;
    private String title;
    private Severity severity;
    private String urgency;
    private String priority;
    private String serviceName;
    private Long orgId;
    private IncidentStatus status;
    private IncidentSource source;
    private String fingerprint;
    /** 事故组标识：同一时间簇 + 静态上下游关联的告警事故共享同一组；未成组为 null。 */
    private String incidentGroup;
    /** 父事故（根因）标识：症状事故指向根因事故；根因事故为 null。 */
    private Long parentIncidentId;
    private String summary;
    private String rootCause;
    private String nextSteps;
    private String runbookLink;
    private LocalDateTime startedAt;
    private LocalDateTime resolvedAt;
    private String reviewStatus;
    private String reviewNote;
    private String reviewer;
    private LocalDateTime reviewedAt;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    /** 活动事故：未恢复且未进入终态。 */
    public boolean isActive() {
        return resolvedAt == null && status != IncidentStatus.COMPLETED && status != IncidentStatus.FAILED;
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public Severity getSeverity() { return severity; }
    public void setSeverity(Severity severity) { this.severity = severity; }
    public String getUrgency() { return urgency; }
    public void setUrgency(String urgency) { this.urgency = urgency; }
    public String getPriority() { return priority; }
    public void setPriority(String priority) { this.priority = priority; }
    public Long getOrgId() { return orgId; }
    public void setOrgId(Long orgId) { this.orgId = orgId; }
    public String getServiceName() { return serviceName; }
    public void setServiceName(String serviceName) { this.serviceName = serviceName; }
    public IncidentStatus getStatus() { return status; }
    public void setStatus(IncidentStatus status) { this.status = status; }
    public IncidentSource getSource() { return source; }
    public void setSource(IncidentSource source) { this.source = source; }
    public String getFingerprint() { return fingerprint; }
    public void setFingerprint(String fingerprint) { this.fingerprint = fingerprint; }
    public String getIncidentGroup() { return incidentGroup; }
    public void setIncidentGroup(String incidentGroup) { this.incidentGroup = incidentGroup; }
    public Long getParentIncidentId() { return parentIncidentId; }
    public void setParentIncidentId(Long parentIncidentId) { this.parentIncidentId = parentIncidentId; }
    public String getSummary() { return summary; }
    public void setSummary(String summary) { this.summary = summary; }
    public String getRootCause() { return rootCause; }
    public void setRootCause(String rootCause) { this.rootCause = rootCause; }
    public String getNextSteps() { return nextSteps; }
    public void setNextSteps(String nextSteps) { this.nextSteps = nextSteps; }
    public String getRunbookLink() { return runbookLink; }
    public void setRunbookLink(String runbookLink) { this.runbookLink = runbookLink; }
    public LocalDateTime getStartedAt() { return startedAt; }
    public void setStartedAt(LocalDateTime startedAt) { this.startedAt = startedAt; }
    public LocalDateTime getResolvedAt() { return resolvedAt; }
    public void setResolvedAt(LocalDateTime resolvedAt) { this.resolvedAt = resolvedAt; }
    public String getReviewStatus() { return reviewStatus; }
    public void setReviewStatus(String reviewStatus) { this.reviewStatus = reviewStatus; }
    public String getReviewNote() { return reviewNote; }
    public void setReviewNote(String reviewNote) { this.reviewNote = reviewNote; }
    public String getReviewer() { return reviewer; }
    public void setReviewer(String reviewer) { this.reviewer = reviewer; }
    public LocalDateTime getReviewedAt() { return reviewedAt; }
    public void setReviewedAt(LocalDateTime reviewedAt) { this.reviewedAt = reviewedAt; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
