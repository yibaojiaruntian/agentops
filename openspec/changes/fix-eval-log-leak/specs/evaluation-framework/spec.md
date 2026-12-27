## ADDED Requirements

### Requirement: 评测输入不得包含注入动作泄漏

评测框架 MUST NOT 把实验期执行动作（注入、恢复、运维快照命令及其输出）放入模型可见的观测上下文，
且离线样本在没有服务业务日志时 MUST 如实标记为未获取，不得用实验流水账顶替业务日志。

#### Scenario: 运维动作块被整块丢弃

- **WHEN** `experiment.log` 中出现形如 `[HH:MM:SS] 执行: docker exec <中间件> <运维命令>` 的动作行及其后续输出
- **THEN** 该动作行与其后所有无时间戳前缀的输出行均不进入观测上下文，且上下文与工具返回中不出现该中间件或目标服务名

#### Scenario: 离线样本无业务日志时记未获取

- **WHEN** Agent 路在离线样本上调用 `query_logs`
- **THEN** 返回 `notObtained=true` 与可读原因，`matchCount=0`、`logs` 为空，不返回实验流水账内容

#### Scenario: 泄漏自检拦下运维命令

- **WHEN** 观测上下文中出现 `docker exec`、`rabbitmqctl` 等运维动作关键字
- **THEN** 泄漏自检命中并拒绝发起模型调用
