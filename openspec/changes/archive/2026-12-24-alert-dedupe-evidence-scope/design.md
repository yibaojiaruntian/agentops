# Design: 事故去重时间窗与告警证据范围收口

## Context

- `AlertService.ingest` 当前按组织查询活动事故：先 `selectByFingerprint`，再 `selectByServiceName`。两者都只判断「未恢复且非终态」，没有时间窗。
- 并发竞态：两个 webhook 请求在两个事务中都查不到事故，随后各自 `createOrReuse` 并插入，产生 9017/9018。
- `AlertHistoryConnectorAdapter` 调用 `AlertMapper.selectCluster(orgId, from, to)`，返回组织内时间窗内的全部告警；它没有使用 `QueryRequest.incidentId`。

## Goals / Non-Goals

**Goals:**

- 同一服务在去重窗口内的重复/多规则告警只产生一条事故；窗口外的新告警不并入旧事故。
- 并发 webhook 不会产生同源重复事故。
- 诊断工具的 `query_alerts` 在事故上下文中只返回本事故告警。

**Non-Goals:**

- 不做跨服务的因果合并（不同服务告警仍各自建事故，除非未来另有规则）。
- 不改 resolved 收口语义与事故恢复只写 `resolved_at` 的既有行为。
- 不引入数据库表结构变更或唯一索引迁移；控制面按单实例部署。

## Decisions

### 1. 配置项 `alert.dedupeWindowSeconds`，默认 120

`config/project.template.json` 增加 `alert.dedupeWindowSeconds: 120`；`ProjectConfig.alertDedupeWindowSeconds()` 读取并兼容缺省。窗口比较以告警开始时间（缺失时用当前时间）与事故 `started_at` 的绝对差为准。

### 2. 事务边界移到锁内

原 `@Transactional` 方法上加 `synchronized` 会在事务提交前释放锁，第二个线程仍可能读不到刚插入的事故。改为：

1. `ingest` 不加 `@Transactional`；
2. `ingest` 获取按 `orgId + service` 的锁；
3. 锁内用 `TransactionTemplate` 执行原来的入库逻辑，确保事务提交后才释放锁；
4. 保留一个仅用于单元测试的构造器（无事务模板、默认窗口），Spring 使用注入 `ProjectConfig` 与 `PlatformTransactionManager` 的构造器。

单实例控制面下该互斥足够；多实例部署需要数据库级唯一约束，本轮不做。

### 3. 同服务合并候选按时间窗过滤

复用 `selectByServiceName(service, orgId)` 返回的活动事故列表，在 Java 中按窗口筛选。`selectByFingerprint` 同指纹仍优先且不设窗口（同一告警条件持续期间应并入同一事故）。

### 4. 告警历史按事故过滤

`AlertHistoryConnectorAdapter.execute` 读取 `request.incidentId()`：非空时跳过 `row.getIncidentId()` 不等于该值的数据；为空时保持原行为。不改 SQL，避免影响告警漏斗等其他调用方。
