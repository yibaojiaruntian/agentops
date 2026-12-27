package com.ecut.agentops.service;

import com.ecut.agentops.auth.AuthContext;
import com.ecut.agentops.mapper.TopologyEdgeMapper;
import com.ecut.agentops.mapper.TopologyNodeMapper;
import com.ecut.agentops.mapper.TopologyVersionMapper;
import com.ecut.agentops.model.Incident;
import com.ecut.agentops.model.TopologyEdge;
import com.ecut.agentops.model.TopologyNode;
import com.ecut.agentops.model.TopologyVersion;
import com.ecut.agentops.web.NotFoundException;
import com.ecut.agentops.web.dto.Dto;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 受管服务拓扑：版本快照、初始种子、人工保存、回滚与按事故时间取版本。
 * 参考 Backstage Software Catalog 的实体关系模型，裁剪为节点 + 依赖边 + 版本快照。
 */
@Service
public class ManagedTopologyService {

    public static final String SOURCE_SEED = "seed";
    public static final String SOURCE_MANUAL = "manual";
    public static final String SOURCE_DEPLOY_SYNC = "deploy_sync";
    public static final String SOURCE_ROLLBACK = "rollback";
    /** 确认外部候选拓扑后生成的新版本来源。 */
    public static final String SOURCE_CANDIDATE = "candidate";
    public static final String NODE_SOURCE_DISCOVERED = "discovered";

    private static final Pattern SERVICE_NAME = Pattern.compile("[A-Za-z0-9._-]{1,128}");
    private static final Set<String> KINDS = Set.of("business", "middleware", "external");

    private final TopologyVersionMapper versionMapper;
    private final TopologyNodeMapper nodeMapper;
    private final TopologyEdgeMapper edgeMapper;

    public ManagedTopologyService(TopologyVersionMapper versionMapper,
                                  TopologyNodeMapper nodeMapper,
                                  TopologyEdgeMapper edgeMapper) {
        this.versionMapper = versionMapper;
        this.nodeMapper = nodeMapper;
        this.edgeMapper = edgeMapper;
    }

    /** 人工保存输入节点。 */
    public record NodeInput(String serviceName, String displayName, String kind, Boolean locked, Boolean active) {
    }

    /** 人工保存输入边。 */
    public record EdgeInput(String fromService, String toService, Boolean locked) {
    }

    /** 人工保存命令。 */
    public record SaveCommand(List<NodeInput> nodes, List<EdgeInput> edges, String note,
                              LocalDateTime effectiveFrom) {
    }

    /** 版本快照（实体列表）。 */
    public record TopologySnapshot(TopologyVersion version, List<TopologyNode> nodes, List<TopologyEdge> edges) {
    }

    /** 对外节点视图。 */
    public record NodeView(String serviceName, String displayName, String kind, String source,
                           boolean locked, boolean active, String firstSeenAt, String lastSeenAt) {
        public static NodeView of(TopologyNode n) {
            return new NodeView(n.getServiceName(), n.getDisplayName(), n.getKind(), n.getSource(),
                    n.isLocked(), n.isActive(), Dto.fmt(n.getFirstSeenAt()), Dto.fmt(n.getLastSeenAt()));
        }
    }

    /** 对外边视图。 */
    public record EdgeView(String fromService, String toService, String source, boolean locked) {
        public static EdgeView of(TopologyEdge e) {
            return new EdgeView(e.getFromService(), e.getToService(), e.getSource(), e.isLocked());
        }
    }

    /** 对外版本视图。 */
    public record VersionView(Long id, int versionNo, String effectiveFrom, String source, String note,
                              String createdAt, List<NodeView> nodes, List<EdgeView> edges) {
        public static VersionView of(TopologySnapshot s) {
            TopologyVersion v = s.version();
            return new VersionView(v.getId(), v.getVersionNo() == null ? 0 : v.getVersionNo(),
                    Dto.fmt(v.getEffectiveFrom()), v.getSource(), v.getNote(), Dto.fmt(v.getCreatedAt()),
                    s.nodes().stream().map(NodeView::of).toList(),
                    s.edges().stream().map(EdgeView::of).toList());
        }
    }

    /** 为当前组织确保种子版本存在。 */
    @Transactional
    public TopologySnapshot ensureSeed() {
        return ensureSeed(AuthContext.orgId());
    }

    /**
     * 为指定组织确保种子版本存在：
     * 无版本时写入实验床 6 个业务服务 + rabbitmq 中间件与已知依赖边（共 7 节点 9 边）；
     * 最新版本仍是旧种子（缺 rabbitmq 节点）时自动补写新种子版本（版本号递增）。
     */
    @Transactional
    public TopologySnapshot ensureSeed(Long orgId) {
        TopologyVersion latest = versionMapper.selectLatest(orgId);
        if (latest != null) {
            TopologySnapshot snapshot = load(latest);
            boolean legacySeed = SOURCE_SEED.equals(latest.getSource())
                    && snapshot.nodes().stream().noneMatch(n -> "rabbitmq".equals(n.getServiceName()));
            return legacySeed ? writeSeed(orgId) : snapshot;
        }
        return writeSeed(orgId);
    }

    private TopologySnapshot writeSeed(Long orgId) {
        LocalDateTime now = LocalDateTime.now();
        List<TopologyNode> nodes = new ArrayList<>();
        for (String service : List.of("gateway-service", "user-service", "product-service",
                "order-service", "payment-service", "notify-service")) {
            nodes.add(seedNode(service, "business", now));
        }
        // RabbitMQ 是异步链路中间件：order-service 发布 order.created，notify-service 消费。
        // 锁定：容器发现会过滤中间件（mysql/redis/rabbitmq），不锁会被部署同步误标为下线。
        TopologyNode rabbitmq = seedNode("rabbitmq", "middleware", now);
        rabbitmq.setLocked(true);
        nodes.add(rabbitmq);
        List<TopologyEdge> edges = new ArrayList<>();
        for (String[] pair : List.of(
                new String[]{"gateway-service", "user-service"},
                new String[]{"gateway-service", "product-service"},
                new String[]{"gateway-service", "order-service"},
                new String[]{"order-service", "product-service"},
                new String[]{"order-service", "payment-service"},
                new String[]{"order-service", "notify-service"},
                new String[]{"payment-service", "product-service"},
                new String[]{"order-service", "rabbitmq"},
                new String[]{"rabbitmq", "notify-service"})) {
            TopologyEdge e = new TopologyEdge();
            e.setFromService(pair[0]);
            e.setToService(pair[1]);
            e.setSource(SOURCE_SEED);
            e.setLocked(false);
            edges.add(e);
        }
        return writeVersion(orgId, SOURCE_SEED, "初始实验床拓扑（含 RabbitMQ 中间件与发布/消费依赖）",
                now, nodes, edges);
    }

    private static TopologyNode seedNode(String service, String kind, LocalDateTime now) {
        TopologyNode n = new TopologyNode();
        n.setServiceName(service);
        n.setKind(kind);
        n.setSource(SOURCE_SEED);
        n.setLocked(false);
        n.setActive(true);
        n.setFirstSeenAt(now);
        n.setLastSeenAt(now);
        return n;
    }

    /** 当前组织最新拓扑（无版本时自动初始化种子）。 */
    @Transactional
    public TopologySnapshot current() {
        Long orgId = AuthContext.orgId();
        TopologyVersion latest = versionMapper.selectLatest(orgId);
        if (latest == null) {
            return ensureSeed(orgId);
        }
        return load(latest);
    }

    /** 当前最新拓扑视图；无版本时在可写事务中懒初始化种子。 */
    @Transactional
    public VersionView currentView() {
        return VersionView.of(current());
    }

    /** 按事故开始时间取生效版本；早于所有版本时取最早版本。 */
    @Transactional(readOnly = true)
    public TopologySnapshot resolveForIncident(Incident incident) {
        Long orgId = incident == null || incident.getOrgId() == null ? AuthContext.orgId() : incident.getOrgId();
        TopologyVersion version;
        if (incident == null || incident.getStartedAt() == null) {
            version = versionMapper.selectLatest(orgId);
        } else {
            version = versionMapper.selectEffectiveAt(orgId, incident.getStartedAt());
            if (version == null) {
                version = versionMapper.selectEarliest(orgId);
            }
        }
        return version == null ? null : load(version);
    }

    /** 最新版本视图；无版本返回 null，不触发种子初始化。 */
    @Transactional(readOnly = true)
    public VersionView latestViewOrNull(Long orgId) {
        Long target = orgId == null ? AuthContext.orgId() : orgId;
        TopologyVersion latest = versionMapper.selectLatest(target);
        return latest == null ? null : VersionView.of(load(latest));
    }

    /** 全部版本（倒序，含节点与边）。 */
    @Transactional(readOnly = true)
    public List<VersionView> listVersions() {
        List<VersionView> out = new ArrayList<>();
        for (TopologyVersion v : versionMapper.selectAll(AuthContext.orgId())) {
            out.add(VersionView.of(load(v)));
        }
        return out;
    }

    /** 人工保存拓扑草稿，生成 source=manual 新版本。 */
    @Transactional
    public TopologySnapshot saveManual(SaveCommand cmd) {
        if (cmd == null || cmd.nodes() == null || cmd.nodes().isEmpty()) {
            throw new IllegalArgumentException("拓扑至少需要一个服务节点");
        }
        if (versionMapper.count(AuthContext.orgId()) == 0) {
            ensureSeed(AuthContext.orgId());
        }
        TopologySnapshot base = current();
        Map<String, TopologyNode> oldNodes = new LinkedHashMap<>();
        for (TopologyNode n : base.nodes()) {
            oldNodes.put(n.getServiceName(), n);
        }
        Map<String, TopologyEdge> oldEdges = new LinkedHashMap<>();
        for (TopologyEdge e : base.edges()) {
            oldEdges.put(edgeKey(e.getFromService(), e.getToService()), e);
        }

        LocalDateTime now = LocalDateTime.now();
        Set<String> names = new LinkedHashSet<>();
        List<TopologyNode> nodes = new ArrayList<>();
        for (NodeInput input : cmd.nodes()) {
            if (input == null) {
                throw new IllegalArgumentException("节点不能为空");
            }
            String name = requireServiceName(input.serviceName(), "服务名");
            if (!names.add(name)) {
                throw new IllegalArgumentException("服务名重复: " + name);
            }
            TopologyNode old = oldNodes.get(name);
            TopologyNode n = new TopologyNode();
            n.setServiceName(name);
            n.setDisplayName(trimToNull(input.displayName()));
            n.setKind(normalizeKind(input.kind()));
            n.setSource(old == null ? SOURCE_MANUAL : old.getSource());
            n.setLocked(input.locked() != null && input.locked());
            n.setActive(input.active() == null || input.active());
            n.setFirstSeenAt(old == null ? now : old.getFirstSeenAt());
            n.setLastSeenAt(old == null ? null : old.getLastSeenAt());
            // 如果没有指定 locked 且旧节点锁定，但显式取消时以用户输入为准
            nodes.add(n);
        }

        Set<String> edgeKeys = new LinkedHashSet<>();
        List<TopologyEdge> edges = new ArrayList<>();
        if (cmd.edges() != null) {
            for (EdgeInput input : cmd.edges()) {
                if (input == null) {
                    throw new IllegalArgumentException("依赖边不能为空");
                }
                String from = requireServiceName(input.fromService(), "边的来源服务");
                String to = requireServiceName(input.toService(), "边的目标服务");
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
                if (!edgeKeys.add(key)) {
                    throw new IllegalArgumentException("依赖边重复: " + from + " -> " + to);
                }
                TopologyEdge old = oldEdges.get(key);
                TopologyEdge e = new TopologyEdge();
                e.setFromService(from);
                e.setToService(to);
                e.setSource(old == null ? SOURCE_MANUAL : old.getSource());
                e.setLocked(input.locked() != null && input.locked());
                edges.add(e);
            }
        }
        String note = trimToNull(cmd.note());
        LocalDateTime effectiveFrom = cmd.effectiveFrom() == null ? now : cmd.effectiveFrom();
        return writeVersion(AuthContext.orgId(), SOURCE_MANUAL, note == null ? "人工编辑拓扑" : note, effectiveFrom, nodes, edges);
    }

    /** 回滚：复制目标版本内容生成新版本。 */
    @Transactional
    public TopologySnapshot rollback(Long versionId) {
        Long orgId = AuthContext.orgId();
        TopologyVersion target = versionMapper.selectByIdAndOrg(versionId, orgId);
        if (target == null) {
            throw new NotFoundException("拓扑版本不存在: " + versionId);
        }
        TopologySnapshot snapshot = load(target);
        LocalDateTime now = LocalDateTime.now();
        return writeVersion(orgId, SOURCE_ROLLBACK, "回滚到版本 v" + target.getVersionNo(), now,
                snapshot.nodes(), snapshot.edges());
    }

    /** 部署同步生成新版本（同步服务已完成合并与校验）。 */
    @Transactional
    public TopologySnapshot saveSyncVersion(List<TopologyNode> nodes, List<TopologyEdge> edges,
                                            String note, LocalDateTime effectiveFrom) {
        return writeVersion(AuthContext.orgId(), SOURCE_DEPLOY_SYNC, note, effectiveFrom, nodes, edges);
    }

    /** 确认外部候选拓扑后生成新版本（候选服务已完成合并与校验）。 */
    @Transactional
    public TopologySnapshot saveCandidateVersion(List<TopologyNode> nodes, List<TopologyEdge> edges,
                                                 String note, LocalDateTime effectiveFrom) {
        return writeVersion(AuthContext.orgId(), SOURCE_CANDIDATE, note, effectiveFrom, nodes, edges);
    }

    /** 生效版本中的 active 节点名集合。 */
    public Set<String> activeServiceNames(TopologySnapshot snapshot) {
        Set<String> out = new LinkedHashSet<>();
        if (snapshot == null) return out;
        for (TopologyNode n : snapshot.nodes()) {
            if (n.isActive()) out.add(n.getServiceName());
        }
        return out;
    }

    /** 生效版本中两端均 active 的边。 */
    public List<TopologyEdge> activeEdges(TopologySnapshot snapshot) {
        if (snapshot == null) return List.of();
        Set<String> active = activeServiceNames(snapshot);
        List<TopologyEdge> out = new ArrayList<>();
        for (TopologyEdge e : snapshot.edges()) {
            if (active.contains(e.getFromService()) && active.contains(e.getToService())) {
                out.add(e);
            }
        }
        return out;
    }

    private TopologySnapshot load(TopologyVersion version) {
        return new TopologySnapshot(version,
                nodeMapper.selectByVersionId(version.getId()),
                edgeMapper.selectByVersionId(version.getId()));
    }

    private TopologySnapshot writeVersion(Long orgId, String source, String note, LocalDateTime effectiveFrom,
                                          List<TopologyNode> nodes, List<TopologyEdge> edges) {
        long org = orgId == null ? AuthContext.DEFAULT_ORG_ID : orgId;
        TopologyVersion latest = versionMapper.selectLatest(org);
        int nextNo = latest == null || latest.getVersionNo() == null ? 1 : latest.getVersionNo() + 1;
        LocalDateTime now = LocalDateTime.now();
        TopologyVersion v = new TopologyVersion();
        v.setOrgId(org);
        v.setVersionNo(nextNo);
        v.setEffectiveFrom(effectiveFrom == null ? now : effectiveFrom);
        v.setSource(source);
        v.setNote(truncate(note, 255));
        v.setCreatedAt(now);
        versionMapper.insert(v);
        for (TopologyNode src : nodes) {
            TopologyNode n = copyNode(src);
            n.setId(null);
            n.setVersionId(v.getId());
            nodeMapper.insert(n);
        }
        for (TopologyEdge src : edges) {
            TopologyEdge e = copyEdge(src);
            e.setId(null);
            e.setVersionId(v.getId());
            edgeMapper.insert(e);
        }
        return load(v);
    }

    private static TopologyNode copyNode(TopologyNode src) {
        TopologyNode n = new TopologyNode();
        n.setServiceName(src.getServiceName());
        n.setDisplayName(src.getDisplayName());
        n.setKind(src.getKind() == null ? "business" : src.getKind());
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

    private static String requireServiceName(String raw, String label) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException(label + "不能为空");
        }
        String name = raw.trim();
        if (!SERVICE_NAME.matcher(name).matches()) {
            throw new IllegalArgumentException(label + "不合法: " + name);
        }
        return name;
    }

    private static String normalizeKind(String raw) {
        if (raw == null || raw.isBlank()) return "business";
        String kind = raw.trim().toLowerCase();
        if (!KINDS.contains(kind)) {
            throw new IllegalArgumentException("节点类型不合法: " + raw);
        }
        return kind;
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
}
