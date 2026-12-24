# agent-tool-loop Specification (delta)

## ADDED Requirements

### Requirement: 终端结论提交与校验重试
系统 SHALL 注册终端提交工具 `submit_conclusion`，其参数 schema MUST 声明 verdict、confidence、fault_type 的枚举与必填字段；工具调用循环 MUST 拦截该工具作为最终结论提交，不将其转发到数据源网关。结论校验失败时 MUST 把错误反馈给模型并最多重试 2 次；仍失败 MUST 输出兜底 inconclusive（verdict=abstain）并在 explanation 说明原因。

#### Scenario: 通过终端工具提交合法结论
- **WHEN** 模型调用 `submit_conclusion` 且参数满足输出契约
- **THEN** 循环结束并返回规整后的结论，evidence 与 ledger 合并落账

#### Scenario: 校验失败重试后仍失败写兜底
- **WHEN** 模型连续三次调用 `submit_conclusion` 都缺少必填字段或使用非法枚举
- **THEN** 循环返回 verdict=abstain 的兜底报告，explanation 说明校验重试失败，且不抛出异常

### Requirement: 最后一轮强制提交
系统 SHALL 在达到最大轮次预算的最后一轮或触发硬守卫时禁用工具并强制模型提交 JSON 结论；强制提交的解析/校验失败 MUST 最多修正重试 2 次，仍失败 MUST 返回带轮次原因的兜底报告。系统 SHALL 在提示词中说明轮次预算并要求至少预留 1 轮用于提交。

#### Scenario: 最后一轮禁用工具
- **WHEN** 工具调用轮次达到最大轮次预算的前一轮
- **THEN** 下一次模型调用不携带工具列表，只要求输出 JSON 结论

#### Scenario: 强制提交仍非法则降级
- **WHEN** 强制提交轮模型输出无法解析或不符合契约且修正重试 2 次仍失败
- **THEN** 返回 verdict=abstain 的报告，explanation 包含轮次信息

### Requirement: 连续空错工具观察守卫
系统 SHALL 统计连续的工具观察为空或错误的轮次：连续 3 轮 MUST 追加软提醒，连续 5 轮 MUST 追加硬提醒并在下一轮强制提交结论；出现非空非错观察时计数 MUST 清零。

#### Scenario: 连续三轮空错触发软提醒
- **WHEN** 连续 3 轮所有工具调用均返回错误或空结果
- **THEN** 对话中追加一条要求调整查询或提交结论的软提醒

#### Scenario: 连续五轮空错触发硬提醒并强制提交
- **WHEN** 连续 5 轮所有工具调用均返回错误或空结果
- **THEN** 追加硬提醒，下一次模型调用不携带工具列表并强制提交结论

### Requirement: 弃权报告保留已有证据
系统 SHALL 在弃权（abstain）或兜底 inconclusive 报告中从证据账本抢救已有内容：evidence MUST 包含账本中已记录的工具证据，ruled_out MUST 包含标记为排除的条目，not_obtained MUST 包含未获取条目，不得将三者全部置空。

#### Scenario: 轮次耗尽弃权保留工具证据
- **WHEN** 模型执行过工具调用后因轮次耗尽或强制提交失败而弃权
- **THEN** 报告的 evidence 非空且包含此前工具观察的 source/locator/observation

### Requirement: 诊断提示词包含 SOP 与停止条件
系统 SHALL 在系统提示词中给出诊断 SOP 与停止条件：确认告警症状、检查服务状态/部署/拓扑邻居、用指标/日志/调用链验证并排除、证据足够或到达轮次/预算边界时提交结论；系统提示词 MUST 给出时间上下文中的 requestedWindow 与 effectiveWindow，并明确工具时间参数默认留空由 Java 网关注入、显式传入需说明理由。

#### Scenario: 提示词含 SOP 与轮次预算
- **WHEN** 构造初始 messages
- **THEN** system 提示词包含 SOP 步骤、停止条件、轮次预算与至少预留一轮提交的说明

#### Scenario: 请求窗口与生效窗口同时注入
- **WHEN** 事故时间窗因 max_window 被截断
- **THEN** system 提示词同时包含 requestedWindow 原始结束时间与生效窗口截断后的结束时间

### Requirement: 告警摘要字段与 400 错误引导
系统 SHALL 在 `query_alerts` 的摘要中保留 metric、value、threshold、scale、endsAt 字段；工具网关返回 400 时 SHALL 在错误信息中提示模型将时间参数 start/end 留空由后端按事故时间窗注入。

#### Scenario: 告警摘要保留结构化字段
- **WHEN** 网关返回含 metric/value/threshold/scale/endsAt 的告警条目
- **THEN** 摘要化后的告警条目仍包含这些字段

#### Scenario: 400 错误提示时间参数留空
- **WHEN** 工具网关返回 HTTP 400
- **THEN** 观察文本包含 400 状态与「时间参数留空由后端注入」的引导
