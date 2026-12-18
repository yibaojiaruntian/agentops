package com.ecut.agentops.connector;

import com.ecut.agentops.config.ProjectConfig;

import java.nio.file.Path;

/**
 * 测试用的配置桩：不读取真实配置文件。
 */
class StubProjectConfig extends ProjectConfig {

    StubProjectConfig() {
        super(Path.of(System.getProperty("java.io.tmpdir"), "agentops-stub-config"));
    }

    @Override
    public String prometheusBaseUrl() {
        return "http://127.0.0.1:19093";
    }

    @Override
    public String logsRootDir() {
        return System.getProperty("java.io.tmpdir");
    }
}
