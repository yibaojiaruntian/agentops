package com.ecut.agentops.service;

import com.ecut.agentops.config.ProjectConfig;
import com.ecut.agentops.mapper.TopologySyncStateMapper;
import com.ecut.agentops.model.TopologyEdge;
import com.ecut.agentops.model.TopologyNode;
import com.ecut.agentops.model.TopologySyncState;
import com.ecut.agentops.web.dto.Dto;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 服务器部署同步：发现容器清单 → 过滤中间件 → 与最新拓扑版本合并。
 * 新服务加入为 discovered 节点；非手动且未锁定的消失节点标记 inactive；
 * 依赖边全部保留；仅结构变化时生成 deploy_sync 新版本。
 */
@Service
public class TopologySyncService {

    private final DeploymentDiscovery discovery;
    private final ManagedTopologyService managedTopologyService;
    private final TopologySyncStateMapper stateMapper;
    private final ProjectConfig config;

    public TopologySyncService(DeploymentDiscovery discovery,
                               ManagedTopologyService managedTopologyService,
                               TopologySyncStateMapper stateMapper,
                               ProjectConfig config) {
        this.discovery = discovery;
        this.managedTopologyService = managedTopologyService;
        this.stateMapper = stateMapper;
        this.config = config;
    }

    /** 同步结果。 */
    public record SyncResult(boolean changed, int added, int deactivated, int reactivated,
                             List<String> discovered, String message) {
    }

    /** 同步状态视图。 */
    public record SyncStateView(String lastAttemptAt, String lastSuccessAt, String lastStatus, String lastMessage) {
        public static SyncStateView of(TopologySyncState state) {
            if (state == null) {
                return new SyncStateView(null, null, null, null);
            }
            return new SyncStateView(Dto.fmt(state.getLastAttemptAt()), Dto.fmt(state.getLastSuccessAt()),
                    state.getLastStatus(), state.getLastMessage());
        }
    }

    /** 最近一次同步状态。 */
    @Transactional(readOnly = true)
    public SyncStateView state() {
        return SyncStateView.of(stateMapper.select());
    }

    /**
     * 执行一次部署同步。失败时记录 last_status=failed 并抛出 IllegalArgumentException（HTTP 400 可读消息）。
     */
    @Transactional(noRollbackFor = IllegalArgumentException.class)
    public SyncResult synchronize() {
        LocalDateTime now = LocalDateTime.now();
        if (!config.topologyDiscoveryEnabled()) {
            String message = "部署发现已停用（topology.discovery.enabled=false）";
            recordFailure(now, message);
            throw new IllegalArgumentException(message);
        }
        try {
            List<String> discovered = filterExcluded(discovery.discover());
            if (discovered.isEmpty()) {
                throw new IllegalStateException("过滤中间件后发现列表为空，已停止同步以避免误下线");
            }
            ManagedTopologyService.TopologySnapshot base = managedTopologyService.current();
            Map<String, TopologyNode> baseByName = new LinkedHashMap<>();
            for (TopologyNode node : base.nodes()) {
                baseByName.put(node.getServiceName(), node);
            }
            Set<String> discoveredSet = new LinkedHashSet<>(discovered);

            List<TopologyNode> nodes = new ArrayList<>();
            int added = 0;
            int deactivated = 0;
            int reactivated = 0;
            for (TopologyNode old : base.nodes()) {
                TopologyNode node = copyNode(old);
                String name = old.getServiceName();
                if (discoveredSet.contains(name)) {
                    node.setLastSeenAt(now);
                    if (!old.isActive()) {
                        node.setActive(true);
                        reactivated++;
                    }
                } else if (!old.isLocked() && !ManagedTopologyService.SOURCE_MANUAL.equals(old.getSource())) {
                    if (old.isActive()) {
                        node.setActive(false);
                        deactivated++;
                    }
                }
                nodes.add(node);
            }
            for (String name : discovered) {
                if (baseByName.containsKey(name)) {
                    continue;
                }
                TopologyNode node = new TopologyNode();
                node.setServiceName(name);
                node.setKind("business");
                node.setSource(ManagedTopologyService.NODE_SOURCE_DISCOVERED);
                node.setLocked(false);
                node.setActive(true);
                node.setFirstSeenAt(now);
                node.setLastSeenAt(now);
                nodes.add(node);
                added++;
            }
            List<TopologyEdge> edges = base.edges().stream().map(TopologySyncService::copyEdge).toList();

            boolean changed = !signature(base.nodes(), base.edges()).equals(signature(nodes, edges));
            String message;
            if (changed) {
                String note = "部署同步：发现 " + discovered.size() + " 个服务"
                        + (added > 0 ? "，新增 " + added : "")
                        + (deactivated > 0 ? "，下线 " + deactivated : "")
                        + (reactivated > 0 ? "，恢复 " + reactivated : "");
                managedTopologyService.saveSyncVersion(nodes, edges, note, now);
                message = note;
            } else {
                message = "部署无结构变化（发现 " + discovered.size() + " 个服务）";
            }
            recordSuccess(now, message);
            return new SyncResult(changed, added, deactivated, reactivated, discovered, message);
        } catch (RuntimeException e) {
            String message = readableMessage(e);
            recordFailure(now, message);
            throw new IllegalArgumentException(message);
        }
    }

    private List<String> filterExcluded(List<String> raw) {
        Set<String> excluded = new HashSet<>();
        for (String name : config.topologyExcludeNames()) {
            if (name != null && !name.isBlank()) {
                excluded.add(name.trim().toLowerCase(Locale.ROOT));
            }
        }
        List<String> out = new ArrayList<>();
        if (raw != null) {
            for (String name : raw) {
                if (name == null) {
                    continue;
                }
                String trimmed = name.trim();
                if (trimmed.isEmpty()) {
                    continue;
                }
                if (!excluded.contains(trimmed.toLowerCase(Locale.ROOT)) && !out.contains(trimmed)) {
                    out.add(trimmed);
                }
            }
        }
        return out;
    }

    private static String signature(List<TopologyNode> nodes, List<TopologyEdge> edges) {
        StringBuilder sb = new StringBuilder();
        nodes.stream()
                .sorted(Comparator.comparing(TopologyNode::getServiceName))
                .forEach(n -> sb.append("N|").append(n.getServiceName())
                        .append('|').append(n.getDisplayName() == null ? "" : n.getDisplayName())
                        .append('|').append(n.getKind() == null ? "" : n.getKind())
                        .append('|').append(n.getSource() == null ? "" : n.getSource())
                        .append('|').append(n.isLocked())
                        .append('|').append(n.isActive()).append('\n'));
        edges.stream()
                .sorted(Comparator.comparing((TopologyEdge e) -> e.getFromService())
                        .thenComparing(TopologyEdge::getToService))
                .forEach(e -> sb.append("E|").append(e.getFromService())
                        .append('|').append(e.getToService())
                        .append('|').append(e.getSource() == null ? "" : e.getSource())
                        .append('|').append(e.isLocked()).append('\n'));
        return sb.toString();
    }

    private void recordSuccess(LocalDateTime now, String message) {
        TopologySyncState state = stateMapper.select();
        if (state == null) {
            state = new TopologySyncState();
            state.setLastAttemptAt(now);
            state.setLastSuccessAt(now);
            state.setLastStatus("success");
            state.setLastMessage(truncate(message, 500));
            stateMapper.insert(state);
        } else {
            state.setLastAttemptAt(now);
            state.setLastSuccessAt(now);
            state.setLastStatus("success");
            state.setLastMessage(truncate(message, 500));
            stateMapper.update(state);
        }
    }

    private void recordFailure(LocalDateTime now, String message) {
        TopologySyncState state = stateMapper.select();
        if (state == null) {
            state = new TopologySyncState();
            state.setLastAttemptAt(now);
            state.setLastStatus("failed");
            state.setLastMessage(truncate(message, 500));
            stateMapper.insert(state);
        } else {
            state.setLastAttemptAt(now);
            state.setLastStatus("failed");
            state.setLastMessage(truncate(message, 500));
            stateMapper.update(state);
        }
    }

    private static String readableMessage(Throwable e) {
        String message = e.getMessage();
        if (message == null || message.isBlank()) {
            message = e.getClass().getSimpleName();
        }
        return truncate("部署同步失败：" + message, 500);
    }

    private static String truncate(String raw, int max) {
        if (raw == null) {
            return null;
        }
        return raw.length() <= max ? raw : raw.substring(0, max);
    }

    private static TopologyNode copyNode(TopologyNode src) {
        TopologyNode n = new TopologyNode();
        n.setServiceName(src.getServiceName());
        n.setDisplayName(src.getDisplayName());
        n.setKind(src.getKind());
        n.setSource(src.getSource());
        n.setLocked(src.isLocked());
        n.setActive(src.isActive());
        n.setFirstSeenAt(src.getFirstSeenAt());
        n.setLastSeenAt(src.getLastSeenAt());
        return n;
    }

    private static TopologyEdge copyEdge(TopologyEdge src) {
        TopologyEdge e = new TopologyEdge();
        e.setFromService(src.getFromService());
        e.setToService(src.getToService());
        e.setSource(src.getSource());
        e.setLocked(src.isLocked());
        return e;
    }
}
