package com.ecut.agentops.service;

import com.ecut.agentops.auth.AuthContext;
import com.ecut.agentops.mapper.IncidentMapper;
import com.ecut.agentops.model.Incident;
import com.ecut.agentops.model.IncidentSource;
import com.ecut.agentops.model.TopologyEdge;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 告警轻量关联：同一时间簇（事故开始时间前后 5 分钟）内，按受管静态拓扑的上下游
 * 可达关系，把症状服务的事故挂到同一事故组 / 根因事故；诊断只在根因事故上执行。
 *
 * <p>关联只做归一化，不合并事故记录、不丢弃任何告警：症状事故保留自己的告警并按
 * parent_incident_id 指向根因事故。根因选择顺序：
 * 1) 拓扑上位于更下游（组内其它服务没有从它出发可达的）优先；
 * 2) 非延迟类告警（资源/异常类）优先于延迟类告警；
 * 3) 更早开始的事故优先；4) 更小的事故 id 优先。
 */
@Service
public class IncidentCorrelationService {

    /** 时间簇窗口（秒）：事故开始时间前后各 5 分钟。 */
    public static final int CLUSTER_WINDOW_SECONDS = 300;

    private final IncidentMapper incidentMapper;
    private final ManagedTopologyService topologyService;

    public IncidentCorrelationService(IncidentMapper incidentMapper,
                                      ManagedTopologyService topologyService) {
        this.incidentMapper = incidentMapper;
        this.topologyService = topologyService;
    }

    /** 关联结果：未成组时 incidentGroup/parentIncidentId 为 null。 */
    public record LinkResult(String incidentGroup, Long rootIncidentId, Long parentIncidentId,
                             List<Long> memberIds) {
        public boolean grouped() {
            return incidentGroup != null;
        }
    }

    /**
     * 对新建的告警事故做轻量关联：查找时间簇内静态拓扑可达的既有告警事故，
     * 组成/加入事故组，确定根因事故并回写根因/症状关系。
     */
    @Transactional
    public LinkResult linkNewIncident(Incident incident) {
        if (incident == null || incident.getId() == null) {
            return new LinkResult(null, null, null, List.of());
        }
        Long orgId = incident.getOrgId() == null ? AuthContext.DEFAULT_ORG_ID : incident.getOrgId();
        String service = incident.getServiceName();
        LocalDateTime anchor = incident.getStartedAt();
        if (service == null || service.isBlank() || anchor == null) {
            return new LinkResult(null, incident.getId(), null, List.of(incident.getId()));
        }

        List<TopologyEdge> edges = topologyEdges(incident, orgId);
        Set<String> related = relatedServices(service, edges);

        LocalDateTime from = anchor.minusSeconds(CLUSTER_WINDOW_SECONDS);
        LocalDateTime to = anchor.plusSeconds(CLUSTER_WINDOW_SECONDS);
        List<Incident> candidates = incidentMapper.selectAlertIncidentsBetween(orgId, from, to);
        if (candidates == null) {
            candidates = List.of();
        }

        // 事故组成员（时间簇内、非同服务、非手动、静态拓扑可达的告警事故 + 新事故）
        Map<Long, Incident> members = new LinkedHashMap<>();
        members.put(incident.getId(), incident);
        for (Incident c : candidates) {
            if (c == null || c.getId() == null || c.getId().equals(incident.getId())) {
                continue;
            }
            if (c.getSource() == IncidentSource.manual) {
                continue;
            }
            String svc = c.getServiceName();
            if (svc == null || svc.isBlank() || svc.equals(service)) {
                continue;
            }
            if (!related.contains(svc)) {
                continue;
            }
            if (!withinWindow(c, anchor)) {
                continue;
            }
            members.put(c.getId(), c);
        }
        if (members.size() <= 1) {
            return new LinkResult(null, incident.getId(), null, List.of(incident.getId()));
        }

        // 将成员既有的同组事故一并纳入（例如新事故把两个既有事故组接在一起，或根因换了）。
        Map<Long, Incident> union = new LinkedHashMap<>(members);
        Set<String> existingGroups = new LinkedHashSet<>();
        for (Incident m : members.values()) {
            if (m.getIncidentGroup() != null && !m.getIncidentGroup().isBlank()) {
                existingGroups.add(m.getIncidentGroup());
            }
        }
        for (String key : existingGroups) {
            for (Incident other : incidentMapper.selectByGroup(orgId, key)) {
                if (other != null && other.getId() != null) {
                    union.putIfAbsent(other.getId(), other);
                }
            }
        }

        long minId = union.keySet().stream().mapToLong(Long::longValue).min()
                .orElse(incident.getId());
        String groupKey = "GRP-" + minId;
        Incident root = pickRoot(members.values(), edges);
        LocalDateTime now = LocalDateTime.now();
        for (Incident m : union.values()) {
            Long parent = Objects.equals(m.getId(), root.getId()) ? null : root.getId();
            boolean changed = !groupKey.equals(m.getIncidentGroup())
                    || !Objects.equals(parent, m.getParentIncidentId());
            if (changed) {
                incidentMapper.updateGroup(m.getId(), groupKey, parent, now);
            }
            m.setIncidentGroup(groupKey);
            m.setParentIncidentId(parent);
        }
        return new LinkResult(groupKey, root.getId(), incident.getParentIncidentId(),
                List.copyOf(members.keySet()));
    }

    private List<TopologyEdge> topologyEdges(Incident incident, Long orgId) {
        try {
            ManagedTopologyService.TopologySnapshot snapshot = topologyService.resolveForIncident(incident);
            if (snapshot == null) {
                return List.of();
            }
            List<TopologyEdge> edges = topologyService.activeEdges(snapshot);
            return edges == null ? List.of() : edges;
        } catch (RuntimeException e) {
            // 拓扑不可用时不强行关联，事故保持独立
            return List.of();
        }
    }

    private static boolean withinWindow(Incident candidate, LocalDateTime anchor) {
        LocalDateTime started = candidate.getStartedAt() != null
                ? candidate.getStartedAt() : candidate.getCreatedAt();
        if (started == null) {
            return false;
        }
        return Math.abs(Duration.between(anchor, started).getSeconds()) <= CLUSTER_WINDOW_SECONDS;
    }

    /** 与目标服务在静态拓扑上存在任一方向可达路径的服务集合（不含自身）。 */
    static Set<String> relatedServices(String service, List<TopologyEdge> edges) {
        Set<String> out = new LinkedHashSet<>(reachableFrom(service, edges));
        if (edges == null) {
            return out;
        }
        List<TopologyEdge> reversed = new ArrayList<>();
        for (TopologyEdge e : edges) {
            TopologyEdge r = new TopologyEdge();
            r.setFromService(e.getToService());
            r.setToService(e.getFromService());
            reversed.add(r);
        }
        out.addAll(reachableFrom(service, reversed));
        out.remove(service);
        return out;
    }

    static Set<String> reachableFrom(String start, List<TopologyEdge> edges) {
        Set<String> out = new LinkedHashSet<>();
        if (start == null || start.isBlank() || edges == null || edges.isEmpty()) {
            return out;
        }
        Map<String, Set<String>> adjacency = new HashMap<>();
        for (TopologyEdge e : edges) {
            if (e.getFromService() == null || e.getToService() == null) {
                continue;
            }
            adjacency.computeIfAbsent(e.getFromService(), k -> new LinkedHashSet<>())
                    .add(e.getToService());
        }
        Deque<String> queue = new ArrayDeque<>();
        Set<String> seen = new HashSet<>();
        queue.add(start);
        seen.add(start);
        while (!queue.isEmpty()) {
            String cur = queue.poll();
            for (String next : adjacency.getOrDefault(cur, Set.of())) {
                if (seen.add(next)) {
                    out.add(next);
                    queue.add(next);
                }
            }
        }
        return out;
    }

    /** 从事故组成员中选根因事故（规则见类注释）。 */
    static Incident pickRoot(Collection<Incident> members, List<TopologyEdge> edges) {
        List<Incident> list = new ArrayList<>(members);
        Map<Long, Integer> downstreamCounts = new HashMap<>();
        for (Incident m : list) {
            Set<String> reach = reachableFrom(m.getServiceName(), edges);
            int count = 0;
            for (Incident other : list) {
                if (Objects.equals(other.getId(), m.getId())) {
                    continue;
                }
                if (other.getServiceName() != null
                        && !other.getServiceName().equals(m.getServiceName())
                        && reach.contains(other.getServiceName())) {
                    count++;
                }
            }
            downstreamCounts.put(m.getId(), count);
        }
        list.sort(Comparator
                .comparingInt((Incident i) -> downstreamCounts.getOrDefault(i.getId(), 0))
                .thenComparingInt(i -> isLatencyAlert(i.getTitle()) ? 1 : 0)
                .thenComparing(i -> i.getStartedAt() == null ? LocalDateTime.MAX : i.getStartedAt())
                .thenComparing(i -> i.getId() == null ? Long.MAX_VALUE : i.getId()));
        return list.get(0);
    }

    /** 延迟类告警更可能是级联症状；资源/异常类告警优先作为根因。 */
    static boolean isLatencyAlert(String title) {
        if (title == null) {
            return false;
        }
        String lower = title.toLowerCase();
        return lower.contains("latency") || lower.contains("p95") || lower.contains("avg");
    }
}
