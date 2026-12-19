# diagnosis-review Specification

## Purpose
定义 AgentOps 人工复核契约：对已有诊断结论提交人工复核（采纳 / 有偏差）、校验规则、落库字段与回显，使人工判断独立于模型结论被记录与展示。

## Requirements

### Requirement: 人工复核提交与落库
系统 SHALL 提供 `POST /api/incidents/{id}/review` 提交人工复核，请求体包含复核结论 `decision`（`accepted` 采纳 / `deviated` 有偏差）与可选备注 `note`、可选复核人 `reviewer`；复核结果 MUST 落库到事故的 `review_status` / `review_note` / `reviewer` / `reviewed_at` 字段并返回更新后的事故视图。

#### Scenario: 采纳结论
- **WHEN** 对已有诊断报告的事故提交 `decision=accepted`
- **THEN** 事故 `reviewStatus` 为 `accepted`，记录 `reviewer` 与 `reviewedAt`，返回更新后的事故视图

#### Scenario: 有偏差需备注
- **WHEN** 提交 `decision=deviated` 且备注非空
- **THEN** 事故 `reviewStatus` 为 `deviated`，`reviewNote` 为提交的备注

### Requirement: 复核校验
系统 MUST 拒绝以下复核请求：事故不存在（404）、结论不在 `accepted` / `deviated` 内、事故尚无诊断报告、`deviated` 未提供备注。拒绝时 MUST 返回明确错误信息且不修改事故记录。

#### Scenario: 非法结论被拒绝
- **WHEN** 提交的 `decision` 不是 `accepted` 或 `deviated`
- **THEN** 返回参数错误，事故复核字段保持不变

#### Scenario: 无报告不可复核
- **WHEN** 对尚无诊断报告的事故提交复核
- **THEN** 返回业务错误，事故复核字段保持 `pending`

#### Scenario: 有偏差缺备注被拒绝
- **WHEN** 提交 `decision=deviated` 但备注为空
- **THEN** 返回参数错误，事故复核字段保持不变

### Requirement: 复核结论独立回显
系统 SHALL 在事故详情接口中返回复核字段（`reviewStatus` / `reviewNote` / `reviewer` / `reviewedAt`），使复核结论可在诊断报告之外独立展示；复核默认状态 MUST 为 `pending`。

#### Scenario: 详情回显复核结论
- **WHEN** 查询已复核事故的详情
- **THEN** 返回的复核字段含结论、备注、复核人与复核时间
