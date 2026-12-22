package com.ecut.agentops.model;

import java.time.LocalDateTime;

/** 服务标签映射：规范服务名 → 某适配器实际使用的标签键值。 */
public class ServiceLabelMapping {

    private Long id;
    private Long orgId;
    private String serviceName;
    private String adapterType;
    private String labelKey;
    private String labelValue;
    private LocalDateTime updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getOrgId() { return orgId; }
    public void setOrgId(Long orgId) { this.orgId = orgId; }
    public String getServiceName() { return serviceName; }
    public void setServiceName(String serviceName) { this.serviceName = serviceName; }
    public String getAdapterType() { return adapterType; }
    public void setAdapterType(String adapterType) { this.adapterType = adapterType; }
    public String getLabelKey() { return labelKey; }
    public void setLabelKey(String labelKey) { this.labelKey = labelKey; }
    public String getLabelValue() { return labelValue; }
    public void setLabelValue(String labelValue) { this.labelValue = labelValue; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
