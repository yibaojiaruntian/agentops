package com.ecut.agentops.service;

import com.ecut.agentops.config.ProjectConfig;
import com.ecut.agentops.connector.SshCommandExecutor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 通过本机 OpenSSH 只读执行配置命令（默认 docker ps --format '{{.Names}}'）发现服务器容器。
 * 不向服务器部署任何常驻组件，也不写入服务器文件。
 */
@Component
public class SshDockerDeploymentDiscovery implements DeploymentDiscovery {

    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_.-]*");

    private final ProjectConfig config;
    private final SshCommandExecutor ssh;

    public SshDockerDeploymentDiscovery(ProjectConfig config, SshCommandExecutor ssh) {
        this.config = config;
        this.ssh = ssh;
    }

    @Override
    public List<String> discover() {
        String target = config.topologySshTarget();
        String remoteCommand = config.topologyRemoteCommand();
        if (target == null || target.isBlank()) {
            throw new IllegalStateException("未配置 topology.discovery.sshTarget");
        }
        if (remoteCommand == null || remoteCommand.isBlank()) {
            throw new IllegalStateException("未配置 topology.discovery.remoteCommand");
        }
        String output = ssh.execute(target, remoteCommand);
        return parseNames(output);
    }

    static List<String> parseNames(String output) {
        Set<String> names = new LinkedHashSet<>();
        if (output != null) {
            for (String line : output.split("\\r?\\n")) {
                String name = line.trim();
                if (!name.isEmpty() && NAME.matcher(name).matches()) {
                    names.add(name);
                }
            }
        }
        if (names.isEmpty()) {
            throw new IllegalStateException("SSH 发现命令未返回任何容器名称");
        }
        return new ArrayList<>(names);
    }
}
