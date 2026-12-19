# Proposal

## Why

M0–M4 已完成事故接入、诊断报告、工具闭环、时间线与人工复核，但还缺两块闭环能力：

1. **通知仍是占位**：告警触发新事故后没有任何对外通知，`notification` 表尚未建，`GET /api/notifications` 与前端「通知记录」页都是 M0 占位。配置模板里已有 `notify.feishuWebhook`，但读取与推送均未实现，飞书连接器描述仍写着「真实推送在 M5 接入」。
2. **评测只有旧原型的脚本**：旧 `cascade-fault-lab/agent/eval/` 的规则基线与打分口径停留在旧工程（依赖旧 `context_builder`），新仓库里没有标准化的评测样本定义、没有事件窗口匹配、也没有可在同一批样本上对比「规则基线 / LLM 单轮 / 工具增强 Agent」三路的 runner，无法回答「换到别的故障类型、别的服务还准不准」。

按《Aurora 复刻 详细开发规格》M5 里程碑，本 change 补齐「告警 → 通知卡片 → 通知记录」链路，并把评测框架接入新工程。

## What Changes

- **通知（飞书 Webhook 卡片）**
  - 新增 `notification` 表（id / incident_id / channel / receiver / title / content / status / sent_at），H2 测试 schema 同步。
  - 告警接入创建**新事故**（同指纹/同服务合并时不重复通知）且告警状态为 firing 时，生成 Investigation Started 通知卡片并尝试推送。
  - 飞书 Webhook 已配置（`notify.feishuWebhook` 非空）时真实 POST 交互卡片：标题 Investigation Started，正文含告警标题、来源、严重度、服务、开始时间、状态，附「查看事故」跳转按钮；按 HTTP 与返回码落 `sent` / `failed`。未配置时**不伪造发送**：落 `channel=mock, status=mock` 并说明原因。Webhook 地址不写进数据库、日志或响应。
  - 新增 `GET /api/notifications?incidentId=`（不传 incidentId 返回全部），按时间倒序。
  - 前端「通知记录」页从占位替换为真实列表：渠道/状态标签、收件方、标题与内容、尝试时间、跳转事故详情；mock 记录显式提示「未真实发送」；空态/加载态/错误态齐全。
  - 内置连接器「通知渠道」描述同步为「配置 notify.feishuWebhook 后真实推送，未配置时记为 mock」。
- **评测框架接入**
  - 评测样本标准化为五件套：`metrics.csv` / `traces.json` / `docker_stats.csv` / `experiment.log` / `label.json`；缺失任一文件视为不完整样本，不进入评测。
  - 新增样本目录事件窗口识别（`label.json` 的 `inject_time` / `recover_time`）与按事件窗口匹配事故时间；兼容 `incident_*` 与 `exp_*` 目录名。
  - 新增 `GET /api/samples`：只读列出配置根目录下的标准化样本（名称、完整性、事件窗口、缺失文件），不返回根因标注内容。
  - Python 诊断引擎新增 `agentops_agent.eval` 包：
    - 规则基线（确定性阈值，只读四件观测文件，**绝不打开 label.json**）；
    - LLM 单轮（同一输出契约提示词 + 样本观测上下文，无工具）；
    - 工具增强 Agent（复用 `run_loop` 与 5 个工具协议，样本离线网关从五件套读数）；
    - 三路统一打分（服务命中、类型命中、同时命中、弃权率、误诊率、证据数、费用、耗时、稳定性）与汇总产物（`summary.json` / `summary.md` / `per_sample.json` / `per_sample.csv`）；
    - 预算守卫：调用真实 LLM 前先输出费用估算与上限，超限拒绝执行；默认只跑免费的规则路。
- **文档**：README 增补 M5 通知与评测说明；VERIFICATION 记录验收证据。

## Capabilities

### New Capabilities

- `notification-delivery`：告警触发通知、飞书卡片真实推送与 mock 诚实降级、通知记录落库与查询、通知记录页。
- `evaluation-framework`：五件套样本标准化、事件窗口匹配、样本列表接口、三路评测 runner 与统一评分口径。

### Modified Capabilities

（无：既有规格继续有效，本 change 不修改已发布 Requirement。）

## Impact

- 数据库：`infra/db/init.sql` 新增 `notification` 表；`apps/console/src/test/resources/schema-h2.sql` 同步。
- Java：新增 `model/Notification`、`mapper/NotificationMapper` + XML、`service/NotificationService`、`service/FeishuCardSender`（接口 + HTTP 实现）、`web/NotificationController`、`service/SampleCatalogService`、`web/SampleController`；修改 `service/AlertService`、`service/SampleResolver`、`connector/BuiltinConnectors`、`config/ProjectConfig`、`web/dto/Dto`、`config/project.template.json`。
- Python：新增 `apps/agent/src/agentops_agent/eval/`（样本加载、数据解析、规则基线、评分、三路 runner、离线工具网关、CLI）与对应测试。
- 前端：`NotificationsPage.vue`、`api/client.ts`、`types/notification.ts`、测试。
- 费用：本轮实现与门禁不调用真实 DeepSeek；真实 LLM 三路评测需后续明确预算后单独执行。
