package com.ecut.agentops.model;

import java.time.LocalDateTime;

/** 外部候选拓扑：外部源提交的节点与边快照，等待人工做差异确认。 */
public class TopologyCandidate {

    public static final String STATUS_PENDING = "pending";
    public static final String STATUS_APPLIED = "applied";
    public static final String STATUS_DISCARDED = "discarded";

    private Long id;
    private Long orgId;
    private String source;
    private String note;
    private String payload;
    private String status;
    private Long appliedVersionId;
    private LocalDateTime createdAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getOrgId() { return orgId; }
    public void setOrgId(Long orgId) { this.orgId = orgId; }
    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }
    public String getNote() { return note; }
    public void setNote(String note) { this.note = note; }
    public String getPayload() { return payload; }
    public void setPayload(String payload) { this.payload = payload; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public Long getAppliedVersionId() { return appliedVersionId; }
    public void setAppliedVersionId(Long appliedVersionId) { this.appliedVersionId = appliedVersionId; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
