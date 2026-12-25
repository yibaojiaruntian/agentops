# incident-lifecycle Specification (delta)

## ADDED Requirements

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
