# feishu-app-notification 验证记录（2026-12-19）

## 一、实现内容

- **配置读取**（`ProjectConfig`）：新增 `feishuAppId()` / `feishuAppSecret()` / `feishuChatId()`，优先读取环境变量 `FEISHU_APP_ID` / `FEISHU_APP_SECRET` / `FEISHU_CHAT_ID`，为空或占位符（含「在这里填」）时回退 `notify.feishu.*`；新增 `feishuMentionOpenIds(service)`，按 `notify.feishu.owners[service]` → `notify.feishu.oncallOpenIds` 顺序取负责人 open_id，过滤非法字符并去重。
- **自建应用发送器**：新增 `FeishuAppCardSender` 接口与 `HttpFeishuAppCardSender` 实现，流程与 nami-study `feishu.py` 一致：
  1. POST `/auth/v3/tenant_access_token/internal`（`app_id` / `app_secret`）换票，按 `expire`（默认 7200 秒）提前 300 秒刷新并缓存；
  2. POST `/im/v1/messages?receive_id_type=chat_id`，携带 `Authorization: Bearer <tenant_access_token>`，body 为 `{receive_id: chatId, msg_type:"interactive", content: 卡片JSON字符串}`；
  3. 成功条件为换票与发送均 HTTP 2xx 且飞书 `code=0`；失败详情只含状态码/飞书 code/异常类名，不含密钥与 token。
- **卡片 @ 负责人**（`FeishuCardBuilder`）：新增 `mentionOpenIds` 重载，在 lark_md 正文前加 `<at id=ou_xxx></at> 请关注本次告警`；落库 `content` 仍为纯文本字段，不存 @ 标记；Webhook payload 格式保持兼容。
- **通知服务**（`NotificationService`）：渠道优先级为自建应用（三要素齐全）→ Webhook（`notify.feishuWebhook` 非空）→ mock；自建应用失败不回退 Webhook。自建应用记 `channel=feishu, receiver=feishu-chat:{chatId}, status=sent|failed`；未配置任何渠道仍记 `channel=mock, receiver=mock, status=mock` 且不发起网络请求。
- **配置模板与文案**：`config/project.template.json` 新增 `notify.feishu` 空占位（`appId/appSecret/chatId/oncallOpenIds/owners`）；连接器描述、前端通知记录页说明与 Mock 横幅改为「自建应用或 Webhook」口径；README 补充配置与获取 `chat_id` / `open_id` 说明。

## 二、门禁与测试结果

| 门禁 | 结果 |
| --- | --- |
| `openspec validate feishu-app-notification --strict` | Change is valid |
| `openspec validate --all`（归档前） | 14 passed / 0 failed（13 specs + change） |
| Java `mvn -q test` | **142 tests，0 failures，0 errors**（较上轮 128 增加 14 个） |
| Python `uv run ruff check .` / `uv run pytest -q` | All checks passed / 92 passed（未改动，回归通过） |
| 前端 `npm run typecheck` | 退出码 0 |
| 前端 `npm run test` | **12 test files / 94 tests passed**（文案断言同步，无新增界面） |
| 前端 `npm run build` | 成功（chunk >500kB 为既有警告） |
| `git diff --check` | 通过 |

新增 Java 用例覆盖：

- `HttpFeishuAppCardSenderTest`（6）：换票请求体与发送请求体（`receive_id` / `msg_type` / `content` JSON 字符串、Bearer token、`receive_id_type=chat_id`）、令牌缓存复用（两次发送只换票一次）、换票非 0 code / HTTP 500、响应缺少 token、发送非 0 code / HTTP 500、空 `chatId` 不发请求；所有失败详情均断言不含 `app_secret` 与 token。
- `ProjectConfigTest`（+3）：`notify.feishu` 读取与服务负责人映射、非法 open_id 过滤与 `oncallOpenIds` 兜底、环境变量优先、占位符与空白视为未配置。
- `NotificationServiceTest`（+5）：自建应用优先于 Webhook 且 Webhook 不被调用、@ 负责人标记进入卡片且不进入落库纯文本、自建应用失败落 `failed` 不回退 Webhook、发送器异常吞掉并落 `failed`、自建应用三要素不全时回退 Webhook；既有 mock / Webhook 用例保持通过。

## 三、运行态与未验证项

- **未发起真实飞书请求**：本机当前未配置 `FEISHU_APP_ID` / `FEISHU_APP_SECRET` / `notify.feishu.*`（无环境变量、`config/user.project.json` 无 `notify` 节），故通知仍按设计落 `channel=mock, receiver=mock, status=mock`；真实发群与 @ 效果需配置后验证。
- **未调用真实 DeepSeek**：本轮未触发诊断，费用 0 元。
- **测试环境**：本机回环 `HttpServer` 模拟飞书换票与发消息接口，未读写真实飞书凭证。

## 四、配置后如何实测

1. 在系统环境变量或 `config/user.project.json` 填写 `FEISHU_APP_ID`、`FEISHU_APP_SECRET`、`FEISHU_CHAT_ID`（目标群 `oc_...`），可选 `notify.feishu.owners` / `notify.feishu.oncallOpenIds`（你自己的 `ou_...`）。
2. 重启 Java 控制台 8088，使新 jar 加载配置。
3. 触发一条新事故（例如通过 `POST /api/webhook/alertmanager` 发送 firing 告警，或让告警接入新建事故）；查看飞书群卡片与 `GET /api/notifications?incidentId={id}`：应为 `channel=feishu, receiver=feishu-chat:{chatId}, status=sent`。
4. 若失败，查看通知记录 `status=failed` 与控制台日志中的 `detail`（只含 HTTP 状态/飞书 code/异常类名）；常见原因：应用未开启机器人能力、机器人未在群里、缺少 `im:message:send_as_bot` 权限、`chatId` 错误。
