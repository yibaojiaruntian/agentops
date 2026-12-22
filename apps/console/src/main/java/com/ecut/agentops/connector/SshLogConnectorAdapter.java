package com.ecut.agentops.connector;

import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 实时远程日志适配器（ssh-log）：诊断时通过只读 SSH 直接读取服务器日志并按时间窗过滤。
 * 无状态：sshTarget / remoteRoot 从本次 ConnectorContext 读取。
 */
@Component
public class SshLogConnectorAdapter implements ConnectorAdapter {

    public static final String TYPE = "ssh-log";
    public static final String PROVIDER = "SshLog";
    static final int REMOTE_MAX_LINES = 3000;
    static final String DEFAULT_REMOTE_ROOT = "/opt/cascade-fault-lab/logs";

    private final SshCommandExecutor ssh;

    public SshLogConnectorAdapter(SshCommandExecutor ssh) {
        this.ssh = ssh;
    }

    @Override public String type() { return TYPE; }
    @Override public String provider() { return PROVIDER; }
    @Override public String category() { return com.ecut.agentops.model.Connector.CATEGORY_LOG; }
    @Override public String displayName() { return "远程日志检索"; }
    @Override public String description() { return "通过只读 SSH 实时检索服务器日志（按服务、关键字与时间窗），不复制历史样本"; }
    @Override public Set<String> capabilities() { return Set.of(Query.CAP_LOGS); }
    @Override public boolean mock() { return false; }
    @Override public int priority() { return 10; }

    @Override
    public ProbeResult probe(ConnectorContext context) {
        long start = System.currentTimeMillis();
        String target = sshTarget(context);
        if (target == null) {
            return ProbeResult.failed("未配置日志 SSH 目标", 0);
        }
        try {
            String root = remoteRoot(context);
            String out = ssh.execute(target, "test -d '" + escapeSingle(root) + "' && echo ok");
            long elapsed = System.currentTimeMillis() - start;
            return out != null && out.contains("ok")
                    ? ProbeResult.ok(elapsed)
                    : ProbeResult.failed("远程日志目录不可用: " + root, elapsed);
        } catch (Exception e) {
            return ProbeResult.failed(e.getMessage(), System.currentTimeMillis() - start);
        }
    }

    @Override
    public String describeQuery(Query.QueryRequest request, ConnectorContext context) {
        try {
            String service = DockerInspectSupport.requireService(request.service());
            // 只回显远程命令摘要（目录、服务、关键字），不含 sshTarget 主机
            return buildCommand(remoteRoot(context), service, request.keywords());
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
                return Query.QueryResult.failure(TYPE, false, "未配置日志 SSH 目标");
            }
            String command = buildCommand(remoteRoot(context), service, request.keywords());
            String output = ssh.execute(target, command);
            List<String> lines = output == null ? List.of() : output.lines().toList();
            boolean truncated = lines.size() >= REMOTE_MAX_LINES;

            List<String> keywords = request.keywords().stream()
                    .filter(k -> k != null && !k.isBlank())
                    .map(k -> k.toLowerCase(Locale.ROOT))
                    .toList();
            int limit = request.effectiveLimit(Query.DEFAULT_LIMIT);
            // 窗口内命中可能很多：按时间顺序保留最近的 limit 条，避免只看到最早日志
            Deque<Query.LogHit> hits = new ArrayDeque<>(limit);
            long matchCount = 0;
            long lineNo = 0;
            for (String line : lines) {
                lineNo++;
                if (line == null || line.isBlank() || line.startsWith("==>")) {
                    continue;
                }
                LocalDateTime ts = LogFileConnectorAdapter.parseTimestamp(line);
                if (!LogFileConnectorAdapter.inWindow(ts, request.start(), request.end())) {
                    continue;
                }
                String lower = line.toLowerCase(Locale.ROOT);
                if (!keywords.isEmpty() && keywords.stream().noneMatch(lower::contains)) {
                    continue;
                }
                matchCount++;
                if (hits.size() == limit) {
                    hits.removeFirst();
                    truncated = true;
                }
                hits.addLast(new Query.LogHit(service, "ssh-remote", lineNo,
                        ts == null ? null : ts.toString(),
                        DockerInspectSupport.truncate(line, 500)));
            }
            return Query.QueryResult.ofLogs(TYPE, new ArrayList<>(hits), matchCount, truncated);
        } catch (Exception e) {
            return Query.QueryResult.failure(TYPE, false, "远程日志查询失败: " + e.getMessage());
        }
    }

    private static String sshTarget(ConnectorContext context) {
        if (context == null) {
            return null;
        }
        String target = context.value("sshTarget", "");
        return target.isBlank() ? null : target.trim();
    }

    private static String remoteRoot(ConnectorContext context) {
        String root = context == null ? null : context.value("remoteRoot", DEFAULT_REMOTE_ROOT);
        return root == null || root.isBlank() ? DEFAULT_REMOTE_ROOT : root.trim();
    }

    /** 构造固定只读命令；服务名与路径已验证/转义，关键字做单引号转义并去换行。 */
    static String buildCommand(String remoteRoot, String service, List<String> keywords) {
        String root = remoteRoot == null || remoteRoot.isBlank() ? DEFAULT_REMOTE_ROOT : remoteRoot.trim();
        String dir = "'" + escapeSingle(root + "/" + service) + "'";
        List<String> kws = keywords == null ? List.of() : keywords.stream()
                .filter(k -> k != null && !k.isBlank())
                .map(k -> k.replace("\r", " ").replace("\n", " ").trim())
                .filter(k -> !k.isEmpty())
                .toList();
        if (kws.isEmpty()) {
            return "tail -n 2000 " + dir + "/app.log 2>/dev/null";
        }
        StringBuilder sb = new StringBuilder("grep -h -F");
        for (String kw : kws) {
            sb.append(" -e '").append(escapeSingle(kw)).append("'");
        }
        sb.append(" -- ").append(dir).append("/*.log 2>/dev/null | tail -n ").append(REMOTE_MAX_LINES);
        return sb.toString();
    }

    private static String escapeSingle(String raw) {
        return raw == null ? "" : raw.replace("'", "'\\''");
    }
}
