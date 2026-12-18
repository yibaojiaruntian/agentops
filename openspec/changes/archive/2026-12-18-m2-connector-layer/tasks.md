# Tasks

## 1. 连接器数据模型与注册表

- [x] 1.1 在 `infra/db/init.sql` 增加 `connector` 表（name/category/provider/status/config/created_at/updated_at，幂等），并用 MySQL CLI 执行验证表存在
- [x] 1.2 实现 `model/Connector.java`（POJO）、`mapper/ConnectorMapper.java` 与 XML（insert/upsert/selectById/selectAll/updateStatus/updateConfig/updateUpdatedAt），并验证 `mvn test` 通过
- [x] 1.3 实现 `ConnectorAdapter` 契约（type/provider/capabilities/probe/execute）与 `ConnectorRegistry`（register/findByType/findByProvider/findByCapability），并写单元测试验证按能力检索返回全部匹配项
- [x] 1.4 实现 `BuiltinConnectors` 内置清单（指标 Prometheus、日志 LogFile、告警 Mock、编排 Mock、代码 Mock、通知 Webhook/Mock）与启动时 upsert 同步，并写单元测试验证六类内置连接器均已注册且类别覆盖 Monitoring/Log/Incident/Orchestration/Code/Communication

## 2. 数据源适配器

- [x] 2.1 实现统一查询入参与返回结构（QueryRequest/QueryResult：service/metric/keywords/start/end/limit、series/logs/count/truncated/mock/source），并写单元测试验证默认值与截断计算
- [x] 2.2 实现 Prometheus 指标适配器（`query_range`/`query` HTTP 调用、时间戳与标签解析、错误降级为不可用原因），并用本机真实采集样本 `metrics.csv` 做离线解析验证，验证指标名与标签可正确还原
- [x] 2.3 实现日志文件检索适配器（服务目录定位、时间窗口过滤、关键字匹配、命中计数、行数上限），并用本机真实日志验证检索命中与截断
- [x] 2.4 实现调用链与服务状态骨架适配器（返回 Mock 结构并标注 `mock: true`），并写单元测试验证 Mock 标注不被误置为真实数据
- [x] 2.5 为各适配器实现 `probe()`（Prometheus 探活接口、日志目录可读性检查、Mock 适配器恒可用），并写单元测试验证目标不可达时返回失败原因而非抛异常

## 3. 接口与配置

- [x] 3.1 实现 `GET /api/connectors`（卡片列表）、`GET /api/connectors/{id}`（详情）、`PUT /api/connectors/{id}/config`（保存配置，非法 JSON 拒绝）、`POST /api/connectors/{id}/connect`（连接/断开并回写状态），并验证统一响应体与错误码
- [x] 3.2 实现 `POST /api/connectors/metrics/query` 与 `POST /api/connectors/logs/search`，并验证缺参数返回 40001、Mock 源返回 `mock: true`
- [x] 3.3 实现配置读取脱敏（password/secret/token/key/credential 掩码）与写回保留（值为掩码时保留原值），并写单元测试验证密钥不明文返回
- [x] 3.4 在 `config/project.template.json` 增加 `datasources.prometheus.baseUrl` 与 `datasources.logs.rootDir`，并在 `ProjectConfig` 增加对应读取，验证模板中无密钥
- [x] 3.5 写接口层集成测试（列表、配置保存与脱敏、连接探测、指标与日志查询），验证状态流转与错误码符合规格

## 4. 前端连接器页

- [x] 4.1 扩展 `apps/frontend/src/api/client.ts`（连接器列表/详情/保存配置/连接/断开、指标查询、日志检索），并写 API 层测试验证统一响应体解包与错误抛出
- [x] 4.2 重写 `ConnectorsPage.vue`（卡片栅格、类别标签、状态徽章 Connected/Mock/Disconnected、描述、操作按钮），并验证卡片按类别分组渲染
- [x] 4.3 实现连接器配置编辑对话框与连接/断开操作反馈（ElMessage），并验证操作后卡片状态刷新
- [x] 4.4 验证前端 `npm run typecheck`、`npm run test`、`npm run build` 全部通过

## 5. 集成验证与文档

- [x] 5.1 启动三端，验证 `GET /api/connectors` 返回六类内置连接器且状态正确
- [x] 5.2 用真实日志验证检索闭环（关键字命中、计数、无关键字截断），并用真实采集样本验证指标解析正确
- [x] 5.3 浏览器实测前端连接器页：卡片渲染、状态徽章、配置保存与连接操作、1280 宽无横向溢出、无 console 报错
- [x] 5.4 更新 `README.md`（连接器清单、数据源配置、接口清单、质量门禁），并验证文档命令可照抄执行
- [x] 5.5 运行全部门禁（`openspec validate --all`、`git diff --check`、Java `mvn test`、Python `ruff`+`pytest`、前端 `typecheck`+`test`+`build`）并全部通过
