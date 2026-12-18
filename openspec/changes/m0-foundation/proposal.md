# Proposal

## Why

毕业设计《基于大语言模型的智能运维诊断系统》已有可运行的实验床、单轮 LLM 诊断脚本与一个控制面原型，但控制面原型（单文件 HTML + Spring Boot + H2 + 进程直调脚本）与目标架构（Java 业务域 + Python FastAPI 诊断引擎 + Vue3/Element Plus 三栏工作台 + MySQL 8）存在结构性差距：缺少统一响应契约、连接器抽象、调查步骤与证据账本落库、工具调用循环与人工复核闭环。本提案按《Aurora 复刻 详细开发规格》的 M0 里程碑重新搭建工程底座，为后续 M1–M6 的增量开发提供可验证的骨架与约定。

## What Changes

- 新建独立仓库 `agentops/`（git 初始化 + OpenSpec 初始化），建立三端骨架目录：`apps/console`（Java Spring Boot 控制台，8088）、`apps/agent`（Python FastAPI 诊断引擎，8000）、`apps/frontend`（Vue3 + Vite + Pinia + Element Plus，5173）。
- 建立安全配置边界：提交 `config/project.template.json`（无密钥），本机 `config/user.project.json` 被 git 忽略并由三端读取；密码/密钥不进入仓库。
- 建立统一响应体 `{code, message, data}` 与错误码分类（`AUTH_*`、`BUSINESS_*`、`VALIDATION_*`、`SYSTEM_*`），Java 侧统一异常处理。
- 健康检查链路：前端 → Java `GET /api/health`（含 Python 引擎可达性）；Java → Python `GET /health`。
- 前端壳层：Vue Router 路由骨架、Pinia、Element Plus 暗色主题基础、API 封装与 Vite 代理（`/api` → 8088）、左侧导航 + 主区域布局；页面为占位骨架。
- 质量门禁命令：`openspec validate --all`、`git diff --check`、Java 测试、Python pytest + ruff、前端 typecheck/test/build。
- 既有原型（`ops-console/`、`ops-monitoring/`、`cascade-fault-lab/`）保留在原位置作为参考与数据面，不在本 change 中删除或迁移。

## Capabilities

### New Capabilities

- `project-foundation`: 仓库布局、安全配置边界（模板 + 本机覆盖 + 忽略规则）、三端可构建可测试的质量门禁。
- `service-health-chain`: 三端服务启动与健康检查互通、统一响应体与错误码。

### Modified Capabilities

（无）

## Impact

- 新增仓库 `D:/graduation thesis/agentops/`（git 初始化，尚无提交）。
- 新增 Java 工程（Spring Boot 3 + Java 17 + Maven + MySQL 8 驱动，暂不建表）、Python 工程（FastAPI + uv）、前端工程（Vue3 + Vite + Pinia + Vue Router + Element Plus）。
- 本机 MySQL 8（`127.0.0.1:3306`）将被使用，库名 `agentops`；密码由用户在 `config/user.project.json` 中填写。
- 不修改实验床（`cascade-fault-lab/`）与服务器；不修改现有原型代码。
