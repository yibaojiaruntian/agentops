# evaluation-framework Specification (delta)

## ADDED Requirements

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
