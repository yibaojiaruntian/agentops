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
