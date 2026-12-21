# Proposal

## Why

前端从 M2.5 起沿用一套「深蓝三层底 + 青色主色 + 模糊光斑 + 渐变文字」的视觉语言，在答辩投影下整体偏暗、层次靠亮度差维持，且颜色散落在各页面的内联 rgba 里，新增页面只能照抄色号。视觉重构原型（`frontend-review/prototype-redesign/agentops-redesign.html`）已验证另一套方案：暖白中性底 + 单一强调色 + 细描边，并把全部颜色收敛为语义令牌，同一套令牌可切暗色。

本次把该方案落到真实前端，并顺带解决两个具体问题：

1. 事故列表是一张四列纯表格，队列积压、严重程度与诊断进度都要逐行读文字才看得出来；
2. 事故详情把拓扑、漏斗、报告、证据、步骤、复核平铺在同一列，结论与证据没有阅读顺序。

## What Changes

- **令牌层**：`styles.css` 重写设计令牌，默认暖白（`--bg #faf8f4`、`--panel #ffffff`、`--text #2a231d`），暗色由 `[data-theme="dark"]` 覆盖同一批令牌；强调色默认赤陶 `#a3422b`，另给松绿/赭石/梅紫三档；状态色（ok/warn/err）各自派生 soft/line/ink 三级。
- **Element Plus 主题**：覆盖 `--el-color-primary` 五档、`--el-bg-color`、`--el-text-color-*`、`--el-border-color-*`、`--el-fill-color-*`，使表格、输入框、按钮、对话框跟随令牌，不再各页手写色号。
- **主题切换**：新增 `stores/theme.ts`（`light|dark` × 4 种强调色，localStorage 持久化，写 `data-theme`/`data-accent` 与 `html.dark`），首屏内联脚本先落属性避免刷新闪烁；顶栏提供「暖白/暗色」段控与强调色色点。
- **事故列表**：改为「统计带 + 状态分组 + 行卡」——顶部细线统计带给出待诊断/诊断中/已完成/今日新增/平均耗时；每行左边缘 3px 严重级别条、标题、服务与来源等元信息、状态胶囊；`INVESTIGATING` 行显示 5 点轮次进度。过滤区改为分段控件 + 搜索框，保留查询/重置按钮。
- **事故详情**：改为「头部卡 + 两栏」——头部卡集中等级、状态、来源、影响服务、开始/恢复时间与操作；左栏服务拓扑、告警漏斗、证据账本；右栏当前摘要、诊断结论、调查步骤、人工复核与原始告警。
- **一致性**：登录页去掉 `blur(90px)` 光斑、渐变标题与渐变按钮，改用令牌与细描边；拓扑面板 SVG 的颜色由硬编码改为令牌，保证浅色下可读。

## Capabilities

### New Capabilities

- `console-ui`：定义控制台的视觉令牌契约（默认暖白、可切暗色与强调色）、事故列表的队列概览与分组呈现、事故详情的阅读顺序。

### Modified Capabilities

（无）

## Impact

- 前端：`index.html`、`src/styles.css`、`src/stores/theme.ts`（新增）、`src/App.vue`、`src/pages/IncidentsPage.vue`、`src/pages/IncidentsDetailPage.vue`、`src/pages/LoginPage.vue`、`src/components/TopologyPanel.vue`，以及新增测试。
- 后端：无改动；不新增接口。
- 费用：本 change 不调用真实 LLM，测试使用假数据。
