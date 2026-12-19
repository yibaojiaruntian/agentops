# Tasks

## 1. 通知落库与飞书卡片

- [x] 1.1 `infra/db/init.sql` 新增 `notification` 表；`schema-h2.sql` 同步
- [x] 1.2 新增 `model/Notification.java`、`mapper/NotificationMapper.java` + XML（insert / selectAll / selectByIncidentId）
- [x] 1.3 新增 `FeishuCardBuilder`（Investigation Started 卡片 JSON + 纯文本内容）与 `FeishuCardSender` 接口 + `HttpFeishuCardSender` 实现
- [x] 1.4 新增 `NotificationService.notifyIncidentStarted`（配置已设 → 真实推送 sent/failed；未设 → mock；不落 Webhook 地址）
- [x] 1.5 `AlertService.ingest` 在新建事故且 firing 时触发通知；合并事故不重复触发
- [x] 1.6 `ProjectConfig` 增加 `feishuWebhook()` / `frontendBaseUrl()`；模板新增 `server.frontendBaseUrl`
- [x] 1.7 新增 `NotificationController` GET `/api/notifications?incidentId=` 与 `Dto.NotificationView`
- [x] 1.8 更新 `BuiltinConnectors` 飞书连接器描述
- [x] 1.9 Java 测试：卡片构造字段、未配置 mock 不发送、发送成功 sent、发送失败 failed、新事故触发一次/合并不触发、查询接口

## 2. 样本目录与事件窗口匹配

- [x] 2.1 `SampleResolver` 支持 `exp_*`/事件窗口（label inject_time/recover_time ± 2 分钟），保持原 incident_* 用例通过
- [x] 2.2 新增 `SampleCatalogService` + `SampleController` GET `/api/samples`（五件套完整性校验、事件窗口、只读元数据）
- [x] 2.3 配置模板新增 `samples.evalRoots`；`ProjectConfig` 支持读取列表
- [x] 2.4 Java 测试：事件窗口命中/不命中、样本完整性校验、/api/samples 响应

## 3. Python 评测框架

- [x] 3.1 新增 `agentops_agent/eval/`：`fault_types.py`、`label_fixes.json`、`sample_loader.py`（五件套校验、事件窗口、标签只在评分读）
- [x] 3.2 移植数据解析与规则基线（`data_loader.py`、`rule_baseline.py`，阈值与判定顺序原样）
- [x] 3.3 移植统一评分（`scoring.py`，对齐新输出契约并扩展证据数/费用/耗时）
- [x] 3.4 实现 `OfflineSampleGateway` 与观测上下文压缩（供 LLM 单轮 / 工具增强 Agent 两路使用）
- [x] 3.5 实现三路 runner（rule / llm / agent）+ 预算守卫 + `summary.json` / `summary.md` / `per_sample.json` / `per_sample.csv` + CLI
- [x] 3.6 Python 测试：样本校验、事件窗口、规则判定、评分、三路 runner（假 client/离线网关）、预算守卫拦截

## 4. 前端通知记录页

- [x] 4.1 类型与 API：`types/notification.ts`、`api.notifications.list`
- [x] 4.2 `NotificationsPage.vue`：列表、渠道/状态标签、mock 提示、incident 跳转、空态/加载态/错误态
- [x] 4.3 前端测试：API 封装与页面渲染

## 5. 文档与验证

- [x] 5.1 README 增补 M5 通知与评测说明
- [x] 5.2 全量门禁：openspec validate、Java mvn test、Python ruff+pytest、前端 typecheck+test+build
- [x] 5.3 本机实测：告警接入触发 mock 通知并可在页面查看；/api/samples 列出样本；规则基线在 1217 真实样本跑出结果（不花模型费用）
- [x] 5.4 编写 VERIFICATION.md 并归档 M5 change
