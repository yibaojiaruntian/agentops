# Tasks

## 1. OpenSpec 与数据模型

- [x] 1.1 创建 `connector-runtime-context` 变更（proposal/design/tasks/spec delta）并通过 `openspec validate --all --strict`
- [x] 1.2 `infra/db/init.sql` 与 `apps/console/src/test/resources/schema-h2.sql` 新增 `connector_route(org_id, capability, adapter_type, updated_at)`；提供幂等 `infra/db/migrate-connector-route.sql`
- [x] 1.3 新增 `ConnectorRoute` 模型、`ConnectorRouteMapper` 与 XML（按 org 查询/upsert 路由）

## 2. ConnectorContext 与适配器契约

- [x] 2.1 新增不可变 `ConnectorContext`（`orgId/connectorId/connectorName/adapterType/config`、`value/has`、密钥脱敏 `toString`）及单元测试
- [x] 2.2 改造 `ConnectorAdapter` 为 `probe(ConnectorContext)` / `execute(QueryRequest, ConnectorContext)`，删除无上下文方法，确保实现类编译期全部迁移
- [x] 2.3 迁移 `PrometheusConnectorAdapter`：删除 `configuredBaseUrl`/setter，每次从 context 取 `baseUrl`
- [x] 2.4 迁移 `SshLogConnectorAdapter` / `LogFileConnectorAdapter` / `DockerDeployHistoryConnectorAdapter`：从 context 取 `sshTarget/remoteRoot/rootDir`
- [x] 2.5 新增无状态 `ConnectorContextResolver`；迁移 `DockerServiceStateConnectorAdapter` 通过 resolver 获取同组织 Prometheus 上下文
- [x] 2.6 迁移 `LogTraceConnectorAdapter` 与 `SkeletonConnectorAdapter`，确保运行时不读全局配置、不保存租户状态

## 3. ConnectorService 与路由

- [x] 3.1 `ConnectorService` 增加按 `orgId + adapterType` 解析 `ConnectorContext` 的统一入口；`connect`/`query` 使用上下文；缺失连接器返回可读错误
- [x] 3.2 `saveConfig` 只写库并返回视图，移除 `applyConfigToAdapter` 与适配器可变字段写入；保存后下一次查询生效
- [x] 3.3 `syncBuiltins(orgId)` 补齐内置连接器缺失配置键（不覆盖已有键）并初始化缺失路由；保留已有组织升级路径
- [x] 3.4 `ConnectorRoutingService` 改为按组织读写 `connector_route`；保持显式失败不降级、`auto` 真实优先语义；`ConnectorController` 路由接口按当前组织工作
- [x] 3.5 检查 `AgentToolController`/异步诊断路径：按事故所属组织传入 `orgId`，不依赖调用线程默认组织；同步更新相关测试

## 4. 并发隔离与回归测试

- [x] 4.1 单元测试：`ConnectorContextTest`（不可变、取值、密钥脱敏）；各适配器双 context 隔离测试与错误信息脱敏断言
- [x] 4.2 集成测试（H2）：两组织不同配置顺序保存/查询不覆盖；缺失连接器不回退全局或其他组织配置
- [x] 4.3 路由隔离测试：A 切换 `logs.search` 不影响 B；路由重启后保持；非法路由拒绝
- [x] 4.4 配置快照测试：在途查询使用旧快照，完成后的下一次查询使用新配置
- [x] 4.5 并发交错测试：线程池 + latch/barrier 让两组织同时进入同一适配器实例，断言零串扰；覆盖 `docker-state` 组合调用
- [x] 4.6 工具网关并发测试：不同 `X-Incident-Id` 事故并发查询按所属组织解析配置
- [x] 4.7 全量门禁：Java `mvn test`、Python `ruff + pytest`、前端 `typecheck/test/build` 全通过；确认密钥未出现在日志/响应/测试断言中

## 5. 文档与归档

- [x] 5.1 更新 README 连接器章节：无状态适配器、按组织配置注入、路由持久化与并发隔离说明
- [x] 5.2 写 `VERIFICATION.md`（测试命令、用例数、并发测试结果、已知边界与未做项）
- [x] 5.3 归档 change 并提交
