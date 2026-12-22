package com.ecut.agentops.connector;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/**
 * 部署历史适配器（docker-deploy）：通过只读 SSH docker inspect 读取容器创建/启动/镜像/重启事实。
 * 无状态：SSH 目标只从本次 ConnectorContext 读取。
 */
@Component
public class DockerDeployHistoryConnectorAdapter implements ConnectorAdapter {

    public static final String TYPE = "docker-deploy";
    public static final String PROVIDER = "Docker";

    private final SshCommandExecutor ssh;

    public DockerDeployHistoryConnectorAdapter(SshCommandExecutor ssh) {
        this.ssh = ssh;
    }

    @Override public String type() { return TYPE; }
    @Override public String provider() { return PROVIDER; }
    @Override public String category() { return com.ecut.agentops.model.Connector.CATEGORY_CODE; }
    @Override public String displayName() { return "部署历史"; }
    @Override public String description() { return "通过只读 SSH docker inspect 读取容器镜像、创建/启动时间与重启事实"; }
    @Override public Set<String> capabilities() { return Set.of(Query.CAP_DEPLOY_HISTORY); }
    @Override public boolean mock() { return false; }
    @Override public int priority() { return 10; }

    @Override
    public ProbeResult probe(ConnectorContext context) {
        long start = System.currentTimeMillis();
        String target = sshTarget(context);
        if (target == null) {
            return ProbeResult.failed("未配置 SSH 目标", 0);
        }
        try {
            String out = ssh.execute(target, "docker ps -q");
            long elapsed = System.currentTimeMillis() - start;
            return out == null || out.isBlank()
                    ? ProbeResult.failed("服务器上没有运行中的容器", elapsed)
                    : ProbeResult.ok(elapsed);
        } catch (Exception e) {
            return ProbeResult.failed(e.getMessage(), System.currentTimeMillis() - start);
        }
    }

    @Override
    public String describeQuery(Query.QueryRequest request, ConnectorContext context) {
        try {
            String service = DockerInspectSupport.requireService(request.service());
            return "docker inspect " + service + "（镜像/创建/启动/重启事实）";
        } catch (Exception e) {
            return "";
        }
    }

    @Override
    public Query.QueryResult execute(Query.QueryRequest request, ConnectorContext context) {
        try {
            String service = DockerInspectSupport.requireService(request.service());
            String target = sshTarget(context);
            if (target == null) {
                return Query.QueryResult.failure(TYPE, false, "未配置 SSH 目标");
            }
            String output = ssh.execute(target, "docker inspect " + service);
            JsonNode c = DockerInspectSupport.firstContainer(output, service);
            String image = c.path("Config").path("Image").asText("");
            if (image.isBlank()) {
                String id = c.path("Image").asText("");
                image = id.length() > 12 ? id.substring(0, 12) : id;
            }
            String created = DockerInspectSupport.localTime(c.path("Created").asText(""));
            String started = DockerInspectSupport.localTime(c.path("State").path("StartedAt").asText(""));
            int restarts = c.path("RestartCount").asInt(0);
            boolean oom = c.path("State").path("OOMKilled").asBoolean(false);
            List<Query.Deployment> items = new ArrayList<>();
            if (created != null) {
                items.add(new Query.Deployment(service, image, created,
                        "容器创建，镜像 " + image + "，来源 docker inspect"));
            }
            if (started != null && (!started.equals(created) || restarts > 0)) {
                String summary = "容器启动"
                        + (restarts > 0 ? "（累计重启 " + restarts + " 次）" : "")
                        + (oom ? "，OOMKilled=true" : "")
                        + "，镜像 " + image;
                items.add(new Query.Deployment(service, image, started, summary));
            }
            items.sort(Comparator.comparing(Query.Deployment::changedAt).reversed());
            return Query.QueryResult.ofDeployments(TYPE, items, false);
        } catch (Exception e) {
            return Query.QueryResult.failure(TYPE, false, "部署历史查询失败: " + e.getMessage());
        }
    }

    private static String sshTarget(ConnectorContext context) {
        if (context == null) {
            return null;
        }
        String target = context.value("sshTarget", "");
        return target.isBlank() ? null : target.trim();
    }
}
