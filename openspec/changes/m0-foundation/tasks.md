# Tasks

## 1. 仓库与 OpenSpec 骨架

- [x] 1.1 在 `agentops/` 根写入 `.gitignore`（忽略 `config/user.project.json`、`node_modules/`、`dist/`、`target/`、`.venv/`、`__pycache__/`、`.idea/`、`*.log`），并验证 `git check-ignore config/user.project.json` 返回被忽略
- [x] 1.2 写入 `config/project.template.json` 与 `README.md`（目录、启动命令、质量门禁），并验证模板中无任何密码/密钥

## 2. Java 控制台骨架（apps/console）

- [x] 2.1 创建 Maven 工程 `pom.xml`（Spring Boot 3.3.x、Java 17、spring-boot-starter-web、mysql-connector-j），并验证 `mvn -q -DskipTests package` 成功
- [x] 2.2 实现统一响应体 `ApiResponse`、错误码枚举、`@RestControllerAdvice` 与 `GET /api/health`（含 `agentReachable`、`dbConfigured`），并验证 `/api/health` 返回 `{code:0,message:"ok",data:{...}}`
- [x] 2.3 写配置读取（`config/user.project.json`，缺省回落模板）与 Java 单元测试，并验证 `mvn test` 通过

## 3. Python 诊断引擎骨架（apps/agent）

- [x] 3.1 用 uv 创建 `pyproject.toml`（FastAPI、pydantic v2、pytest、ruff）与 `agentops_agent` 包，并验证 `uv run pytest` 通过
- [x] 3.2 实现 `GET /health` 与统一响应体/错误处理、配置读取（`AGENTOPS_CONFIG`），并验证 `uv run uvicorn agentops_agent.main:app --port 8000` 后 `GET /health` 返回 200
- [x] 3.3 写 pytest 用例覆盖健康检查与错误响应体，并验证 `uv run ruff check .` 与 `uv run pytest` 通过

## 4. Vue3 前端壳层（apps/frontend）

- [x] 4.1 用 Vite 创建 Vue3 + Pinia + Vue Router + Element Plus 工程，配置 `/api` 代理到 8088，并验证 `npm run build` 成功
- [x] 4.2 实现左侧导航壳层 + 事故列表/连接器/通知记录三个占位路由页，并验证路由切换后主区域内容变化
- [x] 4.3 实现 `src/api/client.js`（解统一响应体）与 `GET /api/health` 调用并在壳层显示后端/引擎状态，并验证浏览器访问 5173 时显示健康状态

## 5. 集成验证与文档

- [x] 5.1 启动三端并验证健康检查链路：前端 5173 → Java 8088 `/api/health` → Python 8000 `/health` 全部可达
- [x] 5.2 运行全部门禁（`openspec validate --all`、`git diff --check`、Java `mvn test`、Python `ruff`+`pytest`、前端 `typecheck/test/build`）并全部通过
- [x] 5.3 更新 `README.md` 记录启动方式与质量门禁，并验证文档中的命令可照抄执行
