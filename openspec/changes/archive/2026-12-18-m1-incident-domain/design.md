# Design

## Context

见 proposal.md 的 Why。当前状态：M0 已交付三端骨架，Java 控制台排除了 `DataSourceAutoConfiguration`（不连库），`/api/health` 的 `dbConfigured` 只反映「配置是否填写」。本机 MySQL 8.0.40 在 `127.0.0.1:3306` 运行，库 `agentops` 尚未创建，用户已在 `config/user.project.json` 填入 root 密码。

目标架构来自《Aurora 复刻 详细开发规格》第 6、7、9、11、12 节：MySQL 存业务数据，Java 守业务域（事故生命周期、告警接入与去重合并），前端负责事故列表与详情呈现。

本机环境：Windows + PowerShell，JDK 17（`C:/Program Files/Java/jdk-17`）、Maven 3.9.10（`D:/maven/apache-maven-3.9.10/bin/mvn.cmd`）、MySQL CLI 在 `D:/MySQL/MySQL Server 8.0/bin/mysql.exe`。

## Goals / Non-Goals

**Goals:**
- 事故域具备可持久化、可查询、可流转的实体与接口，行为由单元测试锁定。
- 告警接入具备指纹去重、活动事故合并、resolved 处理三件套，且与手动录入共用同一套去重逻辑。
- 前端事故列表页与详情骨架用真实后端数据渲染，具备状态分组、空态与加载态。
- 数据库初始化可复现：一条命令建库建表。

**Non-Goals:**
- 不做诊断任务调用 Python（属 M3）、不做连接器（属 M2）、不做报告与证据链（属 M3/M4）、不做通知（属 M5）。
- 不做认证登录（`user` 表按规格建好，但接口与鉴权不属本 change；规格第 7.1 节的认证模块留待后续）。
- 不引入 Flyway/Liquibase 迁移框架，不引入 Redis/RabbitMQ，不引入 Docker 运行应用。
- 不修改实验床 `cascade-fault-lab/`、旧原型 `ops-console/`、`ops-monitoring/`。

## Decisions

- **持久层框架：MyBatis**（`mybatis-spring-boot-starter` 3.0.3 + `mysql-connector-j`）。理由：规格第 7.3 节要求「分层包结构 web/service/model/repo」与实体 + 数据访问 + 基础 CRUD；MyBatis 以显式 SQL 落地，复杂查询（状态分组、活动事故筛选、告警计数）可读性强，且与本项目后续的诊断编排查询（多表关联 + 动态条件）更匹配。备选：Spring Data JPA（实体注解驱动、CRUD 简洁，但复杂统计 SQL 需要再拼 JPQL，且表结构漂移不易察觉）、JDBC Template 手写 SQL（无映射层、样板代码多），本 change 选择 MyBatis。
- **MyBatis 落地方式**：Mapper 接口 + XML 映射文件（`apps/console/src/main/resources/mapper/*.xml`），接口置于 `com.ecut.agentops.mapper` 包并标注 `@Mapper`；POJO 置于 `com.ecut.agentops.model`，不含任何持久层注解；列名↔属性映射开启 `map-underscore-to-camel-case`，枚举以 `EnumTypeHandler` 按名称存字符串（与 `varchar` 列一致）。
- **建表与结构校验**：不引入 Flyway/Liquibase，建表脚本仍为 `infra/db/init.sql`；结构一致性由集成测试（H2 + MySQL 兼容模式）与启动期查询共同保证，Mapper SQL 与表结构的偏差会在测试中直接暴露。
- **建表方式：`infra/db/init.sql` 脚本 + MySQL CLI 执行**，不用迁移框架。理由：规格只要求「建表脚本（第 6 节）」，脚本可复现、可手工审查、无额外依赖；缺点是后续结构演进需手工维护脚本（接受，v1 表结构变更少）。
- **数据源配置：`spring.datasource.*` 用占位符从 `ProjectConfig` 注入**。Spring Boot 不支持在 `application.yml` 里动态拼接 JDBC URL，因此由 Java 代码在启动时用 `ProjectConfig` 的 mysql.* 值构造 `DataSource`（`DataSourceProperties` + `HikariDataSource`），并注册为 Bean。备选：把配置写进 `application.yml` 静态值（密码会入库，违反安全边界，否决）。
- **实体命名与包结构**：`model/`（`Incident`、`Alert`、`DiagnosisTask`、`User`）、`repo/`（Spring Data 接口）、`service/`（业务）、`web/`（控制器）。表名显式映射到规格口径的 `incident` / `alert` / `diagnosis_task` / `user`（`@Table(name=...)`），列名用 `@Column(name=...)` 对齐规格字段。
- **指纹生成：`source + "|" + alertName + "|" + serviceName`**，落 `incident.fingerprint` 与 `alert.fingerprint`。理由：规格 9.3 明确口径。实现上做成可单测的纯函数 `AlertFingerprint.of(source, alertName, serviceName)`。
- **去重与合并的唯一性保障**：靠应用层查询「同指纹 + 活动状态（resolved_at IS NULL 或 status 非 COMPLETED/FAILED）」判定，不建唯一索引。理由：规格 3.2 允许「MySQL 唯一索引 + 本地内存」两种做法，但事故存在「合并后仍活动」与「恢复后重新开新事故」两种语义，单一唯一索引 `(fingerprint, active)` 表达困难；应用层判定在 v1 单实例下足够。若并发场景出现重复，再在 M2+ 引入唯一索引 + 冲突重试。
- **同服务多指标合并**：同服务存在活动事故时，新告警（即使指纹不同）也并入该事故。判定「活动」= `resolved_at IS NULL`。理由：规格 9.3「同服务多指标告警合并到同一事故」。
- **状态机**：独立 `IncidentStateMachine` 类持有允许的迁移表，`IncidentService` 全部经它校验。理由：规格 9.2 要求非法跳转拒绝并记录；把迁移表集中在一处便于单测穷举。终态（COMPLETED / FAILED）无出边。
- **错误码扩展**：在 M0 的 `ErrorCode` 上新增 `BUSINESS_STATE_TRANSITION_INVALID`（40901 之类已有分类）与 `VALIDATION_REQUIRED_FIELD`（40001）。理由：M0 规格只规定前缀分类，M1 需要更细的错误码区分「状态非法」与「字段缺失」。
- **时间口径**：数据库存 `LocalDateTime`（本机时区 UTC+8），接口出参格式化为 `yyyy-MM-dd HH:mm:ss` 字符串。理由：规格 9.4「时间统一 UTC+8 字符串或时间戳」。
- **健康检查的 `dbConfigured` 升级为真实探测**：`HealthService` 改为执行 `SELECT 1`（连接池，2s 超时），成功为 true、异常为 false，且绝不抛出。理由：spec delta 要求「数据源是否实际可连通」而非「配置是否填写」。
- **前端**：`IncidentsPage.vue` 用 Element Plus 的 `el-table`/`el-tag`/`el-skeleton`/`el-empty` 实现状态分组列表；新增 `IncidentsDetailPage.vue` 为详情骨架（事故头 + 摘要 + 占位进度面板）。新增 Pinia store `stores/incidents.ts` 承载列表与详情状态。理由：规格 11.1/11.2 的原型对照；前端仍走 Vite 代理 `/api`，不直连后端。
- **告警 Webhook 兼容两种负载**：既支持 Alertmanager 的 `{status, alerts:[{labels, startsAt}]}` 聚合格式，也支持单条 `{alertName, serviceName, status, startsAt}` 扁平格式（规格 11.7 的站内手动录入复用扁平格式）。理由：既有 `ops-monitoring/` 的本地 Alertmanager 推的是聚合格式，而站内录入需要扁平格式；用解析器归一化到同一个内部模型。

## Risks / Trade-offs

- [应用层去重在并发 webhook 下可能产生重复事故] → v1 单实例 + 告警量低；M2 若并发上升，引入 `(fingerprint, active)` 唯一索引并做冲突重试。
- [Mapper XML 与建表脚本可能漂移] → 集成测试使用与 `init.sql` 对齐的 H2 schema（`src/test/resources/schema-h2.sql`），列名或类型不一致会在测试中立即失败；生产侧靠 `init.sql` 幂等重跑来保持一致。
- [不建用户认证，`user` 表暂时无用] → 规格第 6.1 节要求先建表；接口与鉴权在后续里程碑落地，本 change 不受影响。
- [首次启动前库与表必须已存在] → 首次启动前必须执行 `infra/db/init.sql`；README 明确启动顺序，健康检查在库缺失时降级为 `dbConfigured:false` 而非崩溃。
- [前端详情页只有骨架] → M1 验收标准是「进入详情」的链路打通，M3/M4 填充时间线与报告。

## Migration Plan

1. 执行 `infra/db/init.sql` 建库建表（幂等：`CREATE DATABASE IF NOT EXISTS` + `CREATE TABLE IF NOT EXISTS`）。
2. 在 `config/user.project.json` 填好 MySQL 密码（已完成）。
3. 启用数据源自动配置，注入 `ProjectConfig` 构造的数据源。
4. 启动三端，按验收标准验证闭环。
5. 回滚：本 change 不修改既有数据；回退代码即可，`infra/db/init.sql` 建的四张表可保留不影响旧原型。

## Open Questions

- 无。人工复核（`review_status` 等字段）按规格属事故表字段，本 change 建表时一并预留，但接口属 M4，规格已明确分阶段。
