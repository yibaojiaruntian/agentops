package com.ecut.agentops.model;

import java.time.LocalDateTime;

/** 按工作空间持久化的能力路由：能力 → 适配器类型或 auto。 */
public class ConnectorRoute {

    private Long orgId;
    private String capability;
    private String adapterType;
    private LocalDateTime updatedAt;

    public ConnectorRoute() {
    }

    public ConnectorRoute(Long orgId, String capability, String adapterType, LocalDateTime updatedAt) {
        this.orgId = orgId;
        this.capability = capability;
        this.adapterType = adapterType;
        this.updatedAt = updatedAt;
    }

    public Long getOrgId() { return orgId; }
    public void setOrgId(Long orgId) { this.orgId = orgId; }
    public String getCapability() { return capability; }
    public void setCapability(String capability) { this.capability = capability; }
    public String getAdapterType() { return adapterType; }
    public void setAdapterType(String adapterType) { this.adapterType = adapterType; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
