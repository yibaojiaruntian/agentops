# alert-ingestion Specification

## Purpose
定义 AgentOps 告警接入契约：外部告警如何被接收与解析、指纹如何生成与去重、告警如何合并进已有活动事故、恢复信号如何被处理，以及原始告警如何留存与查询，使告警洪流不会制造重复事故。

## Requirements

### Requirement: 告警 Webhook 接收
系统 SHALL 提供外部告警接收接口，接受 Alertmanager 风格的告警负载，至少包含告警名、服务名、状态（firing/resolved）与开始时间；接收成功 MUST 返回受理结果与关联的事故标识。

#### Scenario: 接收 firing 告警
- **WHEN** 提交一条状态为 firing 的告警
- **THEN** 返回受理成功与关联事故标识，事故状态为 NEW

#### Scenario: 缺少告警名的请求被拒绝
- **WHEN** 提交不包含告警名的负载
- **THEN** 返回参数校验错误，不创建任何事故或告警记录

### Requirement: 告警指纹生成
系统 SHALL 按「来源 + 告警名 + 服务名」生成告警指纹；相同来源、告警名与服务名组合 MUST 生成相同指纹，不同组合 MUST 生成不同指纹。

#### Scenario: 相同组合指纹一致
- **WHEN** 两次计算同一来源、告警名与服务名的指纹
- **THEN** 两次结果相同

#### Scenario: 不同服务名指纹不同
- **WHEN** 计算服务名不同的两个告警指纹
- **THEN** 两个指纹不相同

### Requirement: 重复告警去重合并
系统 SHALL 在同一指纹已存在活动（未恢复）事故时，将新告警追加到该事故的告警列表，MUST NOT 创建新事故；告警条数 MUST 随每次重复告警递增。

#### Scenario: 重复告警合并到同一事故
- **WHEN** 连续提交两条同指纹的 firing 告警
- **THEN** 两次返回同一事故标识，该事故下有两条原始告警记录

### Requirement: 同服务多指标告警合并
系统 SHALL 将同一服务下不同告警名的告警合并到同一活动事故，事故标题以首次告警为准，新告警以独立记录追加；合并 MUST 限定在可配置的去重时间窗内（`alert.dedupeWindowSeconds`，默认 120 秒），事故开始时间与告警开始时间超出时间窗时 MUST 新建事故。并发到达的同服务告警 MUST 只产生一条事故，不得因竞态重复建事故。

#### Scenario: 同服务不同告警名合并
- **WHEN** 提交同一服务下两个不同告警名的 firing 告警，且两者开始时间相差不超过去重窗口
- **THEN** 两者关联同一事故，事故标题保持首次告警标题，告警记录为两条

#### Scenario: 超出时间窗的同服务告警新建事故
- **WHEN** 某服务已有开始于 5 分钟前的活动事故，去重窗口为 120 秒，随后收到该服务一条新的 firing 告警
- **THEN** 新建第二条事故，不把新告警并入旧事故

#### Scenario: 并发同服务告警只建一条事故
- **WHEN** 两个不同告警名、同一服务的 firing 告警并发提交
- **THEN** 仅创建一条事故，两条告警均关联该事故

### Requirement: 告警恢复处理
系统 SHALL 将状态为 resolved 的告警标记为恢复并记录恢复时间；同指纹的历史未恢复告警 MUST 一并标记为恢复；当事故下全部告警均已恢复时，MUST 将事故标记为已恢复并记录恢复时间，且 MUST NOT 将事故状态改为 `COMPLETED` 或 `FAILED`。

#### Scenario: 告警恢复
- **WHEN** 提交同指纹的 resolved 告警
- **THEN** 该告警记录状态为 resolved 并带恢复时间，同指纹的历史未恢复告警也一并标记为 resolved

#### Scenario: 全部告警恢复后事故标记恢复
- **WHEN** 某事故下唯一一条告警被提交 resolved
- **THEN** 该事故被标记为已恢复，恢复时间被记录，事故状态保持原值

### Requirement: 原始告警留存与查询
系统 SHALL 留存每条接收到的原始告警负载与接收时间，并支持按事故标识查询其告警列表；查询不存在事故的告警时 MUST 返回空列表而非错误。

#### Scenario: 按事故查询告警
- **WHEN** 按事故标识查询告警列表
- **THEN** 返回该事故下的告警记录，含来源、告警名、状态与接收时间

#### Scenario: 查询不存在事故的告警
- **WHEN** 按不存在的事故标识查询告警列表
- **THEN** 返回空列表，不返回错误

### Requirement: 告警时间归一化
系统 SHALL 将告警负载中带时区偏移的开始时间（如 Alertmanager 的 UTC `startsAt`）按服务器本地时区归一化后写入事故与告警记录；事故开始时间 MUST 表示本地时间，与取证样本目录名、样本事件窗口使用同一时间基准。

#### Scenario: UTC 告警时间转本地时间
- **WHEN** 收到 `startsAt` 为 `2026-12-22T00:57:07.488Z` 的 firing 告警且服务器时区为东八区
- **THEN** 新建事故的 `started_at` 为本地时间 `2026-12-22 08:57:07`，不保留 UTC 时刻

#### Scenario: 带本地偏移的时间保持本地时间
- **WHEN** 收到 `startsAt` 为 `2026-12-22T08:57:07+08:00` 的告警且服务器时区为东八区
- **THEN** 新建事故的 `started_at` 为 `2026-12-22 08:57:07`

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

### Requirement: 告警历史查询按事故过滤
系统 SHALL 在按事故上下文查询告警历史时，只返回该事故关联的告警记录；不同事故的告警 MUST NOT 出现在查询结果中，避免诊断证据引用其他事故的告警标识。

#### Scenario: 只返回当前事故的告警
- **WHEN** 事故 A 与事故 B 在同一时间窗内各有一条告警，按事故 A 的上下文查询告警历史
- **THEN** 结果只包含事故 A 的告警，不包含事故 B 的告警

### Requirement: 告警接入不自动落本地取证目录

系统 SHALL 在告警接入时（包括新建事故的首条 firing 告警、同指纹或同服务合并告警、resolved 告警）不触发远程取证：MUST NOT 通过 SSH/scp 执行 `capture_window.sh`，MUST NOT 向本地样本根目录写入或覆盖取证目录。在线诊断的证据 MUST 通过事故时间窗向已配置的 Prometheus/Loki/SSH 数据源查询获取；离线评测五件套文件（`metrics.csv`、`traces.json`、`docker_stats.csv`、`experiment.log`、`label.json`）保持独立，不在在线告警链路自动生成。

#### Scenario: 新事故 firing 告警不触发本地取证
- **WHEN** 收到一条新建事故的 firing 告警
- **THEN** 告警与事故正常入库，不执行任何 SSH/scp 命令，不写入本地样本目录

#### Scenario: 合并与恢复告警不触发本地取证
- **WHEN** 收到同指纹重复告警、同服务合并告警或 resolved 告警
- **THEN** 不执行远程取证命令，不写入本地样本目录

#### Scenario: 残留开启配置也不落盘
- **WHEN** 配置文件中仍保留 `capture.enabled=true`
- **THEN** 告警接入仍不执行远程取证、不写入本地样本目录

### Requirement: 告警事故轻量关联与事故组

系统 SHALL 在新的告警事故（非手动录入）创建后执行轻量关联：查找同一组织内、事故开始时间与当前事故相差不超过 300 秒、服务名不同、且与当前事故服务在受管静态拓扑上存在任一方向可达路径（正向或反向）的既有告警事故，组成或加入事故组。事故组 MUST 以组内最小事故标识生成组键 `GRP-<minIncidentId>`；若成员已属于其他事故组，系统 MUST 将该组既有成员一并纳入，不得拆分已有事故组。系统 MUST 为组选出唯一根因事故并回写全组成员的 `incident_group` 与 `parent_incident_id`：根因事故的 `parent_incident_id` 为 null，其余成员指向根因事故标识。根因选择 MUST 按确定性顺序：① 在组内拓扑上最下游（组内其他成员无该服务出发可达的）优先；② 非延迟类告警（标题不含 latency/p95/avg）优先；③ 更早开始的事故优先；④ 更小的事故标识优先。关联 MUST NOT 合并事故记录、MUST NOT 删除或迁移告警记录；手动事故与同服务事故 MUST NOT 参与关联；拓扑缺失或解析失败时 MUST 保持事故独立而不报错，且关联异常 MUST NOT 影响告警与事故入库。

#### Scenario: 上游症状事故挂到下游根因事故
- **WHEN** 已有 product-service 的资源类告警事故开始于 10:00:00，随后 gateway-service 的延迟类告警事故开始于 10:00:30，且拓扑存在 gateway → order → product 路径
- **THEN** 两条事故属于同一事故组 `GRP-<product 事故 id>`，product-service 事故为根因（`parent_incident_id=null`），gateway-service 事故 `parent_incident_id=product 事故 id`

#### Scenario: 新下游事故成为根因并重挂旧成员
- **WHEN** order-service 与 gateway-service 已在同组且 order 为根因，随后 product-service 在同一时间簇内新建事故且拓扑可达
- **THEN** 事故组重组，product-service 事故成为根因，原 order/gateway 事故的 `parent_incident_id` 更新为 product 事故 id

#### Scenario: 超出时间簇不关联
- **WHEN** 两服务在拓扑上可达，但事故开始时间相差 6 分钟（超过 300 秒）
- **THEN** 两条事故均不成组，`incident_group` 与 `parent_incident_id` 为 null

#### Scenario: 无有向路径不关联
- **WHEN** 两服务在同一时间簇内但拓扑上不存在任一方向的可达路径（例如 user-service 与 notify-service）
- **THEN** 两条事故不成组

#### Scenario: 手动事故与同服务事故不参与关联
- **WHEN** 当前事故来源为 manual，或时间簇内另一事故服务名与当前服务相同
- **THEN** 不建立事故组关系

#### Scenario: 资源类告警优先于延迟类告警
- **WHEN** 同一组内包含一个延迟类告警事故（标题含 p95）与一个资源类告警事故（标题不含 latency/p95/avg），且两者拓扑位置相同
- **THEN** 选择资源类告警事故为根因
