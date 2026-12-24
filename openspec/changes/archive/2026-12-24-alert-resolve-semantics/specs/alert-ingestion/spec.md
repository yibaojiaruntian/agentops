# alert-ingestion Specification (delta)

## MODIFIED Requirements

### Requirement: 告警恢复处理
系统 SHALL 将状态为 resolved 的告警标记为恢复并记录恢复时间；同指纹的历史未恢复告警 MUST 一并标记为恢复；当事故下全部告警均已恢复时，MUST 将事故标记为已恢复并记录恢复时间，且 MUST NOT 将事故状态改为 `COMPLETED` 或 `FAILED`。

#### Scenario: 告警恢复
- **WHEN** 提交同指纹的 resolved 告警
- **THEN** 该告警记录状态为 resolved 并带恢复时间，同指纹的历史未恢复告警也一并标记为 resolved

#### Scenario: 全部告警恢复后事故标记恢复
- **WHEN** 某事故下唯一一条告警被提交 resolved
- **THEN** 该事故被标记为已恢复，恢复时间被记录，事故状态保持原值

## ADDED Requirements

### Requirement: 恢复告警不新建幽灵事故
系统 SHALL 将 `resolved` 告警收口到已有相关事故：优先按指纹与按服务的活动事故合并；活动事故不存在时，MUST 依次尝试最近同指纹事故（不限状态与是否已恢复）与最近同服务且包含同指纹 firing 告警的事故；`resolved` 告警 MUST NOT 新建事故，MUST NOT 触发通知与取证。收口后 MUST 追加该 resolved 告警记录并把同指纹历史 firing 告警标记为恢复。

#### Scenario: 已终态父事故的合并告警恢复收口原事故
- **WHEN** 事故 A 已因诊断完成置为 COMPLETED，其下包含告警 `HighCPU`（firing）与同服务合并告警 `HighMemory`（firing），随后收到 `HighMemory` 的 resolved 告警
- **THEN** 不新建事故，resolved 告警追加到事故 A，A 下同指纹 firing 告警标记为 resolved，事故 A 状态仍为 COMPLETED

#### Scenario: 活动事故恢复不改变诊断状态
- **WHEN** 状态为 NEW 的事故 A 下唯一告警收到 resolved 告警
- **THEN** 事故数量不变，事故 A 记录恢复时间且状态仍为 NEW

### Requirement: 孤立恢复告警幂等受理
系统 SHALL 在 `resolved` 告警找不到任何相关事故时按幂等受理处理：返回 HTTP 2xx，受理结果 `incidentId` 与 `incident` 为 null、`alertCount` 为 0；MUST NOT 新建事故，MUST NOT 写入告警记录，MUST NOT 发送通知或触发取证。

#### Scenario: 无任何相关事故的恢复告警被幂等忽略
- **WHEN** 系统不存在任何告警记录与事故时收到 `HighCPU` 的 resolved 告警
- **THEN** 返回受理成功且 `incidentId=null`，事故数与告警数均为 0，无通知记录，无取证触发

#### Scenario: 与历史事故告警不匹配的恢复告警不污染历史事故
- **WHEN** 仅存在已终态的 `HighCPU` 事故（无 `HighMemory` 告警），随后收到 `HighMemory` 的 resolved 告警
- **THEN** 不新建事故，不向该历史事故追加告警记录，返回 `incidentId=null`
