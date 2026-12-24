# alert-ingestion Specification (delta)

## ADDED Requirements

### Requirement: 告警语义字段结构化解析
系统 SHALL 解析 Alertmanager 聚合格式的告警负载并逐条遍历 `alerts[]` 产出结构化告警条目，而不是只取 `alerts[0]` 或假定 `metric`、`value`、`threshold` 位于负载顶层；扁平格式 MUST 继续兼容。结构化条目 MUST 从 `labels` 与 `annotations` 提取 `metric`、`value`、`threshold`、`scale`、`startsAt`、`endsAt` 以及告警名、服务名、级别、摘要与关键标签。数值 MUST 按 `value = 原始值 × scale` 归一（`scale` 缺省为 1），`threshold` MUST NOT 乘以 `scale`；`endsAt` 为零值（早于 2000 年）或早于 `startsAt` 时 MUST 视为空。

#### Scenario: 解析 Alertmanager 聚合格式并做单位换算
- **WHEN** 告警负载的 `alerts[]` 含多条告警，其中一条的 `labels` 含 `metric=process_cpu_usage`、`threshold=350`、`scale=1000`，`annotations` 含 `value=0.35`
- **THEN** 解析结果遍历返回 `alerts[]` 的全部条目而非仅第一条，该条结构化告警的 `value` 为 `350`、`threshold` 保持 `350`、`metric` 为 `process_cpu_usage`

#### Scenario: 结束时间为零值或早于开始时间视为空
- **WHEN** 告警的 `endsAt` 为 `0001-01-01T00:00:00Z` 或早于 `startsAt`
- **THEN** 结构化条目的结束时间为空，不视为有效结束时间

### Requirement: 告警查询按组织隔离
系统 SHALL 按当前组织隔离告警查询与告警漏斗：按事故查询告警列表、同簇告警查询与告警历史连接器查询 MUST 只返回事故或查询所属组织的数据，跨组织告警 MUST 不可见；告警漏斗同簇告警 MUST 按事故的 `org_id` 过滤。

#### Scenario: 告警历史查询只返回当前组织
- **WHEN** 组织 A 与组织 B 各自存在告警记录，组织 A 通过告警查询能力查询
- **THEN** 结果只包含组织 A 的告警，不包含组织 B 的告警

#### Scenario: 告警漏斗按事故组织过滤同簇告警
- **WHEN** 事故属于组织 A 且组织 B 在同一时间窗内存在告警
- **THEN** 该事故的告警漏斗只统计组织 A 的同簇告警，各级数量守恒且不含组织 B 记录
