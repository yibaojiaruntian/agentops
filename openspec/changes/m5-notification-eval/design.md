# Design

## Context

M1 建表时未含 `notification`；M2 的内置连接器清单里已登记「通知渠道（Feishu，mock）」，`config/project.template.json` 已预留 `notify.feishuWebhook`。诊断侧 M3/M4 已具备 `run_loop`、输出契约校验、证据账本、5 个经 Java 网关的工具；旧工程 `cascade-fault-lab/agent/eval/` 已有经过 23 个样本验证的规则基线与打分口径，但依赖旧 `context_builder`，不能直接放进新仓库。

## Goals / Non-Goals

**Goals:**
- 新事故由告警接入触发一条通知记录；配置了飞书 Webhook 就真实推送卡片，未配置就诚实落 mock，不伪装发送成功。
- 提供 `GET /api/notifications` 与可用的前端通知记录页。
- 定义评测样本五件套与事件窗口匹配；提供 `GET /api/samples`。
- 在同一批样本上可运行规则基线 / LLM 单轮 / 工具增强 Agent 三路并产出统一对比数据；label 只在事后打分读取。
- 门禁不花费真实 LLM 费用：默认只跑规则路，真实模型调用必须显式指定方法并受预算上限约束。

**Non-Goals:**
- 不对接 Slack / 钉钉等其他真实渠道；它们与未配置的飞书统一落 `channel=mock, status=mock`。
- 不做通知重试队列、撤回、已读回执或通知模板管理。
- 不把评测结果做成前端页面（三路对比以 CLI 产物为准）。
- 不重新跑真实 DeepSeek 评测批次（留待用户确认预算后执行）。
- 不修改已发布规格中的既有 Requirement。

## Decisions

- **通知触发点放在 `AlertService.ingest` 的新事故分支。** 现有逻辑已区分 `merged`：同指纹/同服务活动事故合并时不重复发通知，只有新建事故且告警为 firing 时通知一次。resolved 告警不触发 Investigation Started。
- **`notification` 表字段按规格 §6.9 建：** `id, incident_id, channel, receiver, title, content, status, sent_at`。`sent_at` 记录通知尝试时间（无论 sent/failed/mock），实际是否送达以 `status` 为准；`content` 存卡片纯文本内容（不含 Webhook 地址）。
- **渠道/状态口径：** 飞书 Webhook 已配置时 `channel=feishu`，HTTP 成功且飞书返回码为 0 时 `status=sent`，否则 `status=failed`；未配置时 `channel=mock, receiver=mock, status=mock`。Webhook 地址视为密钥：只从配置读取，不写入数据库、日志、响应与测试夹具。
- **卡片构造与发送分离：** `FeishuCardBuilder` 纯函数产出交互卡片 JSON 与纯文本内容；`FeishuCardSender` 接口 + `HttpFeishuCardSender`（`java.net.http.HttpClient`）实现 POST；测试注入假 sender 验证成功、失败与不发送三种分支。
- **跳转按钮地址** 取 `server.frontendBaseUrl`（模板新增，默认 `http://localhost:5173`），拼接 `/incidents/{id}`。
- **`SampleResolver` 按事件窗口匹配。** 识别 `incident_*` / `exp_*` 目录名时间戳；若目录含 `label.json` 的 `inject_time` / `recover_time`，则事故时刻落在 `[inject - 2min, recover + 2min]` 即命中；否则回退到目录名时间戳 ±2 分钟。原有 `incident_*` 行为与测试保持兼容。
- **`GET /api/samples` 只读样本元数据。** 根目录列表来自 `samples.evalRoots` 配置（默认指向本机 1215/1216/1217 三个批次）；每个样本校验五件套完整性并解析事件窗口；响应不包含 `label.json` 的根因内容，避免评测标注被误当诊断输入。
- **评测代码放在 `agentops_agent.eval` 子包。** 移植旧 `rule_baseline.py`、`context_builder.py` 的数据解析函数、`scoring.py` 与 `fault_types.py` 到新包，去掉旧工程路径依赖；规则基线与数据解析不读 `label.json`，`scoring.load_label` 是唯一读取点。沿用旧 `label_fixes.json` 修正表（只用于事后对照）。
- **评价口径对齐新输出契约。** `verdict ∈ {likely, possible, unlikely, abstain}`、`confidence ∈ {strong, moderate, weak}`；弃权判定为 `verdict=abstain` 或根因服务为空或故障类型为空/unknown；高置信 = `confidence=strong`；故障类型映射沿旧表（`mem→memory`、`net_delay/net_loss→network`、`mq_block→mq`）。
- **两路 LLM 评测的离线工具网关。** `tools._gateway` 接口是 `call(tool_name, payload) -> str`，评测提供 `OfflineSampleGateway(sample_dir)` 从五件套读数：`query_metrics` 读 metrics.csv、`query_logs` 读脱敏后的 experiment.log、`get_service_state` 读 docker_stats.csv、`get_trace` 读 traces.json、`get_deploy_history` 样例集无部署数据返回 `mock=true`；返回信封保留 `source` 与 `mock` 标注。LLM 单轮路复用同一份观测上下文压缩文本，不挂工具。
- **预算守卫。** runner 默认 `--methods rule`；指定 `llm` / `agent` 时必须带 `--budget-yuan`（或使用配置默认），运行前按样本数 × 预估单次费用打印上限，预计超限直接拒绝，不发起调用；实际累计费用达到上限立即停止并标记剩余样本未跑。

## Risks / Trade-offs

- **同事务里发 HTTP 会拖慢告警接入** → 设置短超时（5s），发送异常全部吞掉并落 `failed`，通知失败不影响告警入库；v1 不做异步队列。
- **H2 测试库新增表** → 同步 `schema-h2.sql`；`AlertIngestionServiceTest` 会因构造参数变化而更新（注入真实 `NotificationService` 会写 H2 的 notification 表，仍可断言）。
- **移植规则基线较长** → 保持阈值与判定顺序原样移植，并用旧样本与单元测试回归判定结果。
- **评测 runner 误读 label** → 代码结构上把 `load_label` 限定在 scoring，写单测断言规则/上下文路径不调用 label 读取。
- **真实模型评测费用不可控** → 默认只跑规则路，LLM 两路需显式指定 + 预算上限 + 运行前估算输出。
