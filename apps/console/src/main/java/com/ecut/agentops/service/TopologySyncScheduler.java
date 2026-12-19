package com.ecut.agentops.service;

import com.ecut.agentops.config.ProjectConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 每 60 秒轮询服务器部署清单；失败仅记录同步状态并打印告警日志。 */
@Component
@Profile("!test")
public class TopologySyncScheduler {

    private static final Logger log = LoggerFactory.getLogger(TopologySyncScheduler.class);

    private final TopologySyncService syncService;
    private final ProjectConfig config;

    public TopologySyncScheduler(TopologySyncService syncService, ProjectConfig config) {
        this.syncService = syncService;
        this.config = config;
    }

    @Scheduled(fixedDelay = 60000, initialDelay = 20000)
    public void poll() {
        if (!config.topologyDiscoveryEnabled()) {
            return;
        }
        try {
            TopologySyncService.SyncResult result = syncService.synchronize();
            if (result.changed()) {
                log.info("定时拓扑同步生成新版本: {}", result.message());
            }
        } catch (Exception e) {
            log.warn("定时拓扑同步失败: {}", e.getMessage());
        }
    }
}
