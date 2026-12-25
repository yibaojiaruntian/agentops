# Tasks

## 1. OpenSpec 变更

- [x] 1.1 完成 proposal / design / tasks 与 `alert-ingestion` 规格 delta，`openspec validate remove-live-capture --strict` 通过

## 2. 在线链路移除自动取证（先测后改）

- [x] 2.1 先写测试：新建事故 firing 告警通过 4 参 `AlertService` 正常入库且不依赖 `RemoteCaptureService`；旧 `capture.enabled=true` 配置下告警接入不写本地样本目录
- [x] 2.2 `AlertService` 移除 `RemoteCaptureService` 依赖与自动取证触发
- [x] 2.3 删除 `RemoteCaptureService`、`CaptureCommandRunner`、`OpenSshCaptureCommandRunner` 及对应测试；清理 `ProjectConfig` 的 `capture.*` 方法（保留 `dockerSshTarget` 的历史 `capture.sshTarget` 回退）与模板 `capture` 段
- [x] 2.4 更新 `README.md` 与 `docs/05-毕设进度总结-供Agent同步.md`，说明在线不落盘、离线五件套保留

## 3. 验证与收尾

- [x] 3.1 运行 Java 全量 `mvn -q test`（必要时临时 `docker stop ops-loki`）、Python `ruff check .` + `pytest -q`、`openspec validate --all --strict`、`git diff --check`
- [x] 3.2 重启 8088 新 jar，发送一条新建事故告警（旧配置 `capture.enabled=true` 仍存在），验证不产生 `remote-capture` 日志、不新增 `server-data-live` 目录、事故正常创建
- [x] 3.3 编写 `VERIFICATION.md`，归档并提交（一个 change 一次提交）
