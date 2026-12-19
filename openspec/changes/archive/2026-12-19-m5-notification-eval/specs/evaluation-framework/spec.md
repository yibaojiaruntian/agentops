# evaluation-framework Specification

## Purpose
定义评测样本五件套标准化、事件窗口匹配、样本列表接口，以及规则基线 / LLM 单轮 / 工具增强 Agent 三路统一评测与打分契约。

## ADDED Requirements

### Requirement: 评测样本五件套标准化
评测样本 MUST 是包含 `metrics.csv`、`traces.json`、`docker_stats.csv`、`experiment.log`、`label.json` 五个文件的目录；缺少任一文件的样本 MUST 标记为不完整且 MUST NOT 进入评测。

#### Scenario: 完整样本通过校验
- **WHEN** 样本目录包含全部五个文件且 `label.json` 为合法 JSON
- **THEN** 样本通过校验并可作为评测输入

#### Scenario: 不完整样本被拒绝
- **WHEN** 样本目录缺少五件套中的任一文件
- **THEN** 该样本被标记为不完整并列出缺失文件，不进入评测

### Requirement: 样本事件窗口匹配
系统 SHALL 从样本 `label.json` 的 `inject_time` 与 `recover_time` 解析事件窗口，并支持按事故时间匹配样本：事故时间落在事件窗口（允许 2 分钟容差）内即命中；样本无事件窗口时回退到目录名时间戳 ± 2 分钟；支持 `incident_*` 与 `exp_*` 目录名。

#### Scenario: 事故时间落在事件窗口内
- **WHEN** 事故开始时间落在样本 inject_time 到 recover_time 的窗口容差范围内
- **THEN** 该样本被匹配为事故的取证样本

#### Scenario: 事故时间超出事件窗口
- **WHEN** 事故开始时间不在任何样本的事件窗口容差范围内
- **THEN** 返回未命中及最近样本与差值原因

#### Scenario: 旧目录名回退匹配
- **WHEN** 样本目录不含 label 事件窗口仅有 `incident_yyyyMMdd_HHmmss` 或 `exp_yyyyMMdd_HHmmss` 目录名时间戳
- **THEN** 仍按目录名时间戳 ± 2 分钟匹配

### Requirement: 样本列表接口
系统 SHALL 提供 `GET /api/samples`，只读列出配置根目录下的评测样本，包含样本名、所在根目录、五件套完整性、缺失文件与事件窗口；接口 MUST NOT 返回 label 中的根因标注内容。

#### Scenario: 列出样本与完整性
- **WHEN** 调用 `GET /api/samples`
- **THEN** 返回统一信封，data 中包含样本列表及配置的根目录信息；不完整样本带缺失文件

#### Scenario: 根目录不存在时明确说明
- **WHEN** 配置的样本根目录均不存在
- **THEN** 返回空列表并给出可读的不可用原因

### Requirement: 三路评测 runner 与统一评分
系统 SHALL 提供可对同一批样本运行规则基线（rule）、LLM 单轮（llm）、工具增强 Agent（agent）三路的 runner，并使用同一套打分口径产出对比数据；规则基线与观测上下文构建 MUST NOT 读取 `label.json`，`label.json` 只能在结论产生后的事后打分阶段读取。打分 MUST 覆盖服务命中、类型命中、同时命中、弃权率、误诊率、证据数、费用与耗时。故障类型按 `mem→memory`、`net_delay/net_loss→network`、`mq_block→mq` 口径对齐；回答被截断不算判错。

#### Scenario: 规则基线跑批
- **WHEN** 对完整样本目录运行 rule 路
- **THEN** 每个样本产出结论与规则命中说明，事后打分输出逐样本记录与汇总指标（服务/类型/同时命中、弃权、误诊、证据数、费用、耗时）

#### Scenario: 三路同一集合对比
- **WHEN** 对同一批样本分别运行 rule、llm、agent 三路
- **THEN** 输出统一格式的逐样本结果与三路汇总对照（JSON 与 Markdown）

#### Scenario: label 隔离与泄漏拦截
- **WHEN** 规则路或观测上下文构建读取样本
- **THEN** 不读取 label.json；若上下文中出现标签泄漏词则拒绝发起模型调用

#### Scenario: 预算守卫
- **WHEN** 运行涉及真实模型的 llm 或 agent 路
- **THEN** 运行前输出样本数 × 单次预估费用与预算上限；预计超出或实际累计费用达到上限时停止后续模型调用，不超支

### Requirement: 离线样本工具网关
工具增强 Agent 路在离线评测时 MUST 通过样本离线工具网关以与在线 Java 工具网关相同的工具协议（query_metrics / query_logs / get_service_state / get_trace / get_deploy_history）从五件套读数，并对缺失能力如实标注 mock=true。

#### Scenario: 离线工具读数
- **WHEN** agent 路调用查询指标、日志、服务状态与调用链工具
- **THEN** 返回内容来自当前样本的对应文件，信封含来源标注

#### Scenario: 样本无部署数据
- **WHEN** agent 路调用 get_deploy_history
- **THEN** 返回 deployments 为空且 mock=true 的诚实标注
