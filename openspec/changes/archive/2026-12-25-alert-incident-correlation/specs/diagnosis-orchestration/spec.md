# diagnosis-orchestration Specification (delta)

## MODIFIED Requirements

### Requirement: 诊断任务提交与派发

系统 SHALL 支持通过 `POST /api/incidents/{id}/diagnoses` 为事故提交诊断任务：创建 `diagnosis_task`（状态 PENDING）、将事故置为 `INVESTIGATING`、调用 Python 引擎 `POST /diagnose`；成功派发后任务置为 `RUNNING` 并记录外部引用。Python 引擎不可达时任务与事故 MUST 置为 `FAILED` 并记录错误原因。若事故是事故组中的症状事故（`parentIncidentId` 非空），系统 MUST 拒绝提交并返回业务冲突错误，错误信息 MUST 指明其所属事故组与根因事故标识；此时 MUST NOT 创建诊断任务，MUST NOT 改变事故状态。根因事故与未成组事故 MUST 仍可正常提交诊断。

#### Scenario: 成功派发
- **WHEN** 对存在的事故提交 `method=agent` 的诊断
- **THEN** 返回任务（状态 RUNNING 或 PENDING→RUNNING），事故状态为 INVESTIGATING，Python 收到请求

#### Scenario: Python 不可达降级
- **WHEN** Python 引擎不可达（连接失败或超时）
- **THEN** 任务状态为 FAILED 且记录错误，事故状态为 FAILED，接口返回错误或失败的任务结果

#### Scenario: 事故不存在
- **WHEN** 对不存在的事故提交诊断
- **THEN** 返回资源不存在错误（404）

#### Scenario: 症状事故提交诊断被拒绝
- **WHEN** 对事故组中的症状事故提交诊断
- **THEN** 返回业务冲突错误，错误信息包含事故组与根因事故标识，不创建诊断任务，事故状态保持不变

#### Scenario: 根因事故可正常诊断
- **WHEN** 对事故组中的根因事故提交诊断
- **THEN** 正常创建任务并派发
