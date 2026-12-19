# Design

## Context

Java 侧 `IncidentController.createTask` 暴露 `POST /api/incidents/{id}/diagnoses`（请求体 `{"method":"agent"}`），返回 `Dto.TaskView`（`ApiResponse.data` 直接是任务对象，不是 `{task}` 包装）。`DiagnosisRunService.submit` 的约束：

- `NEW` / `TRIAGED` 会流转到 `INVESTIGATING` 并派发 Python；
- 已经是 `INVESTIGATING` 时跳过事故流转直接派发新任务；
- 终态（`COMPLETED` / `FAILED`）会抛业务冲突（HTTP 400 / code 40001）；
- Python 不可达时接口仍返回 HTTP 200，但 `data.status=FAILED` 且 `data.error` 有原因，事故状态置 `FAILED`。

前端 `api/client.ts` 目前没有 `diagnoses` 方法，详情页只读；`stores/incidents.ts` 的 `fetchIncidentDetail` 每次都会清空详情并置 loading，`stores/forensics.ts` 的 `loadForensics` 每次也会重置五个面板，直接用于轮询会造成整页闪烁。

## Goals / Non-Goals

**Goals:**
- 详情页可发起诊断并如实反馈提交中、诊断中、失败与终态。
- 诊断中自动刷新事故状态与取证数据，不闪烁、不重复定时器，离开页面即清理。
- 全量前端测试与既有测试回归通过，不调用真实 LLM。

**Non-Goals:**
- 不改后端接口与状态机；终态事故不允许重新诊断维持现状。
- 不新增「诊断方法选择」（rule/llm/agent）下拉，界面统一提交 `agent`。
- 不新增评测样本页、任务错误查询接口（异步失败原因仅后端任务表有记录，属后续可选项）。
- 不补事故摘要编辑与手动状态流转 UI。

## Decisions

- **任务类型放 `types/diagnosis.ts`**：与事故/取证类型解耦，导出 `DiagnosisTaskView`；API 方法 `diagnose(id, method='agent')` 用 `apiPost` 并直接返回 `DiagnosisTaskView`（与后端 `ApiResponse.ok(TaskView)` 对齐）。
- **按钮状态由事故状态派生**：`canDiagnose = NEW || TRIAGED`；`INVESTIGATING` 展示禁用「诊断中…」；`COMPLETED` / `FAILED` 不展示提交按钮（避免诱导用户触发必然 409 的请求）。提交失败（含 task.status=FAILED）显示 `el-alert` 错误块。
- **静默刷新**：
  - `fetchIncidentDetail(id, { silent: true })` 不置 loading、不清空 detail/alerts，失败时保留旧数据；
  - `loadForensics(id, { silent: true })` 不重置五个面板与 loading，仍汇总错误。
  - 详情页用 `setInterval(3000ms)` 轮询，互斥标志防止重入；事故状态离开 `INVESTIGATING` 时停止并做一次完整取证加载；页面卸载/切换事故时清理定时器。
- **提交后刷新**：提交成功且任务未失败时立即静默刷新事故详情与取证数据，随后由状态监听启动轮询；任务失败时展示 `task.error` 并刷新状态。
- **文案修正**：Current Summary 空态文案改为「暂无摘要，完成诊断后将在此展示当前结论。」。

## Risks / Trade-offs

- **轮询频率**：3 秒一次、仅在 `INVESTIGATING` 时运行；后端接口轻量，本机/演示场景可接受；离开页面即停。
- **异步失败无详细原因**：Python 回调失败后事故状态为 `FAILED`，前端只能看到终态；本次不新增后端查询接口，维持既有接口边界。
- **测试中的定时器**：详情页测试需要清理组件并避免真实 3 秒等待；使用假定时器或直接断言状态渲染，确保不会挂起测试进程。
