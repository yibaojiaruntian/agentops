# 验证报告：告警事故轻量关联与事故组（alert-incident-correlation）

验证时间：2026-12-25。费用：0.039102 元（根因事故实时诊断 1 次，症状事故诊断提交被拒绝未产生费用；单次上限 0.08 元）。

## 1. 变更范围

- 数据模型：`incident` 新增 `incident_group VARCHAR(64) NULL`、`parent_incident_id BIGINT NULL` 与索引；同步 `schema-h2.sql`、`infra/db/init.sql`，新增幂等迁移 `infra/db/migrate-incident-correlation.sql` 并已在本地 MySQL 执行成功（`SHOW COLUMNS` 确认）。
- 关联服务：`IncidentCorrelationService`（±300s 时间簇、受管拓扑双向可达、已有组合并、组键 `GRP-<minId>`、根因选择：最下游 + 非延迟优先 + 更早 + 更小 id、回写全部成员）。
- 告警接入：`AlertService` 新事故落库后接入关联（异常只 warn）；**修复并发竞态**：`ingest` 锁键由 `orgId + "|" + service` 改为组织级 `"org:" + orgId`，避免不同服务并发事务快照互相看不到刚建事故；新增 `AlertIngestLockTest`。
- 诊断守门：`DiagnosisRunService.submit` 对症状事故抛业务冲突（40901），不创建任务、不改状态。
- 接口与视图：`Dto.IncidentView` 两字段；`GET /api/incidents/{id}/group` 返回 `IncidentGroupView(groupId, rootIncidentId, incidents)`（根因在前，按组织隔离）。
- 前端：`types/incident.ts` 增两字段；`IncidentsPage.vue` 列表根因/症状/独立标签；`IncidentsDetailPage.vue` 头部标签与事故组、症状事故隐藏诊断按钮、提供「查看根因事故 #id」跳转与 warning 提示；测试补齐 3 个用例。

## 2. 规格

- 新增 `openspec/changes/alert-incident-correlation/`：proposal / design / tasks + `alert-ingestion`、`incident-lifecycle`、`diagnosis-orchestration`（MODIFIED 诊断提交与派发）、`console-ui` 规格 delta。
- design.md 记录组织级串行锁并发决策（实测 9073–9076 全部未成组→修复→9077–9080 成组）。
- `openspec validate --all --strict`：**20 passed, 0 failed**。
- `git diff --check` exit 0。

## 3. 测试门禁

| 项 | 命令 | 结果 |
| --- | --- | --- |
| Java 全量 | `mvn test`（前 `docker stop ops-loki`，后已 `docker start ops-loki`） | **410 passed, 0 failed**；新增/相关：`IncidentCorrelationServiceTest`(7)、`AlertCorrelationIntegrationTest`(4)、`DiagnosisSymptomGuardTest`(1)、`AlertIngestLockTest`(1) |
| Python | `uv run ruff check .` / `uv run pytest -q` | ruff 通过；**144 passed** |
| 前端 | `npm run test` / `npm run typecheck` / `npm run build` | **20 文件 / 192 测试通过**（新增 3 个）；typecheck exit 0；build exit 0 |
| OpenSpec | `openspec validate --all --strict` | 20 passed, 0 failed |

## 4. 真实级联验证

### 4.1 首轮暴露并发竞态（EXP-20261225-135408-cpu）

- 注入 product-service 70% CPU + L3 c8 60s 压测（total 1040 / success 1040）→ 事故 9073 gateway、9074 order、9075 product、9076 payment 全部 `incident_group=null, parent_incident_id=null`。
- 根因：Alertmanager 并发推送不同服务告警，`AlertService.ingest` 原按 `orgId|service` 加锁，不同服务各自在事务快照中看不到彼此刚建事故，关联查询无候选。
- 修复：锁键改组织级串行，新增 `AlertIngestLockTest` 用两服务并发 ingest 确定性验证第二个必须等待第一个释放；重建 jar 重启控制台（PID 10856）。9073–9076 保留为历史记录（未成组），不参与后续验证。

### 4.2 第二轮级联成组（EXP-20261225-140110-cpu）

- 注入 product-service 70% CPU（0.7 核）+ L3 c8 60s 压测：total 1248 / success 1248，avg 385.5ms，p95 570.93ms。
- 事故：9077 order（ServiceP95LatencyHigh）、9078 gateway（ServiceAvgLatencyHigh）、9079 product（ServiceP95LatencyHigh + ServiceCpuHigh + ServiceCpuThrottled）、9080 payment（ServiceP95LatencyHigh）全部 `incident_group=GRP-9077`；9079 `parent_incident_id=null`，9077/9078/9080 `parent_incident_id=9079`。
- 根因选择符合规则：product-service 处于拓扑最下游，且其 CPU 资源类告警优先于各服务的延迟类告警。
- `GET /api/incidents/9078/group` 返回：`groupId=GRP-9077`、`rootIncidentId=9079`，成员顺序 9079 product → 9077 order → 9078 gateway → 9080 payment（根因在首位）。

### 4.3 诊断守门与根因诊断

- 症状事故 9078：`POST /api/incidents/9078/diagnoses` → HTTP **409**，响应 `{"code":40901,"message":"该事故是事故组 GRP-9077 的症状事故，诊断只在根因事故 #9079 执行"}`，未创建任务。
- 根因事故 9079：`POST /api/incidents/9079/diagnoses` → task 25 完成，report 9220：`verdict=likely`、`confidence=strong`、`rootCauseService=product-service`、`faultType=cpu`、`cost=0.039102` 元、`durationMs=23998`。
- 症状事故 9077/9078/9080 均未创建诊断任务。

### 4.4 恢复与告警清零

- `chaos/recover.sh EXP-20261225-140110-cpu` 成功；服务器 `NanoCpus=2000000000`、product-service `/tmp` 无忙循环文件、`docker stats` 0.10%。
- 本地 Prometheus 活跃告警 0、Alertmanager 活跃告警 0；事故 9079 的 `ServiceCpuHigh`、`ServiceCpuThrottled`、`ServiceP95LatencyHigh` 等告警全部 resolved。

## 5. 未覆盖 / 边界

- 9073–9076 为首轮未成组的失败验证样本，保留在本地库；生产部署需执行 `infra/db/migrate-incident-correlation.sql`。
- 根因选择是确定性启发式（最下游 + 非延迟优先），不是因果推断；根因服务未触发告警时仍以最下游告警事故为根因，需人工复核。
- 前端隐藏按钮不是权限边界，后端 `DiagnosisRunService.submit` 守门是强约束。
- 手动事故（`source=manual`）不参与关联；拓扑为空/失败时降级为不关联。
- `eval_results/` 为未跟踪目录（含本地验证 token），未提交。

## 6. 非 git 目录改动

- 无代码改动；本地 MySQL 执行了 `infra/db/migrate-incident-correlation.sql`（该文件在 git 仓库内）。
