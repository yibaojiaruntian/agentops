# M4 验证记录（2026-12-19）

## 一、验证范围

1. 5 个工具全部经 Java 工具网关（`get_service_state` / `get_trace` / `get_deploy_history` 从 Python 本地 mock 收进网关）。
2. 诊断产物接口：`GET /api/incidents/{id}/steps` 返回 `origin`；`POST /api/incidents/{id}/review` 人工复核。
3. 前端工作台：时间线回放与命令块、报告术语高亮与证据胶囊、人工复核面板、证据账本高亮联动、空态/禁用态/无溢出。

## 二、后端接口实测（Java 8088 运行新 jar）

### 1. 工具网关闭环（`POST /api/agent/tools/{tool}`）

| 工具 | 能力 | 返回要点 |
| --- | --- | --- |
| `get_service_state` | `service.state` | `mock=true`，`source=service-state`，`serviceStates[0].mock=true` |
| `get_trace` | `trace.query` | `mock=true`，`traces[0]={traceId:"mock-trace-1",spanCount:4,durationMs:128,hasError:false}` |
| `get_deploy_history` | `deploy.history` | `mock=true`，`deployments=[]` |

用 Python 工具层经真实网关实测（`ConsoleGateway("http://127.0.0.1:8088")`）：
`get_service_state` 返回摘要键 `[mock, serviceStates, source, stateCount, tool]`；
`get_trace` 返回 `[mock, source, tool, traceCount, traces]`；
`get_deploy_history` 返回 `[deploymentCount, deployments, mock, source, tool]`，三者均保留 `mock=true`。

### 2. 步骤接口

`GET /api/incidents/9002/steps` 每条步骤新增 `origin`（种子步骤为 `reconstructed`），同时含 `tool / summary / evidenceRefs / round / createdAt`。

### 3. 人工复核接口

| 请求 | 结果 |
| --- | --- |
| `POST /api/incidents/9001/review {"decision":"accepted"}`（无报告） | HTTP 400，`code=40001`，message=「事故尚无诊断报告，无法复核」 |
| `POST /api/incidents/9002/review {"decision":"deviated"}`（无备注） | HTTP 400，`code=40001`，message=「复核结论为有偏差（deviated）时必须填写备注」 |
| `POST /api/incidents/9002/review {"decision":"bogus"}` | HTTP 400，`code=40001`，message=「非法复核结论（仅支持 accepted / deviated）: bogus」 |
| `POST /api/incidents/9002/review {"decision":"deviated","note":"人工复核测试备注（中文编码检查）"}` | HTTP 200，`reviewStatus=deviated`，`reviewNote` 中文原样回显，`reviewer=console`，`reviewedAt` 已写入 |

> PowerShell 5.1 的 `Invoke-WebRequest -Body` 发中文会按默认编码变成问号，中文备注回显用 Python `urllib` 以 UTF-8 发送验证通过（`note_ok=True`），非后端问题。

验证后已复位 9002 的复核四列为 `pending / NULL / NULL / NULL`，数据库仍是种子基线（4 事故，无人工复核记录）；`connector` 表 9 条（内置 7 条 + 新增 服务状态 / 部署历史）。

## 三、门禁结果

| 门禁 | 结果 |
| --- | --- |
| `openspec validate --all` | 11 passed / 0 failed |
| Java `mvn test` | **112 tests**，0 failures（新增：复核 9 个、步骤 origin、网关 TraceId/Deployments/ServiceState、骨架适配器） |
| Python `ruff check .` | All checks passed |
| Python `pytest` | **70 passed** |
| 前端 `npm run typecheck` | 退出码 0 |
| 前端 `npm run test` | **10 test files / 79 tests passed** |
| 前端 `npm run build` | 成功（9.03s，仅既有 chunk 超过 500kB 提示） |

## 四、浏览器实测（内置浏览器 Electron FilePanel，视口 1280×720）

### 事故 9002（有报告、有步骤）

- 时间线：渲染 5 步，均带「由历史报告还原」标签、轮次徽标、命令块（`$ alert_events(incident=97)` 等）、摘要与证据胶囊（如 E04–E08）。
- 回放：初始「第 5 / 5 步」→ 点击「从头回放」后显示 1 步 →「下一步」后 2 步 →「展开全部」后 5 步。
- 证据联动：点击时间线 E04 胶囊后，证据账本中 `E04` 条目 `is-active` / `data-active="true"`（activeCount=1，activeId=E04）。
- 报告：Incident Summary / Root Cause / Suggested Next Steps 三块齐备；术语高亮 12 处（`.hl-svc, .hl-term`）；证据编号胶囊 17 个可点击。
- 人工复核：有报告时表单可用；选择「有偏差」不填备注点击「提交复核」→ 行内提示「有偏差时必须填写备注」，网络面板 `POST /review` 请求数 0。
- 控制台：0 条 warn/error；失败请求 0；`document.scrollWidth == clientWidth == 1280`（无横向溢出）。

### 事故 9001（无报告）

- 复核面板显示「尚无诊断报告，完成诊断后可提交人工复核」，提交按钮禁用；时间线空态「该事故尚无调查步骤」；证据「暂无证据」；报告「尚未执行诊断」。
- 控制台 0 条 warn/error；无横向溢出。

## 五、未做与说明

- 本轮未再调用真实 DeepSeek（控制余额）：3 个工具的真实网关链路用真实 HTTP 请求验证（Java 侧为骨架适配器返回 mock），LLM 侧交互沿用 M3 已验证闭环与 Python 单元测试。
- 窄屏（<900px）只通过 CSS 约束（`overflow-wrap:anywhere`、`min-width:0`、flex-wrap）与组件测试保障，未做真实窄视口截图。
- 复核结论目前为事故级单条记录（重复提交覆盖），未保留多次复核历史（设计 Non-Goal）。
