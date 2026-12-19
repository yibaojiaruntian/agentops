# frontend-diagnosis-entry 验证记录（2026-12-19）

## 一、盘点发现（前端与后端/规格对照）

| 项 | 结论 | 处理 |
| --- | --- | --- |
| 事故详情页无「开始诊断」入口，`api/client.ts` 无诊断提交方法 | 真缺口（M3 只做后端接口，M4 只做展示/复核） | 本次修复 |
| `INVESTIGATING` 期间不刷新，状态/步骤/报告需手动刷新 | 缺口 | 本次修复（3 秒静默轮询，终态停止） |
| Python 不可达返回 HTTP 200 + 任务 `FAILED`，前端无错误展示 | 缺口 | 本次修复（展示 `task.error` / 接口错误） |
| Current Summary 空态仍写「诊断引擎接入后将在此展示」 | 过时文案 | 本次修复 |
| `PATCH /api/incidents/{id}/status` 与 `/summary` 有 API 封装与 store 方法但无页面入口 | 规格只要求接口能力，非本轮缺陷 | 记录，不扩大范围 |
| `GET /api/samples` 无前端页面 | M5 明确 Non-Goal（评测走 CLI） | 保持 |
| 异步诊断失败（Python 回调 FAILED）的任务错误只存在于 `diagnosis_task.error`，无按事故查询任务的接口 | 后端接口边界 | 记录；仅终态标签展示「已失败」 |
| 静态核对其余页面/组件：事故列表、连接器、通知记录、拓扑、漏斗、报告、时间线、复核、证据账本 | 接口字段与后端 DTO 对齐，无新增缺口 | 无需改动 |

## 二、本次改动

- 新增 `types/diagnosis.ts`（`DiagnosisTaskView` / `DiagnosisMethod`）；`api.incidents.diagnose(id, method='agent')` 调 `POST /api/incidents/{id}/diagnoses`，直接返回任务视图。
- `stores/incidents.ts` 的 `fetchIncidentDetail(id, { silent })` 与 `stores/forensics.ts` 的 `loadForensics(id, { silent })` 支持静默刷新（不切换 loading、不清空旧数据）。
- `IncidentsDetailPage.vue`：
  - `NEW` / `TRIAGED` 显示「开始诊断」，提交中 loading 防重复；
  - `INVESTIGATING` 显示禁用「诊断中…」与「诊断进行中」提示，并每 3 秒静默轮询详情与五类取证数据，到达终态停止；离开页面或切换事故清理定时器；
  - 提交返回 `status=FAILED` 或接口报错时展示「诊断提交失败」及原因；
  - 终态 `COMPLETED` / `FAILED` 不提供重复提交入口；
  - 空态摘要文案改为「暂无摘要，完成诊断后将在此展示当前结论。」。

## 三、门禁与测试结果

| 门禁 | 结果 |
| --- | --- |
| `openspec validate --all` | 归档前 14 passed（13 specs + change）；归档后 13 passed / 0 failed |
| Java `mvn test` | 128 tests（后端未改动） |
| Python `ruff check .` / `pytest` | All checks passed / 92 passed（后端未改动） |
| 前端 `npm run typecheck` | 退出码 0 |
| 前端 `npm run test` | **12 test files / 94 tests passed**（新增 `diagnosis.entry.test.ts` 7 个用例，`api.client.test.ts` 增 1 个） |
| 前端 `npm run build` | 成功 |

新增用例覆盖：NEW/TRIAGED 显示开始诊断；INVESTIGATING 显示禁用「诊断中…」与进度提示；COMPLETED/FAILED 无提交入口；点击提交发 `POST /api/incidents/4/diagnoses` 且请求体含 `method=agent` 并进入诊断中；任务 `FAILED` 展示错误且不进入诊断中；接口报错展示后端消息；诊断中轮询到 `COMPLETED` 后展示完成并只保留一次轮询定时器。

## 四、浏览器实测（内置浏览器，视口 1280×720，未点击诊断按钮）

| 页面 | 结果 |
| --- | --- |
| `/incidents/9004`（种子事故，状态 NEW） | 显示「开始诊断」按钮；摘要占位为「暂无摘要，完成诊断后将在此展示当前结论」 |
| `/incidents/9002`（种子事故，状态 COMPLETED） | 不显示「开始诊断」「诊断中…」按钮 |
| 两页共性 | `scrollWidth == clientWidth == 1280` 无横向溢出；console warn/error 0 条；失败请求 0 |

> **费用说明**：本轮没有点击「开始诊断」调用真实 DeepSeek（按约定先估算、需确认预算再花）。提交后进入诊断中、失败提示与轮询收敛通过前端组件测试的假响应验证；后端 `POST /api/incidents/{id}/diagnoses` 本身在 M3/M4 已实测并有 Java 测试覆盖。

## 五、未做与后续可选

- 未新增「诊断方法选择」（统一 `agent`）。
- 未补事故摘要编辑与手动状态流转 UI（后端接口已存在，规格仅要求接口能力）。
- 未新增按事故查询诊断任务/错误的后端接口，异步失败只显示事故状态「已失败」。
