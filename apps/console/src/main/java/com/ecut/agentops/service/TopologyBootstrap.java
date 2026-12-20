package com.ecut.agentops.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** 启动时确保受管拓扑至少存在种子版本（非测试环境；测试通过服务方法显式初始化）。 */
@Component
@Profile("!test")
public class TopologyBootstrap implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(TopologyBootstrap.class);

    private final ManagedTopologyService managedTopologyService;

    public TopologyBootstrap(ManagedTopologyService managedTopologyService) {
        this.managedTopologyService = managedTopologyService;
    }

    @Override
    public void run(ApplicationArguments args) {
        ManagedTopologyService.TopologySnapshot snapshot = managedTopologyService.ensureSeed(com.ecut.agentops.auth.AuthContext.DEFAULT_ORG_ID);
        log.info("受管拓扑就绪: 版本 v{} (source={})，节点 {} 个，边 {} 条",
                snapshot.version().getVersionNo(), snapshot.version().getSource(),
                snapshot.nodes().size(), snapshot.edges().size());
    }
}
