# Tasks

## 1. OpenSpec 变更

- [x] 1.1 完成 proposal / design / tasks 与 `alert-ingestion`、`incident-forensics` 规格 delta，`openspec validate alert-dedupe-evidence-scope --strict` 通过

## 2. Java 实现（先测后改）

- [x] 2.1 新增/更新 `AlertIngestionServiceTest`：窗口内合并、窗口外新建、窗口可配置、并发两个不同告警名同服务只建一条事故；`AlertHistoryConnectorAdapterTest`：携带 incidentId 时过滤其他事故告警；`ProjectConfigTest`：去重窗口默认值与读取
- [x] 2.2 `config/project.template.json` + `ProjectConfig` 增加 `alert.dedupeWindowSeconds`；`AlertService` 实现按服务锁 + 事务模板 + 时间窗合并
- [x] 2.3 `AlertHistoryConnectorAdapter` 按请求 `incidentId` 过滤告警
- [x] 2.4 运行定向测试与 Java 全量 `mvn -q test` 通过

## 3. 真实产物与收尾

- [x] 3.1 重新打包并重启 8088，真实并发 webhook 验证只生成一条事故，且 `query_alerts` 不再返回其他事故告警
- [x] 3.2 更新 README 与 `VERIFICATION.md`，`openspec validate --all --strict` 通过，归档并提交（一个 change 一次提交）
