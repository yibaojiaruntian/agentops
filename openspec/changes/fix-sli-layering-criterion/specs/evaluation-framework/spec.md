## ADDED Requirements

### Requirement: 故障层级判定以协议 SLI-1 相对基线为唯一口径

系统 MUST 以评测协议 §6.1 的 SLI-1 相对基线口径作为故障层级（D0/D1/D2）的唯一判定依据：
层级判定 MUST NOT 以「告警面」（有几个服务触发告警）作为判据；告警面 MUST 作为记录属性
（`alert_surface`）随样本一同落盘；判据版本 MUST 记录在样本产物中（`criterion_version`）；
同一份样本 MUST 可重复复算得到完全一致的层级。

#### Scenario: 相对基线口径判定 D2
- **WHEN** CPU 故障样本的非根因服务中，相对同负载控制组基线满足 SLI-1 的服务数 ≥ 2
- **THEN** 该样本层级为 D2，判定证据中记录每个命中服务的倍数、绝对增量与连续点长度

#### Scenario: 告警面不参与层级判定
- **WHEN** 某样本只有根因服务触发告警，但非根因服务相对基线满足 SLI-1 的服务数 ≥ 2
- **THEN** 该样本层级 MUST 为 D2 而非 D0，告警面信息作为 `alert_surface` 属性保留

#### Scenario: 无可用基线时记未覆盖
- **WHEN** 样本找不到同批次、同链路、同并发且早于注入时刻的控制组基线
- **THEN** 该样本层级 MUST 记为未覆盖并写明原因，MUST NOT 降级判为 D0

#### Scenario: 中间态不得强判
- **WHEN** 样本的非根因服务中恰好 1 个满足 SLI-1
- **THEN** 该样本层级 MUST 记为未覆盖并写明中间态原因，MUST NOT 归入 D0 或 D2

### Requirement: SLI-1 相对基线计算的输入与判定条件

系统 SHALL 按评测协议 §6.1 计算 SLI-1：基线 MUST 取同批次、同链路、同并发且不晚于故障注入时刻的控制组样本，
基线值 MUST 取该服务 p95 序列的中位数；判定 MUST 只使用事件窗口（`inject_time` ~ `recover_time`）内的采样点，
并同时满足「p95 ≥ 1.5 倍基线」与「绝对增加 ≥ 100ms」且连续 ≥ 2 点；另 MUST 支持
「5xx 率增加 ≥ 5pp 或 ≥ 2 倍」与「吞吐下降 ≥ 30%」两条支路。任一支路命中即 SLI-1 成立。

#### Scenario: 倍数与绝对增量同时成立才算命中
- **WHEN** 某服务 p95 达到基线的 3 倍但绝对增量仅 84ms
- **THEN** 该服务 MUST NOT 记为 SLI-1 命中

#### Scenario: 连续点不足不算命中
- **WHEN** 某服务仅 1 个采样点同时满足倍数与绝对增量
- **THEN** 该服务 MUST NOT 记为 SLI-1 命中

#### Scenario: 5xx 率支路
- **WHEN** 窗口内 5xx 率相对基线增加 ≥ 5pp 或达到基线的 2 倍
- **THEN** 该服务 MUST 记为 SLI-1 命中，并标明命中支路为 5xx 率

#### Scenario: 窗口外数据不参与
- **WHEN** 采样点落在 `inject_time` ~ `recover_time` 之外
- **THEN** 该点 MUST NOT 参与 SLI-1 判定与连续点计数

### Requirement: 注入有效性断言与层级判定同源且可复现

注入有效性断言（`assert_injection`）对非根因服务 SLI 异常的判定 MUST 与层级判定调用同一实现，
MUST NOT 各自维护一套阈值；断言产物 MUST 记录判据版本与逐服务 SLI-1 明细。
判据或实现变更 MUST 写明原因并提供独立复现证据，MUST NOT 为放行个别样本临时调整阈值或判定顺序。

#### Scenario: 断言与分层结果一致
- **WHEN** 对同一份故障样本分别运行断言与层级判定
- **THEN** 断言记录的 SLI-1 命中服务集合与层级判定使用的集合完全一致

#### Scenario: 绝对阈值降级为记录项
- **WHEN** 非根因服务 HTTP p95 峰值超过 200ms 绝对阈值但相对基线不满足 SLI-1
- **THEN** 该情况 MUST 只作为记录项输出，MUST NOT 作为 SLI 异常的判定依据

#### Scenario: 变更判据须留复现证据
- **WHEN** 调整 SLI-1 的判定实现或阈值
- **THEN** MUST 留下原因说明与对既有样本的重算对照证据，MUST NOT 仅靠个别样本的放行来论证

### Requirement: 样本层级与场景卡绑定

每个故障样本 MUST 按其所属层级的场景卡采集，MUST NOT 用其他层级的注入强度与并发组合冒充；
场景卡的参数组合 MUST 自洽（能同时满足该层级的必要条件），参数需要调整时 MUST 先校准并记录实测值，
MUST NOT 改动判据去迁就场景卡；无法构造的层级 MUST 如实记为未覆盖。

#### Scenario: D0 样本必须同时满足两条必要条件
- **WHEN** 采集 D0 样本
- **THEN** 根因服务自身出现专属告警，且非根因服务相对基线无 SLI-1 命中；两条缺一 MUST NOT 记为 D0

#### Scenario: 场景卡参数自相矛盾时先校准
- **WHEN** 场景卡给定的注入强度与并发组合无法让根因服务触发专属告警
- **THEN** MUST 先校准参数并记录实测值，MUST NOT 改判据阈值，MUST NOT 直接沿用该组合采集

#### Scenario: 构造不出来如实记未覆盖
- **WHEN** 校准后仍无法构造出满足该层级定义的样本
- **THEN** 该层级 MUST 在报告中记为未覆盖，MUST NOT 用其他层级的样本顶替
