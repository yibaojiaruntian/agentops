package com.ecut.agentops.model;

/** 受管服务拓扑依赖边（属于某个拓扑版本）。 */
public class TopologyEdge {

    private Long id;
    private Long versionId;
    private String fromService;
    private String toService;
    private String source;
    private boolean locked;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getVersionId() { return versionId; }
    public void setVersionId(Long versionId) { this.versionId = versionId; }
    public String getFromService() { return fromService; }
    public void setFromService(String fromService) { this.fromService = fromService; }
    public String getToService() { return toService; }
    public void setToService(String toService) { this.toService = toService; }
    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }
    public boolean isLocked() { return locked; }
    public void setLocked(boolean locked) { this.locked = locked; }
}
