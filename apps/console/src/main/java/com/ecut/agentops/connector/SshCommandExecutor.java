package com.ecut.agentops.connector;

/** 只读 SSH 命令执行器：所有远端数据采集共用同一安全出口。 */
public interface SshCommandExecutor {

    /**
     * 在目标主机执行只读命令并返回标准输出（合并标准错误）。
     *
     * @throws IllegalStateException 未配置目标、连接失败、命令超时或退出码非 0
     */
    String execute(String target, String remoteCommand);
}
