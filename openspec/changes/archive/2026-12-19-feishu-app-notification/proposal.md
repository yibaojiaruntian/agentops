# Proposal

## Why

M5 已实现飞书自定义机器人 Webhook 推送与未配置时的诚实降级，但 Webhook 只能把卡片发到单个机器人，无法在群聊里按服务 @ 对应负责人，也缺少「自建应用机器人进入群聊」这一更接近线上 OnCall 的通知方式。飞书自建应用可通过「租户访问凭证换票 + `im/v1/messages` 发消息」把交互卡片直接发到指定群，并用卡片 lark_md 的 `<at>` 标签提醒负责人。

## What Changes

- **新增飞书自建应用渠道**：配置 `FEISHU_APP_ID` / `FEISHU_APP_SECRET`（或 `notify.feishu.appId` / `notify.feishu.appSecret`）与目标群 `chatId`（或 `notify.feishu.chatId`）后，优先调用 `/auth/v3/tenant_access_token/internal` 换票并缓存，再调用 `/im/v1/messages?receive_id_type=chat_id` 发送交互卡片。
- **群聊 @ 负责人**：支持 `notify.feishu.owners` 按服务映射负责人 open_id，未命中时回退 `notify.feishu.oncallOpenIds`；在卡片 markdown 中使用 `<at id=ou_xxx></at>` 提醒，配置为空时不 @ 任何人。
- **渠道优先级与诚实降级**：自建应用三要素齐全 → 自建应用；否则 `notify.feishuWebhook` 非空 → Webhook；都没有 → 不发起网络请求，落 `channel=mock, receiver=mock, status=mock`。任何凭证（Webhook 地址、应用密钥、tenant_access_token）不落库、不写日志、不出现在接口响应。
- **通知记录与文案**：自建应用发送时接收方记 `feishu-chat:{chatId}`，成功/失败与 Webhook 同样落 `sent` / `failed`；前端通知记录页与连接器描述同步为「自建应用或 Webhook」口径。
- **测试与文档**：本机回环假 HTTP 服务测试换票缓存、发送卡片、失败路径与凭证不外泄；更新配置模板、README 与 VERIFICATION。

## Capabilities

### New Capabilities

（无）

### Modified Capabilities

- `notification-delivery`：扩展飞书通知渠道为「自建应用优先、Webhook 回退、mock 兜底」，新增自建应用群聊卡片与负责人 @ 要求。

## Impact

- 后端：`ProjectConfig`、`FeishuCardBuilder`、`NotificationService`、新增 `FeishuAppCardSender` / `HttpFeishuAppCardSender`、`BuiltinConnectors`、配置模板。
- 前端：仅通知记录页说明与 Mock 横幅文案，无接口变更。
- 费用：本 change 的自动化验证全部使用本机假 HTTP 服务，不调用真实飞书接口、不调用真实 DeepSeek。
