# Design

## Context

- 连接器数据来自 `GET /api/connectors`（`name/category/provider/status/adapterType/capabilities/configSchema`）。
- 路由数据来自 `GET /api/connectors/routes`：`routes: Record<capability, adapterType|auto>`、`available: Record<capability, adapterType[]>`。
- 现有测试依赖：空态 `.el-empty` + “暂无连接器”、路由卡片文案“数据源路由切换”、切换后 `ElMessage` “已将日志检索切换为 <type>”、配置弹窗 schema 表单与 JSON 回退。

## Goals / Non-Goals

**Goals:**
- 能力矩阵置顶，直接回答“当前每个能力用什么源、哪些可选、是否真实与就绪”；
- 目录按用户域分类 + 搜索 + 状态分区，统一卡片高度与操作区；
- 不改后端契约，不破坏既有空态/表单/连接/查询/路由功能。

**Non-Goals:**
- 不在本变更做切换前连通性预检、试查对比或切换失败回滚（留待 Phase 3b）；
- 不修改后端 `category` 枚举与路由接口形状；
- 不引入第三方 UI 库。

## Decisions

### 1. 前端领域映射（不改后端枚举）

按适配器能力/类型把连接器映射到 7 个用户域：
- 指标监控：`metrics.query` / `prometheus`
- 日志：`logs.search` / category Log（loki/logfile/ssh-log）
- 调用链与运行状态：`trace.query`、`service.state` / log-trace/docker-state 等
- 告警：category Incident / pagerduty
- 发布与代码：`deploy.history` / category Code（docker-deploy/github 等）
- 通知：category Communication / feishu
- 编排：category Orchestration / orchestrator
未知连接器回退到按 category 归类，仍保证每张卡片只出现一次。

### 2. 路由能力矩阵置顶

- 卡片标题保留“数据源路由切换”，下方为每个能力的行：能力中文名 + capability 代码、当前路由 select、当前源状态标签。
- 选项展示 `中文名 (adapterType)`，保留 raw adapterType 文本；`auto` 选项保留。
- 状态标签：模拟源（已知 Mock/Mock 状态）、可用（connected 真实源）、未连接（存在但未连接）、未接入（无对应内置连接器）、自动（auto）。
- 仅在路由可加载/有错误/加载中时渲染；异常形状静默不渲染逻辑保持不变。

### 3. 目录与卡片

- 工具栏：搜索框（名称/提供方/适配器/描述/能力中文名）+ 领域筛选 chips（全部 + 有连接器的领域，带数量）。
- 状态分区：“已连接”与“待接入”（未连接 + Mock），按原始顺序渲染；空列表保留原空态；“有连接器但筛选无结果”显示“没有匹配的连接器”与清除筛选按钮。
- 卡片：领域标签、名称、类别标签、状态徽章、提供方 + 适配器类型、描述、中文能力标签（未知 code 原样展示）、探测失败提示、连接/断开/配置按钮；统一卡片高度与底部操作区。

## Risks / Trade-offs

- 状态分区会改变卡片 DOM 顺序，需要同步调整依赖索引的旧测试（改为按卡片文本定位）；
- 前端领域映射与后端 category 存在两套分类，后续若后端支持 domain 字段可统一；
- 路由源状态基于当前连接器列表推断，未单独探测；真正的连通性预检留待 Phase 3b。

## Acceptance Criteria

- [ ] 路由能力矩阵位于连接器目录上方，展示能力、当前路由、可选源、真实/模拟与就绪状态；
- [ ] 目录支持按领域筛选与关键字搜索，并按“已连接/待接入”分区；
- [ ] 卡片展示领域、中文能力标签与状态，保留连接/断开/配置操作；
- [ ] 空态“暂无连接器”、schema 表单、JSON 回退、路由切换与查询预演回归通过；
- [ ] 前端 typecheck/test/build 与全量门禁通过。
