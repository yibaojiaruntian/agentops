# notification-delivery Specification

## Purpose
定义告警触发通知的持久化、飞书自建应用群聊卡片与 Webhook 推送、未配置时的诚实降级，以及通知记录查询与展示契约。

## Requirements

### Requirement: 通知记录持久化与查询
系统 SHALL 将每次通知尝试写入 `notification` 表，包含事故标识、渠道、接收方、标题、内容、状态与尝试时间；并 MUST 提供按事故过滤的通知记录查询接口，未传事故过滤时返回全部记录，按记录时间倒序。

#### Scenario: 告警新建事故后落通知记录
- **WHEN** 告警接入创建了一个新事故且告警状态为 firing
- **THEN** 系统写入一条 notification 记录，包含该事故、渠道、接收方、标题、内容、状态与尝试时间

#### Scenario: 合并告警不重复通知
- **WHEN** 同一指纹或同一服务的告警并入已有事故
- **THEN** 系统不再为该事故追加通知记录

#### Scenario: 按事故查询通知记录
- **WHEN** 调用 `GET /api/notifications?incidentId={id}`
- **THEN** 返回该事故的通知记录列表（倒序），响应体为统一信封 {code, message, data}

#### Scenario: 未传事故过滤返回全部
- **WHEN** 调用 `GET /api/notifications`
- **THEN** 返回全部通知记录（倒序）

### Requirement: 飞书卡片真实推送与诚实降级
通知渠道按优先级选择：当飞书自建应用凭证（`FEISHU_APP_ID` / `FEISHU_APP_SECRET` 或 `notify.feishu.appId` / `notify.feishu.appSecret`）与目标群 `chatId`（`FEISHU_CHAT_ID` 或 `notify.feishu.chatId`）均配置时，系统 SHALL 通过自建应用发送交互卡片；否则当 `notify.feishuWebhook` 非空时 SHALL 以飞书交互卡片格式 POST 到该 Webhook；两者都未配置时 MUST NOT 发起网络请求，且 MUST 记录为 `channel=mock, receiver=mock, status=mock`，不得伪装为已发送。卡片标题 MUST 为 Investigation Started，正文 MUST 包含告警标题、来源、严重度、服务、开始时间、状态，并附跳转事故详情的按钮；发送成功记 `channel=feishu, status=sent`，HTTP 失败、飞书返回码非 0 或换票失败记 `status=failed`。Webhook 地址、应用密钥与 `tenant_access_token` MUST NOT 写入数据库、日志或接口响应。

#### Scenario: 已配置 Webhook 推送成功
- **WHEN** 未配置完整的自建应用三要素但已配置飞书 Webhook，且推送返回 HTTP 2xx 与飞书返回码 0
- **THEN** 通知记录渠道为 feishu、状态为 sent，卡片包含规定字段与跳转按钮

#### Scenario: 已配置 Webhook 推送失败
- **WHEN** 已配置飞书 Webhook 但请求抛错、HTTP 非 2xx 或飞书返回码非 0
- **THEN** 通知记录渠道为 feishu、状态为 failed，且告警接入本身不受影响

#### Scenario: 未配置 Webhook 诚实降级
- **WHEN** 自建应用三要素与飞书 Webhook 均未配置
- **THEN** 不发起任何网络请求，通知记录渠道、接收方与状态均为 mock

#### Scenario: Webhook 地址不落库不外泄
- **WHEN** 通知记录写入数据库或通过接口返回
- **THEN** 记录内容、接收方与响应中都不包含 Webhook 地址、应用密钥或 tenant_access_token

### Requirement: 通知记录页展示
前端 MUST 提供通知记录页展示通知列表，标明渠道与状态（mock 记录 MUST 显式提示未真实发送），支持跳转对应事故详情，并覆盖加载态、空态与错误态。

#### Scenario: 展示真实与 mock 通知
- **WHEN** 通知记录页加载到 sent、failed 与 mock 记录
- **THEN** 每条记录显示标题、渠道、状态、接收方与时间，mock 记录显示未真实发送提示

#### Scenario: 空列表与请求失败
- **WHEN** 没有任何通知记录或接口返回错误
- **THEN** 分别显示空态说明与可读错误信息，不出现横向溢出

### Requirement: 飞书自建应用群聊卡片与负责人 @
系统 SHALL 使用飞书自建应用以应用身份发送消息：先 POST `/auth/v3/tenant_access_token/internal` 用 `app_id` / `app_secret` 换取 `tenant_access_token` 并缓存（按 `expire` 提前刷新），再 POST `/im/v1/messages?receive_id_type=chat_id`，请求体 MUST 包含 `receive_id`（目标群 chatId）、`msg_type=interactive` 与 `content`（卡片 JSON 字符串）。配置了负责人 `open_id` 时，卡片 MUST 通过 lark_md 的 `<at id=ou_xxx></at>` 提醒负责人；按服务映射（`notify.feishu.owners[service]`）优先，未命中回退 `notify.feishu.oncallOpenIds`，均未配置时不 @ 任何人。自建应用发送时通知记录 `receiver` 为 `feishu-chat:{chatId}`。自建应用三要素齐全时 MUST 优先于 Webhook 发送，不重复调用 Webhook。

#### Scenario: 自建应用优先发送
- **WHEN** 飞书自建应用凭证与目标群 `chatId` 均已配置且 Webhook 也非空
- **THEN** 系统仅通过自建应用接口发送交互卡片并记 `channel=feishu`，不调用 Webhook

#### Scenario: 换票并发送卡片到群聊
- **WHEN** 配置了自建应用 appId、appSecret、chatId 且换票与发送接口均返回 `code=0`
- **THEN** 系统携带 `Authorization: Bearer <tenant_access_token>` 向 `im/v1/messages?receive_id_type=chat_id` 发送含卡片的请求，通知记录 `channel=feishu`、`receiver=feishu-chat:{chatId}`、`status=sent`

#### Scenario: 令牌缓存复用
- **WHEN** 连续发送多条通知且缓存令牌未过期
- **THEN** 系统复用缓存的 `tenant_access_token`，不重复调用换票接口

#### Scenario: 按服务 @ 对应负责人
- **WHEN** 事故服务命中 `notify.feishu.owners` 且该服务配置了负责人 open_id
- **THEN** 卡片 markdown 正文包含对应 `<at id=ou_xxx></at>` 提醒；未命中且配置了 `oncallOpenIds` 时使用兜底负责人

#### Scenario: 换票或发送失败
- **WHEN** 换票接口 HTTP 非 2xx / 返回码非 0 / 缺少 token，或发消息接口返回失败
- **THEN** 通知记录 `channel=feishu`、`status=failed`，告警接入不失败，且失败详情不含应用密钥或 token
