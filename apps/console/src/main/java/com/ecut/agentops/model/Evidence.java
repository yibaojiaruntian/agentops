package com.ecut.agentops.model;

import java.time.LocalDateTime;

/**
 * 证据条目（规格 6.6）。supports 取值：support 支持 / rule_out 排除。
 */
public class Evidence {

    private Long id;
    private Long incidentId;
    private Long reportId;
    private String evidenceType;
    private String source;
    private String locator;
    private String observation;
    private String supports;
    private LocalDateTime createdAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getIncidentId() { return incidentId; }
    public void setIncidentId(Long incidentId) { this.incidentId = incidentId; }
    public Long getReportId() { return reportId; }
    public void setReportId(Long reportId) { this.reportId = reportId; }
    public String getEvidenceType() { return evidenceType; }
    public void setEvidenceType(String evidenceType) { this.evidenceType = evidenceType; }
    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }
    public String getLocator() { return locator; }
    public void setLocator(String locator) { this.locator = locator; }
    public String getObservation() { return observation; }
    public void setObservation(String observation) { this.observation = observation; }
    public String getSupports() { return supports; }
    public void setSupports(String supports) { this.supports = supports; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
