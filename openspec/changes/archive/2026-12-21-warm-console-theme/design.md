# Design

## Context

现有前端只有 `styles.css` 的 6 个颜色变量（`--bg`、`--panel`、`--line`、`--text`、`--muted`、`--cyan`）加一层 M2.5 的取证视图令牌，各页面仍大量内联 `rgba(56,189,248,...)`。`index.html` 硬写 `class="dark"` 并引入 `element-plus/theme-chalk/dark/css-vars.css`，因此当前只能暗色。

`IncidentsPage` 用 `el-table` 四列平铺；`IncidentsDetailPage` 用 `grid-template-columns: 1fr 1fr`，右栏从 Current Summary 一路排到原始告警，结论卡在长列中间。

## Goals / Non-Goals

**Goals:**
- 默认暖白，一键切暗色与四种强调色，刷新后保持。
- 所有颜色来自语义令牌；新增页面不再需要挑色号。
- 列表能在一屏内回答「积压多少、哪条最急、诊断到第几轮」。
- 详情按「是什么 / 为什么 / 有多确定 / 谁复核过」排序。

**Non-Goals:**
- 不改任何后端接口、数据模型与业务逻辑。
- 不做暗色以外的主题（如高对比度、跟随系统），不做自定义强调色取色器。
- 不改动连接器、通知、组织成员、拓扑维护等页面的布局，只让它们随令牌变色。
- 不引入第三方 UI 库或图标库，图标继续用内联 SVG。

## Decisions

- **主题落点用属性而非类名切换样式**：`document.documentElement` 上写 `data-theme="light|dark"` 与 `data-accent="terracotta|pine|ochre|plum"`，令牌选择器按属性命中；同时同步 `html.dark` 类，因为 Element Plus 的暗色 css-vars 以 `.dark` 为条件，这样不必重写一整套 EP 暗色变量。`color-scheme` 跟随主题，滚动条与表单控件原生样式才会一致。
- **首屏内联脚本**：`index.html` 里在 `<body>` 前读取 localStorage 并落属性，避免先渲染暖白再跳暗色的白闪；脚本异常时静默回落到暖白。
- **状态色分三级**：`--ok/--warn/--err` 用于图形（3px 级别条、圆点、SVG 描边），`-soft` 用于底、`-line` 用于描边、`-ink` 用于小字号文字。浅色下 `--err #a6332d` 直接做文字只有 4.0:1 左右，所以小标签用更深的 `-ink`；暗色下两者取值相同。
- **强调色双值**：`--accent` 给大面积（按钮底、进度点），`--accent-ink` 给小字号文字。浅色 `#a3422b` 在白底上 5.5:1、在 `accent-soft` 底上 4.9:1；暗色改 `#e08363`。
- **列表不用表格**：`el-table` 的列宽与行高由组件决定，放不下 3px 级别条与进度点。改为语义化行结构（`role="button"`、`tabindex="0"`、回车/空格可进入详情），保留「状态分组」这一后端既有分组口径。
- **保留既有可测文案**：分组标题仍输出「待诊断 NEW」这种「中文 + 状态码」形式，手动录入、查询、重置等按钮文案不变，避免让既有测试为了视觉改版而改写断言。
- **详情页两栏比例 1.35 : 1**：左栏容纳拓扑 SVG（需要更宽），右栏放结论与时间线；`max-width: 1100px` 以下叠成单列。

## Risks / Trade-offs

- **`color-mix()` 依赖**：令牌里用 `color-mix(in srgb, ...)` 派生 soft/line，需要 Chromium 111+。目标环境是本地 Edge/Chrome，可接受；若不支持则派生色失效但基础色仍可用。
- **Element Plus 覆盖面**：只覆盖常用变量，若某组件仍偏蓝，需要在 styles.css 补该组件的局部规则；本次用浏览器核对主要页面。
- **主题与截图**：论文/答辩截图默认暖白；若截图时切过暗色，localStorage 会让下次打开仍是暗色，需要提供「重置为暖白」的入口（顶栏段控点回暖白即可）。
- **测试不覆盖视觉**：单元测试断言结构与文案，颜色与对比度用渲染后的计算样式单独核对，不写进 CI。
