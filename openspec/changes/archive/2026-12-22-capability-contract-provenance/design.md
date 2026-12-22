# Design: 能力契约与查询溯源

## 背景

现有查询结果 `Query.QueryResult` 是"五合一"宽 record：`series/logs/traces/serviceStates/deployments` 五个列表 + `matchCount/truncated/error`。它有三个问题：字段与能力耦合靠约定（调用方按能力猜字段）、没有溯源信息、新增能力要往同一个 record 加字段。

本变更引入**能力契约 + 统一溯源信封**，但采用**加法式演进**，不推翻既有结构。

## 决策

### 1. 结果结构：信封 + 能力载荷（加法式）

保留 `Query.QueryResult` 的全部既有字段与静态工厂（`ofSeries/ofLogs/ofTraces/ofServiceStates/ofDeployments/empty/failure`），只**新增**一个 `Provenance` 字段：

```java
public record Provenance(
        String adapterType,   // 适配器类型（= source）
        Long connectorId,     // 实际使用的连接器实例（可为 null：Mock/无持久化行）
        String connectorName, // 实例名（可为 null）
        String environment,   // 实例环境（缺省 default；无实例时 null）
        String query,         // 下发的查询语句/选择器/命令摘要（不含配置值）
        String timeRange,     // 规范化后的时间窗（ISO-8601，含是否补齐默认窗口）
        boolean timeRangeDefaulted, // 时间窗是否由后端补齐默认值
        long latencyMs,       // 本次执行耗时
        boolean partial,      // 是否部分失败
        String partialReason, // 部分失败原因（partial=true 时非空）
        String fetchedAt      // 取数时间（ISO-8601）
) {}
```

`QueryResult` 新增字段 `Provenance provenance`（可为 null，兼容既有构造点），并新增便捷构造：`withProvenance(Provenance)`。

**为什么不换成"按能力分型的结果类"**：调用方（工具网关、预检、Python 摘要、评测离线网关）已经按能力读固定字段，改成 sealed interface 会一次性打断所有调用点与既有测试，而收益（编译期字段约束）在本项目规模下不足以抵掉风险。加法式演进让既有 294 个 Java 测试与 163 个前端测试继续成立，同时把溯源能力先落地。

### 2. 能力清单扩展为 7 项

| 能力 | 载荷字段 | 状态 |
| --- | --- | --- |
| `metrics.query` | `series` | 已有真实适配器（prometheus） |
| `logs.search` | `logs` + `matchCount` | 已有真实适配器（loki / ssh-log / logfile） |
| `trace.query` | `traces` | 已有真实适配器（log-trace）+ 骨架 |
| `service.state` | `serviceStates` | 已有真实适配器（docker-state）+ 骨架 |
| `deploy.history` | `deployments` | 已有真实适配器（docker-deploy）+ 骨架 |
| `alerts.query` | `alerts`（新增） | **骨架**（本变更只定契约） |
| `service.topology` | `topology`（新增） | **骨架**（本变更只定契约） |

新增载荷结构：

```java
/** 活动告警条目。 */
public record AlertItem(String fingerprint, String alertName, String service, String severity,
                        String status, String startsAt, String summary, Map<String,String> labels) {}

/** 拓扑节点。 */
public record TopologyNode(String service, String kind, Map<String,String> labels) {}

/** 拓扑依赖边。 */
public record TopologyEdge(String from, String to, String kind, Map<String,String> labels) {}

/** 拓扑查询载荷。 */
public record TopologyPayload(List<TopologyNode> nodes, List<TopologyEdge> edges, String source) {}
```

`QueryResult` 再新增 `alerts` 与 `topology` 两个列表字段（默认空列表），并补 `ofAlerts(...)` / `ofTopology(...)` 工厂。既有 8 参构造保留（委托到新构造并给新字段默认值），避免改动 50+ 构造点。

### 3. provenance 的填充位置

- `ConnectorService.executeRoute` 是唯一"知道实际用了哪个实例"的位置：实例目标用该实例行，适配器类型/auto 用解析出的默认实例行。因此在执行返回后由 `ConnectorService` 统一**包一层 provenance**（适配器本身只负责 `query` 与 `latencyMs`，不感知实例行）。
- 时间窗：`Provenance.timeRange` 记录**生效**的窗口（含适配器补齐的默认回看，如 Loki 默认 1 小时），`timeRangeDefaulted` 标记是否由后端补齐。
- `query`：由适配器提供"可公开的查询描述"（PromQL 语句、LogQL 选择器、SSH 命令摘要、docker inspect 目标），**不含任何配置值或密钥**。为此在 `ConnectorAdapter` 增加一个带默认实现的方法：
  ```java
  default String describeQuery(Query.QueryRequest request, ConnectorContext context) { return ""; }
  ```
  适配器按需覆写；默认空串表示"无可公开查询描述"。这也保证既有适配器与测试替身不必改动。
- `partial`：组合适配器（如 `docker-state` 同时取 docker inspect 与 Prometheus 指标）在部分子查询失败时置 `partial=true` 并给出 `partialReason`，而不是整体失败——这正是当前 `metricError` 的语义升级。

### 4. 骨架适配器扩展

`SkeletonConnectorAdapter` 增加两项能力分支：`alerts.query` 返回一条 `mock=true` 占位告警；`service.topology` 返回 `mock=true` 的空节点/边结构（不伪造真实拓扑）。注册表中新增两个骨架适配器实例（类型 `alert-source`、`service-catalog`），`priority=900`（低于一切真实适配器），`mock()=true`。

**关键语义**：骨架返回 `mock=true`，路由 `auto` 在"该能力无真实适配器"时才会命中它们；显式路由到骨架时结果如实标注 `mock=true`，前端与 Agent 都能看到"这是占位而非真实数据"。

### 5. 兼容与迁移

- 能力清单从 5 项扩到 7 项后，`ConnectorRoutingService.ensureInitialized` 会为新能力补 `auto` 路由（既有 5 项不覆盖）；`connector_route` 无结构变更。
- 预检（`POST /api/connectors/routes/preflight`）对新能力同样可用：`alerts.query` / `service.topology` 的骨架适配器探活直接 `ok`，试查返回 `mock=true` 的占位结果，`switchable=true`，预检响应带 `target` 与 `provenance`。
- 工具网关：`query_alerts` → `alerts.query`、`get_topology` → `service.topology` 两个新工具映射；响应原样保留溯源字段。
- Python：`tools.py` 的工具摘要与 `evidence_ledger` 保留 `provenance`（作为证据来源与条件），证据 `locator` 优先使用 `query` + `timeRange`。

## 风险

| 风险 | 处理 |
| --- | --- |
| 新增字段导致既有测试失败 | 既有字段与工厂保持不变；新字段默认值（`provenance=null`、`alerts/topology=List.of()`）；先跑全量回归再改调用点 |
| provenance 泄露配置/密钥 | `query` 由适配器显式生成、只含查询语句；服务层不写入 config；新增单元测试断言响应与 `toString` 不含配置值 |
| 新能力让路由矩阵变长 | 前端路由能力顺序表补两项，仍只展示 7 项；非管理员只读不变 |
| 骨架被误认为真实源 | 骨架 `mock=true`、`priority=900`、前端标签"模拟源"；文档与 README 明确标注"未接真实源" |

## 不做的事

- 不接真实告警源（Alertmanager/Grafana/PagerDuty/Opsgenie 查询 API）与真实拓扑源（K8s/OTel/Jaeger/CMDB）——只定契约与骨架。
- 不改 `connector` / `connector_route` 表结构。
- 不做服务目录与标签映射（下一变更）。
- 不改 Agent 提示词与诊断策略。
