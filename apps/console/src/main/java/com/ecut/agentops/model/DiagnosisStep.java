package com.ecut.agentops.model;

import java.time.LocalDateTime;

/**
 * 调查步骤（RCA 时间线的步骤来源，M2.5 新增）。
 */
public class DiagnosisStep {

    private Long id;
    private Long incidentId;
    private Long reportId;
    private Long taskId;
    private Integer round;
    private String title;
    private String tool;
    private String summary;
    /** 逗号分隔的证据编号（如 E01,E02），与证据账本对应。 */
    private String evidenceRefs;
    /** 步骤来源：agent 真实工具调用 / reconstructed 由报告还原。 */
    private String origin;
    private LocalDateTime createdAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getIncidentId() { return incidentId; }
    public void setIncidentId(Long incidentId) { this.incidentId = incidentId; }
    public Long getReportId() { return reportId; }
    public void setReportId(Long reportId) { this.reportId = reportId; }
    public Long getTaskId() { return taskId; }
    public void setTaskId(Long taskId) { this.taskId = taskId; }
    public Integer getRound() { return round; }
    public void setRound(Integer round) { this.round = round; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getTool() { return tool; }
    public void setTool(String tool) { this.tool = tool; }
    public String getSummary() { return summary; }
    public void setSummary(String summary) { this.summary = summary; }
    public String getEvidenceRefs() { return evidenceRefs; }
    public void setEvidenceRefs(String evidenceRefs) { this.evidenceRefs = evidenceRefs; }
    public String getOrigin() { return origin; }
    public void setOrigin(String origin) { this.origin = origin; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
