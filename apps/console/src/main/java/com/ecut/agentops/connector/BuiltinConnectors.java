package com.ecut.agentops.connector;

import com.ecut.agentops.model.Connector;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 内置连接器清单：代码为唯一真相源，启动时 upsert 同步到 connector 表。
 */
@Component
public class BuiltinConnectors {

    /**
     * 内置连接器定义：名称、类别、提供方、状态、适配器类型、描述。
     */
    public record Definition(String name, String category, String provider, String status,
                              String adapterType, String description, String configJson) {
    }

    /** 按适配器类型反查内置连接器定义。 */
    public Definition findByAdapterType(String adapterType) {
        if (adapterType == null) {
            return null;
        }
        for (Definition def : definitions()) {
            if (def.adapterType().equalsIgnoreCase(adapterType.trim())) {
                return def;
            }
        }
        return null;
    }

    public List<Definition> definitions() {
        return List.of(
                new Definition("Prometheus 指标", Connector.CATEGORY_MONITORING, "Prometheus",
                        Connector.STATUS_DISCONNECTED, PrometheusConnectorAdapter.TYPE,
                        "查询实验床 Prometheus 的指标时序，用于判断资源与延迟异常",
                        "{\"baseUrl\":\"http://127.0.0.1:19093\"}"),
                new Definition("Loki 日志", Connector.CATEGORY_LOG, "Loki",
                        Connector.STATUS_DISCONNECTED, LokiConnectorAdapter.TYPE,
                        "通过控制面本地 Loki 集中检索实验床结构化日志（采集器只读采集并按服务、关键字与时间窗查询）",
                        "{\"baseUrl\":\"http://127.0.0.1:13100\"}"),
                new Definition("日志文件检索", Connector.CATEGORY_LOG, "LogFile",
                        Connector.STATUS_DISCONNECTED, LogFileConnectorAdapter.TYPE,
                        "检索本地日志/样本目录（离线回放与评测用），支持关键字与时间窗口过滤",
                        "{\"rootDir\":\"D:/graduation thesis/cascade-fault-lab/logs\"}"),
                new Definition("远程日志检索", Connector.CATEGORY_LOG, "SshLog",
                        Connector.STATUS_DISCONNECTED, SshLogConnectorAdapter.TYPE,
                        "通过只读 SSH 实时检索服务器日志目录，按服务、关键字与时间窗口过滤（默认实时日志源）",
                        "{}"),
                new Definition("调用链重建", Connector.CATEGORY_MONITORING, "LogTrace",
                        Connector.STATUS_DISCONNECTED, LogTraceConnectorAdapter.TYPE,
                        "从事故样本 traces.json（服务日志重建）查询调用链，支持 traceId 与服务过滤",
                        "{}"),
                new Definition("服务状态", Connector.CATEGORY_MONITORING, "Docker",
                        Connector.STATUS_DISCONNECTED, DockerServiceStateConnectorAdapter.TYPE,
                        "通过只读 SSH docker inspect 与 Prometheus 窗口指标返回容器状态、重启次数与 CPU/内存",
                        "{}"),
                new Definition("部署历史", Connector.CATEGORY_CODE, "Docker",
                        Connector.STATUS_DISCONNECTED, DockerDeployHistoryConnectorAdapter.TYPE,
                        "通过只读 SSH docker inspect 获取容器镜像、创建/启动时间与重启事实",
                        "{}"),
                new Definition("PagerDuty 告警", Connector.CATEGORY_INCIDENT, "PagerDuty",
                        Connector.STATUS_MOCK, "pagerduty",
                        "外部告警系统接入（v1 为 Mock，不对接真实账号）", "{}"),
                new Definition("编排执行", Connector.CATEGORY_ORCHESTRATION, "Orchestrator",
                        Connector.STATUS_MOCK, "orchestrator",
                        "诊断任务编排与执行（v1 为 Mock）", "{}"),
                new Definition("代码变更", Connector.CATEGORY_CODE, "GitHub",
                        Connector.STATUS_MOCK, "github",
                        "仓库与配置变更历史（v1 为 Mock，不对接真实账号）", "{}"),
                new Definition("通知渠道", Connector.CATEGORY_COMMUNICATION, "Feishu",
                        Connector.STATUS_MOCK, "feishu",
                        "飞书通知：配置自建应用凭证与群 chatId（FEISHU_APP_ID/FEISHU_APP_SECRET/FEISHU_CHAT_ID 或 notify.feishu.*）后向群聊推送卡片并 @ 负责人；未配置自建应用时可回退 notify.feishuWebhook；都未配置时通知记录为 mock", "{}")
        );
    }
}
