package com.ecut.agentops.connector;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 服务状态适配器（docker-state）：SSH docker inspect 提供容器事实，Prometheus 提供事故窗口指标。
 * 无状态：SSH 目标来自本次上下文，Prometheus 配置按同一组织的连接器上下文解析。
 *
 * <p>故障证据：CPU 除末值外还给出窗口峰值、其他服务峰值中位数与相对倍数；容器内存与
 * tmpfs/shmem 取窗口峰值（指标来自各服务暴露的 cgroup gauge）。缺失指标返回 null 并如实
 * 标注未获取，不以 0 冒充正常。
 */
@Component
public class DockerServiceStateConnectorAdapter implements ConnectorAdapter {

    public static final String TYPE = "docker-state";
    public static final String PROVIDER = "Docker";

    private final SshCommandExecutor ssh;
    private final PrometheusConnectorAdapter prometheus;
    private final ConnectorContextResolver contextResolver;

    public DockerServiceStateConnectorAdapter(SshCommandExecutor ssh,
                                              PrometheusConnectorAdapter prometheus,
                                              ConnectorContextResolver contextResolver) {
        this.ssh = ssh;
        this.prometheus = prometheus;
        this.contextResolver = contextResolver;
    }

    @Override public String type() { return TYPE; }
    @Override public String provider() { return PROVIDER; }
    @Override public String category() { return com.ecut.agentops.model.Connector.CATEGORY_MONITORING; }
    @Override public String displayName() { return "服务状态"; }
    @Override public String description() { return "SSH docker inspect 读取容器状态/重启/OOM，并叠加 Prometheus 窗口 CPU/内存/容器 shmem 指标"; }
    @Override public Set<String> capabilities() { return Set.of(Query.CAP_SERVICE_STATE); }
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
            return "docker inspect " + service + " + Prometheus 窗口指标"
                    + "（up/process_cpu_usage/jvm_memory_used_bytes"
                    + "/process_container_memory_used_bytes/process_container_memory_shmem_bytes）";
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
            String status = c.path("State").path("Status").asText("unknown");
            int restarts = c.path("RestartCount").asInt(0);
            boolean oom = c.path("State").path("OOMKilled").asBoolean(false);
            if (oom) {
                status = "oom_killed";
            }
            long limitBytes = c.path("HostConfig").path("Memory").asLong(0);
            Double containerMemoryLimitMb = limitBytes > 0 ? round1(limitBytes / 1048576.0) : null;

            LocalDateTime start = request.start() != null && request.end() != null ? request.start() : null;
            LocalDateTime end = start == null ? null : request.end();
            List<String> notes = new ArrayList<>();

            Double cpuPercent = null;
            Double memoryMb = null;
            Double cpuWindowPeakPercent = null;
            Double cpuPeerMedianPeakPercent = null;
            Double cpuRelativeRatio = null;
            Double containerMemoryPeakMb = null;
            Double containerShmemPeakMb = null;

            ConnectorContext promCtx = contextResolver == null
                    ? null : contextResolver.resolve(context == null ? null : context.orgId(), PrometheusConnectorAdapter.TYPE);
            if (promCtx == null) {
                notes.add("未配置 Prometheus 连接器");
            } else {
                Query.QueryResult upResult = prometheus.execute(new Query.QueryRequest(
                        service, "up", List.of(), start, end, null, null, request.incidentId(),
                        request.timeWindow()), promCtx);
                if (upResult.error() != null) {
                    notes.add("Prometheus 指标暂不可用: " + upResult.error());
                } else {
                    Double up = lastValue(upResult.series());
                    if (up != null && up < 0.5) {
                        status = "down";
                    }
                }

                Query.QueryResult cpuResult = prometheus.execute(new Query.QueryRequest(
                        service, "process_cpu_usage", List.of(), start, end, null, null, request.incidentId(),
                        request.timeWindow()), promCtx);
                if (cpuResult.error() != null) {
                    notes.add("CPU 指标未获取: " + cpuResult.error());
                } else {
                    Double cpu = lastValue(cpuResult.series());
                    if (cpu != null) {
                        cpuPercent = round2(cpu * 100.0);
                    }
                    Double peak = maxValue(cpuResult.series());
                    if (peak != null) {
                        cpuWindowPeakPercent = round2(peak * 100.0);
                    }
                }

                Query.QueryResult memResult = prometheus.execute(new Query.QueryRequest(
                        service, "jvm_memory_used_bytes", List.of(), start, end, null, null, request.incidentId(),
                        request.timeWindow()), promCtx);
                if (memResult.error() != null) {
                    notes.add("JVM 内存指标未获取: " + memResult.error());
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
                        memoryMb = round1(sum / 1048576.0);
                    }
                }

                // 跨服务 CPU 相对基线：同一窗口内其他受管服务的 process_cpu_usage 峰值中位数
                Query.QueryResult peerResult = prometheus.execute(new Query.QueryRequest(
                        null, "process_cpu_usage", List.of(), start, end, null, null, request.incidentId(),
                        request.timeWindow()), promCtx);
                if (peerResult.error() != null) {
                    notes.add("其他服务 CPU 基线未获取: " + peerResult.error());
                } else {
                    Map<String, Double> peerPeaks = new HashMap<>();
                    for (Query.Series s : peerResult.series()) {
                        String svc = s.labels() == null ? null : s.labels().get("service");
                        if (svc == null || svc.isBlank() || svc.equals(service)) {
                            continue;
                        }
                        Double peak = maxPoints(s.points());
                        if (peak != null) {
                            peerPeaks.merge(svc, peak, Math::max);
                        }
                    }
                    Double median = median(new ArrayList<>(peerPeaks.values()));
                    if (median != null) {
                        cpuPeerMedianPeakPercent = round2(median * 100.0);
                        Double targetPeak = maxValue(cpuResult.error() == null ? cpuResult.series() : List.of());
                        if (targetPeak != null && median > 0) {
                            cpuRelativeRatio = round2(targetPeak / median);
                        }
                    }
                }

                Double usedPeakBytes = queryPeakBytes("process_container_memory_used_bytes",
                        service, start, end, request, promCtx, notes);
                if (usedPeakBytes != null) {
                    containerMemoryPeakMb = round1(usedPeakBytes / 1048576.0);
                }

                Double shmemPeakBytes = queryPeakBytes("process_container_memory_shmem_bytes",
                        service, start, end, request, promCtx, notes);
                if (shmemPeakBytes != null) {
                    containerShmemPeakMb = round1(shmemPeakBytes / 1048576.0);
                }
            }

            List<Query.ServiceState> states = List.of(new Query.ServiceState(
                    service, status, restarts, cpuPercent, memoryMb, false,
                    cpuWindowPeakPercent, cpuPeerMedianPeakPercent, cpuRelativeRatio,
                    containerMemoryPeakMb, containerShmemPeakMb, containerMemoryLimitMb));
            if (!notes.isEmpty()) {
                // 容器事实已拿到、部分指标缺失：如实标注部分失败，保留已获取的数据
                Query.QueryResult result = new Query.QueryResult(TYPE, false, List.of(), List.of(),
                        List.of(), states, List.of(), states.size(), false, null);
                return result.withPartial(new Query.Provenance(
                        TYPE, null, null, null, describeQuery(request, context), null, false,
                        0, true, String.join("；", notes), null));
            }
            return Query.QueryResult.ofServiceStates(TYPE, states, false);
        } catch (Exception e) {
            return Query.QueryResult.failure(TYPE, false, "服务状态查询失败: " + e.getMessage());
        }
    }

    /** 查询某容器内存指标的窗口峰值（字节）；缺失/失败返回 null 并记录未获取原因。 */
    private Double queryPeakBytes(String metric, String service,
                                  LocalDateTime start, LocalDateTime end,
                                  Query.QueryRequest request, ConnectorContext promCtx,
                                  List<String> notes) {
        Query.QueryResult r = prometheus.execute(new Query.QueryRequest(
                service, metric, List.of(), start, end, null, null, request.incidentId(),
                request.timeWindow()), promCtx);
        if (r.error() != null) {
            notes.add("容器内存指标未获取: " + r.error());
            return null;
        }
        Double peak = maxValue(r.series());
        if (peak == null) {
            notes.add("容器内存指标未获取: 窗口内无数据 (" + metric + ")");
        }
        return peak;
    }

    private static String sshTarget(ConnectorContext context) {
        if (context == null) {
            return null;
        }
        String target = context.value("sshTarget", "");
        return target.isBlank() ? null : target.trim();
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

    /** 取所有序列全部数据点的最大值（窗口峰值）。 */
    private static Double maxValue(List<Query.Series> series) {
        Double max = null;
        if (series == null) {
            return null;
        }
        for (Query.Series s : series) {
            Double peak = maxPoints(s.points());
            if (peak != null && (max == null || peak > max)) {
                max = peak;
            }
        }
        return max;
    }

    private static Double maxPoints(List<Query.Point> points) {
        if (points == null || points.isEmpty()) {
            return null;
        }
        Double max = null;
        for (Query.Point p : points) {
            if (max == null || p.value() > max) {
                max = p.value();
            }
        }
        return max;
    }

    /** 中位数；空列表返回 null。 */
    static Double median(List<Double> values) {
        if (values == null || values.isEmpty()) {
            return null;
        }
        values.sort(Comparator.naturalOrder());
        int n = values.size();
        return n % 2 == 1 ? values.get(n / 2) : (values.get(n / 2 - 1) + values.get(n / 2)) / 2.0;
    }

    private static double round1(double value) {
        return Math.round(value * 10.0) / 10.0;
    }

    private static double round2(double value) {
        return Math.round(value * 100.0) / 100.0;
    }
}
