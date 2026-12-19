# Tasks

## 1. 飞书自建应用通知

- [x] 1.1 `ProjectConfig` 增加自建应用配置读取（环境变量优先 + 配置项回退 + 占位符视为未配置）与负责人 open_id 映射（`owners[service]` 优先，`oncallOpenIds` 兜底）
- [x] 1.2 新增 `FeishuAppCardSender` 接口与 `HttpFeishuAppCardSender` 实现：`tenant_access_token` 换票与缓存、`im/v1/messages?receive_id_type=chat_id` 发送交互卡片、安全失败详情
- [x] 1.3 `FeishuCardBuilder` 支持可选 @ 负责人（lark_md `<at id=ou_xxx></at>`），保持原 Webhook payload 格式兼容
- [x] 1.4 `NotificationService` 接入渠道优先级（自建应用 → Webhook → mock），记录 receiver 与 sent/failed/mock
- [x] 1.5 配置模板新增 `notify.feishu` 键；连接器描述、前端通知页文案同步

## 2. 测试与验证

- [x] 2.1 `HttpFeishuAppCardSenderTest`：换票成功并缓存、发送成功、换票失败、发送 code 非 0 / HTTP 错误、凭证与 token 不出现在 detail
- [x] 2.2 `ProjectConfigTest`：自建应用配置读取、环境变量优先、占位符不生效、负责人映射与兜底
- [x] 2.3 `NotificationServiceTest`：自建应用优先于 Webhook、@ 负责人、失败落 failed、未配置仍 mock、Webhook 保持兼容
- [x] 2.4 全量门禁（openspec validate / Java / Python / 前端 typecheck+test+build）；不调用真实飞书与真实 DeepSeek
- [x] 2.5 更新 README 与 VERIFICATION.md，归档 change 并提交
