# service-topology Specification

## Purpose
定义受管服务拓扑的持久化版本快照、节点与依赖边维护、服务器部署发现同步、查询与回滚接口以及前端服务拓扑管理页契约，使事故拓扑与告警漏斗脱离样本时间窗依赖。

## ADDED Requirements

### Requirement: 受管拓扑版本与人工维护
系统 SHALL 将服务拓扑持久化为不可变版本，每个版本 MUST 包含 `versionNo`、`effectiveFrom`、`source`（`seed` / `manual` / `deploy_sync` / `rollback`）、可选 `note`、服务节点与依赖边。节点 MUST 包含 `serviceName`、可选 `displayName`、`kind`（`business` / `middleware` / `external`）、`source`（`seed` / `manual` / `discovered`）、`locked`、`active`；边 MUST 包含 `fromService`、`toService`、`source`（`seed` / `manual` / `trace`）、`locked`。用户保存人工编辑时 MUST 校验服务名合法且唯一、至少一个节点、边端点存在于节点集合、禁止自环与重复边，并生成新版本；系统 MUST 在没有任何版本时初始化实验床 6 个业务服务与已知依赖边的种子版本。按事故查询时 MUST 取 `effectiveFrom <= incident.startedAt` 的最新版本，若事故早于全部版本则取最早版本；回滚 MUST 复制目标版本内容生成新版本。

#### Scenario: 首次启动初始化种子拓扑
- **WHEN** 系统中不存在任何拓扑版本且执行初始化
- **THEN** 写入版本 1（source=seed），包含 gateway/user/product/order/payment/notify 六个业务节点与已知依赖边

#### Scenario: 人工保存生成新版本
- **WHEN** 用户提交合法的节点与边草稿并保存
- **THEN** 系统生成版本号递增、source=manual、effectiveFrom 为当前时间的新版本，旧版本保持不变

#### Scenario: 非法拓扑被拒绝
- **WHEN** 提交空节点、重复服务名、未知端点的边、自环或重复边
- **THEN** 返回 40001 参数错误，不生成新版本

#### Scenario: 按事故时间选择版本
- **WHEN** 查询某事故的拓扑且存在多个生效版本
- **THEN** 选择 effectiveFrom 不晚于事故 startedAt 的最新版本；事故早于所有版本时选择最早版本

#### Scenario: 回滚历史版本
- **WHEN** 对历史版本执行回滚
- **THEN** 系统复制该版本节点与边生成新的 rollback 版本，并将当前拓扑切换到新版本

### Requirement: 服务器部署发现与同步
控制面 SHALL 通过可配置的只读 SSH 命令发现服务器上运行的容器作为服务清单，过滤配置的中间件名称后与最新拓扑版本合并：新发现服务 MUST 作为 `source=discovered`、`active=true`、`locked=false` 的节点加入；已有 `source` 非 `manual` 且未锁定的节点若不在本次发现列表中 MUST 标记 `active=false`；`source=manual` 或 `locked=true` 的节点 MUST NOT 被自动下线；已有依赖边 MUST 保留。只有结构发生变化时才生成 `source=deploy_sync` 新版本；无变化时仅更新同步状态。系统 SHALL 支持每 60 秒定时轮询与手动同步，并记录最近一次同步的尝试时间、成功时间、状态与消息；同步失败 MUST NOT 影响控制台其他功能，手动同步失败 MUST 返回可读错误。

#### Scenario: 发现新服务自动加入
- **WHEN** 服务器发现列表包含当前拓扑中不存在的服务
- **THEN** 系统生成新版本并新增 active 的 discovered 节点

#### Scenario: 服务下线标记 inactive
- **WHEN** 非手动且未锁定的节点连续不再出现在服务器发现列表
- **THEN** 同步将其标记 active=false，并保留历史版本与边

#### Scenario: 手动或锁定节点不被自动下线
- **WHEN** 手动节点或 locked 节点不在服务器发现列表
- **THEN** 同步保持其 active 状态不变

#### Scenario: 部署无变化不生成新版本
- **WHEN** 本次发现的节点集合与 active 状态与最新版本一致
- **THEN** 不生成新拓扑版本，仅更新同步时间为成功

#### Scenario: 同步失败记录状态
- **WHEN** SSH 发现命令超时、退出码非 0 或配置停用
- **THEN** 记录 last_status=failed 与可读消息，保留现有拓扑版本，不中断其他服务

### Requirement: 拓扑管理接口与前端页面
系统 SHALL 提供 `GET /api/topology/current`、`PUT /api/topology/current`、`GET /api/topology/versions`、`POST /api/topology/sync`、`POST /api/topology/versions/{id}/rollback` 接口，并通过统一信封返回；前端 MUST 提供「服务拓扑」管理页，展示当前版本与同步状态，支持节点/边增删改、保存新版本、触发服务器部署同步、查看历史版本与回滚，并覆盖加载态、错误态与空态。

#### Scenario: 查询当前拓扑与同步状态
- **WHEN** 调用 GET /api/topology/current
- **THEN** 返回当前版本（含节点与边）及最近一次同步状态

#### Scenario: 前端编辑并保存
- **WHEN** 用户在服务拓扑页新增/删除节点或边并点击保存
- **THEN** 前端调用 PUT /api/topology/current，成功后刷新当前版本与历史列表

#### Scenario: 前端同步与回滚
- **WHEN** 用户点击同步服务器部署或恢复历史版本
- **THEN** 前端分别调用 POST /api/topology/sync 或 rollback 接口，并展示结果与刷新拓扑

### Requirement: 事故拓扑与漏斗使用受管拓扑
事故拓扑查询 MUST 以受管拓扑版本为来源，仅输出 active 节点及两端均 active 的边，并叠加根因 / 直接下游受影响 / 告警线索 / 健康状态；样本调用链不再作为拓扑可用性的先决条件。告警漏斗的下游剥离 MUST 使用事故生效版本中根因服务的直接下游边。

#### Scenario: 无样本时仍可展示拓扑
- **WHEN** 事故没有匹配的 traces.json 样本但系统存在受管拓扑版本
- **THEN** 事故拓扑返回 available=true、节点与依赖边，并携带版本号/来源/生效时间

#### Scenario: 拓扑叠加根因与下游
- **WHEN** 事故有诊断报告且根因服务在受管拓扑中
- **THEN** 根因节点标为 root，其直接下游标为 affected，有告警的节点标为 suspect，其余 active 节点标为 healthy

#### Scenario: 漏斗基于受管拓扑剥离下游
- **WHEN** 根因的直接下游服务在事故同簇告警中出现
- **THEN** 该告警按受管拓扑边被判为次生剥离
