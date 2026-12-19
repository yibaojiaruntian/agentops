# notification-delivery Specification

## Purpose
定义告警触发通知的持久化、飞书 Webhook 卡片真实推送与未配置时的诚实降级，以及通知记录查询与展示契约。

## ADDED Requirements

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
配置了 `notify.feishuWebhook` 时，系统 SHALL 以飞书交互卡片格式 POST 到该 Webhook，卡片标题为 Investigation Started，正文 MUST 包含告警标题、来源、严重度、服务、开始时间、状态，并附跳转事故详情的按钮；发送成功记 `channel=feishu, status=sent`，HTTP 失败或飞书返回码非 0 记 `status=failed`。未配置 Webhook 时 MUST NOT 发起网络请求，且 MUST 记录为 `channel=mock, status=mock`，不得伪装为已发送。Webhook 地址 MUST NOT 写入数据库、日志或接口响应。

#### Scenario: 已配置 Webhook 推送成功
- **WHEN** 已配置飞书 Webhook 且推送返回 HTTP 2xx 与飞书返回码 0
- **THEN** 通知记录渠道为 feishu、状态为 sent，卡片包含规定字段与跳转按钮

#### Scenario: 已配置 Webhook 推送失败
- **WHEN** 已配置飞书 Webhook 但请求抛错、HTTP 非 2xx 或飞书返回码非 0
- **THEN** 通知记录渠道为 feishu、状态为 failed，且告警接入本身不受影响

#### Scenario: 未配置 Webhook 诚实降级
- **WHEN** 未配置飞书 Webhook
- **THEN** 不发起任何网络请求，通知记录渠道与状态均为 mock

#### Scenario: Webhook 地址不落库不外泄
- **WHEN** 通知记录写入数据库或通过接口返回
- **THEN** 记录内容、接收方与响应中都不包含 Webhook 地址

### Requirement: 通知记录页展示
前端 MUST 提供通知记录页展示通知列表，标明渠道与状态（mock 记录 MUST 显式提示未真实发送），支持跳转对应事故详情，并覆盖加载态、空态与错误态。

#### Scenario: 展示真实与 mock 通知
- **WHEN** 通知记录页加载到 sent、failed 与 mock 记录
- **THEN** 每条记录显示标题、渠道、状态、接收方与时间，mock 记录显示未真实发送提示

#### Scenario: 空列表与请求失败
- **WHEN** 没有任何通知记录或接口返回错误
- **THEN** 分别显示空态说明与可读错误信息，不出现横向溢出
