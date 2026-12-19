package com.ecut.agentops.service;

import java.util.List;

/** 部署发现：读取服务器当前运行的服务清单（只读）。 */
public interface DeploymentDiscovery {

    /** 返回服务器上发现的容器/服务名称列表，失败时抛出异常。 */
    List<String> discover();
}
