package com.ecut.agentops.connector;

import com.ecut.agentops.mapper.ConnectorMapper;
import com.ecut.agentops.model.Connector;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 按 orgId + adapterType 读取当前组织连接器行并构造不可变上下文；不缓存可变配置。 */
@Service
public class ConnectorContextService implements ConnectorContextResolver {

    private final ConnectorMapper connectorMapper;
    private final BuiltinConnectors builtinConnectors;

    public ConnectorContextService(ConnectorMapper connectorMapper, BuiltinConnectors builtinConnectors) {
        this.connectorMapper = connectorMapper;
        this.builtinConnectors = builtinConnectors;
    }

    @Override
    @Transactional(readOnly = true)
    public ConnectorContext resolve(Long orgId, String adapterType) {
        if (orgId == null || adapterType == null || adapterType.isBlank()) {
            return null;
        }
        BuiltinConnectors.Definition def = builtinConnectors.findByAdapterType(adapterType);
        if (def == null) {
            return null;
        }
        Connector c = connectorMapper.selectByName(orgId, def.name());
        if (c == null) {
            return null;
        }
        return ConnectorContext.fromJson(orgId, c.getId(), c.getName(), def.adapterType(), c.getConfig());
    }
}
