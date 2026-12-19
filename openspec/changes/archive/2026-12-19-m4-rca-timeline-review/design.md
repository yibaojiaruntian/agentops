# Design

## Context

M2.5 交付了报告、步骤、证据的只读接口与取证面板；M3 交付了实时诊断链路与工具网关。M4 要在既有接口上补齐「时间线回放 + 报告增强 + 人工复核 + 联动」，并把 M3 遗留的 3 个 Python 本地 mock 工具收进 Java 工具网关。

**已发布规格的约束**：

- `agent-tool-loop` 规定「未接真实数据源的工具 MUST 返回 Mock 结构并显式标注 `mock: true`」——收进网关后这条约束不变，只是标注的产生位置从 Python 移到 Java 适配器。
- `datasource-query` 规定查询结果 MUST 标注来源与是否 Mock。
- `diagnosis-artifacts` 规定步骤含轮次/标题/工具/摘要/证据引用；本 change 追加 `origin`。
- `incident` 表在 M1 建表时已有 `review_status/review_note/reviewer/reviewed_at` 四列，无须迁移。

## Goals / Non-Goals

**Goals:**
- 5 个工具全部经 `POST /api/agent/tools/{tool}` 网关执行，共用同一返回信封。
- 事故详情页可逐步回放调查步骤（含命令块与证据引用），点击证据引用可定位到证据账本。
- 报告展示 Incident Summary / Root Cause / Suggested Next Steps，术语安全高亮。
- 人工复核可提交、落库、回显，独立于诊断报告展示；非法输入有明确错误。
- 前端空态、加载态、异常态齐全，无横向溢出。

**Non-Goals:**
- 不接入真实的服务状态采集、调用链实时源与部署历史（git/配置）；三类保持骨架适配器并标注 `mock: true`。
- 不新增数据库表或迁移脚本。
- 不做报告编辑与多轮追问（属后续迭代）。
- 不改工具网关路径与内部回调鉴权方式。

## Decisions

- **复核状态用 `incident.review_*` 既有四列，不新建 review 表。** 复核是「事故级的一次人工判定」，与诊断报告一一对应当前最新报告；建表只会多一次 join 与迁移。结论值定为 `accepted`（采纳）/ `deviated`（有偏差），默认 `pending`；提交时校验存在最新报告（无报告无复核对象）。
- **`deviated` 必须附备注。** 「有偏差」是结论性否定，没有备注无法用于后续分析；`accepted` 备注可选。复核人缺省为 `console`，允许请求体携带。
- **新增 `POST /api/incidents/{id}/review`，返回 `{incident: IncidentView}`。** 与既有 `PATCH /api/incidents/{id}/status`、`/summary` 的返回形态一致，前端可直接刷新详情。
- **步骤接口追加 `origin` 字段。** `diagnosis_step.origin` 已存在（`agent` / `reconstructed`），时间线需要区分「实时工具调用」与「由历史报告还原」，不混淆口径。
- **时间线回放用前端本地状态实现。** 步骤接口一次返回全部步骤，回放只是可见条数控制（`visibleCount`），不新增回放接口；这样历史样本与新诊断走同一套渲染。
- **术语高亮不使用 `v-html`。** 继续沿用 ReportCard 现有的分段渲染思路，抽取 `highlightTerms(text, terms)` 返回段数组，支持根因服务名与故障类型中文名，避免注入风险。
- **证据联动用 `highlightId` 单向下推。** 详情页持有 `activeEvidenceId`，StepsTimeline / ReportCard 点击证据引用 emit 后更新，EvidenceLedger 收到 prop 高亮并 `scrollIntoView`。
- **三个工具收进网关需要扩展 `Query`：请求加 `traceId`，结果加 `deployments`。** `traceId` 是 `get_trace` 的合法入参，不能静默丢弃；部署历史在现有结果字段里没有载体，新增 `List<Deployment>` 并保持既有工厂方法兼容。
- **三类骨架适配器仍在 Java 侧返回 `mock: true` 结构，而不是在 Python 侧兜底。** 这样「工具执行在 Java」无例外；将来接入真实源时只替换适配器，Python 与提示词零改动。
- **网关未知能力/未知工具仍抛错。** 保持 M3 行为：`AgentToolController` 对未知工具返回业务错误，Python 工具层捕获为可读错误文本，不中断循环。

## Risks / Trade-offs

- **`QueryResult` 增字段会改到多个构造点与测试** → 用静态工厂方法集中构造，逐处编译验证。
- **前端测试依赖 fetch mock，新增 `/steps` 请求会打破旧 mock 的分派逻辑** → 更新详情页测试的 mockFetch 增加 `/steps` 分支，并补新组件测试。
- **骨架适配器注册进注册表后「连接器」页面多出两张卡片** → 内置清单同步新增两条 `status=mock` 定义，与 M2「Mock 源明确标注」一致；更新受影响的断言。
