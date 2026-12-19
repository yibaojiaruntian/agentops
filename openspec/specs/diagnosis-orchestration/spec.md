# diagnosis-orchestration Specification

## Purpose
定义 AgentOps 控制台（Java）的诊断编排契约：任务提交与派发、调用 Python 引擎、工具网关、内部回调（步骤 / 完成 / 失败）与状态收敛，使「提交诊断 → Agent 取证 → 报告落库」成为可验证的异步闭环。

## Requirements

### Requirement: 诊断任务提交与派发
系统 SHALL 支持通过 `POST /api/incidents/{id}/diagnoses` 为事故提交诊断任务：创建 `diagnosis_task`（状态 PENDING）、将事故置为 `INVESTIGATING`、调用 Python 引擎 `POST /diagnose`；成功派发后任务置为 `RUNNING` 并记录外部引用。Python 引擎不可达时任务与事故 MUST 置为 `FAILED` 并记录错误原因。

#### Scenario: 成功派发
- **WHEN** 对存在的事故提交 `method=agent` 的诊断
- **THEN** 返回任务（状态 RUNNING 或 PENDING→RUNNING），事故状态为 INVESTIGATING，Python 收到请求

#### Scenario: Python 不可达降级
- **WHEN** Python 引擎不可达（连接失败或超时）
- **THEN** 任务状态为 FAILED 且记录错误，事故状态为 FAILED，接口返回错误或失败的任务结果

#### Scenario: 事故不存在
- **WHEN** 对不存在的事故提交诊断
- **THEN** 返回资源不存在错误（404）

### Requirement: 工具网关
系统 SHALL 提供 `POST /api/agent/tools/{tool}` 工具网关，把 Agent 的工具调用映射到连接器能力查询（`query_metrics` → 指标查询、`query_logs` → 日志检索、`get_trace` → 调用链能力、`get_service_state` → 服务状态能力、`get_deploy_history` → 部署历史能力），并保留连接器返回的 `mock` 标注。未知工具 MUST 返回错误。

#### Scenario: 指标工具映射
- **WHEN** Agent 调用 `query_metrics` 并传入 service、metric 与时间窗口
- **THEN** 网关返回连接器的指标查询结果（含 `mock` 标注）

#### Scenario: 未知工具拒绝
- **WHEN** Agent 调用未注册的工具名
- **THEN** 返回明确的错误信息

### Requirement: 内部回调鉴权
系统 SHALL 为每次诊断任务生成一次性内部令牌并在派发 Python 时下发；Python 回调 MUST 携带该令牌。系统 MUST 校验令牌与任务标识匹配，不匹配或缺失时 MUST 拒绝并返回未授权/业务错误。

#### Scenario: 合法令牌通过
- **WHEN** Python 以派发时下发的令牌回调步骤或完成接口
- **THEN** 回调被接受并处理

#### Scenario: 非法令牌拒绝
- **WHEN** 回调携带错误或缺失的令牌
- **THEN** 回调被拒绝，不写入任何步骤或报告

### Requirement: 步骤回写
系统 SHALL 提供 `POST /api/internal/runs/{taskId}/steps` 接收 Agent 每轮的步骤（轮次、标题、工具、摘要、证据引用），以 `origin=agent` 写入 `diagnosis_step` 并关联事故与任务。

#### Scenario: 步骤落库
- **WHEN** Python 回调一个步骤
- **THEN** `diagnosis_step` 新增一条记录，可按事故查询到

### Requirement: 完成与失败回调
系统 SHALL 提供 `POST /api/internal/runs/{taskId}/complete` 接收任务结果：成功时落库诊断报告、证据条目，更新事故的摘要、根因与处置建议，把事故与任务置为 `COMPLETED`；失败时把错误落库并把事故与任务置为 `FAILED`。

#### Scenario: 成功完成
- **WHEN** Python 回调 `status=COMPLETED` 并带报告
- **THEN** 报告与证据落库，事故状态为 COMPLETED，任务状态为 COMPLETED，事故摘要含根因服务与故障类型

#### Scenario: 失败完成
- **WHEN** Python 回调 `status=FAILED` 并带错误
- **THEN** 任务状态为 FAILED 且错误落库，事故状态为 FAILED

#### Scenario: 重复完成回调幂等
- **WHEN** 同一任务收到多次完成回调
- **THEN** 不重复写入报告或产生错误，结果保持一致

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
