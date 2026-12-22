package com.ecut.agentops.model;

import java.time.LocalDateTime;

/**
 * 连接器（规格 6.4）。内置清单由代码定义，启动时 upsert 同步到本表。
 */
public class Connector {

    /** 连接器类别。 */
    public static final String CATEGORY_MONITORING = "Monitoring";
    public static final String CATEGORY_LOG = "Log";
    public static final String CATEGORY_INCIDENT = "Incident";
    public static final String CATEGORY_ORCHESTRATION = "Orchestration";
    public static final String CATEGORY_CODE = "Code";
    public static final String CATEGORY_COMMUNICATION = "Communication";

    /** 连接器状态。 */
    public static final String STATUS_CONNECTED = "connected";
    public static final String STATUS_DISCONNECTED = "disconnected";
    public static final String STATUS_MOCK = "mock";

    private Long id;
    private Long orgId;
    private String name;
    private String category;
    private String provider;
    /** 显式适配器类型（不再依赖内置名称反查）。 */
    private String adapterType;
    /** 实例环境标识，默认 default。 */
    private String environment;
    private String status;
    private String config;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getOrgId() { return orgId; }
    public void setOrgId(Long orgId) { this.orgId = orgId; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getCategory() { return category; }
    public void setCategory(String category) { this.category = category; }
    public String getProvider() { return provider; }
    public void setProvider(String provider) { this.provider = provider; }
    public String getAdapterType() { return adapterType; }
    public void setAdapterType(String adapterType) { this.adapterType = adapterType; }
    public String getEnvironment() { return environment; }
    public void setEnvironment(String environment) { this.environment = environment; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getConfig() { return config; }
    public void setConfig(String config) { this.config = config; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
