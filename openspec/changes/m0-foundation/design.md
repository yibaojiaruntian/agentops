# Design

## Context

见 proposal.md 的 Why。当前仓库 `agentops/` 为空（仅 `openspec/` 初始化），目标架构来自《Aurora 复刻 详细开发规格》：Vue3 三栏工作台 → Java Spring Boot 控制台（业务域）→ Python FastAPI 诊断引擎（AI 域）。本机环境：Windows + PowerShell，Python 3.13（uv 0.12.23）、Node 22 + npm 10、JDK 17 + Maven 3.9.10、本地 MySQL 8（`127.0.0.1:3306`，服务 MySQL80 运行中，root 需密码）。OpenSpec CLI 1.14.0，schema `spec-driven`。

## Goals / Non-Goals

**Goals:**
- 三端骨架可独立启动、可构建、可测试，健康检查链路贯通。
- 统一响应体 `{code, message, data}` 与错误码分类落到 Java 与 Python 的基础实现。
- 安全配置边界：`config/project.template.json` 入库、`config/user.project.json` 忽略并由三端读取。
- 前端壳层：Vue Router + Pinia + Element Plus 暗色主题，路由占位页。

**Non-Goals:**
- 不实现事故域、告警接入、连接器、诊断引擎、评测、通知（分别属于 M1–M5）。
- 不建任何业务表、不迁移 H2 数据、不修改 `cascade-fault-lab/`、`ops-console/`、`ops-monitoring/`。
- 不引入 Docker 运行应用（本机 MySQL 直连）；不引入 Redis/RabbitMQ。

## Decisions

- **目录**：`apps/console`（Maven 工程，Spring Boot 3.3.x + Java 17，包 `com.ecut.agentops`）、`apps/agent`（uv 工程，FastAPI + Pydantic v2，包 `agentops_agent`）、`apps/frontend`（Vite 工程，Vue 3.5 + Pinia + Vue Router 4 + Element Plus）。理由：贴合规格的职责边界（Java 业务域 / Python AI 域 / Vue 工作台）。
- **配置读取**：`config/project.template.json` 提交，`config/user.project.json` 忽略；Java 通过启动参数 `--config=../config/user.project.json` 或默认路径读取；Python 通过环境变量 `AGENTOPS_CONFIG` 指向；前端仅经 Vite `define` 注入 allowlist（标题、apiBaseUrl），禁止把含密钥的完整 JSON 打进浏览器 bundle。理由：规格 P01 的安全边界 + 本机 MySQL 密码由用户填写。
- **统一响应体**：Java 用 `ApiResponse<T>` + `@RestControllerAdvice`；Python 用 Pydantic 模型 + 异常处理器。错误码枚举放在各端常量类中（后续可提升为共享 contract）。
- **健康检查**：Java `/api/health` 用短超时（500ms）调 Python `/health`，失败不抛异常，`agentReachable=false`。
- **MySQL**：本 change 只引入驱动与数据源配置（`application.yml` 读 user.project.json 中的 host/port/db/user/password），不建表；M1 才建表。
- **前端**：沿用规格 11.x 的页面清单做路由骨架；壳层用左侧导航（事故列表 / 连接器 / 通知记录），Element Plus 暗色主题（`html.dark`）。
- **构建产物**：前端 `npm run build` 输出到 `apps/frontend/dist`，v1 不要求由 Java 托管（开发用 5173 + 代理）。

## Risks / Trade-offs

- [Java 启动依赖 Python 引擎做健康检查] → 健康检查用短超时 + 失败降级，不阻塞启动。
- [本机 MySQL 密码未提供前无法验证数据源连接] → 本 change 不连库验证；`/api/health` 只报配置是否已填（`dbConfigured`），M1 建表前由用户填写 `config/user.project.json`。
- [Windows 下 Maven/JDK 路径] → 在 README 记录本机 `JAVA_HOME=C:/Program Files/Java/jdk-17` 与 `D:/maven/apache-maven-3.9.10/bin/mvn.cmd`。
- [前端引入 Element Plus 体积变大] → 按需引入（unplugin-vue-components 或手动引入），构建产物控制在合理范围。

## Migration Plan

新建目录并逐步落地；旧原型 `ops-console/` 保留作为参考，不改动。回滚即删除 `agentops/`。

## Open Questions

- 无（产品名暂用 AgentOps；MySQL 密码由用户在 `config/user.project.json` 填写）。
