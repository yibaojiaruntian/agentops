# connector-registry Specification

## ADDED Requirements

### Requirement: Loki 日志数据源连接器
系统 SHALL 内置提供方为 `Loki`、适配器类型为 `loki`、支持能力 `logs.search` 的真实连接器，并提供结构化配置字段元数据：`baseUrl`（必填）、`tenant`（可选）、`bearerToken`（可选密钥）、`serviceLabel`（可选，默认 `service`）与 `extraSelector`（可选附加标签选择器）。该连接器 MUST 可通过现有按组织路由机制被选择为 `logs.search` 的数据源，既有 `ssh-log` 适配器 MUST 保留为可显式切换的回退源。密钥字段 MUST 按统一敏感键规则脱敏，MUST NOT 出现在连接器视图的配置值、错误消息或日志中。

#### Scenario: 内置 Loki 连接器可被列出
- **WHEN** 客户端读取当前组织的连接器列表
- **THEN** 返回「Loki 日志」连接器，适配器类型为 `loki`、能力含 `logs.search`、配置 schema 含上述字段且 `bearerToken` 标记为密钥

#### Scenario: 按组织切换日志路由到 Loki
- **WHEN** 管理员将当前组织的 `logs.search` 路由从 `ssh-log` 切换为 `loki`
- **THEN** 路由持久化为 `loki`，日志查询返回 `source=loki`，其他组织路由不受影响

#### Scenario: Loki 密钥不泄露
- **WHEN** 连接器配置包含 `bearerToken` 并读取连接器视图或触发查询失败
- **THEN** 视图中该字段显示掩码 `***`，错误消息不包含令牌明文

### Requirement: Loki 日志采集链路
系统 SHALL 在控制面本地 Docker 运行 Loki，并在数据面仅部署一个只读轻量采集器采集 `/opt/cascade-fault-lab/logs` 下日志；采集器 MUST 以只读方式挂载日志目录、MUST NOT 修改业务服务或其日志配置，并 MUST 经仅绑定服务器 loopback 的 SSH 反向隧道将日志推送到控制面 Loki。采集器 MUST 启用本地缓冲以在隧道中断期间保留日志与读取位置；控制面未启动或隧道断开时，显式路由 `loki` 的查询 MUST 返回可读错误，MUST NOT 静默改用其他日志源。

#### Scenario: 采集器只读采集与断线续传
- **WHEN** 控制面到服务器隧道短暂中断后恢复
- **THEN** 采集器从磁盘缓冲续传到 Loki，不重扫全部历史日志且不修改业务服务配置

#### Scenario: 隧道仅绑定服务器 loopback
- **WHEN** 建立本地 Loki 的反向 SSH 隧道
- **THEN** 仅服务器 `127.0.0.1:3100` 可访问本机 Loki，公网接口不暴露该端口

#### Scenario: Loki 不可达时不静默回退
- **WHEN** 路由显式为 `loki` 且本机 Loki 不可达
- **THEN** 日志查询返回可读错误，不调用 `ssh-log` 或用 Mock 数据替代
