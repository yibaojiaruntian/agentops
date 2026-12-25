# evaluation-framework Specification

## Purpose
定义评测样本五件套标准化、事件窗口匹配、样本列表接口，以及规则基线 / LLM 单轮 / 工具增强 Agent 三路统一评测与打分契约。

## Requirements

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

### Requirement: 实验故障专属信号与阈值校准
实验设计与实验床 SHALL 为每种进入实时验证的故障类型提供可辨识的专属信号与告警规则，不得仅依赖非特异性延迟告警由压测强度触达阈值：各服务 MUST 通过 `/actuator/prometheus` 暴露容器内存与 tmpfs/shmem 指标（`process_container_memory_used_bytes`、`process_container_memory_shmem_bytes`、`process_container_memory_limit_bytes`），采集脚本 MUST 将这些指标写入 `metrics.csv`；本地 Prometheus 规则 MUST 包含内存类故障专属规则（基于容器 shmem 峰值的 `ServiceMemoryHigh`）与 CPU 规则（`ServiceCpuHigh`）。CPU 与内存规则阈值 MUST 以同链路同负载无故障控制组的峰值分布校准：阈值 MUST 高于控制组同服务峰值且低于注入组目标服务峰值，两侧实测数值 MUST 记录在实验设计文档中；规则文件与文档中的阈值 MUST 保持同步；实验设计文档 MUST 为每种实时验证的故障类型列出「注入机制→专属指标/日志/调用链信号→告警规则或证据字段」映射，没有专属信号的样本 MUST 标注因果局限。

#### Scenario: 内存注入产生专属指标与告警
- **WHEN** 对目标服务注入 60MB tmpfs 内存故障且控制组同服务 shmem 峰值低于阈值
- **THEN** `metrics.csv` 含目标服务的 `process_container_memory_shmem_bytes` 序列且窗口峰值接近注入量，本地 `ServiceMemoryHigh` 规则 firing 并生成事故告警

#### Scenario: CPU 规则按控制组校准后触发
- **WHEN** 无故障控制组与 CPU 注入组使用相同链路与并发，控制组各服务 `process_cpu_usage` 峰值低于校准阈值而注入组目标服务峰值高于阈值
- **THEN** 控制组不触发 `ServiceCpuHigh`，注入组目标服务触发 `ServiceCpuHigh` 且告警规则标签 `rule=process_cpu`

#### Scenario: 规则阈值与文档同步
- **WHEN** 修改 `ServiceCpuHigh` 或 `ServiceMemoryHigh` 的阈值
- **THEN** 实验设计文档中的阈值表与规则文件数值一致，且记录对应控制组与注入组实测峰值

#### Scenario: 故障专属信号映射表完整
- **WHEN** 制定实时验证的故障类型清单（cpu、memory、network）
- **THEN** 实验设计文档为三者各列出注入机制、专属信号、告警规则或证据字段，并注明没有专属告警的故障类型不进入实时验证

### Requirement: 压测端外置与控制组基线
实验执行 SHALL 将压测端部署在数据面服务器之外（本机控制面或独立主机），通过网关地址访问数据面（直接地址或 SSH 隧道），MUST NOT 在数据面主机内运行压测进程；每次正式注入前 MUST 先运行同链路、同并发、同时长的无故障控制组（`label` 标注 `control`），确认无告警并记录各服务延迟与资源峰值；注入强度与告警阈值 MUST 依据控制组分布选定，实验记录 MUST 写明压测端位置、链路、并发、时长、对照结果与样本目录。

#### Scenario: 压测端不在数据面主机
- **WHEN** 执行实时验证的压测
- **THEN** 实验记录包含压测端位置（非数据面服务器）与网关访问方式，数据面服务器上没有对应压测进程

#### Scenario: 控制组无故障不告警
- **WHEN** 在选定链路与并发下运行无故障控制组
- **THEN** 窗口内不产生 firing 告警，并记录各服务延迟与 CPU/内存峰值作为阈值校准基线

#### Scenario: 注入组告警包含专属信号
- **WHEN** 执行 CPU 或 memory 注入并产生事故
- **THEN** 事故关联的告警包含 `ServiceCpuHigh` 或 `ServiceMemoryHigh` 规则（或服务状态证据包含窗口峰值、相对基线与容器 shmem 峰值），而非仅有非特异性延迟告警

### Requirement: 级联样本与样本配额设计
实验设计 SHALL 同时覆盖简单样本（告警服务=根因服务）与级联样本（告警服务≠根因服务）：级联样本 MUST 通过将故障注入下游服务并由上游服务触发告警获得，事后 `label.json` MUST 同时记录 `root_cause_service` 与 `alert_service`；实时验证的样本矩阵 MUST 为 CPU、memory、network 三类故障分别设计简单与级联样本；任一「故障类型×关系」格样本数少于 3 时，评测报告 MUST 标注该格为初证（preliminary），不得据此宣称诊断能力达标。

#### Scenario: 级联样本标注完整
- **WHEN** 故障注入下游服务且告警服务为上游服务，事故被采集为样本
- **THEN** 样本 `label.json` 的 `root_cause_service` 与 `alert_service` 不相同，评测关系分类为 `cascade`

#### Scenario: 样本配额不足标注初证
- **WHEN** 某故障类型的简单样本或级联样本少于 3 个
- **THEN** 评测报告将该格标注为初证，不输出能力达标结论

#### Scenario: 三类故障均设计两种关系样本
- **WHEN** 制定一次实时验证的实验矩阵
- **THEN** 矩阵为 CPU、memory、network 分别列出至少一个简单样本与一个级联样本的注入目标、告警来源与预期关系
