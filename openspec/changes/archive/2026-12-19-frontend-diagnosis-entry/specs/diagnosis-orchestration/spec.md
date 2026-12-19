# diagnosis-orchestration Specification

## Purpose
定义 AgentOps 前端事故详情页的诊断发起与进度跟踪契约：把既有 `POST /api/incidents/{id}/diagnoses` 能力接到详情页，使「开始诊断 → 诊断中 → 完成/失败」可在界面上完成并如实呈现状态。

## ADDED Requirements

### Requirement: 事故详情页诊断发起

前端事故详情页 SHALL 在事故状态为 `NEW` 或 `TRIAGED` 时提供「开始诊断」入口，点击后调用 `POST /api/incidents/{id}/diagnoses`（`method=agent`）；提交期间 MUST 防止重复提交。事故状态为 `INVESTIGATING` 时 MUST 展示诊断中状态且不可重复提交；事故处于终态 `COMPLETED` 或 `FAILED` 时 MUST NOT 提供重复提交入口。

#### Scenario: 待诊断事故显示诊断入口
- **WHEN** 打开 `status=NEW` 或 `status=TRIAGED` 的事故详情页
- **THEN** 页面展示「开始诊断」按钮

#### Scenario: 点击后提交诊断并进入诊断中
- **WHEN** 点击「开始诊断」且后端成功派发任务
- **THEN** 请求发送到 `POST /api/incidents/{id}/diagnoses` 且请求体包含 `method=agent`，页面进入「诊断中…」禁用状态

#### Scenario: 终态事故不提供重复提交
- **WHEN** 打开 `status=COMPLETED` 或 `status=FAILED` 的事故详情页
- **THEN** 页面不展示「开始诊断」按钮

### Requirement: 诊断中进度自动刷新

事故状态为 `INVESTIGATING` 时，前端 SHALL 定时静默刷新事故详情与取证数据（报告、证据、拓扑、漏斗、步骤），并在状态到达终态后停止轮询并刷新最终数据；离开页面或切换事故时 MUST 清理定时任务。

#### Scenario: 诊断中自动刷新并收敛
- **WHEN** 事故处于 `INVESTIGATING`
- **THEN** 页面按固定间隔静默刷新详情与取证数据；状态变为 `COMPLETED` 或 `FAILED` 后停止轮询并展示最新结果

### Requirement: 诊断失败反馈

提交诊断时后端返回状态为 `FAILED` 的任务（如 Python 引擎不可达）或接口调用失败时，事故详情页 MUST 展示可读错误信息，且不得把失败伪装成诊断中。

#### Scenario: 派发失败显示错误
- **WHEN** `POST /api/incidents/{id}/diagnoses` 返回 `status=FAILED` 的任务且带 `error`，或接口返回错误
- **THEN** 详情页展示包含该错误原因的失败提示，不启动诊断中轮询
