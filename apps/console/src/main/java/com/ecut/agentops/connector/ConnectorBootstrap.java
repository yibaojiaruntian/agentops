package com.ecut.agentops.connector;

import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 启动时装配：把容器中的适配器注册到注册表，并同步内置连接器清单到数据库。
 */
@Component
public class ConnectorBootstrap {

    private static final Logger log = LoggerFactory.getLogger(ConnectorBootstrap.class);

    private final ConnectorService connectorService;
    private final ConnectorRegistry registry;
    private final List<ConnectorAdapter> adapters;

    public ConnectorBootstrap(ConnectorService connectorService,
                              ConnectorRegistry registry,
                              List<ConnectorAdapter> adapters) {
        this.connectorService = connectorService;
        this.registry = registry;
        this.adapters = adapters;
    }

    @PostConstruct
    public void setup() {
        for (ConnectorAdapter adapter : adapters) {
            registry.register(adapter);
        }
        log.info("已注册连接器适配器 {} 个: {}", adapters.size(), registry.types());
        try {
            connectorService.syncBuiltins(com.ecut.agentops.auth.AuthContext.DEFAULT_ORG_ID);
            log.info("内置连接器清单已同步");
        } catch (Exception e) {
            log.warn("内置连接器清单同步失败（数据库可能未初始化）: {}", e.getMessage());
        }
        // 把连接器表中保存的配置下发到适配器，使 UI 编辑的配置立即生效
        try {
            connectorService.list(com.ecut.agentops.auth.AuthContext.DEFAULT_ORG_ID).forEach(view -> {
                var connector = connectorService.require(view.getId(), com.ecut.agentops.auth.AuthContext.DEFAULT_ORG_ID);
                connectorService.applyConfigToAdapter(connector);
            });
        } catch (Exception e) {
            log.warn("连接器配置下发失败: {}", e.getMessage());
        }
    }
}
