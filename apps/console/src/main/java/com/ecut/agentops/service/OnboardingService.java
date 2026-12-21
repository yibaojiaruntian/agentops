package com.ecut.agentops.service;

import com.ecut.agentops.auth.AuthContext;
import com.ecut.agentops.connector.ConnectorService;
import com.ecut.agentops.model.Connector;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/** 首次引导状态：按当前组织只读汇总连接器与拓扑就绪情况，不写入数据库。 */
@Service
public class OnboardingService {

    private final ConnectorService connectorService;
    private final ManagedTopologyService topologyService;

    public OnboardingService(ConnectorService connectorService, ManagedTopologyService topologyService) {
        this.connectorService = connectorService;
        this.topologyService = topologyService;
    }

    public record ConnectorStep(boolean ready, int total, int connected, String hint) {
    }

    public record TopologyStep(boolean ready, int versionNo, int nodeCount, int edgeCount,
                               String source, String hint) {
    }

    public record OnboardingView(boolean completed, ConnectorStep connectors, TopologyStep topology) {
    }

    @Transactional(readOnly = true)
    public OnboardingView status() {
        return status(AuthContext.orgId());
    }

    @Transactional(readOnly = true)
    public OnboardingView status(Long orgId) {
        Long org = orgId == null ? AuthContext.DEFAULT_ORG_ID : orgId;
        List<ConnectorService.ConnectorView> connectors = connectorService.list(org);
        int total = connectors.size();
        int connected = (int) connectors.stream()
                .filter(c -> Connector.STATUS_CONNECTED.equals(c.getStatus()))
                .count();
        boolean connectorsReady = connected > 0;
        String connectorHint = connectorsReady
                ? "连接器已就绪，诊断时可读取真实数据源"
                : "请先在「连接器」页填写配置并点击连接，至少接通一个真实数据源";

        ManagedTopologyService.VersionView latest = topologyService.latestViewOrNull(org);
        int versionNo = latest == null ? 0 : latest.versionNo();
        int nodeCount = latest == null || latest.nodes() == null ? 0 : latest.nodes().size();
        int edgeCount = latest == null || latest.edges() == null ? 0 : latest.edges().size();
        String source = latest == null ? null : latest.source();
        boolean seedOnly = ManagedTopologyService.SOURCE_SEED.equals(source)
                && !Long.valueOf(AuthContext.DEFAULT_ORG_ID).equals(org);
        boolean topologyReady = nodeCount > 0 && !seedOnly;
        String topologyHint;
        if (topologyReady) {
            topologyHint = "服务拓扑已就绪";
        } else if (seedOnly) {
            topologyHint = "当前是默认实验床拓扑种子，请按实际环境编辑拓扑或执行部署同步";
        } else {
            topologyHint = "请先在「服务拓扑」页添加服务节点或同步服务器部署";
        }
        return new OnboardingView(connectorsReady && topologyReady,
                new ConnectorStep(connectorsReady, total, connected, connectorHint),
                new TopologyStep(topologyReady, versionNo, nodeCount, edgeCount, source, topologyHint));
    }
}
