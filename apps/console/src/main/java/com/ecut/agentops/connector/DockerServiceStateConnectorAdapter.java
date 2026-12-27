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
            if ("rabbitmq".equalsIgnoreCase(service)) {
                return "docker inspect " + service + " + rabbitmqctl status/list_queues（只读）";
            }
            if ("host".equalsIgnoreCase(service)) {
                return "宿主快照（只读）：/proc/loadavg + /proc/stat 1s 差分 + /proc/meminfo + nproc";
            }
            return "docker inspect " + service + " + Prometheus 窗口指标"
                    + "（up/rate(process_container_cpu_usage_seconds[1m])/process_container_cpu_quota_cores"
                    + "/process_container_cpu_periods/process_container_cpu_throttled_periods"
                    + "/process_cpu_usage/jvm_memory_used_bytes"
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
            // RabbitMQ 是中间件而非业务容器：只读查容器状态与 rabbitmqctl 应用/队列状态
            if ("rabbitmq".equalsIgnoreCase(service)) {
                return queryRabbitmq(target, service);
            }
            // 宿主状态（无 node_exporter）：只读 /proc 快照，与其他服务共用 get_service_state
            if ("host".equalsIgnoreCase(service)) {
                return queryHost(target);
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
            Double containerCpuUsagePeakCores = null;
            Double containerCpuQuotaCores = null;
            Double containerCpuSaturationPeakPercent = null;
            Double containerCpuPeerMedianPeakCores = null;
            Double containerCpuRelativeRatio = null;
            Double containerCpuThrottledRatioPercent = null;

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

                // 容器级 CPU（主判据）：由 Prometheus rate()[1m] 计算 cgroup 累计用量速率峰值
                // （区间查询步长网格会重复阶梯值，直接差分相邻点会把 5s 增量压进 2s 间隔而虚高）。
                Query.QueryResult containerCpuResult = prometheus.execute(new Query.QueryRequest(
                        service, "process_container_cpu_usage_seconds", List.of(), start, end, null, null,
                        request.incidentId(), request.timeWindow(), "1m"), promCtx);
                Double containerCpuPeakCores = null;
                if (containerCpuResult.error() != null) {
                    notes.add("容器 CPU 用量指标未获取: " + containerCpuResult.error());
                } else {
                    containerCpuPeakCores = maxValue(containerCpuResult.series());
                    if (containerCpuPeakCores == null) {
                        notes.add("容器 CPU 用量指标未获取: 窗口内无数据或数据点不足"
                                + " (process_container_cpu_usage_seconds)");
                    } else {
                        containerCpuUsagePeakCores = round4(containerCpuPeakCores);
                    }
                }

                Query.QueryResult quotaResult = prometheus.execute(new Query.QueryRequest(
                        service, "process_container_cpu_quota_cores", List.of(), start, end, null, null,
                        request.incidentId(), request.timeWindow()), promCtx);
                if (quotaResult.error() != null) {
                    notes.add("容器 CPU 配额指标未获取: " + quotaResult.error());
                } else {
                    // 配额取窗口内最小正值：注入限流后复位到常规配额时，末值会冲淡注入期间的饱和率。
                    Double quota = minPositive(quotaResult.series());
                    if (quota != null && quota > 0) {
                        containerCpuQuotaCores = round4(quota);
                        if (containerCpuPeakCores != null) {
                            containerCpuSaturationPeakPercent = round2(containerCpuPeakCores / quota * 100.0);
                        }
                    } else {
                        notes.add("容器 CPU 配额指标未获取: 窗口内无数据或配额无上限"
                                + " (process_container_cpu_quota_cores)");
                    }
                }

                Query.QueryResult periodsResult = prometheus.execute(new Query.QueryRequest(
                        service, "process_container_cpu_periods", List.of(), start, end, null, null,
                        request.incidentId(), request.timeWindow()), promCtx);
                Query.QueryResult throttledResult = prometheus.execute(new Query.QueryRequest(
                        service, "process_container_cpu_throttled_periods", List.of(), start, end, null, null,
                        request.incidentId(), request.timeWindow()), promCtx);
                if (periodsResult.error() != null || throttledResult.error() != null) {
                    notes.add("容器 CPU 节流指标未获取: "
                            + (periodsResult.error() != null ? periodsResult.error() : throttledResult.error()));
                } else {
                    Double periodDelta = deltaSum(periodsResult.series());
                    Double throttledDelta = deltaSum(throttledResult.series());
                    if (periodDelta != null && throttledDelta != null && periodDelta > 0) {
                        containerCpuThrottledRatioPercent = round2(throttledDelta / periodDelta * 100.0);
                    } else if (periodDelta == null || throttledDelta == null) {
                        notes.add("容器 CPU 节流指标未获取: 窗口内无数据"
                                + " (process_container_cpu_throttled_periods)");
                    }
                }

                // 跨服务容器 CPU 相对基线：窗口内其他服务 rate()[1m] 峰值核数的中位数。
                Query.QueryResult containerPeerResult = prometheus.execute(new Query.QueryRequest(
                        null, "process_container_cpu_usage_seconds", List.of(), start, end, null, null,
                        request.incidentId(), request.timeWindow(), "1m"), promCtx);
                if (containerPeerResult.error() != null) {
                    notes.add("其他服务容器 CPU 基线未获取: " + containerPeerResult.error());
                } else {
                    Map<String, Double> peerCpuPeaks = new HashMap<>();
                    for (Query.Series s : containerPeerResult.series()) {
                        String svc = s.labels() == null ? null : s.labels().get("service");
                        if (svc == null || svc.isBlank() || svc.equals(service)) {
                            continue;
                        }
                        Double peak = maxPoints(s.points());
                        if (peak != null) {
                            peerCpuPeaks.merge(svc, peak, Math::max);
                        }
                    }
                    Double median = median(new ArrayList<>(peerCpuPeaks.values()));
                    if (median != null && median > 0) {
                        containerCpuPeerMedianPeakCores = round4(median);
                        if (containerCpuPeakCores != null) {
                            containerCpuRelativeRatio = round2(containerCpuPeakCores / median);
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
                    containerMemoryPeakMb, containerShmemPeakMb, containerMemoryLimitMb,
                    containerCpuUsagePeakCores, containerCpuQuotaCores,
                    containerCpuSaturationPeakPercent, containerCpuPeerMedianPeakCores,
                    containerCpuRelativeRatio, containerCpuThrottledRatioPercent));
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

    /**
     * 宿主只读状态：一次 SSH 读取 /proc/loadavg、两次 /proc/stat（间隔 1s 差分算整机 CPU%）、
     * /proc/meminfo 的 MemTotal/MemAvailable/SwapTotal/SwapFree 与 nproc。
     * SSH 失败 mark ssh_failed；输出缺失或解析不出关键字段标 parse_failed，均 notObtained，不伪造 0。
     */
    private Query.QueryResult queryHost(String target) {
        try {
            String out = ssh.execute(target,
                    "cat /proc/loadavg; head -1 /proc/stat; sleep 1; head -1 /proc/stat; "
                            + "grep -E 'MemTotal|MemAvailable|SwapTotal|SwapFree' /proc/meminfo; nproc");
            Query.HostState host = parseHostState(out);
            Query.QueryResult result = Query.QueryResult.empty(TYPE, false).withHost(host);
            return host.notObtained()
                    ? result.withNotObtained(true, "host_state_failed") : result;
        } catch (Exception e) {
            Query.HostState host = new Query.HostState(null, null, null, null, null, null, null,
                    null, null, true, "ssh_failed", firstLine(e.getMessage()));
            return Query.QueryResult.empty(TYPE, false).withHost(host)
                    .withNotObtained(true, "host_state_failed");
        }
    }

    /**
     * 解析宿主快照输出（loadavg / 两行 cpu / meminfo 四项 / nproc）。
     * 顺序无关：按行特征识别，遇到无关行忽略；关键字段缺失时 notObtained=true（parse_failed），
     * 已解析的字段如实保留。
     */
    static Query.HostState parseHostState(String out) {
        Double load1 = null;
        Double load5 = null;
        Double load15 = null;
        Double cpuPercent = null;
        Integer cpuCores = null;
        Long memTotalKb = null;
        Long memAvailableKb = null;
        Long swapTotalKb = null;
        Long swapFreeKb = null;
        long[] stat1 = null;
        long[] stat2 = null;

        if (out != null) {
            for (String rawLine : out.split("\\R")) {
                String line = rawLine.strip();
                if (line.isEmpty()) {
                    continue;
                }
                if (line.startsWith("cpu ")) {
                    long[] vals = parseCpuLine(line);
                    if (vals != null) {
                        if (stat1 == null) {
                            stat1 = vals;
                        } else if (stat2 == null) {
                            stat2 = vals;
                        }
                    }
                    continue;
                }
                if (line.startsWith("MemTotal:")) {
                    memTotalKb = parseKb(line);
                } else if (line.startsWith("MemAvailable:")) {
                    memAvailableKb = parseKb(line);
                } else if (line.startsWith("SwapTotal:")) {
                    swapTotalKb = parseKb(line);
                } else if (line.startsWith("SwapFree:")) {
                    swapFreeKb = parseKb(line);
                } else if (line.matches("\\d{1,4}")) {
                    if (cpuCores == null) {
                        cpuCores = Integer.parseInt(line);
                    }
                } else if (load1 == null) {
                    String[] parts = line.split("\\s+");
                    if (parts.length >= 3) {
                        try {
                            load1 = Double.parseDouble(parts[0]);
                            load5 = Double.parseDouble(parts[1]);
                            load15 = Double.parseDouble(parts[2]);
                        } catch (NumberFormatException ignored) {
                            load1 = null;
                            load5 = null;
                            load15 = null;
                        }
                    }
                }
            }
        }

        if (stat1 != null && stat2 != null) {
            long t1 = sumOf(stat1);
            long t2 = sumOf(stat2);
            long idle1 = idleOf(stat1);
            long idle2 = idleOf(stat2);
            if (t2 > t1 && idle2 >= idle1) {
                double busy = 1.0 - ((double) (idle2 - idle1) / (double) (t2 - t1));
                double pct = Math.max(0.0, Math.min(100.0, busy * 100.0));
                cpuPercent = round2(pct);
            }
        }

        Long memTotalMb = toMb(memTotalKb);
        Long memAvailableMb = toMb(memAvailableKb);
        Long swapTotalMb = toMb(swapTotalKb);
        Long swapUsedMb = swapTotalKb != null && swapFreeKb != null
                ? toMb(Math.max(0L, swapTotalKb - swapFreeKb)) : null;

        boolean missing = load1 == null || cpuPercent == null || cpuCores == null
                || memTotalMb == null || swapTotalMb == null || swapUsedMb == null;
        return new Query.HostState(
                load1 == null ? null : round2(load1),
                load5 == null ? null : round2(load5),
                load15 == null ? null : round2(load15),
                cpuCores, cpuPercent, memTotalMb, memAvailableMb, swapTotalMb, swapUsedMb,
                missing, missing ? "parse_failed" : null,
                missing ? "宿主快照输出不完整: " + (out == null ? "" : firstLine(out)) : null);
    }

    private static long[] parseCpuLine(String line) {
        String[] parts = line.split("\\s+");
        if (parts.length < 5) {
            return null;
        }
        long[] vals = new long[parts.length - 1];
        for (int i = 1; i < parts.length; i++) {
            try {
                vals[i - 1] = Long.parseLong(parts[i]);
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return vals;
    }

    private static long sumOf(long[] vals) {
        long sum = 0;
        for (long v : vals) {
            sum += v;
        }
        return sum;
    }

    /** /proc/stat 的 idle = 第 4 列 idle + 第 5 列 iowait。 */
    private static long idleOf(long[] vals) {
        long idle = vals.length > 3 ? vals[3] : 0;
        long iowait = vals.length > 4 ? vals[4] : 0;
        return idle + iowait;
    }

    private static Long parseKb(String line) {
        String[] parts = line.replace(":", " ").trim().split("\\s+");
        if (parts.length < 2) {
            return null;
        }
        try {
            return Long.parseLong(parts[1]);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Long toMb(Long kb) {
        return kb == null ? null : Math.round(kb / 1024.0);
    }

    /**
     * RabbitMQ 只读状态：docker inspect 取容器状态，SSH docker exec 执行
     * rabbitmqctl status 与 list_queues（3.12 实测可用，无需 -u）。
     * stop_app 下应用未运行、list_queues 不可用：appRunning=false 且 notObtained=true（app_stopped），
     * 不伪造队列数值；SSH/解析失败同样标注 notObtained 与原因。
     */
    private Query.QueryResult queryRabbitmq(String target, String service) {
        List<String> notes = new ArrayList<>();
        String status = "unknown";
        try {
            String output = ssh.execute(target, "docker inspect " + service);
            JsonNode c = DockerInspectSupport.firstContainer(output, service);
            status = c.path("State").path("Status").asText("unknown");
        } catch (Exception e) {
            notes.add("docker inspect 未获取: " + firstLine(e.getMessage()));
        }

        Boolean appRunning = null;
        String version = null;
        String reason = null;
        boolean notObtained = false;
        List<Query.QueueState> queues = List.of();

        try {
            String out = ssh.execute(target, "docker exec " + service + " rabbitmqctl status");
            if (out != null && out.contains("Status of node") && !out.contains("Error:")) {
                appRunning = true;
                version = parseRabbitmqVersion(out);
            } else {
                appRunning = false;
                notObtained = true;
                reason = "app_stopped";
                notes.add("rabbitmq 应用未运行: " + firstLine(out));
            }
        } catch (Exception e) {
            String message = e.getMessage() == null ? "" : e.getMessage();
            notObtained = true;
            if (isRabbitmqAppStopped(message)) {
                appRunning = false;
                reason = "app_stopped";
                notes.add("rabbitmq 应用未运行: " + firstLine(message));
            } else {
                reason = "ssh_failed";
                notes.add("rabbitmqctl status 未获取: " + firstLine(message));
            }
        }

        if (Boolean.TRUE.equals(appRunning)) {
            try {
                String out = ssh.execute(target,
                        "docker exec " + service + " rabbitmqctl list_queues "
                                + "name messages_ready messages_unacknowledged consumers");
                queues = parseRabbitmqQueues(out);
            } catch (Exception e) {
                notObtained = true;
                reason = "list_queues_failed";
                notes.add("rabbitmq 队列快照未获取: " + firstLine(e.getMessage()));
            }
        }

        Query.MiddlewareState middleware = new Query.MiddlewareState(
                service, status, appRunning, version, queues, notObtained, reason,
                notes.isEmpty() ? null : String.join("；", notes));
        return new Query.QueryResult(TYPE, false, List.of(), List.of(), List.of(), List.of(),
                List.of(), 0, false, null).withMiddleware(middleware);
    }

    private static boolean isRabbitmqAppStopped(String message) {
        String m = message == null ? "" : message.toLowerCase();
        return m.contains("not running") || m.contains("nodedown")
                || m.contains("unable to connect to node") || m.contains("application is not running");
    }

    private static String parseRabbitmqVersion(String out) {
        if (out == null) {
            return null;
        }
        for (String line : out.split("\\R")) {
            String t = line.strip();
            if (t.startsWith("RabbitMQ version:")) {
                String v = t.substring("RabbitMQ version:".length()).strip();
                return v.isEmpty() ? null : v;
            }
        }
        return null;
    }

    /** 解析 rabbitmqctl list_queues 输出：跳过提示与表头行，只收三列均为数字的数据行。 */
    static List<Query.QueueState> parseRabbitmqQueues(String out) {
        List<Query.QueueState> queues = new ArrayList<>();
        if (out == null) {
            return queues;
        }
        for (String line : out.split("\\R")) {
            String t = line.strip();
            if (t.isEmpty() || t.startsWith("Timeout:") || t.startsWith("Listing queues")
                    || t.startsWith("name\t") || t.startsWith("name ")) {
                continue;
            }
            String[] parts = t.split("\\s+");
            if (parts.length < 4) {
                continue;
            }
            try {
                queues.add(new Query.QueueState(parts[0], Long.parseLong(parts[1]),
                        Long.parseLong(parts[2]), Integer.parseInt(parts[3])));
            } catch (NumberFormatException ignored) {
                // 非数据行（提示/警告）跳过，不伪造队列
            }
        }
        return queues;
    }

    private static String firstLine(String value) {
        if (value == null) {
            return "";
        }
        for (String line : value.split("\\R")) {
            if (!line.isBlank()) {
                return line.strip();
            }
        }
        return "";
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

    /** 取窗口内最小正值（如配额 gauge）；无正值返回 null。 */
    private static Double minPositive(List<Query.Series> series) {
        if (series == null) {
            return null;
        }
        Double min = null;
        for (Query.Series s : series) {
            List<Query.Point> points = s.points();
            if (points == null) {
                continue;
            }
            for (Query.Point p : points) {
                if (p.value() > 0 && (min == null || p.value() < min)) {
                    min = p.value();
                }
            }
        }
        return min;
    }

    /** 累计计数器窗口内总增量（末点减首点，跨序列求和）；无有效数据返回 null。 */
    private static Double deltaSum(List<Query.Series> series) {
        if (series == null) {
            return null;
        }
        boolean any = false;
        double sum = 0;
        for (Query.Series s : series) {
            List<Query.Point> points = s.points();
            if (points == null || points.isEmpty()) {
                continue;
            }
            double delta = points.get(points.size() - 1).value() - points.get(0).value();
            if (delta >= 0) {
                sum += delta;
                any = true;
            }
        }
        return any ? sum : null;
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

    private static double round4(double value) {
        return Math.round(value * 10000.0) / 10000.0;
    }
}
