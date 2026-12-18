# Design

## Context

见 proposal.md 的 Why。M1 已交付事故域与告警接入（MyBatis 持久层），但系统无任何真实取证能力。

M2 的目标态数据源来自《Aurora 复刻 详细开发规格》第 2 节与第 12 节 M2：

| 数据源 | 真实来源 | 目标接入方式 |
| --- | --- | --- |
| 指标 | 实验床 Prometheus（服务器 114.55.14.16:9090） | Prometheus HTTP API |
| 日志 | 实验床 6 个服务的 JSON 日志 | 本地文件检索 |
| 调用链 | 服务日志中的 trace 标识 | 从日志重建（已有 `trace_rebuild.py` 思路） |
| 服务状态 | actuator health / docker stats | SSH 只读命令（属 M3 深化） |
| 部署历史 | git / 配置变更 | v1 Mock |

**本轮环境实况（2026-12-18 晚）**：服务器实例刚启动但完全不可达（22/9090 端口与 ICMP 均超时），疑因阿里云实例停机再启动后公网 IP 变更；本机 Docker Desktop 未运行，故 `ops-monitoring` 控制面 Prometheus 未起。本机保留 23 个真实日志文件（约 50MB，6 个服务，2026-12-14~16）与 5 批真实采集样本（`server-data-1213~1217`、`server-data-live`，含 Prometheus 指标 CSV 与重建后的 trace JSON）。

## Goals / Non-Goals

**Goals:**
- 连接器抽象成立：新增数据源只需实现适配器并注册，调用方零改动。
- 指标与日志两类查询返回**真实数据**（非 Mock），并可被 M3 的 Agent 工具直接复用。
- 未接真实源的适配器显式标注 Mock，绝不伪装成真实数据。
- 前端连接器页达到原型 04 的卡片栅格形态。

**Non-Goals:**
- 不做调用链的真实重建（属 M3 的 `get_trace` 工具），M2 只提供骨架适配器 + Mock 标注。
- 不做服务状态的 SSH 远程采集（M3 深化），M2 提供骨架。
- 不做部署历史真实对接（v1 全 Mock）。
- 不在服务器新增任何常驻组件；不引入 Redis/RabbitMQ；不改实验床代码。

## Decisions

- **适配器契约**：Java 接口 `ConnectorAdapter`，方法为 `type()`（适配器类型）、`provider()`（提供方）、`capabilities()`（能力集合）、`probe()`（连通性探测）、`execute(QueryRequest)`（查询执行）。理由：规格 8.1 要求「工具注册表」与「可插拔注册」；把探测与执行统一在一个契约下，M3 的工具层只需包装 `execute`。
- **注册表**：`ConnectorRegistry` 持有 `Map<String, ConnectorAdapter>`（按类型键），提供 `findByType`、`findByProvider`、`findByCapability`、`register`。理由：规格要求「新增数据源不改主流程」；Spring 容器启动时各适配器 `@Component` 自注册到注册表。
- **连接器持久化与内置清单**：新增 `connector` 表（规格 6.4），但**内置连接器清单由代码定义**（`BuiltinConnectors`），启动时 upsert 到表中；用户在 UI 上改的是状态与配置，清单本身不可增删。理由：规格 M2 验收是「连接器卡片展示类别与状态、Mock 源明确标注」，不需要用户动态创建连接器；把清单放代码里避免「注册表与数据库双份真相」。
- **状态探测时机**：连接器列表接口默认返回**缓存状态**，不实时探测（探测可能阻塞数秒）；只有 `POST /api/connectors/{id}/connect` 才触发实时探测并回写状态。理由：列表页要秒开；也避免 Prometheus 不可达时列表接口整体变慢。状态字段区分 `connected` / `mock` / `disconnected`。
- **Prometheus 适配器**：用 JDK 内置 `java.net.http.HttpClient` 调 `/api/v1/query_range` 与 `/api/v1/query`。理由：不引入第三方 Prometheus 客户端依赖（Maven 依赖已足够精简），HTTP API 本身稳定简单。
- **Prometheus 地址可配置**：`config/project.template.json` 增加 `datasources.prometheus.baseUrl`，默认指向本地控制面 `http://127.0.0.1:19093`（经 SSH 隧道 remote_read 读取服务器 TSDB），也可直连 `http://114.55.14.16:9090`。理由：沿用既有「控制面本地 Prometheus + 隧道 remote_read」的架构，服务器侧零改动。
- **日志适配器**：读取 `logs/<service>/app*.log` 目录下的文件（与实验床 `capture_window.sh` 的 `--logs` 参数一致），按文件 mtime 与日志行内时间戳过滤时间窗口，按关键字（不区分大小写）匹配。理由：日志是真实数据源，且本机已有真实日志文件，无需服务器即可验证。
- **日志时间戳解析**：日志行首为 ISO 时间戳（与 `trace_rebuild.py` 的解析口径一致），解析失败时该行按「无时间」处理、不参与窗口过滤但仍参与关键字匹配。理由：容错优先，避免单行格式异常导致整次检索失败。
- **截断上限**：单次查询默认上限 200 条（指标数据点 1000 条），超出时返回 `truncated: true` 与实际条数。理由：防止 Agent 上下文被单次查询撑爆，也符合规格 10.3 的预算控制思想。
- **Mock 标注方式**：所有查询返回体统一带 `mock: boolean` 与 `source: string`（连接器类型/提供方）。理由：规格 8.2 要求「未接源返回 Mock 结构并标注 mock」；显式布尔字段比从文本推断可靠。
- **接口形状**：查询接口用 POST + JSON 入参（而非 GET query string），因为时间窗口与关键字列表用 GET 传参不便。理由：规格未强制 GET；POST 更利于后续扩展与日志记录。
- **配置脱敏**：连接器配置 JSON 中键名匹配 `password|secret|token|key|credential` 时，读取时替换为 `***`，保存时若值为 `***` 则保留库中原值。理由：规格要求「密钥加密或运行时注入」，本 change 采用读取脱敏 + 写回保留的最小可行方案。
- **MyBatis 延续**：新增 `ConnectorMapper` + XML，与 M1 风格一致。理由：保持技术栈统一（用户明确偏好 MyBatis）。
- **服务器不可达的降级**：M2 的指标与日志适配器**独立可用**——日志适配器只用本机文件；指标适配器在 Prometheus 不可达时返回明确的错误（不返回 Mock 伪装）。指标的真实验证改为：(a) 用本地已有真实采集样本 `metrics.csv` 做离线回放验证解析正确性；(b) 服务器恢复后通过隧道做真实查询验证。理由：不能因为环境未就绪就降低 M2 的交付质量，也不能用 Mock 冒充真实。

## Risks / Trade-offs

- [服务器 IP 变更导致指标链路暂时无法真实验证] → M2 先完成全部实现与离线样本验证，真实链路验证作为独立步骤在服务器恢复后执行；实现中 Prometheus 地址走配置，不硬编码 IP。
- [日志文件总量大（单文件 16MB+），全量扫描慢] → 先按文件名与 mtime 过滤文件，再逐行流式匹配；单次查询有上限与超时；后续可加索引。
- [内置连接器清单硬编码在代码里，DB 表与代码可能不一致] → 启动时 upsert 同步（代码为准），并保留 `updated_at`；不提供用户创建连接器的入口，避免清单漂移。
- [配置脱敏为读取时处理，直接查库仍可见明文] → v1 接受该限制并明确记录；后续可加 AES 加密列或密钥托管（属后续里程碑）。
- [调用链与服务状态仅有 Mock] → 明确标注 `mock: true`，前端展示 Mock 徽章，避免演示时被误认为真实数据。

## Migration Plan

1. `infra/db/init.sql` 增加 `connector` 表（幂等 `CREATE TABLE IF NOT EXISTS`），不自动插数据（由代码启动时 upsert）。
2. 启动控制台 → 内置连接器自动写入表中并返回卡片列表。
3. 前端连接器页渲染卡片，状态来自数据库。
4. 回滚：删除 `connector` 表与相关 Java 代码即可；事故域数据不受影响。

## Open Questions

- 无。服务器 IP 是否变化待用户在控制台确认，但不影响本 change 的实现范围与验收方式（见「服务器不可达的降级」决策）。
