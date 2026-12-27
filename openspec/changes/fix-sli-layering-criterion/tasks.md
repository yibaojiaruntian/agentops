# Tasks

## 1. OpenSpec 变更

- [ ] 1.1 完成 proposal / design / tasks 与 `evaluation-framework` 规格 delta
      （`openspec validate fix-sli-layering-criterion --strict` 通过）

## 2. 实现（先测后改）

- [ ] 2.1 先写失败测试：`layering.sli1_hit` 的「倍数+绝对增量+连续点」/「5xx 率」/「吞吐下降」三条支路；
      基线选取；窗口对齐；无基线 → 未覆盖
- [ ] 2.2 新建 `cascade-fault-lab/agent/eval/layering.py`（阈值单点定义 + `SLI_CRITERION_VERSION`）
- [ ] 2.3 `assert_injection.py` 的 peer SLI 判定切到 `layering.sli1_hit`，绝对阈值 200ms 降级为记录项
- [ ] 2.4 `MANIFEST.json` 写入每样本 `scenario` / `alert_surface` / `peer_sli1_count` / `criterion_version`
- [ ] 2.5 分层脚本 `_scenario_split.py` 改为调用 `layering.classify`，不再自算告警面

## 3. 复现与重标

- [ ] 3.1 20 样本两口径复算（`_layer_compare.py`），产出 `_layer_criterion_compare.json` 作为复现证据
- [ ] 3.2 6 个 CPU 样本按新口径重标层级，D0 归零如实记录
- [ ] 3.3 `docs/09` §0 修订记录补「v1.2 符合性修订」条目（阈值未改 + 原因 + 复现证据）
- [ ] 3.4 `docs/10` D0 场景卡补参数校准结论与 `measured_strength` 口径

## 4. D0 重新构造（实验侧）

- [ ] 4.1 在 6 vCPU VM 上校准 D0 的 (并发, 配额)：控制组 0 告警 + 根因专属告警 + peer 无 SLI-1
- [ ] 4.2 采集 ≥3 个独立 D0 样本（每故障前先跑同负载控制组）
- [ ] 4.3 校准不出来 → 如实写「D0 未覆盖」，该格标为未覆盖进报告

## 5. 验证

- [ ] 5.1 `pytest`（assert_injection / rule_baseline / 新增 layering 测试）全绿
- [ ] 5.2 `openspec validate --all --strict` 通过
- [ ] 5.3 断言产物 `peer_sli1_count` 与分层结果逐样本一致
- [ ] 5.4 阶段 B 选样清单按新口径重出（仍受 3.0 元预算上限约束）

## 6. 阶段 B（依赖第 4 节结果）

- [ ] 6.1 按新口径选 4 场景 × 3 样本 × R=3 ×（LLM + Agent），硬上限 3.0 元
- [ ] 6.2 报告按新分层出表，D0/D1/D2/D4 分开列
