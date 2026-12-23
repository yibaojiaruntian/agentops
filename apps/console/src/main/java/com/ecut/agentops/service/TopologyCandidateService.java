package com.ecut.agentops.service;

import com.ecut.agentops.auth.AuthContext;
import com.ecut.agentops.mapper.TopologyCandidateMapper;
import com.ecut.agentops.mapper.TopologyVersionMapper;
import com.ecut.agentops.model.TopologyCandidate;
import com.ecut.agentops.model.TopologyEdge;
import com.ecut.agentops.model.TopologyNode;
import com.ecut.agentops.model.TopologyVersion;
import com.ecut.agentops.web.NotFoundException;
import com.ecut.agentops.web.dto.Dto;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 外部候选拓扑：导入、与当前版本做差异、人工确认应用或丢弃。
 * 受管拓扑是版本账本：候选只是"外部源现在看到什么"，确认后才会生成 candidate 版本。
 */
@Service
public class TopologyCandidateService {

    /** 确认应用后新版本/新节点/新边的来源标识。 */
    public static final String SOURCE_CANDIDATE = "candidate";
    public static final String NODE_SOURCE_EXTERNAL = "external";

    private static final Pattern SERVICE_NAME = Pattern.compile("[A-Za-z0-9._-]{1,128}");
    private static final Pattern SOURCE_NAME = Pattern.compile("[A-Za-z0-9._-]{1,64}");
    private static final Set<String> KINDS = Set.of("business", "middleware", "external");

    private final TopologyCandidateMapper candidateMapper;
    private final TopologyVersionMapper versionMapper;
    private final ManagedTopologyService topologyService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public TopologyCandidateService(TopologyCandidateMapper candidateMapper,
                                    TopologyVersionMapper versionMapper,
                                    ManagedTopologyService topologyService) {
        this.candidateMapper = candidateMapper;
        this.versionMapper = versionMapper;
        this.topologyService = topologyService;
    }

    /** 候选输入节点。 */
    public record CandidateNodeInput(String serviceName, String displayName, String kind) {
    }

    /** 候选输入边。 */
    public record CandidateEdgeInput(String fromService, String toService) {
    }

    /** 导入命令。 */
    public record ImportCommand(String source, String note, List<CandidateNodeInput> nodes,
                                List<CandidateEdgeInput> edges) {
    }

    /** 确认命令：按组开关 + 排除清单。 */
    public record ConfirmCommand(Boolean applyAddedNodes, Boolean applyReactivatedNodes,
                                 Boolean applyDeactivatedNodes, Boolean applyChangedNodes,
                                 Boolean applyAddedEdges, List<String> excludeNodes,
                                 List<String> excludeEdges, String note) {
        public boolean addedNodes() { return applyAddedNodes == null || applyAddedNodes; }
        public boolean reactivatedNodes() { return applyReactivatedNodes == null || applyReactivatedNodes; }
        public boolean deactivatedNodes() { return applyDeactivatedNodes == null || applyDeactivatedNodes; }
        public boolean changedNodes() { return applyChangedNodes == null || applyChangedNodes; }
        public boolean addedEdges() { return applyAddedEdges == null || applyAddedEdges; }
    }

    /** 差异中的节点项。 */
    public record NodeDiff(String serviceName, String displayName, String kind, String baselineKind,
                           String reason) {
    }

    /** 差异中的边项。 */
    public record EdgeDiff(String fromService, String toService) {
        public String key() { return fromService + "->" + toService; }
    }

    /** 候选差异（与当前最新版本对比）。 */
    public record CandidateDiff(List<NodeDiff> addedNodes, List<NodeDiff> reactivatedNodes,
                                List<NodeDiff> changedNodes, List<NodeDiff> deactivatedNodes,
                                List<NodeDiff> blockedNodes, List<EdgeDiff> addedEdges,
                                List<EdgeDiff> retainedEdges) {
    }

    /** 候选视图（含差异）。 */
    public record CandidateView(Long id, String source, String note, String status,
                                Long appliedVersionId, String createdAt,
                                CandidateDiff diff, Integer baselineVersionNo) {
    }

    /** 候选状态改为 applied 时记录的新版本。 */
    public record ConfirmResult(CandidateView candidate, ManagedTopologyService.VersionView version) {
    }

    /** 导入候选：校验后保存 pending，并返回与当前版本的差异。 */
    @Transactional
    public CandidateView importCandidate(ImportCommand cmd) {
        if (cmd == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        Long org = AuthContext.orgId();
        String source = requireSource(cmd.source());
        List<TopologyNode> nodes = normalizeNodes(cmd.nodes());
        List<TopologyEdge> edges = normalizeEdges(cmd.edges(), nodes);

        // 保证基线版本存在（与确认时的合并基线一致），避免"基线为空"导致的差异误判
        topologyService.currentView();
        String payload = serialize(nodes, edges);
        LocalDateTime now = LocalDateTime.now();
        TopologyCandidate c = new TopologyCandidate();
        c.setOrgId(org);
        c.setSource(source);
        c.setNote(truncate(cmd.note(), 255));
        c.setPayload(payload);
        c.setStatus(TopologyCandidate.STATUS_PENDING);
        c.setCreatedAt(now);
        candidateMapper.insert(c);
        return toView(c, org);
    }

    /** 当前组织候选列表（创建时间倒序），每条带基于当前版本的差异。 */
    @Transactional(readOnly = true)
    public List<CandidateView> list(String status) {
        Long org = AuthContext.orgId();
        List<CandidateView> out = new ArrayList<>();
        for (TopologyCandidate c : candidateMapper.selectByOrg(org)) {
            if (status != null && !status.isBlank()
                    && !status.trim().equalsIgnoreCase(c.getStatus())) {
                continue;
            }
            out.add(toView(c, org));
        }
        return out;
    }

    /** 候选详情（差异按当前最新版本重算）。 */
    @Transactional(readOnly = true)
    public CandidateView detail(Long id) {
        return toView(require(id, AuthContext.orgId()), AuthContext.orgId());
    }

    /** 丢弃候选：仅 pending 可丢弃。 */
    @Transactional
    public CandidateView discard(Long id) {
        Long org = AuthContext.orgId();
        TopologyCandidate c = require(id, org);
        if (!TopologyCandidate.STATUS_PENDING.equals(c.getStatus())) {
            throw new IllegalArgumentException("候选已处理（" + c.getStatus() + "），不能再丢弃");
        }
        candidateMapper.updateStatus(id, org, TopologyCandidate.STATUS_DISCARDED, null, LocalDateTime.now());
        return toView(require(id, org), org);
    }

    /** 确认应用：按选择合并差异并生成 candidate 版本；无结构变化返回 40001。 */
    @Transactional
    public ConfirmResult confirm(Long id, ConfirmCommand cmd) {
        Long org = AuthContext.orgId();
        TopologyCandidate c = require(id, org);
        if (!TopologyCandidate.STATUS_PENDING.equals(c.getStatus())) {
            throw new IllegalArgumentException("候选已处理（" + c.getStatus() + "），不能再次确认");
        }
        ConfirmCommand effective = cmd == null
                ? new ConfirmCommand(null, null, null, null, null, List.of(), List.of(), null) : cmd;
        ParsedCandidate parsed = parse(c.getPayload());
        // 先取当前快照（无版本时懒初始化种子），差异与合并必须基于同一基线
        ManagedTopologyService.TopologySnapshot base = topologyService.current();
        CandidateDiff diff = diffAgainst(ManagedTopologyService.VersionView.of(base), parsed);
        Set<String> excludeNodes = normalizeExcludes(effective.excludeNodes());
        Set<String> excludeEdges = normalizeExcludes(effective.excludeEdges());

        LocalDateTime now = LocalDateTime.now();

        Map<String, TopologyNode> byName = new LinkedHashMap<>();
        for (TopologyNode n : base.nodes()) {
            byName.put(n.getServiceName(), copyNode(n));
        }
        Map<String, TopologyEdge> edgeMap = new LinkedHashMap<>();
        for (TopologyEdge e : base.edges()) {
            edgeMap.put(edgeKey(e.getFromService(), e.getToService()), copyEdge(e));
        }

        boolean changed = false;
        // 新增节点
        if (effective.addedNodes()) {
            for (NodeDiff d : diff.addedNodes()) {
                if (excludeNodes.contains(d.serviceName())) continue;
                TopologyNode n = new TopologyNode();
                n.setServiceName(d.serviceName());
                n.setDisplayName(d.displayName());
                n.setKind(d.kind() == null ? "business" : d.kind());
                n.setSource(NODE_SOURCE_EXTERNAL);
                n.setLocked(false);
                n.setActive(true);
                n.setFirstSeenAt(now);
                n.setLastSeenAt(now);
                byName.put(d.serviceName(), n);
                changed = true;
            }
        }
        // 恢复节点
        if (effective.reactivatedNodes()) {
            for (NodeDiff d : diff.reactivatedNodes()) {
                if (excludeNodes.contains(d.serviceName())) continue;
                TopologyNode n = byName.get(d.serviceName());
                if (n != null && !n.isActive()) {
                    n.setActive(true);
                    n.setLastSeenAt(now);
                    changed = true;
                }
            }
        }
        // 属性变化
        if (effective.changedNodes()) {
            for (NodeDiff d : diff.changedNodes()) {
                if (excludeNodes.contains(d.serviceName())) continue;
                TopologyNode n = byName.get(d.serviceName());
                if (n != null && d.kind() != null && !d.kind().equals(n.getKind())) {
                    n.setKind(d.kind());
                    changed = true;
                }
            }
        }
        // 可下线节点（受保护组永不进入应用）
        if (effective.deactivatedNodes()) {
            for (NodeDiff d : diff.deactivatedNodes()) {
                if (excludeNodes.contains(d.serviceName())) continue;
                TopologyNode n = byName.get(d.serviceName());
                if (n != null && n.isActive()) {
                    n.setActive(false);
                    changed = true;
                }
            }
        }
        // 新增边
        if (effective.addedEdges()) {
            for (EdgeDiff d : diff.addedEdges()) {
                if (excludeEdges.contains(d.key())) continue;
                if (!byName.containsKey(d.fromService()) || !byName.containsKey(d.toService())) continue;
                String key = edgeKey(d.fromService(), d.toService());
                if (edgeMap.containsKey(key)) continue;
                TopologyEdge e = new TopologyEdge();
                e.setFromService(d.fromService());
                e.setToService(d.toService());
                e.setSource(NODE_SOURCE_EXTERNAL);
                e.setLocked(false);
                edgeMap.put(key, e);
                changed = true;
            }
        }

        if (!changed) {
            throw new IllegalArgumentException("没有可应用的候选变更");
        }

        String note = trimToNull(effective.note());
        String versionNote = note == null ? "确认外部候选：" + c.getSource() : note;
        ManagedTopologyService.TopologySnapshot saved = topologyService.saveCandidateVersion(
                new ArrayList<>(byName.values()), new ArrayList<>(edgeMap.values()), versionNote, now);
        candidateMapper.updateStatus(id, org, TopologyCandidate.STATUS_APPLIED,
                saved.version().getId(), now);
        return new ConfirmResult(toView(require(id, org), org),
                ManagedTopologyService.VersionView.of(saved));
    }

    private TopologyCandidate require(Long id, Long org) {
        TopologyCandidate c = id == null ? null : candidateMapper.selectByIdAndOrg(id, org);
        if (c == null) {
            throw new NotFoundException("候选拓扑不存在: " + id);
        }
        return c;
    }

    private CandidateView toView(TopologyCandidate c, Long org) {
        ParsedCandidate parsed = parse(c.getPayload());
        CandidateDiff diff = diffAgainstCurrent(org, parsed);
        Integer baselineNo = null;
        TopologyVersion latest = versionMapper.selectLatest(org);
        if (latest != null) {
            baselineNo = latest.getVersionNo();
        }
        return new CandidateView(c.getId(), c.getSource(), c.getNote(), c.getStatus(),
                c.getAppliedVersionId(), Dto.fmt(c.getCreatedAt()), diff, baselineNo);
    }

    /** 与当前最新版本计算差异。 */
    private CandidateDiff diffAgainstCurrent(Long org, ParsedCandidate candidate) {
        return diffAgainst(topologyService.latestViewOrNull(org), candidate);
    }

    /** 与指定版本视图计算差异（无版本时视为空基线）。 */
    private CandidateDiff diffAgainst(ManagedTopologyService.VersionView currentVersion, ParsedCandidate candidate) {
        Map<String, ManagedTopologyService.NodeView> baseNodes = new LinkedHashMap<>();
        Map<String, ManagedTopologyService.EdgeView> baseEdges = new LinkedHashMap<>();
        if (currentVersion != null) {
            for (ManagedTopologyService.NodeView n : currentVersion.nodes()) {
                baseNodes.put(n.serviceName(), n);
            }
            for (ManagedTopologyService.EdgeView e : currentVersion.edges()) {
                baseEdges.put(edgeKey(e.fromService(), e.toService()), e);
            }
        }
        Map<String, TopologyNode> candNodes = new LinkedHashMap<>();
        for (TopologyNode n : candidate.nodes()) {
            candNodes.put(n.getServiceName(), n);
        }
        Set<String> candEdgeKeys = new LinkedHashSet<>();
        for (TopologyEdge e : candidate.edges()) {
            candEdgeKeys.add(edgeKey(e.getFromService(), e.getToService()));
        }

        List<NodeDiff> added = new ArrayList<>();
        List<NodeDiff> reactivated = new ArrayList<>();
        List<NodeDiff> changed = new ArrayList<>();
        List<NodeDiff> deactivated = new ArrayList<>();
        List<NodeDiff> blocked = new ArrayList<>();
        for (TopologyNode n : candNodes.values()) {
            ManagedTopologyService.NodeView base = baseNodes.get(n.getServiceName());
            if (base == null) {
                added.add(new NodeDiff(n.getServiceName(), n.getDisplayName(), n.getKind(), null, "新增服务"));
                continue;
            }
            if (!base.active()) {
                reactivated.add(new NodeDiff(n.getServiceName(), n.getDisplayName(),
                        kindOrDefault(n.getKind()), base.kind(), "基线中为非活跃"));
            } else if (n.getKind() != null && base.kind() != null
                    && !normKind(n.getKind()).equals(base.kind())) {
                changed.add(new NodeDiff(n.getServiceName(), n.getDisplayName(),
                        normKind(n.getKind()), base.kind(), "kind 变化"));
            }
        }
        for (ManagedTopologyService.NodeView base : baseNodes.values()) {
            if (!base.active() || candNodes.containsKey(base.serviceName())) {
                continue;
            }
            // 保护规则：locked 或 manual 的节点不可被候选自动下线
            if (base.locked() || ManagedTopologyService.SOURCE_MANUAL.equals(base.source())) {
                blocked.add(new NodeDiff(base.serviceName(), base.displayName(), base.kind(),
                        base.kind(), base.locked() ? "已锁定，不可自动下线" : "人工维护，不可自动下线"));
            } else {
                deactivated.add(new NodeDiff(base.serviceName(), base.displayName(), base.kind(),
                        base.kind(), "候选未包含，建议下线"));
            }
        }

        List<EdgeDiff> addedEdges = new ArrayList<>();
        for (TopologyEdge e : candidate.edges()) {
            String key = edgeKey(e.getFromService(), e.getToService());
            if (!baseEdges.containsKey(key)) {
                addedEdges.add(new EdgeDiff(e.getFromService(), e.getToService()));
            }
        }
        List<EdgeDiff> retainedEdges = new ArrayList<>();
        for (Map.Entry<String, ManagedTopologyService.EdgeView> e : baseEdges.entrySet()) {
            if (!candEdgeKeys.contains(e.getKey())) {
                retainedEdges.add(new EdgeDiff(e.getValue().fromService(), e.getValue().toService()));
            }
        }
        return new CandidateDiff(added, reactivated, changed, deactivated, blocked,
                addedEdges, retainedEdges);
    }

    private static final class ParsedCandidate {
        private final List<TopologyNode> nodes;
        private final List<TopologyEdge> edges;
        ParsedCandidate(List<TopologyNode> nodes, List<TopologyEdge> edges) {
            this.nodes = nodes;
            this.edges = edges;
        }
        List<TopologyNode> nodes() { return nodes; }
        List<TopologyEdge> edges() { return edges; }
    }

    private List<TopologyNode> normalizeNodes(List<CandidateNodeInput> inputs) {
        if (inputs == null || inputs.isEmpty()) {
            throw new IllegalArgumentException("候选至少需要一个服务节点");
        }
        List<TopologyNode> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (CandidateNodeInput in : inputs) {
            if (in == null) {
                throw new IllegalArgumentException("节点不能为空");
            }
            String name = requireServiceName(in.serviceName(), "服务名");
            if (!seen.add(name)) {
                throw new IllegalArgumentException("服务名重复: " + name);
            }
            TopologyNode n = new TopologyNode();
            n.setServiceName(name);
            n.setDisplayName(trimToNull(in.displayName()));
            n.setKind(normKind(in.kind()));
            out.add(n);
        }
        return out;
    }

    private List<TopologyEdge> normalizeEdges(List<CandidateEdgeInput> inputs, List<TopologyNode> nodes) {
        Set<String> names = new LinkedHashSet<>();
        for (TopologyNode n : nodes) {
            names.add(n.getServiceName());
        }
        List<TopologyEdge> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        if (inputs == null) {
            return out;
        }
        for (CandidateEdgeInput in : inputs) {
            if (in == null) {
                throw new IllegalArgumentException("依赖边不能为空");
            }
            String from = requireServiceName(in.fromService(), "边的来源服务");
            String to = requireServiceName(in.toService(), "边的目标服务");
            if (!names.contains(from)) {
                throw new IllegalArgumentException("依赖边端点不存在: " + from);
            }
            if (!names.contains(to)) {
                throw new IllegalArgumentException("依赖边端点不存在: " + to);
            }
            if (from.equals(to)) {
                throw new IllegalArgumentException("依赖边不能指向自身: " + from);
            }
            String key = edgeKey(from, to);
            if (!seen.add(key)) {
                throw new IllegalArgumentException("依赖边重复: " + from + " -> " + to);
            }
            TopologyEdge e = new TopologyEdge();
            e.setFromService(from);
            e.setToService(to);
            e.setSource(NODE_SOURCE_EXTERNAL);
            e.setLocked(false);
            out.add(e);
        }
        return out;
    }

    private String serialize(List<TopologyNode> nodes, List<TopologyEdge> edges) {
        try {
            Map<String, Object> payload = new LinkedHashMap<>();
            List<Map<String, Object>> ns = new ArrayList<>();
            for (TopologyNode n : nodes) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("serviceName", n.getServiceName());
                m.put("displayName", n.getDisplayName());
                m.put("kind", n.getKind());
                ns.add(m);
            }
            List<Map<String, Object>> es = new ArrayList<>();
            for (TopologyEdge e : edges) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("fromService", e.getFromService());
                m.put("toService", e.getToService());
                es.add(m);
            }
            payload.put("nodes", ns);
            payload.put("edges", es);
            return objectMapper.writeValueAsString(payload);
        } catch (Exception e) {
            throw new IllegalArgumentException("候选序列化失败: " + e.getMessage());
        }
    }

    private ParsedCandidate parse(String payload) {
        List<TopologyNode> nodes = new ArrayList<>();
        List<TopologyEdge> edges = new ArrayList<>();
        try {
            JsonNode root = objectMapper.readTree(payload == null ? "{}" : payload);
            for (JsonNode n : root.path("nodes")) {
                TopologyNode node = new TopologyNode();
                node.setServiceName(n.path("serviceName").asText());
                String display = n.path("displayName").isNull() ? null : n.path("displayName").asText(null);
                node.setDisplayName(trimToNull(display));
                node.setKind(normKind(n.path("kind").asText(null)));
                if (!node.getServiceName().isBlank()) {
                    nodes.add(node);
                }
            }
            for (JsonNode e : root.path("edges")) {
                TopologyEdge edge = new TopologyEdge();
                edge.setFromService(e.path("fromService").asText());
                edge.setToService(e.path("toService").asText());
                if (!edge.getFromService().isBlank() && !edge.getToService().isBlank()) {
                    edges.add(edge);
                }
            }
        } catch (Exception e) {
            throw new IllegalArgumentException("候选载荷解析失败: " + e.getMessage());
        }
        return new ParsedCandidate(nodes, edges);
    }

    private static String requireServiceName(String raw, String label) {
        String value = raw == null ? "" : raw.trim();
        if (value.isEmpty()) {
            throw new IllegalArgumentException(label + "不能为空");
        }
        if (!SERVICE_NAME.matcher(value).matches()) {
            throw new IllegalArgumentException(label + "不合法: " + raw);
        }
        return value;
    }

    private static String requireSource(String raw) {
        String value = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        if (value.isEmpty()) {
            throw new IllegalArgumentException("缺少候选来源");
        }
        if (!SOURCE_NAME.matcher(value).matches()) {
            throw new IllegalArgumentException("候选来源不合法: " + raw);
        }
        return value;
    }

    private static String normKind(String raw) {
        if (raw == null || raw.isBlank()) return "business";
        String kind = raw.trim().toLowerCase(Locale.ROOT);
        if (!KINDS.contains(kind)) {
            throw new IllegalArgumentException("节点类型不合法: " + raw);
        }
        return kind;
    }

    private static String kindOrDefault(String kind) {
        return kind == null || kind.isBlank() ? "business" : kind;
    }

    private static Set<String> normalizeExcludes(List<String> raw) {
        Set<String> out = new LinkedHashSet<>();
        if (raw == null) return out;
        for (String s : raw) {
            if (s != null && !s.isBlank()) {
                out.add(s.trim());
            }
        }
        return out;
    }

    private static String trimToNull(String raw) {
        if (raw == null) return null;
        String v = raw.trim();
        return v.isEmpty() ? null : v;
    }

    private static String truncate(String raw, int max) {
        String v = trimToNull(raw);
        if (v == null) return null;
        return v.length() <= max ? v : v.substring(0, max);
    }

    private static String edgeKey(String from, String to) {
        return from + "->" + to;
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
