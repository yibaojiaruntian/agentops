package com.ecut.agentops.service;

import com.ecut.agentops.auth.AuthContext;
import com.ecut.agentops.mapper.ServiceLabelMappingMapper;
import com.ecut.agentops.model.ServiceLabelMapping;
import com.ecut.agentops.model.TopologyNode;
import com.ecut.agentops.web.dto.Dto;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 服务目录与标签映射：服务目录从受管拓扑 active 节点派生（不新建服务表），
 * 标签映射独立持久化，供查询期把规范服务名换算为各适配器实际标签。
 */
@Service
public class ServiceCatalogService {

    /** 标签键名规则（PromQL/LogQL 标签名）。 */
    private static final Pattern LABEL_KEY = Pattern.compile("[A-Za-z_][A-Za-z0-9_]{0,63}");
    /** 标签值禁止引号、换行与反斜杠，避免拼进选择器时产生注入。 */
    private static final Pattern LABEL_VALUE_FORBIDDEN = Pattern.compile("[\"\n\r\\\\]");
    private static final Pattern SERVICE_NAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_.-]{0,127}");

    private final ManagedTopologyService topologyService;
    private final ServiceLabelMappingMapper mapper;

    public ServiceCatalogService(ManagedTopologyService topologyService, ServiceLabelMappingMapper mapper) {
        this.topologyService = topologyService;
        this.mapper = mapper;
    }

    /** 目录条目。 */
    public record ServiceCatalogEntry(String serviceName, String displayName, String kind, String source,
                                      boolean locked, String firstSeenAt, String lastSeenAt,
                                      List<LabelMappingView> mappings) {
    }

    /** 标签映射视图。 */
    public record LabelMappingView(Long id, String serviceName, String adapterType, String labelKey,
                                   String labelValue, String updatedAt) {
        public static LabelMappingView of(ServiceLabelMapping m) {
            return new LabelMappingView(m.getId(), m.getServiceName(), m.getAdapterType(),
                    m.getLabelKey(), m.getLabelValue(), Dto.fmt(m.getUpdatedAt()));
        }
    }

    /** 目录视图：条目 + 目录来源版本信息。 */
    public record CatalogView(Integer versionNo, String versionSource, String effectiveFrom,
                              List<ServiceCatalogEntry> services, List<String> availableAdapters) {
    }

    /** 保存映射命令。 */
    public record SaveMappingCommand(String serviceName, String adapterType, String labelKey, String labelValue) {
    }

    /** 当前组织服务目录：受管拓扑最新版本 active 节点 + 各自映射摘要。 */
    @Transactional(readOnly = true)
    public CatalogView catalog() {
        return catalog(AuthContext.orgId());
    }

    @Transactional(readOnly = true)
    public CatalogView catalog(Long orgId) {
        Long org = orgId == null ? AuthContext.DEFAULT_ORG_ID : orgId;
        ManagedTopologyService.VersionView version = topologyService.latestViewOrNull(org);
        List<ServiceCatalogEntry> entries = new ArrayList<>();
        if (version == null) {
            return new CatalogView(null, null, null, entries, List.of());
        }
        Map<String, List<LabelMappingView>> byService = new LinkedHashMap<>();
        if (mapper != null) {
            for (ServiceLabelMapping m : mapper.selectByOrg(org)) {
                byService.computeIfAbsent(m.getServiceName(), k -> new ArrayList<>()).add(LabelMappingView.of(m));
            }
        }
        Map<String, String> adapters = new LinkedHashMap<>();
        for (ManagedTopologyService.NodeView node : version.nodes()) {
            if (!node.active()) {
                continue;
            }
            // 目录只列业务服务：中间件节点（如 rabbitmq）不接标签映射与 Prometheus 抓取
            if ("middleware".equalsIgnoreCase(node.kind())) {
                continue;
            }
            List<LabelMappingView> mappings = byService.getOrDefault(node.serviceName(), List.of());
            entries.add(new ServiceCatalogEntry(node.serviceName(), node.displayName(), node.kind(),
                    node.source(), node.locked(), node.firstSeenAt(), node.lastSeenAt(), mappings));
            for (LabelMappingView m : mappings) {
                adapters.putIfAbsent(m.adapterType(), m.adapterType());
            }
        }
        return new CatalogView(version.versionNo(), version.source(), version.effectiveFrom(),
                entries, new ArrayList<>(adapters.values()));
    }

    /** 某服务的全部映射（跨适配器）。 */
    @Transactional(readOnly = true)
    public List<LabelMappingView> mappingsOf(String serviceName) {
        Long org = AuthContext.orgId();
        if (mapper == null) {
            return List.of();
        }
        return mapper.selectByOrgAndService(org, requireServiceName(serviceName)).stream()
                .map(LabelMappingView::of).toList();
    }

    /** 保存映射（upsert，按四列唯一键）。 */
    @Transactional
    public LabelMappingView saveMapping(SaveMappingCommand cmd) {
        if (cmd == null) {
            throw new IllegalArgumentException("映射内容不能为空");
        }
        Long org = AuthContext.orgId();
        String service = requireServiceName(cmd.serviceName());
        String adapter = requireAdapterType(cmd.adapterType());
        String key = requireLabelKey(cmd.labelKey());
        String value = requireLabelValue(cmd.labelValue());
        if (mapper == null) {
            throw new IllegalStateException("映射存储不可用");
        }
        ServiceLabelMapping row = new ServiceLabelMapping();
        row.setOrgId(org);
        row.setServiceName(service);
        row.setAdapterType(adapter);
        row.setLabelKey(key);
        row.setLabelValue(value);
        row.setUpdatedAt(LocalDateTime.now());
        mapper.upsert(row);
        // 回读该四列组合的当前行，返回稳定视图
        for (ServiceLabelMapping m : mapper.selectByService(org, service, adapter)) {
            if (key.equals(m.getLabelKey())) {
                return LabelMappingView.of(m);
            }
        }
        throw new IllegalStateException("映射保存后回读失败: " + service + "/" + adapter + "/" + key);
    }

    /** 删除映射（跨组织按不存在处理）。 */
    @Transactional
    public void deleteMapping(Long id) {
        if (id == null) {
            throw new IllegalArgumentException("缺少映射 ID");
        }
        if (mapper == null) {
            throw new IllegalStateException("映射存储不可用");
        }
        Long org = AuthContext.orgId();
        if (mapper.selectByIdAndOrg(id, org) == null) {
            throw new com.ecut.agentops.web.NotFoundException("标签映射不存在: " + id);
        }
        mapper.deleteByIdAndOrg(id, org, LocalDateTime.now());
    }

    static String requireServiceName(String raw) {
        String value = raw == null ? "" : raw.trim();
        if (value.isEmpty()) {
            throw new IllegalArgumentException("缺少服务名");
        }
        if (!SERVICE_NAME.matcher(value).matches()) {
            throw new IllegalArgumentException("服务名不合法: " + raw);
        }
        return value;
    }

    static String requireAdapterType(String raw) {
        String value = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        if (value.isEmpty()) {
            throw new IllegalArgumentException("缺少适配器类型");
        }
        if (value.length() > 64) {
            throw new IllegalArgumentException("适配器类型过长（最多 64 字符）");
        }
        return value;
    }

    static String requireLabelKey(String raw) {
        String value = raw == null ? "" : raw.trim();
        if (!LABEL_KEY.matcher(value).matches()) {
            throw new IllegalArgumentException("标签键不合法: " + raw);
        }
        return value;
    }

    static String requireLabelValue(String raw) {
        String value = raw == null ? "" : raw.trim();
        if (value.isEmpty()) {
            throw new IllegalArgumentException("标签值不能为空");
        }
        if (value.length() > 256) {
            throw new IllegalArgumentException("标签值过长（最多 256 字符）");
        }
        if (LABEL_VALUE_FORBIDDEN.matcher(value).find()) {
            throw new IllegalArgumentException("标签值不能包含引号、换行或反斜杠");
        }
        return value;
    }
}
