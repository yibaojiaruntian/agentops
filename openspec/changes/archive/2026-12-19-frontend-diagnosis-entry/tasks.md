# Tasks

## 1. 前端诊断入口

- [x] 1.1 新增 `types/diagnosis.ts`（诊断任务视图）；`api/client.ts` 增加 `api.incidents.diagnose(id, method)`
- [x] 1.2 `stores/incidents.ts` 的 `fetchIncidentDetail` 支持静默刷新；`stores/forensics.ts` 的 `loadForensics` 支持静默刷新
- [x] 1.3 `IncidentsDetailPage.vue`：NEW/TRIAGED 显示「开始诊断」，INVESTIGATING 显示禁用「诊断中…」与进度提示，终态不提供提交入口
- [x] 1.4 诊断中每 3 秒静默轮询事故详情与取证数据，离开 `INVESTIGATING`/卸载/切换事故时停止
- [x] 1.5 展示提交失败与任务 FAILED 错误；修正 Current Summary 占位文案

## 2. 测试与验证

- [x] 2.1 前端 API 测试：`api.incidents.diagnose` 的路径、方法与请求体
- [x] 2.2 详情页组件测试：按钮状态（NEW/TRIAGED/INVESTIGATING/终态）、点击提交、成功进入诊断中、失败错误展示、轮询到终态停止
- [x] 2.3 全量门禁与实测（typecheck / test / build / 浏览器核对按钮与状态，不调用真实 LLM）
- [x] 2.4 README 补充详情页诊断入口说明；编写 VERIFICATION.md 并归档 change
