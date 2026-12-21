# workspace-onboarding Specification

## Purpose
定义工作空间首次接入引导：按当前组织只读计算连接器与拓扑就绪状态，并在前端提供「开始使用」引导页与连接器空状态引导入口，帮助新用户完成从接入数据源到开始诊断的初始化流程。

## Requirements

### Requirement: 首次引导状态
系统 SHALL 提供 `GET /api/onboarding` 按当前登录组织返回首次引导状态，包含连接器是否就绪（至少一个真实连接器为已连接）、连接器计数与提示、拓扑是否就绪（存在包含节点的最新版本；非默认组织的种子拓扑不算就绪）、拓扑计数、来源与提示，以及总体是否完成。该接口 MUST 只读、不触发拓扑种子初始化，且 MUST NOT 返回任何连接器配置值。

#### Scenario: 新组织未完成引导
- **WHEN** 当前组织没有已连接的真实连接器，且拓扑只有实验床种子版本
- **THEN** 返回 `connectors.ready=false`、`topology.ready=false`、`completed=false` 与可读提示

#### Scenario: 默认组织完成引导
- **WHEN** 默认组织至少有已连接真实连接器且拓扑种子版本存在节点
- **THEN** 返回 `connectors.ready=true`、`topology.ready=true`、`completed=true`

### Requirement: 首次引导页与连接器空状态引导
系统 SHALL 提供「开始使用」首次引导页，展示连接器与拓扑两步的就绪状态、提示和前往配置/拓扑的入口，并在总体完成时展示完成状态；连接器页在组织没有连接器时 MUST 展示空状态说明与「查看接入引导」入口，同时保留「暂无连接器」提示与刷新能力。

#### Scenario: 新用户从空状态进入引导
- **WHEN** 组织连接器列表为空，用户在连接器页点击「查看接入引导」
- **THEN** 导航到首次引导页并展示连接器与拓扑步骤状态

#### Scenario: 引导页加载失败可重试
- **WHEN** 首次引导状态接口返回错误
- **THEN** 页面展示可读错误与重试操作
