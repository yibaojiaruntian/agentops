# Tasks

## 1. OpenSpec

- [x] 1.1 创建 `connector-catalog-ia` 变更并通过 `openspec validate --all --strict`

## 2. 前端信息架构

- [x] 2.1 `types/connector.ts` 增加能力中文标签、用户域定义与连接器领域判定工具
- [x] 2.2 `ConnectorsPage.vue` 顶部新增能力路由矩阵（中文源名/类型/真实源与模拟源/就绪状态）
- [x] 2.3 `ConnectorsPage.vue` 连接器目录增加搜索、领域筛选、已连接/待接入分区与卡片排版
- [x] 2.4 保持空态、配置弹窗、连接/断开、查询预演、路由切换行为与文案兼容

## 3. 测试与验证

- [x] 3.1 更新/补充页面测试：领域筛选、搜索、状态分区、路由矩阵真实/模拟与状态标签、空态与筛选无结果
- [x] 3.2 前端 typecheck / test / build 通过；全量门禁（Java/Python/OpenSpec）通过
- [x] 3.3 更新 README/规格并归档提交
