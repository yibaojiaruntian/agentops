# incident-forensics Specification (delta)

## ADDED Requirements

### Requirement: 证据告警引用限于本事故
系统 SHALL 保证诊断工具与证据账本在引用告警标识时只引用当前事故关联的告警；告警历史查询携带事故上下文时 MUST 过滤其他事故的告警，跨事故告警标识 MUST NOT 暴露给诊断 Agent。

#### Scenario: 证据不引用其他事故告警
- **WHEN** 同一故障窗口内存在两条不同事故，其中一条事故发起诊断
- **THEN** 该次诊断的告警查询结果只包含本事故的 `alert-<id>`，不包含另一条事故的告警标识
