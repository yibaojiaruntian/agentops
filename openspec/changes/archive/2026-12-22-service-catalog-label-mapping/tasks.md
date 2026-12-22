# Tasks

## 1. OpenSpec

- [x] 1.1 创建 `service-catalog-label-mapping` 变更（proposal/design/tasks/spec delta）并通过 `openspec validate --all --strict`

## 2. 数据库与模型

- [x] 2.1 `infra/db/init.sql` 与 H2 `schema-h2.sql` 增加 `service_label_mapping` 表（四列唯一键）；新增幂等 `infra/db/migrate-service-label-mapping.sql`
- [x] 2.2 新增 `ServiceLabelMapping` 模型、`ServiceLabelMappingMapper` 接口与 XML（按组织+服务+适配器查询、upsert、按 id 删除、跨组织拒绝）

## 3. 标签映射解析与生效

- [x] 3.1 `ConnectorContext` 新增不可变 `labels` 字段（保留既有构造兼容）；`ConnectorService` 执行前解析映射并构进上下文快照
- [x] 3.2 `ServiceLabelResolver` 实现：按 `orgId + adapterType + serviceName` 返回键值，无映射返回空；标签键名与值校验（键为合法标签名、值非空且不含引号/换行/反斜杠），非法输入拒绝
- [x] 3.3 Prometheus 与 Loki 适配器应用映射（有映射时按映射拼选择器；无映射时行为逐字不变），映射写入溯源 `labelsApplied`

## 4. 服务目录接口

- [x] 4.1 `GET /api/service-catalog`：从当前组织受管拓扑最新版本的 active 节点派生条目（含显示名/kind/来源/锁定/首末发现时间、版本号与来源、该服务的映射摘要）
- [x] 4.2 `GET/PUT /api/service-catalog/mappings`（admin/editor）与 `DELETE /api/service-catalog/mappings/{id}`（admin）：校验服务名与适配器类型、键值合法；PUT 为 upsert，跨组织按不存在处理
- [x] 4.3 前端「服务目录」页：服务列表 + 按适配器分组的标签映射，admin/editor 可增改、admin 可删；导航与路由注册；保留既有拓扑页不合并

## 5. service.topology 转正

- [x] 5.1 新增 `ManagedTopologyConnectorAdapter`（type `service-topology`、真实源、`priority=50`）：返回 active 节点与两端 active 的边、`mock=false`；`describeQuery` 含版本号与来源；`probe` 有版本即可用
- [x] 5.2 从 `SkeletonAdaptersConfig` 移除 `service-catalog` 骨架 bean（保留 `alert-source`）；`auto` 优先命中真实源

## 6. 测试与收尾

- [x] 6.1 Java 测试：映射表与 upsert/删除/跨组织、解析器校验与无映射回退、Prometheus/Loki 有映射与无映射（回归逐字不变）、目录派生与版本信息、`service.topology` 真实源 mock=false、映射进入溯源
- [x] 6.2 前端测试：服务目录页渲染、增改删映射、权限（非 admin/editor 只读）、空态与错误态
- [x] 6.3 Python 测试：拓扑工具摘要保留 provenance 与真实 mock=false（如涉及）
- [x] 6.4 全量门禁（Java/前端/Python/OpenSpec）+ 本机迁移与端到端实测（建映射、按映射查询、溯源核对、目录查询、service.topology 真实返回）
- [x] 6.5 更新 README 与 VERIFICATION，归档并提交
