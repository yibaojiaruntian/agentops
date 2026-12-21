# Design

## Context

Phase 0（M0–M5、拓扑、真实适配器、认证/组织/邀请）已完成。当前阻塞点在连接器运行时：

```text
ConnectorService.query(capability, request, orgId)
  → routingService.route(capability)          // 全局内存 Map
  → registry.findByCapability(capability)     // 全局单例适配器
  → adapter.execute(request)                  // 读全局 ProjectConfig 或单例可变字段
```

数据库里的 `connector` 行已经有 `org_id` 与配置，但查询路径没有把它注入适配器。结果：

- A 组织保存 Prometheus 地址后，B 组织保存会覆盖单例字段；A 再查询会打到 B；
- 不同组织的 `ssh-log` 都读配置文件的同一个 `sshTarget`；
- 一个组织切换路由影响所有组织；
- 配置变更与长查询并发时，没有明确的快照语义。

## Goals / Non-Goals

**Goals:**
- 同一适配器单例可被任意组织/请求并发调用，结果只由本次 `QueryRequest + ConnectorContext` 决定；
- 连接器配置、路由、组合适配器依赖都按 `orgId` 隔离，顺序保存不覆盖，并发不串用；
- 一次调用使用同一份不可变配置快照；请求中保存新配置不改变在途请求；
- 密钥不进入日志、API 错误与上下文 `toString`；
- 用自动化测试证明隔离性，且不依赖真实 SSH/Prometheus/LLM；
- 保持现有 HTTP 接口路径与返回信封兼容，后续前端配置/引导页可在此之上接入。

**Non-Goals:**
- 不做连接器配置 schema 驱动表单与首次引导页（Phase 2）；
- 不新增 Loki/Nacos/Jaeger 适配器；
- 不重写能力注册表/统一结果信封（后续 change）；
- 不引入缓存层（先每次查库，性能后续按需加按 `orgId:connectorId` 的缓存）；
- 不修改认证/组织模型，不新增多租户管理界面。

## Decisions

### 1. `ConnectorContext` 的形态与生命周期

新增不可变记录：

```java
public record ConnectorContext(
        Long orgId,
        Long connectorId,
        String connectorName,
        String adapterType,
        Map<String, String> config
) {
    public String value(String key, String defaultValue);
    public boolean has(String key);
    // toString 只输出 orgId/connectorId/adapterType 与脱敏后的键集合，不输出值
}
```

- `config` 在构造时做不可变拷贝并解析连接器配置 JSON（标量统一为字符串，布尔/数字保留字面量）；不允许调用方修改。
- 上下文由 `ConnectorService` 在每次 `probe`/`execute` 开始时从 `connector` 行解析一次，作为参数向下传递；适配器不得自行查库、不得读取 `AuthContext` 或 `ProjectConfig`。
- 密钥（`apiToken` / `password` / `secret` 等字段）可以存在于内存中的 `config` 供适配器使用，但 `ConnectorContext.toString()` 必须对敏感键输出 `***`；适配器错误消息不得回显配置值。
- `ProjectConfig` 仅保留在“内置连接器初始化/升级补齐缺失配置键”阶段使用；运行时路径不得调用 `prometheusBaseUrl()` / `logsSshTarget()` / `dockerSshTarget()` 等全局方法。

### 2. 适配器契约无状态化

`ConnectorAdapter` 改为：

```java
public interface ConnectorAdapter {
    String type();
    String provider();
    String category();
    String displayName();
    String description();
    Set<String> capabilities();
    boolean mock();
    default int priority() { return 100; }
    ProbeResult probe(ConnectorContext context);
    Query.QueryResult execute(Query.QueryRequest request, ConnectorContext context);
}
```

- 删除无上下文的旧 `probe()` / `execute(request)`，让编译器强制迁移所有实现，避免某个适配器继续走全局路径。
- 适配器是 Spring 单例，但**不得有租户相关的可变字段**；只允许只读依赖（如无状态 SSH 执行器、解析器）与局部变量。
- `PrometheusConnectorAdapter` 删除 `configuredBaseUrl` 字段与 `setConfiguredBaseUrl`，每次从 `context.value("baseUrl", ...)` 解析目标；配置里的 `baseUrl` 是唯一来源。
- `SshLogConnectorAdapter` 从 `context` 读取 `sshTarget` / `remoteRoot`；`DockerDeployHistoryConnectorAdapter` / `DockerServiceStateConnectorAdapter` 读取 `sshTarget`；`LogFileConnectorAdapter` 读取 `rootDir`；`LogTraceConnectorAdapter` 使用样本解析器，不依赖全局运行配置；`SkeletonConnectorAdapter` 只使用 context 里的服务名，保持纯占位。

### 3. 按组织解析连接器实例与配置

`ConnectorService` 增加统一的解析入口：

```java
ConnectorContext requireContext(Long orgId, String adapterType)
```

解析规则：

1. 通过 `BuiltinConnectors` 找到 `adapterType` 对应的内置连接器名称；
2. 按 `orgId + name` 查 `connector` 表，必须属于当前组织；
3. 用该行的 `config` JSON 构造 `ConnectorContext`（包含 `connectorId` / 名称 / 类型）；
4. 若该组织没有对应连接器行或配置缺少运行必需字段，返回可读失败原因，**不回退全局配置、不借用其他组织配置**。

行为变化：

- `saveConfig(id, config)` 只校验/合并掩码/更新数据库，不再调用 `applyConfigToAdapter`；保存后下一次查询生效；
- `connect(id)` 用该行配置构造 context 后调用 `adapter.probe(context)`；
- `ConnectorService.query(capability, request, orgId)`：
  - 显式路由：在该组织有对应 `connector` 行的前提下调用指定适配器；无行/不支持/失败均返回可读错误，不回退 Mock；
  - `auto`：只在该组织已配置的连接器行中按真实优先、`priority()` 排序尝试；真实适配器全部失败返回真实错误；只有该能力在注册表中不存在任何真实适配器时才使用 Mock；
  - 查询过程中只使用一次解析得到的 context；一个请求只解析一次配置快照。
- `ConnectorRoutingService` 保持 `route(capability, orgId)` / `update(orgId, changes)` / `view(orgId)` API 语义，内部改为按组织存取路由。

### 4. 按组织持久化路由

新增表（H2/MySQL 同构）：

```sql
CREATE TABLE IF NOT EXISTS connector_route (
  org_id        BIGINT       NOT NULL,
  capability    VARCHAR(64)  NOT NULL,
  adapter_type  VARCHAR(64)  NOT NULL,
  updated_at    DATETIME     NOT NULL,
  PRIMARY KEY (org_id, capability)
);
```

- 初始化：`syncBuiltins(orgId)` / 首次访问时，若某组织没有路由行，从 `ProjectConfig.connectorRoutes()` 的默认值复制写入（仅初始化，后续不覆盖用户修改）；新组织创建时同样初始化。
- `GET /api/connectors/routes` 读取当前登录组织的路由与可选适配器；`PUT /api/connectors/routes` 只更新当前组织路由并写库；重启后保持；不同组织互不影响。
- 路由校验逻辑（能力合法、适配器存在且支持该能力）保留；非法请求不修改原路由。
- 明确“路由是组织级的”仍然保留旧语义中的显式失败不降级、`auto` 真实优先；不再使用进程内全局可变 Map 作为事实来源。

### 5. 组合适配器与服务端上下文解析

`DockerServiceStateConnectorAdapter` 需要同时读容器状态与 Prometheus 指标。为避免它读取全局配置或直接依赖单例的 Prometheus 配置，引入无状态解析接口：

```java
public interface ConnectorContextResolver {
    ConnectorContext resolve(Long orgId, String adapterType);
}
```

- `ConnectorContextResolver` 由独立 Spring 服务实现，每次按 `orgId + adapterType` 查库构造上下文，不缓存可变配置。
- `DockerServiceStateConnectorAdapter.execute(req, ctx)` 用 `resolver.resolve(ctx.orgId(), "prometheus")` 得到同组织 Prometheus 上下文，再调用无状态 `PrometheusConnectorAdapter.execute(..., promCtx)`；Prometheus 未配置/不可达时返回含状态与 error 的 partial 结果（沿用现有语义）。
- 测试中可注入假 resolver，验证不同组织解析到不同 Prometheus 配置，且不会交叉。

### 6. 内置连接器配置补齐与兼容

- 现有组织可能已有连接器行但旧版配置为 `{}`（例如历史 `ssh-log` 行）或缺少新键。
- `syncBuiltins(orgId)` 对每个内置连接器：如果行不存在则按 `initialConfig(def)` 插入；如果行存在且 config 为空白/缺少内置键，则**只补齐缺失键**（已有键不覆盖）；补齐过程使用 `ProjectConfig` 的当前模板值仅作为初始化默认值，之后运行时以行配置为准。
- 迁移脚本 `infra/db/migrate-connector-route.sql` 幂等创建 `connector_route` 表；旧组织路由由首次访问/启动补全，不强制手工迁移数据。
- 兼容性：`/api/connectors`、`/api/connectors/{id}/config`、`/api/connectors/{id}/connect`、`/api/connectors/routes` 与工具网关的请求/响应结构保持不变；已有前端页面无需改动 API。

### 7. 密钥与日志边界

- `ConnectorContext` 的 `toString` / 异常消息不得输出配置值；敏感键集合复用 `ConnectorService` 的密钥键模式，统一脱敏。
- 适配器失败返回的消息只含目标类型/服务名/原因，不含 token、密码、完整配置。
- `saveConfig` 继续遵守“读取返回 `***`、保存掩码保留原值”，不把明文写入日志或响应。
- 测试断言：上下文 `toString`、错误结果、控制器响应中均不出现测试密钥明文。

## 并发隔离测试计划

所有测试均使用 H2 内存库、假 SSH 执行器、假上下文解析器或本地 stub，不访问真实服务器、不调用真实 LLM，费用 0 元。

### 单元层

1. `ConnectorContextTest`
   - 构造后配置不可修改（防御性拷贝）；
   - `value/has` 读取与默认值；
   - 敏感键在 `toString` 中显示 `***`，不出现明文。
2. 逐适配器上下文测试
   - 两个不同的 `ConnectorContext` 分别调用同一适配器实例，断言目标地址/目录/SSH 目标来自各自 context；
   - `PrometheusConnectorAdapter` 不再存在可写配置字段（编译期删除），同一实例并发调用两类 context 互不影响；
   - `SshLogConnectorAdapter` 使用假 `SshCommandExecutor` 记录每次 `(target, command)`，断言 A 调用的 target 永远是 A 的；
   - `DockerServiceStateConnectorAdapter` 用假 resolver 返回不同组织的 Prometheus 上下文，断言组合调用拿到对应组织配置；
   - 每个适配器的错误信息不含配置中的测试密钥。

### 服务/集成层

3. `ConnectorServiceIsolationTest`（H2）
   - 组织 A、B 分别保存不同 `baseUrl` 的 Prometheus 配置与不同 SSH 目标；
   - 保存 A 后保存 B，再查询 A：A 仍命中 A 的配置，证明顺序保存不覆盖；
   - A 查询使用 A 的 connectorId/config，B 查询使用 B 的；
   - 组织 A 缺失连接器行时显式返回可读错误，不回退全局或 B 的配置。
4. 路由隔离
   - A 将 `logs.search` 切到 `logfile`，B 仍为 `ssh-log`；
   - 通过接口/服务分别查询与切换，互不影响；路由持久化到 `connector_route`（重新构造服务实例后仍成立）；
   - 非法路由拒绝不改原值。
5. 配置快照
   - 用带阻塞/latch 的假适配器让 A 的查询停在执行中；期间保存 A 的新配置；
   - 在途 A 请求仍使用旧快照完成，下一次 A 查询才使用新配置；B 始终使用 B 的配置。

### 并发交错层（核心）

6. `ConnectorConcurrencyIsolationTest`
   - 创建线程池（2~4 线程），组织 A/B 各准备不同配置（Prometheus URL、SSH target、日志 rootDir）；
   - 使用 `CountDownLatch` 让两个组织请求同时进入适配器执行；适配器内部用第二个 latch/barrier 确保两请求真正重叠后再读取 context 并返回；
   - 交替执行 N 轮并发调用（含查询、probe、路由读取），断言每次 A 的结果只包含 A 值、B 只包含 B 值，无任何交叉；
   - 对 `docker-state` 组合调用同样做 A/B 不同 Prometheus 目标的并发断言；
   - 测试超时保护，避免死锁导致门禁挂起。
7. 工具网关并发
   - 构造两个不同组织的事故，使用 `X-Incident-Id` 并发调用 `/api/agent/tools/query_logs` 或对应控制器；
   - 断言查询按事故所属组织解析连接器配置，不依赖调用线程的 `AuthContext` 默认组织；非法/不存在事故返回可读错误。

### 回归门禁

8. 既有 Java 测试全部适配新契约并保持通过；Python `ruff + pytest`、前端 `typecheck/test/build` 保持通过；
9. 审批/验收时人工复核关键适配器代码中不再出现 `ProjectConfig` 运行时读取和可变租户字段；`ConnectorRoutingService` 不再持有全局路由 Map；
10. 输出 `VERIFICATION.md`：记录测试命令、用例数、并发测试通过结果与仍未覆盖的边界（如真实 SSH 压测留待端到端阶段）。

## Risks / Trade-offs

- **破坏适配器方法签名** → 全部内置实现同一 change 迁移；当前适配器不是对外公开 SDK，不存在外部兼容包袱，保留旧方法会留下绕过上下文的漏洞。
- **每次调用查库增加开销** → 连接器数量少，可接受；后续若需缓存，必须按 `orgId:connectorId` 键并带配置版本失效，不能回到单例字段。
- **既有组织配置缺键导致启动后不可用** → 初始化/同步只补齐缺失键并保留已有值；测试覆盖老配置升级路径。
- **路由改持久化改变“重启回默认”旧行为** → 这是多工作空间正确性的必要变化；配置模板只在首次初始化时作为默认值；文档/VERIFICATION 说明。
- **密钥进入内存上下文** → 适配器必须使用它访问远端，无法完全避免；通过脱敏 `toString`、错误消息审查与测试控制泄露面，不写日志/不返回接口。
- **组合适配器 resolver 造成额外依赖** → 解析器无状态、可注入假实现，测试覆盖；避免让适配器互相读取全局字段。
- **并发测试不稳定** → 使用 latch/barrier 制造确定性交错而非纯靠 `Thread.sleep`；设置明确超时并断言结果集合。

## Acceptance Criteria

- [ ] `ConnectorAdapter` 只接受 `ConnectorContext`，所有内置适配器无租户可变字段、运行时不读 `ProjectConfig`；
- [ ] 两个组织顺序保存/并发查询不同配置时零串扰；在途查询使用一致配置快照；
- [ ] 路由按组织持久化，重启与跨组织互不影响；原路由接口路径/响应不变；
- [ ] 组合型 `docker-state` 使用同组织 Prometheus 配置；
- [ ] 密钥不出现在上下文 `toString`、错误消息、接口响应与测试日志中；
- [ ] 并发隔离测试与既有全量门禁通过，`openspec validate --all --strict` 通过。
