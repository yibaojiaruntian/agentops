# Verification: connector-catalog-ia

日期：2026-12-22  
范围：连接器页路由能力矩阵置顶、用户域分类、搜索/领域筛选、已连接/待接入状态分区与卡片排版。  
费用：**0 元**（未调用大模型）。

## 1. 自动化门禁

| 检查 | 命令 | 结果 |
| --- | --- | --- |
| 前端类型检查 | `apps/frontend`: `npm run typecheck` | **通过** |
| 前端测试 | `apps/frontend`: `npm run test` | **18 文件 150 测试通过** |
| 前端构建 | `apps/frontend`: `npm run build` | **通过**（仅既有的 index chunk >500kB warning） |
| Java 全量测试 | `apps/console`: `mvn test` | **265 passed / 0 failed** |
| Python 检查与测试 | `apps/agent`: `uv run ruff check .` + `uv run pytest -q` | **All checks passed / 93 passed** |
| OpenSpec 校验 | `openspec validate --all --strict` | **归档前 20 passed、归档后 19 passed（均 0 failed）** |

## 2. 页面验证

- 路由能力矩阵位于连接器目录之前，展示能力、当前路由、可选源（中文名 + adapterType）与源状态（可用 · 真实源 / 未连接 · 真实源 / 模拟源 / 未接入 / 自动选择）。
- 目录支持按领域筛选与关键字搜索；FIXTURES 7 条连接器按 2 条已连接 + 5 条待接入分成两个分区；筛选无结果展示“没有匹配的连接器”与“清除筛选”。
- 空态保持 `.el-empty` 与“暂无连接器”及“查看接入引导/刷新”；配置 schema 表单、JSON 文本域回退、连接/断开、Mock 连接提示、查询预演与路由切换均回归通过。
- 测试修复：旧测试中依赖卡片索引与共享夹具可变引用的断言改为按卡片标题定位并在 mock 响应中深拷贝列表，避免跨测试状态污染。

## 3. 说明

- 本变更仅改前端与测试，不改后端接口与 category 枚举。
- 切换前预检/试查对比（Phase 3b）未包含在本变更，仍待后续实现。
