# Tasks

## 1. OpenSpec 变更

- [x] 1.1 完成 proposal / design / tasks 与 `alert-ingestion`、`incident-lifecycle` 规格 delta，运行 `openspec validate alert-resolve-semantics --strict` 通过

## 2. Java 告警恢复语义修复（先测后改）

- [x] 2.1 在 `AlertIngestionServiceTest` 更新/新增用例：resolved 无相关事故不建事故不落库；全部告警恢复只写 `resolved_at` 保持状态；已终态事故收到合并告警的 resolved 收口到原事故；无匹配 firing 的孤立 resolved 不污染历史事故；运行定向测试观察失败
- [x] 2.2 `IncidentMapper` + XML 新增不限状态的最近事故查询；`AlertService` 实现恢复收口回退链与只写恢复时间；运行定向测试通过
- [x] 2.3 更新 `AlertServiceCaptureTriggerTest` 对孤立 resolved 的断言（不建事故、不落库、不取证）；运行定向测试通过

## 3. 门禁与真实产物核对

- [x] 3.1 运行 Java 定向与全量 `mvn -q test` 通过（391 tests，0 failures）
- [x] 3.2 重启 8088 后，真实调用 webhook 验证：活动事故恢复后状态保持 NEW 且页面仍可诊断；已终态事故合并告警的 resolved 不再新建事故
- [x] 3.3 清理本机临时账号与幽灵事故 9016 数据，并在浏览器确认 9015/9018 显示诊断结论
- [x] 3.4 更新 README 与 `VERIFICATION.md`，`openspec validate --all --strict` 通过，归档变更并提交（一个 change 一次提交）
