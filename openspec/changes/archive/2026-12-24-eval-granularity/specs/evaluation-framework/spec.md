# evaluation-framework Specification (delta)

## ADDED Requirements

### Requirement: 故障类型两级粒度评分
系统 SHALL 在评测打分中区分 schema 粒度与实验注入子类型粒度：`schema_type_match` MUST 比较归一化到输出契约词表后的类型（`net_delay`/`net_loss` → `network`）；`lab_type_match` MUST 在实验注入类型为网络子类型时要求模型原始 `raw_fault_type` 与该子类型一致，非网络类型 SHALL 以 schema 级等价判定。输出契约 MUST 加法式保留归一化前的 `raw_fault_type`，且 MUST NOT 改变既有 `fault_type` 归一化结果与枚举校验。

#### Scenario: 细粒度命中 net_delay
- **WHEN** 样本实验注入类型为 `net_delay`，模型输出 `fault_type=net_delay`
- **THEN** 该 trial 的 `schema_type_match` 与 `lab_type_match` 均为真

#### Scenario: 只命中到 network
- **WHEN** 样本实验注入类型为 `net_delay`，模型只输出 `fault_type=network`（原始输出不含子类型）
- **THEN** 该 trial 的 `schema_type_match` 为真而 `lab_type_match` 为假

#### Scenario: 非网络类型两级一致
- **WHEN** 样本实验注入类型为 `cpu` 或 `mem`，模型输出正确的契约类型
- **THEN** `schema_type_match` 与 `lab_type_match` 同时为真

### Requirement: 告警服务与根因关系分类
系统 SHALL 依据样本事后标注中的 `alert_service` 与 `root_cause_service` 对样本分类：两者相同 MUST 标为 `simple`；两者不同 MUST 标为 `cascade`；缺少 `alert_service` 标注 MUST 标为 `unknown`；对照样本 MUST 标为 `control`。评测汇总 MUST 输出按关系分类的分组指标，不得把简单样本与级联样本混在一起解读。

#### Scenario: 简单样本识别
- **WHEN** label 中 `alert_service` 与 `root_cause_service` 相同
- **THEN** 样本关系分类为 `simple`，其 trial 计入 `simple` 分组指标

#### Scenario: 级联样本识别
- **WHEN** label 中 `alert_service` 与 `root_cause_service` 不同
- **THEN** 样本关系分类为 `cascade`，其 trial 计入 `cascade` 分组指标

#### Scenario: 缺失告警服务标注
- **WHEN** 样本 label 缺少 `alert_service` 字段
- **THEN** 关系分类为 `unknown`，不猜测为 `simple` 或 `cascade`

### Requirement: 评测报告标注粒度
系统 SHALL 在评测产物中明确标注命中粒度与分类统计：`summary.json` MUST 包含粒度说明、两级类型命中率与按关系分类的汇总；`per_sample` 记录 MUST 包含关系分类与两级类型命中；`summary.md` MUST 展示两级类型命中列、分类统计表与粒度说明文字。

#### Scenario: 汇总产物包含两级粒度
- **WHEN** 运行任意方法完成一次评测并写出 `summary.json` 与 `summary.md`
- **THEN** 汇总同时包含 schema 粒度与网络子类型粒度的命中统计，且明确说明当前输出契约只保证 `network` 词表

#### Scenario: 按关系分类输出分组
- **WHEN** 样本集合同时包含 simple、cascade、unknown 样本
- **THEN** 汇总的 `by_relation` 分别为三类输出样本数与命中指标
