package com.ecut.agentops.model;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 诊断报告（规格 6.7）。evidence / ruledOut / notObtained 三组内容分列存储：
 * 排除项与未获取项不混入证据数组，保证证据计数只反映支持性证据。
 */
public class DiagnosisReport {

    private Long id;
    private Long incidentId;
    private String method;
    private String verdict;
    private String confidence;
    private String rootCauseService;
    private String faultType;
    private String evidenceJson;
    private String ruledOutJson;
    private String notObtainedJson;
    private String explanation;
    private String nextSteps;
    private String model;
    private BigDecimal cost;
    private Long durationMs;
    /** 数据来源说明（如"来自 2026-12-16 真实诊断"），用于区分实时诊断与导入的历史产物。 */
    private String sourceNote;
    private LocalDateTime createdAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getIncidentId() { return incidentId; }
    public void setIncidentId(Long incidentId) { this.incidentId = incidentId; }
    public String getMethod() { return method; }
    public void setMethod(String method) { this.method = method; }
    public String getVerdict() { return verdict; }
    public void setVerdict(String verdict) { this.verdict = verdict; }
    public String getConfidence() { return confidence; }
    public void setConfidence(String confidence) { this.confidence = confidence; }
    public String getRootCauseService() { return rootCauseService; }
    public void setRootCauseService(String rootCauseService) { this.rootCauseService = rootCauseService; }
    public String getFaultType() { return faultType; }
    public void setFaultType(String faultType) { this.faultType = faultType; }
    public String getEvidenceJson() { return evidenceJson; }
    public void setEvidenceJson(String evidenceJson) { this.evidenceJson = evidenceJson; }
    public String getRuledOutJson() { return ruledOutJson; }
    public void setRuledOutJson(String ruledOutJson) { this.ruledOutJson = ruledOutJson; }
    public String getNotObtainedJson() { return notObtainedJson; }
    public void setNotObtainedJson(String notObtainedJson) { this.notObtainedJson = notObtainedJson; }
    public String getExplanation() { return explanation; }
    public void setExplanation(String explanation) { this.explanation = explanation; }
    public String getNextSteps() { return nextSteps; }
    public void setNextSteps(String nextSteps) { this.nextSteps = nextSteps; }
    public String getModel() { return model; }
    public void setModel(String model) { this.model = model; }
    public BigDecimal getCost() { return cost; }
    public void setCost(BigDecimal cost) { this.cost = cost; }
    public Long getDurationMs() { return durationMs; }
    public void setDurationMs(Long durationMs) { this.durationMs = durationMs; }
    public String getSourceNote() { return sourceNote; }
    public void setSourceNote(String sourceNote) { this.sourceNote = sourceNote; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
