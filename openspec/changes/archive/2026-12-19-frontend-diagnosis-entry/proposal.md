# Proposal

## Why

M3 已完成后端「提交诊断 → 调 Python Agent → 回调落库」闭环，M4 完成了报告、时间线、复核与证据的前端展示，但前端一直缺少「开始诊断」入口：`POST /api/incidents/{id}/diagnoses` 只存在于 Java 接口和命令行触发方式中，事故详情页无法从界面发起诊断。由此还暴露三个相邻缺口：

1. 诊断进行中（事故状态 `INVESTIGATING`）详情页不会自动刷新，步骤、报告和状态必须手动刷新页面才能看到变化；
2. Python 引擎不可达时后端返回 HTTP 200 + 状态 `FAILED` 的任务视图（带 `error`），前端没有任何展示位；
3. 详情页 Current Summary 空态文案仍写「诊断引擎接入后将在此展示当前结论」，与实际已接入诊断引擎不符。

## What Changes

- **状态与 API 类型**：新增诊断任务视图类型（`id / incidentId / method / status / externalRef / error / createdAt / updatedAt`），API 客户端新增 `api.incidents.diagnose(id, method)` 调用 `POST /api/incidents/{id}/diagnoses`。
- **详情页诊断入口**：事故状态为 `NEW` 或 `TRIAGED` 时显示「开始诊断」按钮；提交中 loading 防重复；状态为 `INVESTIGATING` 时显示禁用的「诊断中…」按钮并展示进度提示；终态（`COMPLETED` / `FAILED`）不提供重复提交入口（后端状态机本身拒绝终态重新诊断）。
- **进度跟踪**：`INVESTIGATING` 期间每 3 秒静默轮询事故详情与取证数据（报告/证据/拓扑/漏斗/步骤），到达终态自动停止并刷新；离开页面或切换事故时清理定时器。
- **失败反馈**：提交返回 `status=FAILED` 的任务（如 Python 不可达）或接口报错时，在详情页展示可读错误信息，并刷新事故状态。
- **文案修正**：Current Summary 占位从「诊断引擎接入后将在此展示当前结论」改为「完成诊断后将在此展示当前结论」。
- **测试与文档**：补充前端 API 与详情页状态/提交/失败用例；更新 README 诊断入口说明与 VERIFICATION。

## Capabilities

### New Capabilities

（无）

### Modified Capabilities

- `diagnosis-orchestration`：新增前端事故详情页诊断发起、诊断中进度跟踪与失败展示要求（对应既有 `POST /api/incidents/{id}/diagnoses` 与状态机能力）。

## Impact

- 前端：`apps/frontend/src/types/diagnosis.ts`（新增）、`api/client.ts`、`stores/incidents.ts`、`stores/forensics.ts`、`pages/IncidentsDetailPage.vue`，以及 API/详情页测试。
- 后端：无改动（复用现有 `POST /api/incidents/{id}/diagnoses` 与取证接口）。
- 费用：本 change 的自动化验证不调用真实 DeepSeek；页面组件测试使用假响应。
