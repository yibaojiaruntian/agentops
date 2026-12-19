# M3 端到端验证记录（2026-12-19）

## 执行场景

- 事故：9003（payment-service，状态 NEW，无报告）
- 触发：`POST /api/incidents/9003/diagnoses`，`{"method":"agent"}`
- 预算：`llm.maxBudgetYuanPerRun = 0.08` 元；轮数上限 `agent.maxRounds = 5`
- 模型：`deepseek-chat`（实际回报 `deepseek-flash`，按 flash 档位计费）

## 结果

| 项 | 值 |
| --- | --- |
| 任务状态 | COMPLETED |
| 事故状态 | COMPLETED |
| 报告 | 1 份（verdict=abstain，confidence=weak，root_cause_service=null，fault_type=null） |
| 证据 | 24 条（8 支持 / 3 排除 / 6 未获取 + 账本内其余） |
| 步骤 | 10 条（origin=agent，round 1..5） |
| 费用 | 0.013070 元 |
| 耗时 | 10732 ms |

## 结论说明

这一轮模型给出的是**诚实 abstain**，理由站得住：

> 告警声称 payment-service 的 http_p95 达到 299.89ms（阈值 200ms），但可获取的真实观测数据中，payment-service 的 http_server_requests_seconds 仅包含 /actuator/health 与 /actuator/prometheus 两个端点，其 p95 最大值分别为 92ms 和 176ms，均未超过阈值，也未复现 299.89ms 的数据点；CPU、JVM 内存均处于低位，日志无任何错误或慢请求记录。因此现有证据既无法确认告警对应的慢请求来源，也无法指向任何具体故障类型。调用链、服务状态、部署历史三个工具均为 mock 骨架，无法提供定位依据。告警本身状态为 resolved，且缺少业务接口维度的指标，故判定为证据不足，取 abstain。

这不是链路缺陷，而是**正确行为**：窗口内 payment-service 的 Prometheus 指标只有 actuator 端点，真实取证拿不到业务接口的 p95，模型没有编造。

## 链路中修掉的关键缺陷

1. **Python 配置路径层级错**：`parents[3]` 指向 `apps/`，默认配置目录读不到 `agentops/config/`，`llmConfigured=false`。改为 `parents[4]`。
2. **`llm_configured` 只查 `llm.apiKey`**：本机密钥在 `.env`，判据改为与 `resolve_api_key` 一致（配置 → 环境变量 → `.env`）。
3. **JDK HttpClient 默认尝试 h2c 升级**：uvicorn h11 解析器拒收，表现为 `/diagnose` 400 空 body。`AgentClient` 显式固定 HTTP/1.1。
4. **标签自检误报**：`check_no_leak` 扫了整个 `messages`，我们自己的 system 提示词里写着输出契约字段名 `root_cause_service` 就被判泄漏。改为 `external_context_text()` 只扫外部上下文（排除 system），词表去掉 `root_cause_service`（它是输出契约字段），保留 `label.json` / `root_cause_type` / 注入参数等实验标签词。
5. **步骤没回写**：`diagnose_api._run_task` 只回调了 complete，没发 `/steps`。补上每轮一条步骤回调。
6. **工具观察被 2000 字符截断成半截 JSON**：模型读不出结论，反复换参数重查直到轮数耗尽。`tools.py` 的 `_summarize_metrics` / `_summarize_logs` 把时序压成 first/last/min/max/mean + 首尾点、日志只留前 3 条样本与 matchCount。
7. **状态机失败路径**：`PENDING → FAILED` 非法（规格只允许 PENDING→RUNNING→FAILED）。`submit()` 失败时先置 RUNNING 再置 FAILED。
8. **system prompt 缺停止条件**：只说「最终必须输出 JSON」，没写「证据足够就不要再调工具直接输出」。补全输出契约 JSON 示例与停止条件。

## 复现

```powershell
# 三端启动后：Java 8088、Python 8000
$res = Invoke-WebRequest -Uri 'http://127.0.0.1:8088/api/incidents/9003/diagnoses' `
  -Method Post -ContentType 'application/json' -Body '{"method":"agent"}' -UseBasicParsing
$res.Content
# 等待 30~60 秒后查看
(Invoke-WebRequest 'http://127.0.0.1:8088/api/incidents/9003/report' -UseBasicParsing).Content
(Invoke-WebRequest 'http://127.0.0.1:8088/api/incidents/9003/steps' -UseBasicParsing).Content
(Invoke-WebRequest 'http://127.0.0.1:8088/api/incidents/9003/evidence' -UseBasicParsing).Content
```

验证完成后已把 9003 恢复为种子状态（NEW，无报告/步骤/证据），数据库回到 4 事故 / 1 报告 / 8 证据 / 5 步骤 的种子基线。
