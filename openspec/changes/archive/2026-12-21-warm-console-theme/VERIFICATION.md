# warm-console-theme 验证记录（2026-12-21）

## 一、实现内容

### 令牌层（`apps/frontend/src/styles.css`，571 → 约 700 行）

- 默认暖白：`--bg #faf8f4`、`--bg-soft #f4f0ea`、`--panel #ffffff`、`--panel-2 #f7f2ec`；描边 `--line #e7e0d6` / `--line-2 #d5cabd` / `--line-3 #b9ab9c`；文字 `--text #2a231d` / `--text-2 #574d44` / `--text-3 #6a6055`。
- 强调色 4 档：赤陶 `#a3422b`（默认）、松绿 `#2f6b4f`、赭石 `#8a5a12`、梅紫 `#8a3f5c`；每档带 `--accent-dark` 与 `--accent-ink`。
- 状态色分三级：`--ok/--warn/--err` 用于图形，`-soft` 垫底，`-line` 描边，`-ink` 小字号文字。
- 暗色主题由 `[data-theme="dark"]` 覆盖同一批令牌（`--bg #14110f`、`--panel #1f1a17`、`--text #f2ede7`、强调色 `#e08363`），组件样式一行不改。
- 中性薄涂 `--tint / --tint-2 / --tint-3` 替换原来的 `rgba(255,255,255,...)` 悬停底，两套主题各自取值。

### Element Plus 覆盖

- 用 `:root:root:root` 抬高特异性：EP 的暗色变量挂在 `html.dark`（0,1,1），写在 `:root`（0,1,0）会被压掉，这是暗色下主色又变回 EP 默认蓝的根因。
- 补齐 EP 构建期固化的色阶：`--el-color-primary/success/warning/danger/info` 的 light-3/5/7/8/9 与 dark-2 全部按令牌手工给出，两套主题各一套。
- 按钮按形态分三类覆盖（实心 / plain / link-text）：EP 把颜色直接写在按钮类上、继承不到 `:root` 变量；`plain` 的文字色被 EP 自带规则占据，需要显式 `color` 覆盖。
- 实心标签 `--el-tag-text-color` 改为面板色：浅色状态底上用 EP 默认白字只有 2~3:1。

### 主题切换

- 新增 `stores/theme.ts`：`theme`（light/dark）× `accent`（terracotta/pine/ochre/plum），`setTheme` / `setAccent` / `toggleTheme` / `reset` / `init`；写 `data-theme`、`data-accent`、`html.dark`、`color-scheme`，并持久化到 localStorage。
- `index.html` 在 `<head>` 内联首屏脚本，先读 localStorage 落属性，避免先渲染暖白再跳暗色；异常静默回落暖白。
- `App.vue` 顶栏：暖白/暗色段控 + 4 个强调色色点，带 `aria-pressed`；≤1100px 隐藏用户名与缩窄组织选择器。

### 事故列表（`pages/IncidentsPage.vue`）

- 统计带 `[data-testid=queue-stats]`：待诊断（NEW+TRIAGED）/ 诊断中 / 已完成 / 今日新增（按 `startedAt` 与本地当天比较）/ 事故总数，全部由既有分组派生，不新增请求。
- 过滤：状态改分段控件（全部/待诊断/诊断中/已完成），服务名改原生搜索框，保留查询与重置；参数拼接口径不变（`status` / `service`）。
- 行卡：`<button>` 承载，左边缘 3px 级别条（high/med/low）、级别文字、标题、服务/来源/开始时间、状态胶囊；`INVESTIGATING` 行额外显示 5 点轮次进度。
- 分组标题保持「中文 + 状态码」（如 `待诊断 NEW`），与后端分组口径和既有断言一致。
- 键盘可达：行卡本身是 button，回车/空格触发进入详情；错误提示改为 `role="alert"` 的令牌化横幅并带重试。

### 事故详情（`pages/IncidentsDetailPage.vue`）

- 头部卡 `[data-testid=incident-head]`：等级/状态/来源胶囊 + 标题 + 影响服务、开始时间、恢复时间 + 开始诊断/返回列表。
- 两栏 `1.35fr : 1fr`：左栏服务拓扑 → 告警漏斗 → 证据账本；右栏当前摘要 → 诊断结论 → 调查步骤 → 人工复核 → 原始告警。≤1100px 叠为单列。
- 诊断入口状态机与 3 秒静默轮询逻辑原样保留（NEW/TRIAGED 可提交、INVESTIGATING 禁用并轮询、终态不提供入口）。
- 报告卡与证据账本的联动高亮、复核提交回调保持不变。

### 一致性清理

- 登录页：删掉两层 `blur(90px)` 光斑、渐变标题、渐变主按钮与网格背景，改细描边卡片；文案从「让每一次故障有据可查」改为「把一次故障的排查留成可复查的记录」，能力项写成具体动作。
- 加入页 `JoinPage.vue`：整段暗色渐变样式重写为令牌；引导页步骤号白字改 `--on-accent`；拓扑页同步卡片底改 `--tint`；连接器页 provider 名与成员页虚线框改 `--accent-ink` / `--accent-line`。
- 拓扑面板 `TopologyPanel.vue`：SVG 节点/边/箭头/图例颜色全部改令牌（`var(--err)`、`var(--warn-soft)` 等），浅色下不再出现深色描边配深底的糊字。
- 全仓 `grep` 确认 `38bdf8 / 818cf8 / 0b1220 / 101b2b / 16243a / 0e1a2c` 在 `apps/frontend/src` 下已无残留。

## 二、验证结果

### 门禁

- `openspec validate --all --strict`：**18 passed / 0 failed**（新增 `console-ui` 规格）。
- `npm run typecheck`：通过。
- `npm run test`：**18 files / 147 tests 全过**（新增 `tests/theme.test.ts` 10 个；列表页新增统计带/级别条/进度点/键盘进入 4 个；详情页新增头部卡与两栏结构 2 个；另有 3 个既有断言随结构变化同步更新）。
- `npm run build`：通过（`built in 12.66s`）。

### 浏览器实测（Vite 5173 + 控制台 8088 + 本地 MySQL，无头 Edge + CDP）

- 默认暖白：`data-theme=light`、`data-accent=terracotta`、无 `dark` 类、`color-scheme=light`；`body` 背景实测 `rgb(250, 248, 244)`、前景 `rgb(42, 35, 29)`；主按钮底色 `rgb(163, 66, 43)`。
- 事故列表数据：6 条事故，统计带 `待诊断 5 / 诊断中 0 / 已完成 1 / 今日新增 0 / 事故总数 6`，与分组 `待诊断 NEW 5`、`已完成 COMPLETED 1` 一致。
- 切暗色：`data-theme=dark`、`dark` 类、`color-scheme=dark`；`body` 背景 `rgb(20, 17, 15)`、主按钮 `rgb(224, 131, 99)`。
- **刷新保持**：切暗色后 `Page.reload`，仍是 `dark`，未出现白闪（首屏脚本先落属性）。
- 切强调色：点第二个色点后 `data-accent=pine`，主按钮底色 `rgb(127, 189, 151)`；状态色不变。
- 详情页：`[data-testid=incident-head]` 存在且含等级/状态/来源/服务/时间；`.detail-grid > .col` 恰好 2 个；右栏文本中「当前摘要」出现在「诊断结论」之前；1024px 宽下 `scrollWidth === innerWidth`，无横向溢出。
- **逐页对比度审计**（暖白 × 暗色 × 7 个页面，每页遍历 `#app` 下所有可见文本节点，逐层合成真实背景后算 WCAG 对比度）：**全部 0 处低于 4.5:1**，所有页面无横向溢出，控制台无 error 与未捕获异常。
  - 审计脚本：`frontend-review/tools/audit-pages.mjs`（同目录 `theme-verify.mjs` 覆盖登录/列表/详情与切换流程）。
  - 过程中真实抓出并修掉的问题：① 暗色下 EP 主色回到默认蓝（特异性被 `html.dark` 压掉）；② EP 色阶不跟随 `--el-color-primary`（构建期固化）；③ EP 实心按钮白字压在浅色状态底上（2~3:1）；④ `plain` 按钮文字用了 EP 的 light-5（2:1）；⑤ `link/text` 按钮被实心规则误伤成白字白底（1:1）；⑥ 拓扑页同步卡片残留深蓝底；⑦ 引导页步骤号白字压在浅色强调底上。

### 未覆盖 / 已知限制

- 主题与强调色只做 `light` / `dark` 两档，没有「跟随系统」；强调色是固定的 4 档，不是取色器。
- 视觉验证是脚本化的计算样式审计，不是人工目测评分；截图存在 `frontend-review/screenshots-theme/`。
- `color-mix()` 派生的 `-soft` / `-line` 需要 Chromium 111+；目标环境为本地 Edge/Chrome，已实测生效。
- 本轮不涉及后端改动，未调用真实 LLM，费用 0 元。
