# incident-lifecycle Specification

## Purpose
定义 AgentOps 事故实体的生命周期契约：事故如何被创建与查询、如何按状态分组呈现、状态之间如何合法流转，以及站内手动录入告警的入口，使告警到事故的闭环具备可验证的行为定义。

## Requirements

### Requirement: 事故创建
系统 SHALL 支持创建事故记录，事故至少包含标题、严重等级（high/medium/low）、影响服务名、来源（pagerduty/manual/webhook/mock）、状态、指纹与开始时间；创建时若同一指纹已存在活动事故，MUST 复用该事故而非新建重复记录。

#### Scenario: 手动录入生成事故
- **WHEN** 通过站内录入接口提交标题、严重等级与服务名
- **THEN** 返回新建事故，状态为 NEW，来源为 manual，且开始时间被记录

#### Scenario: 同指纹已有活动事故则复用
- **WHEN** 以与某活动事故相同的指纹创建事故
- **THEN** 返回该已存在事故，事故总数不增加

### Requirement: 事故列表按状态分组
系统 SHALL 提供事故列表查询，支持按状态与服务名过滤；返回结果 MUST 包含事故总数与按状态（NEW、TRIAGED、INVESTIGATING、COMPLETED、FAILED）分组的分组结果，空列表时返回空分组而非报错。

#### Scenario: 查询全部事故
- **WHEN** 不带过滤条件查询事故列表
- **THEN** 返回全部事故及其状态分组，每条事故含标题、严重等级、服务名、状态与开始时间

#### Scenario: 按服务名过滤
- **WHEN** 按服务名查询事故列表
- **THEN** 只返回该服务的事故，分组仅包含这些事故

#### Scenario: 无事故时返回空分组
- **WHEN** 当前没有任何事故时查询列表
- **THEN** 返回空的事故集合与各状态空分组，不返回错误

### Requirement: 事故详情查询
系统 SHALL 提供事故详情查询，返回事故完整字段及其关联的原始告警列表；查询不存在的事故时 MUST 返回资源不存在错误。

#### Scenario: 查询已存在事故详情
- **WHEN** 按事故标识查询详情
- **THEN** 返回事故字段、当前状态以及该事故下的原始告警列表

#### Scenario: 查询不存在的事故
- **WHEN** 按不存在的标识查询详情
- **THEN** 返回资源不存在错误，HTTP 状态为 404

### Requirement: 事故状态机流转
系统 SHALL 允许事故状态在 NEW、TRIAGED、INVESTIGATING、COMPLETED、FAILED 之间按合法路径流转；合法路径为 NEW→TRIAGED、NEW→INVESTIGATING、TRIAGED→INVESTIGATING、INVESTIGATING→COMPLETED、INVESTIGATING→FAILED；非法跳转 MUST 被拒绝并返回业务冲突错误，且事故状态保持不变。

#### Scenario: 合法流转
- **WHEN** 将 NEW 状态的事故流转到 TRIAGED
- **THEN** 流转成功，事故状态变为 TRIAGED

#### Scenario: 非法跳转被拒绝
- **WHEN** 将 NEW 状态的事故直接流转到 COMPLETED
- **THEN** 返回业务冲突错误，事故状态仍为 NEW

#### Scenario: 终态不可继续流转
- **WHEN** 将 COMPLETED 状态的事故流转到 INVESTIGATING
- **THEN** 返回业务冲突错误，事故状态仍为 COMPLETED

### Requirement: 事故摘要更新
系统 SHALL 允许更新事故的当前摘要、根因结论与处置建议字段，且更新 MUST NOT 改变事故状态。

#### Scenario: 更新摘要
- **WHEN** 更新某事故的摘要内容
- **THEN** 摘要被保存，事故状态保持不变

### Requirement: 诊断任务建单
系统 SHALL 支持为事故创建诊断任务，任务含方法（rule/llm/agent）与状态（PENDING/RUNNING/COMPLETED/FAILED）；任务状态流转 MUST 遵循 PENDING→RUNNING→COMPLETED 或 PENDING→RUNNING→FAILED，非法流转 MUST 被拒绝。

#### Scenario: 创建诊断任务
- **WHEN** 为某事故创建方法为 llm 的诊断任务
- **THEN** 返回任务标识与初始状态 PENDING，并关联该事故

#### Scenario: 任务状态非法流转
- **WHEN** 将 PENDING 任务直接置为 COMPLETED
- **THEN** 返回业务冲突错误，任务状态仍为 PENDING

### Requirement: 告警恢复不改变事故诊断状态
系统 SHALL 在告警恢复时记录事故恢复时间（`resolved_at`）；告警恢复 MUST NOT 将事故状态置为 `COMPLETED` 或 `FAILED`，事故状态只能由状态机合法流转或诊断任务完成触发。诊断未完成的事故即使全部告警恢复，状态 MUST 保持 `NEW`/`TRIAGED`/`INVESTIGATING`，且 MUST 仍允许发起诊断。

#### Scenario: 恢复告警后事故仍可诊断
- **WHEN** 状态为 NEW 的事故下全部告警均收到 resolved 告警
- **THEN** 事故状态仍为 NEW、记录恢复时间，且状态机仍允许 NEW→INVESTIGATING 流转

#### Scenario: 诊断完成才置为已完成
- **WHEN** 事故诊断任务成功完成回调
- **THEN** 事故状态合法流转为 COMPLETED 并写恢复时间

### Requirement: 事故组与根因关系

系统 SHALL 在事故实体与事故视图中提供事故组字段 `incidentGroup` 与父事故字段 `parentIncidentId`：未成组事故两字段 MUST 为 null；成组事故中根因事故 `parentIncidentId` MUST 为 null，症状事故 `parentIncidentId` MUST 指向根因事故标识。事故列表与事故详情 MUST 返回这两个字段，且既有事故字段与行为保持兼容。

#### Scenario: 事故详情返回事故组信息
- **WHEN** 查询一个已成组的症状事故详情
- **THEN** 返回的 `incident` 包含非空 `incidentGroup` 与指向根因事故的 `parentIncidentId`

#### Scenario: 未成组事故字段为空
- **WHEN** 查询一个未关联的事故
- **THEN** `incidentGroup` 与 `parentIncidentId` 均为 null

### Requirement: 事故组视图查询

系统 SHALL 提供 `GET /api/incidents/{id}/group` 事故组查询：成组时 MUST 返回 `groupId`、`rootIncidentId` 与成员 `incidents`，成员中根因事故 MUST 排在首位，其余成员按开始时间与 id 排序；未成组时 MUST 返回 `groupId=null`、`rootIncidentId` 为自身标识且 `incidents` 仅含自身；事故不存在或不属于当前组织时 MUST 返回资源不存在错误。

#### Scenario: 成组事故按根因在前返回
- **WHEN** 查询事故组内某症状事故的 group 接口
- **THEN** 返回 `groupId`、`rootIncidentId` 与全部成员，首条成员为根因事故

#### Scenario: 未成组事故只返回自身
- **WHEN** 查询未成组事故的 group 接口
- **THEN** 返回 `groupId=null`、`rootIncidentId` 为该事故标识、`incidents` 只包含该事故

#### Scenario: 查询不存在事故返回 404
- **WHEN** 按不存在的事故标识调用 group 接口
- **THEN** 返回资源不存在错误
