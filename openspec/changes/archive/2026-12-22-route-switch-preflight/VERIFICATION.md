# Verification: route-switch-preflight

日期：2026-12-22  
范围：数据源路由切换只读预检接口（目标探测 + 当前/目标试查对比）、前端预检弹窗与确认切换、失败保持原路由与测试。  
费用：**0 元**（未调用大模型）。

## 1. 自动化门禁

| 检查 | 命令 | 结果 |
| --- | --- | --- |
| 前端类型检查 | `apps/frontend`: `npm run typecheck` | **通过** |
| 前端测试 | `apps/frontend`: `npm run test` | **18 文件 156 测试通过** |
| 前端构建 | `apps/frontend`: `npm run build` | **通过**（仅既有的 index chunk >500kB warning） |
| Java 全量测试 | `apps/console`: `mvn test` | **49 套件 279 tests / 0 failures / 0 errors / 0 skipped** |
| Python 检查与测试 | `apps/agent`: `uv run ruff check .` + `uv run pytest -q` | **All checks passed / 93 passed** |
| OpenSpec 校验 | `openspec validate --all --strict` | **归档前 19 passed / 0 failed；归档后 18 passed / 0 failed** |

新增/调整测试：
- 后端 `ConnectorPreflightTest`（8 个）：预检通过对比、内置连接器行缺失阻断、探活失败阻断、试查失败阻断、`auto` 目标解析实际适配器、Mock 目标、默认示例参数与 `limit` 夹紧、非法能力/适配器报错；断言预检前后路由不变且 `ConnectorMapper` 无任何写调用。
- 后端 `ConnectorControllerTest`（4 个）：信封字段、示例参数透传、阻断原因返回、缺少能力/目标源 40001、服务层 `IllegalArgumentException` 映射 40001。
- 后端 `AuthAndIsolationTest`（+1）：viewer 调预检 40301、未登录 40101、管理员通过权限拦截后非法能力 40001。
- 后端 `LokiConnectorAdapterTest`（+1）：连接被拒绝时探活错误可读且不出现 `null`。
- 前端 `connectors.page.test.ts`（23 个，含新增/改造 6 个）：选择路由先预检不立即 PUT、确认后才 PUT 并提示；阻断时禁用确认且不 PUT、取消保持原路由；预检接口失败展示错误与重试、重试成功后确认切换；预检响应格式异常；PUT 失败保持弹窗与原路由且可重试；PUT 响应格式异常不写入本地状态；非管理员只读且不触发预检。
- 前端 `connectors.api.test.ts`（10 个，+1）：`POST /api/connectors/routes/preflight` 方法与请求体。

## 2. 接口与只读实测（本机控制台 8088，默认组织 id=1，2026-12-22）

- **成功预检**：`logs.search` 当前 `loki` → 目标 `ssh-log`：
  - `targetProbe.available=true`、`elapsedMs=692`；
  - `current`: source `loki`、ok=true、itemCount=3、matchCount=4、truncated=true、durationMs=77；
  - `candidate`: source `ssh-log`、ok=true、itemCount=3、matchCount=678、truncated=true、durationMs=1799；
  - `sample`: service `product-service`、limit=3（日志能力不补 metric）；`switchable=true`、`blockingReason` 为空；
  - 预检前后路由与连接器列表序列化哈希完全一致（`routesBefore==routesAfter`、`connectorsBefore==connectorsAfter`，均为 true）。
- **非法输入**：`capability=no.such` 返回 HTTP 400 + `{"code":40001,"message":"未知能力: no.such"}`；`source=no-such-adapter` 返回 HTTP 400 + `{"code":40001,"message":"适配器不存在: no-such-adapter"}`；非法 PUT 同样 40001 且原路由不变。
- **阻断预检**：停止 `ops-loki` 后预检 `logs.search` → `loki`：
  - `targetProbe.available=false`、`switchable=false`；
  - `blockingReason` = `目标连接器探测失败: Loki 不可达: 无法连接 http://127.0.0.1:13100（Loki 未启动或隧道未建立）`；
  - 当前与目标试查均为失败且带可读错误，原路由保持不变；`finally` 中重新启动 `ops-loki` 并确认 `http://127.0.0.1:13100/ready` 恢复 200。
- 说明：`target.connectorStatus` 是连接器表最近一次手动连接/断开的状态，与实时探活独立；判定以 `target.configured`、`targetProbe.available` 与 `candidate.ok` 为准。

## 3. 前端行为验证

- 路由矩阵 `el-select` 选择新路由只打开「数据源切换预检」弹窗并调用预检接口，不提交 PUT；确认前选择框显示仍为原持久化路由（重建选择框避免临时新选项残留）。
- 弹窗展示目标适配器/提供方/连接器状态/Mock 标记/配置状态、探测通过或失败及耗时、示例参数、当前/目标试查对比表（数据源、结果、条目数、命中数、截断、耗时、错误）与阻断原因。
- 仅 `switchable=true` 时「确认切换」可用；预检接口错误/响应格式异常显示「预检失败」与「重试预检」；PUT 失败或响应异常保持弹窗、展示可读失败原因且不修改本地路由；`stores/connectors.ts` 已移除异常响应时的本地乐观覆盖，只有合法 `RoutesView` 才更新本地路由。
- 本机控制台已用新构建 jar（含本变更）重启，`GET /api/health` 返回 200；`ops-loki` 已恢复运行，默认组织路由保持 `logs.search=loki`。

## 4. 变更边界

- 不新增数据源适配器、不改采集链路、不改诊断 Agent 工具契约；`GET/PUT /api/connectors/routes` 契约与显式路由失败不回退语义保持不变。
- 预检只读，不写 `connector_route` / `connector`；不返回任何连接器配置值或密钥。
- 预检会触发一次真实目标探活与当前/目标小样本查询（`limit ≤ 10`），可能耗时数秒；弹窗提供 loading、错误与重试。
