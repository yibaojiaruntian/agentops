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

    public List<Definition> definitions() {
        return List.of(
                new Definition("Prometheus 指标", Connector.CATEGORY_MONITORING, "Prometheus",
                        Connector.STATUS_DISCONNECTED, PrometheusConnectorAdapter.TYPE,
                        "查询实验床 Prometheus 的指标时序，用于判断资源与延迟异常",
                        "{\"baseUrl\":\"http://127.0.0.1:19093\"}"),
                new Definition("日志文件检索", Connector.CATEGORY_LOG, "LogFile",
                        Connector.STATUS_DISCONNECTED, LogFileConnectorAdapter.TYPE,
                        "检索实验床各服务的 JSON 日志，支持关键字与时间窗口过滤",
                        "{\"rootDir\":\"D:/graduation thesis/cascade-fault-lab/logs\"}"),
                new Definition("调用链重建", Connector.CATEGORY_MONITORING, "LogTrace",
                        Connector.STATUS_MOCK, "trace",
                        "从服务日志的 trace 标识重建调用链（真实重建在 M3 接入）", "{}"),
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
                        "飞书 Webhook 通知（真实推送在 M5 接入）", "{}")
        );
    }
}
