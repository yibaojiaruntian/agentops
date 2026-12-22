# Proposal: 能力契约与查询溯源（provenance）

## Why

当前"能力"只是散落在各处的字符串常量与一个结构宽泛的 `QueryResult`：

- `Query` 只声明 5 个能力标识（`metrics.query` / `logs.search` / `trace.query` / `service.state` / `deploy.history`），没有能力契约类型；`QueryResult` 用同一个 record 承载 5 类互不相干的数据（series / logs / traces / serviceStates / deployments），调用方必须"按能力猜哪个字段有值"。
- 结果里只有 `source` 与 `mock`，缺少**溯源信息**：这次查询实际用的哪个连接器实例、下发的查询语句是什么、时间窗是哪段、是否被截断、是否部分失败、耗时多少。Agent 无法在结论里交代"这条证据从哪来、条件是什么"，人复核时也无法判断证据是否可信。
- 告警查询（`alerts.query`）与拓扑查询（`service.topology`）这两类诊断期取证能力目前完全没有契约位置：告警只有 webhook 入站，拓扑只有受管版本接口，Agent 工具层无法以统一方式请求它们。
- 连接器实例模型（上一变更）已经提供了稳定的 `connectorId`，正是 provenance 的天然载体，但现在没有被结果结构利用。

这导致后续接真实适配器（K8s、GitHub/GitLab 等）时会继续放大问题：每接一个源就要改一次调用方的解析逻辑，且证据无法追溯。需要先把能力契约与 provenance 定死，再谈接哪些源。

## What Changes

- **能力契约**：新增 7 项能力标识——在既有 5 项之外补 `alerts.query`（活动告警与告警规则查询）与 `service.topology`（外部拓扑/服务目录查询）；为每项能力定义返回载荷结构（强类型字段），并把统一结果信封从"一个宽 record"改为"信封 + 按能力的载荷"。
- **provenance**：统一结果信封新增溯源字段 `source`（适配器类型）、`connectorId`、`connectorName`、`environment`、`query`（下发的查询语句/选择器）、`timeRange`（start/end 与是否由后端补齐默认窗口）、`truncated`、`partial`（部分失败，附 `partialReason`）、`latencyMs`、`mock`、`fetchedAt`。溯源字段 MUST 只含条件与元信息，MUST NOT 含任何配置值或密钥。
- **兼容**：既有 5 项能力的返回字段（`source`/`mock`/`series`/`logs`/`traces`/`serviceStates`/`deployments`/`matchCount`/`truncated`/`error`）MUST 保持不变，新增字段只做加法；Java 工具网关与 Python 工具摘要保持可读。
- **本变更不接真实适配器**：`alerts.query` 与 `service.topology` 先注册为骨架（`mock=true` 占位，显式标注），契约、路由、预检、前端展示与 Agent 工具位一起就绪，真实源留待后续变更。

## Capabilities

### Modified Capabilities
- `datasource-query`：新增能力契约与溯源要求，扩展为 7 项能力。
- `connector-registry`：路由能力清单扩展为 7 项，骨架适配器可用于未接真实源的能力。
- `agent-tool-loop`：工具层必须原样保留溯源字段并写入证据账本。

## Impact

- 代码：`apps/console`（`connector/Query.java` 及新增契约类、适配器、路由能力清单、控制器与工具网关、预检）、`apps/agent`（工具摘要与证据账本的 provenance 保留）、`apps/frontend`（连接器页路由矩阵与预检展示溯源）、`README.md`。
- 数据：无库表结构变更（沿用 `connector_route`；能力清单扩展后由 `ensureInitialized` 为新能力补 `auto` 路由）。
- 费用：0 元（不调用大模型；本变更不跑真实诊断）。
