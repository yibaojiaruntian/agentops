# AgentOps 工程约定（AGENTS.md）

本目录是毕业设计《基于大语言模型的智能运维诊断系统设计与实现》的工程仓库。
新对话继续时，先读本文件，再读 `README.md`（已完成变更与技术说明）。

## 目录

| 路径 | 说明 |
| --- | --- |
| `apps/console` | Java 控制台后端（Spring Boot 3.3.5 / Java 17 / MyBatis，端口 8088） |
| `apps/agent` | Python 诊断引擎（FastAPI + uv，端口 8000） |
| `apps/frontend` | Vue3 工作台（Vue 3.5 + Vite 7 + Pinia + Element Plus，开发端口 5173） |
| `config` | `project.template.json`（入库、无密钥）与 `user.project.json`（忽略、含密码） |
| `infra/db` | `init.sql`（幂等建表）与各变更的幂等迁移脚本 |
| `openspec` | 规格（`specs/`）与变更（`changes/`、`changes/archive/`） |

## 仓库级约定

- 流程：proposal/design/tasks/spec delta → `openspec validate --all --strict` → 实现 → 测试 → `VERIFICATION.md` → `openspec archive` → 提交。一个 change 一次提交。
- 费用：所有开发与架构调整默认 **0 元**（不调用大模型）；评测需先报预算上限并获批。
- 密钥：只从 `config/user.project.json` 运行时读取，不写进代码、文档、日志或结果文件；`ConnectorContext.toString` / `Provenance.toString` 不输出配置值；接口返回 `***` 掩码。
- 只读：数据面（服务器）只读采集，不新增常驻组件；诊断 Agent 只读，不做修复动作。
- 契约：既有接口与语义保持兼容（加法式扩展优先）。「显式路由失败不回退、不静默换源、不回退 Mock」是硬语义。
- 诚实地不要伪造：骨架/占位适配器必须 `mock=true` 且 `priority=900`；前端对无真实源的能力标注「未接真实源」，不留半截渲染。
- 隔离：一切业务表按 `org_id` 隔离；跨组织访问按「不存在」处理（40401），不使用 403。
- 环境：Windows PowerShell 5.1（无 `&&` / `||`）；Maven 带逗号参数加引号；删除用可回收方式，不要用永久删除命令。

## 工程约束

以下六条来自 pstack 的原则，已改写成本仓库可执行的条款。判据是：**能被机器检查的，就不要写成给人读的提醒**。

### 1. 同一约定写第二遍，就把它变成结构（encode lessons in structure）

当你（人或 Agent）第二次写下同一句提醒时，先问：这能不能变成 lint 规则、断言、测试、脚本或元数据标记？

- 能 → 就实现它，并删掉那条文字提醒。
- 不能（确实需要判断）→ 保留文字，但必须附一个「失败案例」，说明违反后长什么样。

本仓库已落实的例子（照这个标准做）：
`openspec validate --all --strict`（规格漂移）、`assert_injection.py`（注入是否真发生，不合格样本进 `data/rejected.txt`）、H2 `schema-h2.sql` 与 MyBatis XML 的契约测试（表结构偏差直接暴露）、前端 `--no-file-parallelism`（规避已知抖动，而不是每轮口述）。

### 2. 「完成」= 真实产物验证，不是编译通过（prove it works）

声明完成之前，必须拿到真实产物的证据：真正跑起来、读真实返回值、看真实 diff。以下都不算证据：进程存在、文件存在、时间戳变新、自己的总结、`BUILD SUCCESS`。

- 后端：起 8088 → 用真实 token 打真实接口 → 读真实响应字段。
- 前端：`npm run build` 之外，还要跑页面级测试并核对已渲染文本。
- 集成：走完整链路（告警 → 事故 → 诊断 → 报告 → 证据）。
- 验证失败时，先怀疑观察手段是否可靠（走错账号、读缓存、看错端口），再怀疑系统。

### 3. 小单元交付，每单元结束于可验证状态（sequence verifiable units）

- 一个 change 一个提交；同一批「相似编辑」不得攒到最后一起验。
- 每个单元的标准动作：确认基线是干净的 → 做一处改动 → 跑对应检查 → 通过后才进下一处。
- 门禁顺序固定：`mvn test` → `vitest run` → `ruff + pytest` → `openspec validate --strict`。任一项失败即停，不带病叠加。

### 4. 让非法状态不可表达（type system discipline）

静态类型是免费的证明助手；放到运行时才失败的状态，就是编译器本可以拦下的状态。

- 变体用判别式建模，不要用「一堆可空字段」：`Boolean` 三态（`null` 表示「全接受」）这类约定必须收敛成显式枚举或专用类型。
- 外部数据在边界处解析（DTO / `record` / Pydantic），进入内部后不再是一袋 `Map<String,Object>`。
- 枚举不叫「字符串常量类」：`Connector.CATEGORY_*` 这类常量应逐步换成枚举。
- 前端同理：`status: string` 应收敛成字面量联合类型，未知值必须显式降级而不是静默渲染。

### 5. 先减后加（subtract before you add）

加功能之前先清掉：死代码、只有一个调用方的包装层、一次性兼容层、投机性的校验与分支。

- 增删前先问「删掉它会不会让下一个改动更小？」。答案是「会」就先删。
- 不做投机性设计：没有第二个实现的接口、为将来准备却永远没来的抽象，一律不留。
- 这直接约束本仓库：无真实数据的 Mock 连接器、与「只读」定位冲突的编排类组件，都应删除而不是保留占位。

### 6. 守住上下文窗口（guard the context window）

上下文不可再生，每个进入主线程的 token 都要付出代价。

- 大输出（全量测试日志、`package-lock.json`、几百 MB 日志、超长 grep）先分流给子 Agent 或走文件/脚本，主线程只拿结论。
- 没用到的文件不读；需要时再读，不要「先全读一遍」。
- 高频复用的模板与命令清单写在这里，而不是散在多处。

## 门禁命令（可直接复制）

```powershell
# Java
Set-Location 'D:/graduation thesis/agentops/apps/console'
$env:JAVA_HOME='C:/Program Files/Java/jdk-17'
& 'D:/maven/apache-maven-3.9.10/bin/mvn.cmd' -q test

# 前端（typecheck / build 用 npm.cmd；全量测试串行避免既有 5s 抖动）
Set-Location 'D:/graduation thesis/agentops/apps/frontend'
& 'D:/node_js/npm.cmd' run typecheck
& 'D:/node_js/node.exe' node_modules/vitest/vitest.mjs run --no-file-parallelism

# Python / OpenSpec
Set-Location 'D:/graduation thesis/agentops/apps/agent'
& 'C:/Users/况一炜/.local/bin/uv.exe' run ruff check .
& 'C:/Users/况一炜/.local/bin/uv.exe' run pytest -q
Set-Location 'D:/graduation thesis/agentops'
openspec validate --all --strict
```

## 术语

- 「组织」= 隔离单位（`org_id`）；不叫工作区。
- 「数据面 / 被观测环境」= 服务器；「环境」= 连接器实例的 `environment`。
- 「能力」= `metrics.query` / `logs.search` / `trace.query` / `service.state` / `deploy.history` / `alerts.query` / `service.topology`（当前 7 项）。
- 「版本账本」= 受管服务拓扑；外部源只提候选，人做差异确认。
