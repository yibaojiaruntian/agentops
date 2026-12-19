package com.ecut.agentops.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableScheduling;

/** 仅在非测试环境启用定时调度（避免测试期间向真实服务器发起 SSH 轮询）。 */
@Configuration
@EnableScheduling
@Profile("!test")
public class TopologySchedulingConfig {
}
