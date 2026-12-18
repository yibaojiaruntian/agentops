# AgentOps 智能运维诊断系统

毕业设计《基于大语言模型的智能运维诊断系统设计与实现》的新工程仓库。采用 OpenSpec（spec-driven，简体中文）做规范驱动开发。

## 目录

| 路径 | 说明 |
| --- | --- |
| `apps/console` | Java 控制台后端（Spring Boot 3.3.5 + Java 17 + Maven，端口 8088，包 `com.ecut.agentops`） |
| `apps/agent` | Python 诊断引擎（FastAPI + Pydantic v2，uv 管理，端口 8000，包 `agentops_agent`） |
| `apps/frontend` | Vue3 前端工作台（Vue 3.5 + Vite 7 + Pinia + Vue Router 4 + Element Plus 暗色主题，端口 5173） |
| `config` | 配置模板 `project.template.json`（入库，无密钥）与本机配置 `user.project.json`（git 忽略，含密码） |
| `infra` | 基础设施说明（M0 为占位；MySQL 8 用本机服务，不走 Docker） |
| `openspec` | OpenSpec 规格与 change（`openspec/changes/`） |

## 本机前置

- JDK 17：`C:/Program Files/Java/jdk-17`
- Maven：`D:/maven/apache-maven-3.9.10/bin/mvn.cmd`
- Python 3.13 + uv：`C:/Users/况一炜/.local/bin/uv.exe`
- Node 22：`D:/node_js/node.exe`（npm 在 `D:/node_js/npm.cmd`）
- 本机 MySQL 8：`127.0.0.1:3306`，服务 `MySQL80`

## 配置

1. 复制 `config/project.template.json` 为 `config/user.project.json`（已被 `.gitignore` 忽略）。
2. 在 `config/user.project.json` 的 `mysql.password` 填入本机 MySQL 8 的 root 密码（M1 建表前必须）。
3. 三端运行时深合并「模板 + 本机配置」：
   - Java：`--agentops.config=<user.project.json 或 config 目录>` 或环境变量 `AGENTOPS_CONFIG`
   - Python：环境变量 `AGENTOPS_CONFIG`（指向 user.project.json 或 config 目录）
   - 前端：只经 Vite 代理访问 `/api`，不读取含密钥的配置

## 启动（三端）

### Python 诊断引擎（8000）

```powershell
Set-Location 'D:/graduation thesis/agentops/apps/agent'
$env:AGENTOPS_CONFIG='D:/graduation thesis/agentops/config/user.project.json'
uv run uvicorn agentops_agent.main:app --port 8000
```

验证：`Invoke-WebRequest http://localhost:8000/health` 返回 `{"code":0,"message":"ok","data":{"status":"UP",...}}`。

### Java 控制台（8088）

```powershell
Set-Location 'D:/graduation thesis/agentops/apps/console'
& 'D:/maven/apache-maven-3.9.10/bin/mvn.cmd' -q -DskipTests package
Set-Location 'D:/graduation thesis/agentops/apps/console/target'
& 'C:/Program Files/Java/jdk-17/bin/java.exe' -jar agentops-console-0.1.0.jar --agentops.config='D:/graduation thesis/agentops/config/user.project.json'
```

验证：`GET http://localhost:8088/api/health` 返回 `{code:0,message:"ok",data:{status,service,dbConfigured,agentReachable,agentBaseUrl}}`。

### Vue3 前端（5173）

```powershell
Set-Location 'D:/graduation thesis/agentops/apps/frontend'
npm install
npm run dev
```

`/api` 由 Vite 代理到 `http://localhost:8088`。浏览器打开 `http://localhost:5173`，左侧导航含「事故列表 / 连接器 / 通知记录」三个占位路由，壳层底部显示「引擎 可达 / MySQL 已配置」。

## 质量门禁

在 `agentops/` 下执行：

```powershell
# 1. OpenSpec 校验
openspec validate --all

# 2. 空白/冲突标记检查
git diff --check

# 3. Java 测试
Set-Location 'D:/graduation thesis/agentops/apps/console'
& 'D:/maven/apache-maven-3.9.10/bin/mvn.cmd' -q test

# 4. Python 静态检查与测试
Set-Location 'D:/graduation thesis/agentops/apps/agent'
uv run ruff check .
uv run pytest

# 5. 前端类型检查、测试、构建
Set-Location 'D:/graduation thesis/agentops/apps/frontend'
npm run typecheck
npm run test
npm run build
```

## OpenSpec 工作流

```powershell
openspec new change <name>            # 新建 change
openspec status --change <name>       # 查看产物进度
openspec validate <name>              # 校验 change
openspec archive <name>               # 归档已完成的 change
```

当前 change：`openspec/changes/m0-foundation/`（M0 脚手架与约定）。
