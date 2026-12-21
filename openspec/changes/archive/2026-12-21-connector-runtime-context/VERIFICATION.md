# Verification: connector-runtime-context

日期：2026-12-21  
范围：Phase 1 连接器运行时隔离——适配器无状态化、不可变 `ConnectorContext`、按组织持久化路由、组合适配器同组织上下文、密钥脱敏、顺序/并发/快照隔离测试。  
费用：**0 元**（未调用真实大模型；全部为本地单测与 H2 集成测试，不访问真实 SSH/Prometheus）。

## 1. 自动化测试门禁

| 检查 | 命令 | 结果 |
| --- | --- | --- |
| Java 全量测试 | `apps/console`: `mvn test` | **232 passed / 0 failed / 0 errors / 0 skipped** |
| Python 静态检查与测试 | `apps/agent`: `uv run ruff check .` + `uv run pytest -q` | **All checks passed / 93 passed** |
| 前端类型检查、测试、构建 | `apps/frontend`: `npm run typecheck` + `npm run test` + `npm run build` | **typecheck 通过 / 15 文件 117 测试通过 / build 通过** |
| OpenSpec 校验 | `openspec validate --all --strict` | **17 passed / 0 failed** |

## 2. 新增与重点测试

- `ConnectorContextTest`（4）：配置防御性拷贝/不可修改、`value/has` 缺失与空白语义、`fromJson` 标量解析、`toString` 不输出任何配置值且密钥显示 `***`。
- `ConnectorAdapterContextIsolationTest`（5）：同一适配器实例按不同上下文访问不同目标；覆盖 Prometheus、SSH 日志、本地日志目录、部署历史、`docker-state` 组合解析；断言错误消息不含测试密钥与另一组织 URL。
- `ConnectorServiceIsolationTest`（H2，5）：两组织先后保存不同 Prometheus 配置后各自查询只命中本组织 URL；SSH 目标按组织隔离；缺失连接器的组织 `auto`/显式路由均返回可读错误且不回退；掩码保存按组织保留原值；`syncBuiltins` 只补缺失配置键不覆盖已有键。
- `ConnectorRoutePersistenceTest`（H2，3）：组织 A 把 `logs.search` 切到 `logfile` 不影响组织 B；重建 `ConnectorRoutingService` 实例后路由仍保持；非法/不支持路由被拒绝且原值不变；重复同步内置连接器不覆盖用户路由。
- `ConnectorConfigSnapshotTest`（1）：用 `CountDownLatch` 阻塞在途查询，期间保存新配置，在途结果仍使用旧快照，下一次查询使用新配置。
- `ConnectorConcurrencyIsolationTest`（2）：线程池 + `CyclicBarrier` 让组织 A/B 同时进入同一适配器实例，20 轮查询 + 10 轮探测零串扰；`docker-state` 组合调用并发时 SSH 目标与同组织 Prometheus 上下文均不交叉。
- `AgentToolConcurrencyTest`（1）：20 轮并发不同 `X-Incident-Id` 工具调用按事故所属组织解析配置；`AgentToolAndInternalControllerTest` 补充事故不存在返回 404 可读错误。

## 3. 关键实现

- `ConnectorAdapter` 仅保留 `probe(ConnectorContext)` / `execute(QueryRequest, ConnectorContext)`，旧无上下文方法已删除，编译期强制迁移全部内置适配器。
- 所有内置适配器移除 `ProjectConfig` 运行时依赖与可变租户字段：`PrometheusConnectorAdapter` 删除 `configuredBaseUrl`/setter；SSH/日志/Docker 适配器从上下文读取 `sshTarget/remoteRoot/rootDir`；`LogTraceConnectorAdapter` 与 `SkeletonConnectorAdapter` 忽略上下文且无状态。
- 新增 `ConnectorContextResolver` 与 `ConnectorContextService`；`DockerServiceStateConnectorAdapter` 通过 resolver 读取同组织 Prometheus 上下文，缺失时返回带状态与可读错误的 partial 结果。
- `ConnectorService.saveConfig` 只写库并返回视图，移除配置下发到单例字段；`connect/query` 每次构建不可变上下文快照。
- 路由表 `connector_route(org_id, capability, adapter_type, updated_at)` 纳入 `infra/db/init.sql`、H2 测试 schema 与幂等迁移脚本 `infra/db/migrate-connector-route.sql`；`ConnectorMapper.upsert` 同步更新 `config` 以支持老配置补键。
- `ConnectorController` 路由读写显式传入当前组织；`AgentToolController` 按事故组织解析，事故不存在返回 404。

## 4. 已知边界与未做项

- 已有 MySQL 库需手工执行一次 `infra/db/migrate-connector-route.sql`；旧组织路由在首次访问/同步时按默认模板补齐。
- 每次查询按组织查库构造上下文，未加缓存；后续如需缓存必须按 `orgId:connectorId` 并带失效策略。
- 自定义非内置适配器与 Mock 适配器没有持久化 `connector` 行时使用空配置上下文；内置真实适配器缺少本组织行一律返回可读错误、不回退。
- 未做真实 SSH/Prometheus 并发压测（留待端到端阶段）；本次并发验证使用本地假执行器与 latch/barrier 确定性交错。
- 本 change 不包含连接器配置 schema 表单、首次引导页、新适配器（Loki/Nacos 等）与能力注册表重写，属于后续 Phase 2。
