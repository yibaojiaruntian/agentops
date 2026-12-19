# Design

## Context

现有通知链路：`AlertService.ingest` 在新建 firing 事故时调用 `NotificationService.notifyIncidentStarted`。`NotificationService` 读取 `notify.feishuWebhook`：非空则调用 `FeishuCardSender`（`HttpFeishuCardSender` POST Webhook），否则落 mock。`FeishuCardBuilder` 生成 `{msg_type:"interactive", card:{...}}`，卡片标题 `Investigation Started`，正文包含告警字段，附「查看事故」按钮。

参考实现 `D:/item/nami_study/agent/src/agent/feishu.py` 的自建应用流程：先用 `app_id` / `app_secret` POST `/auth/v3/tenant_access_token/internal` 换取 `tenant_access_token`（按 `expire` 缓存、提前 300 秒刷新），再带 `Authorization: Bearer <token>` POST `/im/v1/messages?receive_id_type=chat_id`，请求体 `{receive_id, msg_type:"interactive", content: JSON字符串}`。本仓库 Java 侧直接使用 `java.net.http.HttpClient`，不引入飞书 SDK。

## Goals / Non-Goals

**Goals:**
- 未配置任何飞书渠道时保持现有 mock 行为，不发起网络请求。
- 配置自建应用凭证与目标群后，告警新事故可将交互卡片发到群聊并按服务 @ 负责人。
- 换票失败、发送失败、异常均诚实落 `failed`，不阻断告警入库；密钥与 token 不外泄。
- 保持既有 Webhook 渠道与测试兼容。

**Non-Goals:**
- 不实现 WebSocket 长连接接收飞书事件（本系统只需要发送通知）。
- 不实现自动发现群 `chat_id` 或用户 `open_id` 的接口/页面，由配置提供（`chat_id` 可从飞书开放平台或 nami-study 的 `list_chats` 获取）。
- 不改变告警触发条件（仍仅新建 firing 事故触发一次，合并/resolved 不重复通知）。
- 不引入飞书 SDK、Redis 或额外常驻组件。

## Decisions

- **配置与优先级**：`ProjectConfig` 新增 `feishuAppId()` / `feishuAppSecret()` / `feishuChatId()`，优先读环境变量 `FEISHU_APP_ID` / `FEISHU_APP_SECRET` / `FEISHU_CHAT_ID`，为空或占位符（含「在这里填」）时回退配置项 `notify.feishu.appId` / `appSecret` / `chatId`。三要素齐全才启用自建应用；否则 `notify.feishuWebhook` 非空走 Webhook；都没有走 mock。
- **发送抽象**：新增接口 `FeishuAppCardSender` 与实现 `HttpFeishuAppCardSender`（`@Component`），与既有 Webhook `FeishuCardSender` 分离；`NotificationService` 注入两者。发送器方法接收 `appId/appSecret/chatId/card`，内部完成换票、缓存与发消息。
- **令牌缓存**：`HttpFeishuAppCardSender` 缓存 `tenant_access_token` 与过期时间（`expire` 减 300 秒，默认 7200 秒），按 `appId` 区分；换票响应 HTTP 非 2xx、`code != 0` 或缺少 token 均返回失败详情（只含状态码/飞书 code/异常类名，不含密钥或 token）。
- **卡片 @ 负责人**：`FeishuCardBuilder.build` 增加可选 `mentionOpenIds` 重载，在 lark_md 正文前追加 `<at id=ou_xxx></at>` 提醒行；`ProjectConfig.feishuMentionOpenIds(service)` 优先读取 `notify.feishu.owners[service]`，为空回退 `notify.feishu.oncallOpenIds`，只接受安全字符的 open_id，去重。数据库 `content` 仍存纯文本字段，不存 @ 标记。
- **记录字段**：自建应用成功/失败均记 `channel=feishu`、`receiver=feishu-chat:{chatId}`、`status=sent|failed`；Webhook 保持 `receiver=feishu-webhook`；mock 保持三项均为 `mock`。异常在 `NotificationService` 内吞掉并 warn，日志不打印凭证。
- **测试策略**：用本机 `com.sun.net.httpserver.HttpServer` 模拟换票与发消息接口，验证 token 请求体、缓存复用、发送请求体 `receive_id` / `msg_type` / `content` 字符串、失败分支与凭证不泄漏；`ProjectConfig` 用可注入环境变量读取函数测试优先级与占位符处理；`NotificationServiceTest` 覆盖渠道优先级、@ 映射与失败降级。

## Risks / Trade-offs

- **需要飞书权限**：自建应用需开启机器人能力并加入目标群，具备以应用身份发消息权限（如 `im:message:send_as_bot`）；权限不足时发送返回失败并落 `failed`，不会伪装成功。
- **凭证明文配置**：`FEISHU_APP_SECRET` 可放系统环境变量或 gitignore 的 `config/user.project.json`；模板只留空占位，不写入仓库。
- **令牌失效**：缓存期间若飞书提前使令牌失效，下一次发送会失败；重启或到期后会重新换票，本轮不做自动重试，保持实现简单可验证。
- **@ 所有人**：只支持按配置的 open_id @ 指定人，不提供 `all`，避免群主未开启权限导致发送失败。
