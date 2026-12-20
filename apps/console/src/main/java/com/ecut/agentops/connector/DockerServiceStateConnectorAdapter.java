package com.ecut.agentops.connector;

import com.ecut.agentops.config.ProjectConfig;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

/**
 * 服务状态适配器（docker-state）：SSH docker inspect 提供容器事实，Prometheus 提供事故窗口指标。
 * 窗口指标与当前容器事实语义不同，均来自真实数据源；SSH 不可达时返回错误而不是 Mock。
 */
@Component
public class DockerServiceStateConnectorAdapter implements ConnectorAdapter {

    public static final String TYPE = "docker-state";
    public static final String PROVIDER = "Docker";

    private final ProjectConfig config;
    private final SshCommandExecutor ssh;
    private final PrometheusConnectorAdapter prometheus;

    public DockerServiceStateConnectorAdapter(ProjectConfig config,
                                              SshCommandExecutor ssh,
                                              PrometheusConnectorAdapter prometheus) {
        this.config = config;
        this.ssh = ssh;
        this.prometheus = prometheus;
    }

    @Override public String type() { return TYPE; }
    @Override public String provider() { return PROVIDER; }
    @Override public String category() { return com.ecut.agentops.model.Connector.CATEGORY_MONITORING; }
    @Override public String displayName() { return "服务状态"; }
    @Override public String description() { return "SSH docker inspect 读取容器状态/重启/OOM，并叠加 Prometheus 窗口 CPU/内存指标"; }
    @Override public Set<String> capabilities() { return Set.of(Query.CAP_SERVICE_STATE); }
    @Override public boolean mock() { return false; }
    @Override public int priority() { return 10; }

    @Override
    public ProbeResult probe() {
        long start = System.currentTimeMillis();
        try {
            String target = config.dockerSshTarget();
            if (target == null || target.isBlank()) {
                return ProbeResult.failed("未配置 SSH 目标", System.currentTimeMillis() - start);
            }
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
    public Query.QueryResult execute(Query.QueryRequest request) {
        try {
            String service = DockerInspectSupport.requireService(request.service());
            String target = config.dockerSshTarget();
            String output = ssh.execute(target, "docker inspect " + service);
            JsonNode c = DockerInspectSupport.firstContainer(output, service);
            String status = c.path("State").path("Status").asText("unknown");
            int restarts = c.path("RestartCount").asInt(0);
            boolean oom = c.path("State").path("OOMKilled").asBoolean(false);
            if (oom) {
                status = "oom_killed";
            }

            LocalDateTime start = request.start() != null && request.end() != null ? request.start() : null;
            LocalDateTime end = start == null ? null : request.end();
            String metricError = null;

            Query.QueryResult upResult = prometheus.execute(new Query.QueryRequest(
                    service, "up", List.of(), start, end, null, null, request.incidentId()));
            if (upResult.error() != null) {
                metricError = upResult.error();
            } else {
                Double up = lastValue(upResult.series());
                if (up != null && up < 0.5) {
                    status = "down";
                }
            }

            Double cpuPercent = null;
            Query.QueryResult cpuResult = prometheus.execute(new Query.QueryRequest(
                    service, "process_cpu_usage", List.of(), start, end, null, null, request.incidentId()));
            if (cpuResult.error() != null) {
                metricError = metricError == null ? cpuResult.error() : metricError;
            } else {
                Double cpu = lastValue(cpuResult.series());
                if (cpu != null) {
                    cpuPercent = Math.round(cpu * 10000.0) / 100.0;
                }
            }

            Double memoryMb = null;
            Query.QueryResult memResult = prometheus.execute(new Query.QueryRequest(
                    service, "jvm_memory_used_bytes", List.of(), start, end, null, null, request.incidentId()));
            if (memResult.error() != null) {
                metricError = metricError == null ? memResult.error() : metricError;
            } else {
                double sum = 0;
                boolean any = false;
                for (Query.Series s : memResult.series()) {
                    Double v = lastValue(List.of(s));
                    if (v != null) {
                        sum += v;
                        any = true;
                    }
                }
                if (any) {
                    memoryMb = Math.round(sum / 1048576.0 * 10.0) / 10.0;
                }
            }

            List<Query.ServiceState> states = List.of(new Query.ServiceState(
                    service, status, restarts, cpuPercent, memoryMb, false));
            if (metricError != null) {
                return new Query.QueryResult(TYPE, false, List.of(), List.of(), List.of(),
                        states, List.of(), states.size(), false, "Prometheus 指标暂不可用: " + metricError);
            }
            return Query.QueryResult.ofServiceStates(TYPE, states, false);
        } catch (Exception e) {
            return Query.QueryResult.failure(TYPE, false, "服务状态查询失败: " + e.getMessage());
        }
    }

    /** 取所有序列最后一点的平均值（同一服务通常只有一条序列；多序列时取均值）。 */
    private static Double lastValue(List<Query.Series> series) {
        double sum = 0;
        int count = 0;
        for (Query.Series s : series) {
            List<Query.Point> points = s.points();
            if (points != null && !points.isEmpty()) {
                sum += points.get(points.size() - 1).value();
                count++;
            }
        }
        return count == 0 ? null : sum / count;
    }
}
