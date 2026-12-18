package com.ecut.agentops.model;

import java.time.LocalDateTime;

/**
 * 诊断任务（规格 6.8）。MyBatis POJO，字段与 diagnosis_task 表一一对应。
 */
public class DiagnosisTask {

    private Long id;
    private Long incidentId;
    private DiagnosisMethod method;
    private DiagnosisTaskStatus status;
    private String externalRef;
    private String error;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getIncidentId() { return incidentId; }
    public void setIncidentId(Long incidentId) { this.incidentId = incidentId; }
    public DiagnosisMethod getMethod() { return method; }
    public void setMethod(DiagnosisMethod method) { this.method = method; }
    public DiagnosisTaskStatus getStatus() { return status; }
    public void setStatus(DiagnosisTaskStatus status) { this.status = status; }
    public String getExternalRef() { return externalRef; }
    public void setExternalRef(String externalRef) { this.externalRef = externalRef; }
    public String getError() { return error; }
    public void setError(String error) { this.error = error; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
