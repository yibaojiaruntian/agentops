# incident-lifecycle Specification (delta)

## ADDED Requirements

### Requirement: 告警恢复不改变事故诊断状态
系统 SHALL 在告警恢复时记录事故恢复时间（`resolved_at`）；告警恢复 MUST NOT 将事故状态置为 `COMPLETED` 或 `FAILED`，事故状态只能由状态机合法流转或诊断任务完成触发。诊断未完成的事故即使全部告警恢复，状态 MUST 保持 `NEW`/`TRIAGED`/`INVESTIGATING`，且 MUST 仍允许发起诊断。

#### Scenario: 恢复告警后事故仍可诊断
- **WHEN** 状态为 NEW 的事故下全部告警均收到 resolved 告警
- **THEN** 事故状态仍为 NEW、记录恢复时间，且状态机仍允许 NEW→INVESTIGATING 流转

#### Scenario: 诊断完成才置为已完成
- **WHEN** 事故诊断任务成功完成回调
- **THEN** 事故状态合法流转为 COMPLETED 并写恢复时间
