# Design

## Context

M2 交付后系统的真实状态是：**能连数据源，但没有任何一次诊断发生过**。

- `agentops.incident` / `alert` / `diagnosis_task` 三张表实测 **0 行**。
- 前端 `IncidentsDetailPage.vue` 的 AI 调查进度区写的是"诊断引擎接入将在 M3 完成"，报告区只有一行占位文案。
- 旧原型 `ops-console/frontend/src/` 里有 9 个成型面板（TopologyPanel / FunnelPanel / ComparePanel / EvidenceLedger / ReportPanel / AgentTracePanel / ControlPanel / IncidentList / TopBar）与 16KB 样式表，但它们绑的是 **H2 内存库 + `mock.js` 硬编码**（`TOPOLOGY_EDGES`、`DEMO_REPORT_97`、`DEMO_ALERTS_97`、`DEMO_TRACE`），且是**单页三栏**布局，与 Aurora 规格第 11 节的**多页面**结构冲突。

可复用的真实资产：

| 资产 | 位置 | 内容 |
| --- | --- | --- |
| 真实诊断报告 | `server-data-live/incident_20261216_132117/out_console_34/run_1.json` | verdict=likely / confidence=moderate / root=product-service / fault=cpu / **8 条证据** / **5 条排除项** / **4 条未获取项** / explanation 1051 字 |
| 三轮一致性 | 同目录 `summary.json` | runs=3, runs_consistent=true, model=deepseek-chat, cost=0.032433 元, context=10137 字符 |
| 真实告警簇 | 旧原型 `mock.js` 的 `DEMO_ALERTS_97`（原取自真实 `/api/alerts`） | 4 条 http_p95 告警：gateway 381.68 / product 350.22 / payment 299.89 / order 400.56，阈值 200，均在 13:21 同窗口 |
| 真实调用链 | `server-data-live/incident_20261216_132117/traces.json` | 576 条 trace / 4030 业务 span，5 条服务依赖边 |

## Goals / Non-Goals

**Goals:**

- 报告、步骤、证据具备与规格 6.6/6.7 一致的落库结构与按事故查询接口，M3 写入时无需再改表。
- 事故详情页能展示**真实**的取证结果：服务拓扑、告警漏斗、证据账本、报告结论。
- 调用链从 Mock 骨架升级为从 traces.json 真实重建。
- 种子数据可一键重放，事故列表与详情页开箱即有内容。

**Non-Goals:**

- 不做 Agent 工具调用循环、LLM 客户端、上下文构建——那是 M3。
- 不做 RCA 时间线独立页、报告独立页、人工复核面板——那是 M4。
- 不做规则基线 vs LLM 对比——那是 M5。
- 不产生任何大模型调用费用（种子数据全部来自已有的真实历史产物）。
- 不把旧原型的**单页三栏**布局整体搬过来；只迁面板能力与视觉语言，页面结构仍按规格第 11 节的多页面形态。

## Decisions

- **三张表按规格 6.6/6.7 建，不自创结构**。理由：规格已明确定义字段，M3/M4 直接依赖；自创结构会在 M3 推翻重做。`diagnosis_step` 规格未单列，其字段按 Aurora 步骤时间线（原型 06/07）推导：round / title / tool / summary / evidence_refs / created_at。
- **`evidence.supports` 用 `support` / `rule_out` 二值**，排除项与未获取项不混进 evidence 表，而是分别进 `diagnosis_report.ruled_out_json` 与 `not_obtained_json`（规格 6.7 已如此定义）。理由：证据表只放"支持结论的正面证据"，排除项是"查过但排除"，两者语义不同，混在一起会让证据计数失真。
- **拓扑与漏斗放后端，不用前端算**。理由：旧原型的 `buildFunnel` 与拓扑常量写在前端 `mock.js` 里，数据一换就失效；后端算才能被 Agent（M3 的 `get_trace` 工具）与前端共用同一份口径。拓扑边从 traces.json 真实重建，不硬编码。
- **漏斗判据沿用旧原型的口径**：同簇告警（事件窗口 ±5 分钟）→ 调用链上位于根因服务的**直接下游**判为次生剥离 → 根因服务的告警合并计为 1 个候选 → 其余待核查；**数量守恒**（原始 = 剥离 + 候选 + 待核查）。理由：这是已验证过的口径，且与"根因下游受害"这一领域常识一致。**但剥离依据是拓扑而非调用链实时数据**——M2.5 的拓扑来自 traces.json 重建的真实调用链，可信。
- **种子数据导入做成幂等 SQL 脚本**（`infra/db/seed/`），不是 Java 启动时插入。理由：种子是演示基线，不是业务数据；启动时插入会让每个开发者的库都有演示事故，污染真实测试。脚本带 `INSERT ... ON DUPLICATE KEY` 语义，可重复执行。
- **种子数据明确标注来源**：`diagnosis_report.model` 写 `deepseek-chat`，`method` 写 `agent`，并保留 `cost`、`duration_ms`；前端报告卡展示"来自 2026-12-16 真实诊断"而非伪装成实时诊断。理由：诚实性是这个项目的硬约束，演示数据必须可辨识。
- **调用链适配器真实化**：`TraceConnectorAdapter` 读 `<samplesRoot>/<incident_sample>/traces.json`，输出服务边（from/to/调用次数/总耗时）与节点（服务名/健康状态）。事故的样本目录按 `incident` 的 `started_at` 与样本目录名时间戳匹配，容差 2 分钟（沿用旧 `SampleResolver` 的口径）。
- **前端详情页三栏但保持多页面架构**：详情页内部采用左（中列内容）/右两栏的**页内**布局，拓扑与漏斗在左，报告与证据在右；不引入单页工作台，也不改路由结构。理由：规格 11.2 描述详情页为"顶部事故头 + 左侧摘要区 + 右侧 AI 思考/进度面板"，M2.5 在其上补充取证内容，与规格一致而非对抗。
- **视觉迁移而非代码搬运**：旧原型的 CSS 变量与面板样式提炼为新前端 `styles.css` 的 design token（暗色、`--panel`/`--line`/`--cyan`、等宽字体、面板头图标），组件用 Element Plus 惯用法重写。理由：旧原型是原生 JS + 16KB 手写 CSS，与新工程的 Element Plus + Pinia 风格不一致；直接搬运会带来两套设计系统。
- **规则基线对比面板暂不迁**。理由：它依赖规则基线能力与评测口径，属 M5；M2.5 迁了也拿不到真实数据。

## Risks / Trade-offs

- [种子数据是历史产物，不是本次实时诊断] → 报告卡明确标注来源与时间；`method=agent`、`model=deepseek-chat`、`cost` 均落库可查；不做任何"刚刚诊断完"的暗示。
- [告警簇来自旧原型的 `mock.js`，其原始出处是真实 `/api/alerts`] → 导入脚本以真实告警字段（服务、指标名、数值、阈值、接收时间）落库；这批数据真实，只是当时未存进新库。
- [拓扑依赖 traces.json，样本目录随时间轮转可能丢失] → 拓扑接口在样本缺失时返回明确错误而非空拓扑；种子脚本同时把该样本的 traces.json 复制进 `infra/db/seed/` 保证可复现。
- [M3 写入报告时可能与 M2.5 的表结构冲突] → 表结构严格对齐规格 6.6/6.7，M3 只写入不改表。
- [详情页信息密度上升可能拥挤] → 拓扑与漏斗用折叠面板，证据账本用可展开条目，1280 宽必须无横向溢出。

## Migration Plan

1. `infra/db/init.sql` 增加三张表（幂等）→ 执行脚本建表。
2. `infra/db/seed/` 放入真实产物 JSON + 幂等导入脚本 → 执行后事故列表出现 4 条事故（1 起多服务事件 + 3 起下游事故）。
3. 控制台启动 → 详情页可查到报告、步骤、证据、拓扑、漏斗。
4. 前端详情页重写 → 浏览器实测。
5. 回滚：删除三张表与新增接口即可；连接器与事故域数据不受影响。
