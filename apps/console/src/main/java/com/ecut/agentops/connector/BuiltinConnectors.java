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
                        "调用链查询骨架（尚未接入实时源，返回 Mock 占位）", "{}"),
                new Definition("服务状态", Connector.CATEGORY_MONITORING, "ServiceState",
                        Connector.STATUS_MOCK, "service-state",
                        "服务健康、重启次数与资源占用（骨架适配器，未接入真实源，返回 Mock 占位）", "{}"),
                new Definition("部署历史", Connector.CATEGORY_CODE, "DeployHistory",
                        Connector.STATUS_MOCK, "deploy-history",
                        "服务部署与配置变更历史（骨架适配器，未接入真实源，返回 Mock 占位）", "{}"),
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
