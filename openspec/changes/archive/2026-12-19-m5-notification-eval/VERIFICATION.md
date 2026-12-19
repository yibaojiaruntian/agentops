# M5 验证记录（2026-12-19）

## 一、验证范围

1. **通知**：告警触发新事故落通知记录；飞书 Webhook 已配置时真实卡片推送 sent/failed；未配置时诚实落 mock（不发起网络请求）；Webhook 地址不落库/日志/响应；合并告警不重复通知；查询接口与前端通知记录页。
2. **评测框架**：样本五件套校验、事件窗口匹配（含 `exp_*` 回退）、`GET /api/samples`、`agentops_agent.eval` 三路（rule / llm / agent）+ 统一评分 + 预算守卫 + 产物。
3. **门禁**：openspec validate、Java mvn test、Python ruff+pytest、前端 typecheck/test/build。

## 二、本机端到端实测

环境：本机 MySQL 8（已执行 `infra/db/init.sql` 建 `notification` 表）、Java 控制台 8088（重新 package 后的新 jar，`/api/health` 返回 `dbConfigured=true`）、Python 引擎 8000、前端 Vite 5173；`notify.feishuWebhook` 未配置。

### 1. `GET /api/samples`

| 项 | 实测结果 |
| --- | --- |
| 状态码与信封 | HTTP 200，`code=0` |
| 配置根目录 | 3 个（`server-data-1215` / `1216` / `1217`），`missingRoots=[]` |
| 样本总数 / 完整数 | 71 / 71（1215: 47、1216: 12、1217: 12） |
| 元数据字段 | `name / root / complete / missingFiles / windowStart / windowEnd`；无根因字段（`catalog_contains_root_cause=false`） |
| 事件窗口示例 | `exp_20261212_232337_L3_cpu_product-service` → `2026-12-12 23:23:47` ~ `2026-12-12 23:24:49` |

### 2. 告警触发通知（未配置飞书 Webhook → mock）

向 `POST /api/webhook/alertmanager` 发送 firing 告警（`service=m5-notify-test-svc`，`alertname=HighCPU`）：

| 步骤 | 结果 |
| --- | --- |
| 首次接入 | HTTP 200，创建新事故 `9005`（`alertCount=1`），写入 1 条通知 |
| 通知记录 | `channel=mock, receiver=mock, status=mock, title=Investigation Started`，`sentAt=2026-12-19 19:05:43` |
| 通知内容 | 含告警标题 HighCPU、来源 alertmanager、严重度 high、服务、开始时间、状态 NEW；内容与接收方均不含 `http`（Webhook 地址不外泄） |
| 重复同一告警（同指纹） | 合并进事故 9005，通知数仍为 1 |
| 同服务另一告警 `HighLatency`（firing） | 合并进事故 9005（`alertCount=3`），通知数仍为 1 |
| `GET /api/notifications`（无过滤） | 返回全部 1 条，倒序 |

> 测试事故 `9005` 已从库中清理，数据库恢复种子基线：`incident=4, alert=4, notification=0`。

### 3. 浏览器实测（内置浏览器 Electron FilePanel，视口 1280×720）

另建一条测试通知（事故 `9006`）后打开 `http://localhost:5173/notifications`：

- 渲染 1 行记录，状态标签「未真实发送」、渠道标签「Mock」，顶部出现黄色横幅「存在 Mock 通知：未配置飞书 Webhook，这些记录未真实发送」；标题 `Investigation Started`、时间 `2026-12-19 19:09:37`、接收方 `mock` 均显示。
- 点击「事故 #9006」成功跳转 `http://localhost:5173/incidents/9006`。
- `document.documentElement.scrollWidth == clientWidth == 1280`（无横向溢出）；console warn/error 0 条；失败请求 0。
- 清理 `9006` 后刷新页面：显示空态「暂无通知记录」，无横向溢出，无 console 错误。

> 浏览器验证前发现 Vite 旧开发进程缓存了改动前的 `api/client.ts` 模块（页面报 `Cannot read properties of undefined (reading 'list')`）；重启 Vite 后正常，非代码缺陷。

### 4. 规则基线在真实 1217 样本上跑批（免费，不调用真实模型）

命令：

```powershell
Set-Location 'D:/graduation thesis/agentops/apps/agent'
uv run python -m agentops_agent.eval.runner `
  --samples-root 'D:/graduation thesis/server-data-1217' `
  --methods rule `
  --out-dir 'D:/graduation thesis/agentops/apps/agent/eval_results/1217_rule'
```

结果（产物：`apps/agent/eval_results/1217_rule/{summary.json,summary.md,per_sample.json,per_sample.csv}`）：

| 指标 | 值 |
| --- | --- |
| 完整样本 / 排除 | 12 / 0 |
| 服务命中 / 类型命中 / 同时命中 | 83.3% / 83.3% / 83.3%（10/12；普通样本 9/11 与旧口径一致） |
| 弃权率 | 25.0%（3/12：普通样本 2 个弃权 + 1 个对照样本正确弃权） |
| 高置信错误率 / 误诊率 | 0.0% / 0.0% |
| 证据数均值 | 1.0 |
| 费用 / 平均耗时 | 0.000000 元 / 108.8 ms |
| 预算字段 | `needsModel=false, estimateYuan=0, allowed=true, spentYuan=0` |

弃权的普通样本为 `mem_order`（峰值未达 R3 阈值）与 `net_loss_order`（TCP 重传吸收、R6 未命中），与旧评测结论一致。

## 三、门禁结果

| 门禁 | 结果 |
| --- | --- |
| `openspec validate --all` | 12 passed / 0 failed（11 specs + 1 change） |
| Java `mvn test` | **128 tests**，0 failures / 0 errors（新增：NotificationService 5、HttpFeishuCardSender 4、NotificationController 2、SampleCatalogService 2、SampleController 1，及 SampleResolver / AlertIngestionService 扩展） |
| Python `ruff check .` | All checks passed |
| Python `pytest` | **92 passed**（新增 eval 样本 10、评分 9、规则 4、runner 约 13 等） |
| 前端 `npm run typecheck` | 退出码 0 |
| 前端 `npm run test` | **11 test files / 86 tests passed** |
| 前端 `npm run build` | 成功（仅既有 chunk >500kB 提示） |

## 四、未做与说明

- **未调用真实 DeepSeek**：`llm` / `agent` 两路仅在单元测试中用假 client 与离线样本网关验证；真实三路对比需用户确认预算后另行执行（runner 已内置运行前估算与上限拒绝）。
- **飞书真实推送未在本机实测**：本机未配置 Webhook，端到端验证覆盖 mock 分支；HTTP 推送成功/失败分支由 `HttpFeishuCardSenderTest`（本机假 HTTP 服务模拟飞书返回 `code=0` / `StatusCode=0` / 非 0 / HTTP 500）与 `NotificationServiceTest` 覆盖。
- 评测结果页不在 M5 范围（Non-Goal），三路对比以 CLI 产物为准。
- 旧批次根目录 `server-data-1215` 当前识别到 47 个完整样本（各五件套齐全；无 label 的 `incident_*` 目录不计入）。
