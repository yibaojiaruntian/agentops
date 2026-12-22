package com.ecut.agentops.connector;

import com.ecut.agentops.model.TopologyEdge;
import com.ecut.agentops.model.TopologyNode;
import com.ecut.agentops.service.ManagedTopologyService;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 服务拓扑适配器（真实源）：读取受管拓扑版本账本的 active 节点与两端 active 的依赖边。
 * 不伪造数据：组织没有可用拓扑版本时返回可读错误。
 */
@Component
public class ManagedTopologyConnectorAdapter implements ConnectorAdapter {

    public static final String TYPE = "service-topology";
    public static final String PROVIDER = "ManagedTopology";

    private final ManagedTopologyService topologyService;

    public ManagedTopologyConnectorAdapter(ManagedTopologyService topologyService) {
        this.topologyService = topologyService;
    }

    @Override public String type() { return TYPE; }
    @Override public String provider() { return PROVIDER; }
    @Override public String category() { return com.ecut.agentops.model.Connector.CATEGORY_MONITORING; }
    @Override public String displayName() { return "服务拓扑账本"; }
    @Override public String description() {
        return "读取受管服务拓扑版本账本（active 节点与依赖边），用于服务目录与外部候选差异确认";
    }
    @Override public Set<String> capabilities() { return Set.of(Query.CAP_TOPOLOGY); }
    @Override public boolean mock() { return false; }
    @Override public int priority() { return 50; }

    @Override
    public ProbeResult probe(ConnectorContext context) {
        long start = System.currentTimeMillis();
        try {
            ManagedTopologyService.VersionView view = latest(context);
            if (view == null) {
                return ProbeResult.failed("当前组织没有受管拓扑版本", 0);
            }
            return ProbeResult.ok(System.currentTimeMillis() - start);
        } catch (Exception e) {
            return ProbeResult.failed(e.getMessage(), System.currentTimeMillis() - start);
        }
    }

    @Override
    public String describeQuery(Query.QueryRequest request, ConnectorContext context) {
        try {
            ManagedTopologyService.VersionView view = latest(context);
            if (view == null) {
                return "受管拓扑（无版本）";
            }
            return "受管拓扑版本 v" + view.versionNo() + "（" + view.source() + "）";
        } catch (Exception e) {
            return "受管拓扑";
        }
    }

    @Override
    public Query.QueryResult execute(Query.QueryRequest request, ConnectorContext context) {
        try {
            ManagedTopologyService.VersionView view = latest(context);
            if (view == null) {
                return Query.QueryResult.failure(TYPE, false, "当前组织没有受管拓扑版本，无法提供服务拓扑");
            }
            List<Query.TopologyNode> nodes = new ArrayList<>();
            Set<String> activeNames = new LinkedHashSet<>();
            for (ManagedTopologyService.NodeView node : view.nodes()) {
                if (!node.active()) {
                    continue;
                }
                activeNames.add(node.serviceName());
                nodes.add(new Query.TopologyNode(node.serviceName(), node.kind(), java.util.Map.of()));
            }
            List<Query.TopologyEdge> edges = new ArrayList<>();
            for (ManagedTopologyService.EdgeView edge : view.edges()) {
                if (!activeNames.contains(edge.fromService()) || !activeNames.contains(edge.toService())) {
                    continue;
                }
                edges.add(new Query.TopologyEdge(edge.fromService(), edge.toService(), edge.source(),
                        java.util.Map.of()));
            }
            return Query.QueryResult.ofTopology(TYPE,
                    new Query.TopologyPayload(nodes, edges, TYPE), false);
        } catch (Exception e) {
            return Query.QueryResult.failure(TYPE, false, "服务拓扑查询失败: " + e.getMessage());
        }
    }

    /** 取当前组织最新拓扑版本视图；无版本返回 null（不触发种子写入）。 */
    private ManagedTopologyService.VersionView latest(ConnectorContext context) {
        Long orgId = context == null ? null : context.orgId();
        return topologyService.latestViewOrNull(orgId);
    }
}
