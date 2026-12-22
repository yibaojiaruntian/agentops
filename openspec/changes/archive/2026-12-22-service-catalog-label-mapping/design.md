# Design: 服务目录与标签映射

## 背景

受管拓扑的节点表已经是服务身份载体，但它只被当作"画图数据"。而适配器把规范服务名直接当标签值下发，只支持全局一个口径（Prometheus 硬编码 `service` 标签，Loki 用可配置的 `serviceLabel`）。本变更补上"按服务的标签映射"这一层，并把拓扑节点提升为可查询的服务目录。

## 决策

### 1. 服务目录不新建表，从受管拓扑节点派生

`GET /api/service-catalog` 读取当前组织最新拓扑版本的 **active 节点**，派生：

```java
public record ServiceCatalogEntry(String serviceName, String displayName, String kind, String source,
                                  boolean locked, String firstSeenAt, String lastSeenAt,
                                  Integer versionNo, String versionSource,
                                  List<LabelMappingView> mappings) {}
```

理由：服务身份必须有**单一真相源**。新建服务表会产生"拓扑节点"与"服务目录"两份名单，二者漂移后无法判断谁对。版本号与来源随条目返回，使前端能显示"这份目录来自哪个拓扑版本"，与版本账本定位一致。

### 2. 标签映射独立建表（用户已确认）

```sql
CREATE TABLE service_label_mapping (
  id           BIGINT AUTO_INCREMENT PRIMARY KEY,
  org_id       BIGINT       NOT NULL DEFAULT 1,
  service_name VARCHAR(128) NOT NULL,
  adapter_type VARCHAR(64)  NOT NULL,
  label_key    VARCHAR(64)  NOT NULL,
  label_value  VARCHAR(256) NOT NULL,
  updated_at   TIMESTAMP    NOT NULL,
  UNIQUE KEY uk_label_mapping (org_id, service_name, adapter_type, label_key)
);
```

- 一个服务对一个适配器可以有**多个标签**（K8s 的 `namespace=prod` + `app=order`），所以唯一键是四列组合，不是三元组。
- 放在独立表而非拓扑节点上：改映射不应产生新的拓扑版本（映射是查询口径，不是拓扑结构）；映射也不参与版本回滚。
- `label_key` 与 `label_value` 都要做字符校验（键为合法标签名，值为非空且不含引号/换行），避免拼进选择器时产生注入。

### 3. 查询期解析映射：`ServiceLabelResolver`

```java
public interface ServiceLabelResolver {
    /** 返回该组织该适配器对该服务的标签键值；无映射时返回空 Map（由适配器使用默认口径）。 */
    Map<String, String> resolve(Long orgId, String adapterType, String serviceName);
}
```

- 保持"适配器只读传入上下文"的既有约束：**映射随上下文一起传入**，而不是让适配器自己去查库。
- 做法：`ConnectorContext` 新增不可变字段 `labels`（`Map<String,String>`，`orgId + adapterType + serviceName` 对应的映射键值，无映射时为空）。`ConnectorService` 在执行适配器前调用 `ServiceLabelResolver.resolve(...)`，把结果一并构进本次调用的上下文快照；因此映射与配置一样，构成"本次调用的不可变快照"，在途查询不受后续映射变更影响。

### 4. 映射生效与溯源

- Prometheus：有映射时拼 `metric{label1="v1",label2="v2"}`，无映射时保持既有 `metric{service="X"}`（**完全向后兼容**，不改变既有查询行为）。
- Loki：有映射时用映射键值构造选择器；无映射时保持既有 `serviceLabel` 逻辑。
- 溯源新增 `labelsApplied`（`Map<String,String>`，实际下发的标签键值；无映射时为空），`query` 里自然体现换算后的选择器。这样"规范服务名 → 实际标签值"可追溯。

### 5. `service.topology` 转正

新增 `ManagedTopologyConnectorAdapter`（type `service-topology`，真实源，`priority=50` 低于骨架的 900）：

- `capabilities() = {service.topology}`
- `execute`：取当前组织最新拓扑版本（或按 `incidentId` 对应事故的生效版本——复用 `resolveForIncident` 的语义），返回 active 节点与两端 active 的边，`mock=false`；`describeQuery` 返回 `受管拓扑版本 v{n}（{source}）`。
- `probe`：有版本即可用。
- 同时从 `SkeletonAdaptersConfig` 移除 `service-catalog` 骨架 bean（`alert-source` 保留）。

## 风险

| 风险 | 处理 |
| --- | --- |
| 映射注入选择器 | `label_key` 校验为合法标签名，`label_value` 禁止引号/换行/反斜杠；新增单元测试覆盖非法输入被拒 |
| 改变既有查询行为 | 无映射时行为**逐字不变**（Prometheus 仍拼 `service`，Loki 仍用 `serviceLabel`）；新增回归测试断言无映射时查询语句与变更前一致 |
| 拓扑节点被下线后映射成为孤儿 | 目录只列 active 节点；映射按 `service_name` 保存不随节点下线删除（节点可能恢复），前端对"目录中不存在的服务"的映射不展示但在库中保留 |
| 骨架移除导致 auto 落空 | 真实适配器优先级 50 < 骨架 900，`auto` 会命中真实源；仅当组织无拓扑版本时返回可读错误（不伪造） |

## 不做的事

- 不接真实外部拓扑源（K8s/OTel/Jaeger/CMDB）——本轮只把账本本身变成可查询的真实源。
- 不做外部候选导入与差异确认接口/界面（复用既有部署同步路径，留待后续变更）。
- 不改受管拓扑版本机制与既有拓扑页交互。
