"""三路 runner、离线网关与预算守卫测试（使用假 LLM 客户端，不调用真实模型）。"""
from __future__ import annotations

import json
from pathlib import Path

import pytest

from agentops_agent.eval import runner, sample_loader
from agentops_agent.eval.offline_gateway import OfflineSampleGateway

METRICS = """timestamp,metric,value
1797260425,"process_cpu_usage{service=""order-service""}",0.10
1797260431,"process_cpu_usage{service=""order-service""}",0.11
1797260425,"process_cpu_usage{service=""product-service""}",0.68
1797260431,"process_cpu_usage{service=""product-service""}",0.72
1797260425,"process_cpu_usage{service=""payment-service""}",0.10
1797260431,"process_cpu_usage{service=""payment-service""}",0.12
"""

DOCKER = """timestamp,container,mem_usage_mb,cpu_percent
1797260425,order-service,250.0,9.0
1797260431,order-service,252.0,10.0
1797260425,product-service,260.0,55.0
1797260431,product-service,262.0,60.0
"""

TRACES = {
    "traceCount": 1,
    "spanCount": 1,
    "traces": {
        "t1": {
            "traceId": "t1",
            "durationMs": 120,
            "spanCount": 1,
            "hasError": False,
            "spans": [{
                "service": "gateway-service", "spanId": "t1", "parentSpanId": "",
                "spanName": "POST /api/order", "durationMs": 120, "errorType": "",
                "timestamp": "2026-12-14T23:00:25.000+08:00", "children": [],
            }],
        }
    },
}

LOG = """压测开始
---- 压测汇总 ----
duration_s: 60
total: 100
failed: 0
注入故障: cpu product-service
exp_20261214_230015_L3_cpu_product-service
---- 压测汇总 ----
duration_s: 60
total: 200
failed: 0
归档完成
"""

CONCLUSION_JSON = json.dumps({
    "verdict": "likely",
    "confidence": "strong",
    "root_cause_service": "product-service",
    "fault_type": "cpu",
    "evidence": [{"source": "metrics", "locator": "process_cpu_usage",
                  "observation": "product-service CPU 0.72"}],
    "ruled_out": [],
    "not_obtained": [],
    "explanation": "product-service CPU 明显偏高",
    "next_steps": ["扩容"],
}, ensure_ascii=False)


def make_sample(root: Path) -> Path:
    d = root / "exp_20261214_230015_L3_cpu_product-service"
    d.mkdir(parents=True)
    (d / "metrics.csv").write_text(METRICS, encoding="utf-8")
    (d / "docker_stats.csv").write_text(DOCKER, encoding="utf-8")
    (d / "traces.json").write_text(json.dumps(TRACES), encoding="utf-8")
    (d / "experiment.log").write_text(LOG, encoding="utf-8")
    (d / "label.json").write_text(json.dumps({
        "inject_time": "2026-12-14T23:00:25+08:00",
        "recover_time": "2026-12-14T23:01:48+08:00",
        "root_cause_service": "product-service",
        "root_cause_type": "cpu",
        "fault_type": "cpu",
        "injected": True,
    }), encoding="utf-8")
    return d


class FakeClient:
    model = "deepseek-chat"
    base_url = "https://api.deepseek.com"

    def __init__(self, messages: list[dict]):
        self.messages = list(messages)
        self.calls = 0

    def chat(self, messages, tools=None, temperature=0.0, max_tokens=2000):
        self.calls += 1
        if tools is None:
            reply = {"content": CONCLUSION_JSON}
        elif not self.messages:
            reply = {"content": CONCLUSION_JSON}
        else:
            reply = self.messages.pop(0)
        message = {"role": "assistant", "content": reply.get("content", "")}
        if reply.get("tool_calls"):
            message["tool_calls"] = reply["tool_calls"]
        return {
            "message": message,
            "usage": {"prompt_tokens": 1000, "completion_tokens": 200},
            "model_reported": "deepseek-chat",
        }


def test_offline_gateway_reads_sample_files_and_marks_mock(tmp_path):
    d = make_sample(tmp_path)
    gw = OfflineSampleGateway(d)
    metrics = json.loads(gw.call("query_metrics", {
        "service": "product-service", "metric": "process_cpu_usage"}))
    assert metrics["mock"] is False and len(metrics["series"]) == 1
    assert metrics["series"][0]["labels"]["service"] == "product-service"
    assert len(metrics["series"][0]["points"]) == 2
    # 样本目录名（含故障类型/目标服务）不得出现在返回内容中
    assert "exp_20261214" not in json.dumps(metrics, ensure_ascii=False)

    # 离线五件套不含服务业务日志：如实记未获取，不用实验流水账顶替
    # （2026-12-26 阶段 A 泄漏修复，见 openspec/changes/fix-eval-log-leak）
    logs = json.loads(gw.call("query_logs", {"keywords": []}))
    text = json.dumps(logs, ensure_ascii=False)
    assert "注入故障" not in text and "exp_2026" not in text
    assert logs["notObtained"] is True
    assert logs["reason"] == "sample_has_no_service_logs"
    assert logs["matchCount"] == 0 and logs["logs"] == []

    state = json.loads(gw.call("get_service_state", {"service": "product-service"}))
    assert state["serviceStates"][0]["service"] == "product-service"
    assert state["serviceStates"][0]["memoryMb"] == 262.0

    trace = json.loads(gw.call("get_trace", {"traceId": "t1"}))
    assert trace["traces"][0]["traceId"] == "t1"
    deploy = json.loads(gw.call("get_deploy_history", {}))
    assert deploy["mock"] is True and deploy["deployments"] == []
    assert gw.call("unknown_tool", {}).startswith("Error:")


HOST_STATS = (
    "timestamp,load1,load5,load15,cpu_percent,cpu_cores,"
    "mem_total_mb,mem_available_mb,swap_total_mb,swap_used_mb\n"
    "1797260425,0.42,0.35,0.30,18.50,2,3623,2100,2048,0\n"
    "1797260431,1.83,1.52,1.20,91.50,2,3623,1010,2048,12\n"
    "1797260437,0.55,0.90,1.05,22.00,2,3623,1990,2048,0\n"
)


def test_offline_gateway_host_state_reads_host_stats_and_marks_missing(tmp_path):
    d = make_sample(tmp_path / "with_host")
    (d / "host_stats.csv").write_text(HOST_STATS, encoding="utf-8")
    gw = OfflineSampleGateway(d)
    host = json.loads(gw.call("get_service_state", {"service": "host"}))["host"]
    assert host["notObtained"] is False
    assert host["load1"] == 1.83
    assert host["cpuPercent"] == 91.5
    assert host["cpuCores"] == 2
    assert host["swapUsedMb"] == 12.0
    assert host["memAvailableMb"] == 1010.0
    assert host["sampleCount"] == 3

    d2 = make_sample(tmp_path / "no_host")
    gw2 = OfflineSampleGateway(d2)
    data = json.loads(gw2.call("get_service_state", {"service": "host"}))
    host2 = data["host"]
    assert host2["notObtained"] is True
    assert host2["reason"] == "host_stats_missing"
    assert host2["load1"] is None and host2["cpuPercent"] is None


CONTAINER_METRICS = """timestamp,metric,value
1797260425,"process_container_cpu_usage_seconds{service=""product-service""}",0.0
1797260426,"process_container_cpu_usage_seconds{service=""product-service""}",0.70
1797260425,"process_container_cpu_usage_seconds{service=""order-service""}",0.0
1797260426,"process_container_cpu_usage_seconds{service=""order-service""}",0.20
1797260425,"process_container_cpu_usage_seconds{service=""payment-service""}",0.0
1797260426,"process_container_cpu_usage_seconds{service=""payment-service""}",0.18
1797260425,"process_container_cpu_quota_cores{service=""product-service""}",0.70
1797260426,"process_container_cpu_quota_cores{service=""product-service""}",2.0
1797260425,"process_container_cpu_quota_cores{service=""order-service""}",2.0
1797260426,"process_container_cpu_quota_cores{service=""order-service""}",2.0
1797260425,"process_container_cpu_quota_cores{service=""payment-service""}",2.0
1797260426,"process_container_cpu_quota_cores{service=""payment-service""}",2.0
1797260425,"process_container_cpu_periods{service=""product-service""}",100
1797260426,"process_container_cpu_periods{service=""product-service""}",200
1797260425,"process_container_cpu_throttled_periods{service=""product-service""}",0
1797260426,"process_container_cpu_throttled_periods{service=""product-service""}",70
"""


def test_offline_gateway_service_state_exposes_container_cpu_evidence(tmp_path):
    d = make_sample(tmp_path / "container")
    (d / "metrics.csv").write_text(CONTAINER_METRICS, encoding="utf-8")
    gw = OfflineSampleGateway(d)
    state = json.loads(gw.call("get_service_state", {"service": "product-service"}))
    s = state["serviceStates"][0]
    assert s["containerCpuUsagePeakCores"] == 0.7
    assert s["containerCpuQuotaCores"] == 0.7
    assert s["containerCpuSaturationPeakPercent"] == 100.0
    assert s["containerCpuThrottledRatioPercent"] == 70.0
    assert s["containerCpuPeerMedianPeakCores"] == 0.19
    assert s["containerCpuRelativeRatio"] == 3.68


def test_offline_gateway_trace_returns_span_details_with_self_time(tmp_path):
    d = make_sample(tmp_path / "with_spans")
    traces = {
        "traceCount": 1, "spanCount": 3,
        "traces": {"t1": {
            "traceId": "t1", "durationMs": 300, "spanCount": 3, "hasError": False,
            "spans": [{
                "service": "gateway-service", "spanId": "s1", "parentSpanId": "",
                "spanName": "POST /api/order", "durationMs": 300, "errorType": "",
                "timestamp": "2026-12-14T23:00:25.000+08:00",
                "children": [{
                    "service": "order-service", "spanId": "s2", "parentSpanId": "s1",
                    "spanName": "POST /order", "durationMs": 80, "errorType": "",
                    "timestamp": "2026-12-14T23:00:25.050+08:00",
                    "children": [{
                        "service": "product-service", "spanId": "s3", "parentSpanId": "s2",
                        "spanName": "POST /product/stock/deduct", "durationMs": 60,
                        "errorType": "", "timestamp": "2026-12-14T23:00:25.060+08:00",
                        "children": [],
                    }],
                }],
            }],
        }},
    }
    (d / "traces.json").write_text(json.dumps(traces), encoding="utf-8")
    gw = OfflineSampleGateway(d)
    data = json.loads(gw.call("get_trace", {"traceId": "t1"}))
    spans = {s["spanId"]: s for s in data["traces"][0]["spans"]}
    assert spans["s1"]["selfTimeMs"] == 220
    assert spans["s2"]["selfTimeMs"] == 20
    assert spans["s3"]["selfTimeMs"] == 60
    assert spans["s2"]["startOffsetMs"] == 50
    assert spans["s3"]["startOffsetMs"] == 60
    assert spans["s1"]["parentSpanId"] == ""


def test_offline_gateway_supports_alerts_and_topology(tmp_path):
    """五工具里 query_alerts / get_topology 也必须有实现：缺一个就会让 Agent
    白跑一轮（模型首轮常同时调这两个），所以必须与在线网关一样返回可解析结构。"""
    d = make_sample(tmp_path)
    gw = OfflineSampleGateway(d)

    alerts = json.loads(gw.call("query_alerts", {"service": "product-service"}))
    assert alerts["tool"] == "query_alerts" and alerts["mock"] is True
    assert alerts["alerts"] == []

    topo = json.loads(gw.call("get_topology", {}))
    assert topo["tool"] == "get_topology" and topo["mock"] is False
    nodes = topo["topology"]["nodes"]
    assert {"service": "gateway-service", "kind": "service"} in nodes
    # 样本 trace 只有一个 gateway span，没有子 span，因此没有依赖边
    assert topo["topology"]["edges"] == []
    # 样本目录名（含故障类型）不得出现在返回里
    assert "exp_20261214" not in json.dumps(topo, ensure_ascii=False)


def test_llm_single_and_agent_paths(tmp_path):
    d = make_sample(tmp_path)
    llm_client = FakeClient([{"content": CONCLUSION_JSON}])
    c = runner.run_llm_sample(d, llm_client)
    assert c["verdict"] == "likely" and c["root_cause_service"] == "product-service"
    assert c["cost_yuan"] >= 0 and c["duration_ms"] >= 0

    agent_client = FakeClient([
        {"content": "", "tool_calls": [{
            "id": "call_1", "type": "function",
            "function": {"name": "get_service_state", "arguments": "{}"}}]},
        {"content": CONCLUSION_JSON},
    ])
    c2 = runner.run_agent_sample(d, agent_client, max_rounds=3)
    assert c2["verdict"] == "likely"
    assert c2["rounds"] == 1
    assert agent_client.calls == 2


def test_llm_context_blocks_label_leak(tmp_path):
    d = make_sample(tmp_path)
    # 把泄漏词塞进 metrics 的标签值里，使观测上下文命中泄漏检查
    (d / "metrics.csv").write_text(
        METRICS + '1797260425,"process_cpu_usage{service=""fault=cpu""}",0.5\n',
        encoding="utf-8")
    client = FakeClient([{"content": CONCLUSION_JSON}])
    c = runner.run_llm_sample(d, client)
    assert c["verdict"] == "abstain"
    assert "泄漏" in c["explanation"]
    assert client.calls == 0


def test_budget_guard_requires_limit_and_rejects_over_estimate(tmp_path):
    make_sample(tmp_path)
    samples = sample_loader.discover_samples([tmp_path])
    with pytest.raises(runner.BudgetExceededError):
        runner.evaluate(samples, ["llm"], tmp_path / "out", client=FakeClient([]))
    with pytest.raises(runner.BudgetExceededError):
        runner.evaluate(samples, ["llm"], tmp_path / "out", budget_yuan=0.001,
                        client=FakeClient([]))
    assert not (tmp_path / "out" / "summary.json").exists()


def test_evaluate_three_methods_writes_outputs(tmp_path):
    make_sample(tmp_path)
    samples = sample_loader.discover_samples([tmp_path])
    # agent 路需要两次调用（一次工具 + 一次结论），顺序为 tool_calls 后结论
    args = '{"service":"product-service","metric":"process_cpu_usage"}'
    client = FakeClient([
        {"content": "", "tool_calls": [{
            "id": "call_1", "type": "function",
            "function": {"name": "query_metrics", "arguments": args}}]},
        {"content": CONCLUSION_JSON},
    ])
    out = tmp_path / "out"
    summary = runner.evaluate(samples, ["rule", "llm", "agent"], out,
                              budget_yuan=1.0, client=client, log=lambda *_: None)
    assert summary["sampleCount"] == 1
    assert set(summary["methods"].keys()) == {"rule", "llm", "agent"}
    assert summary["methods"]["llm"]["both_hit_rate"] == 1.0
    assert summary["methods"]["agent"]["both_hit_rate"] == 1.0
    assert summary["budget"]["estimateYuan"] == round(0.025 + 0.05, 4)
    for name in ("summary.json", "summary.md", "per_sample.json", "per_sample.csv"):
        assert (out / name).is_file(), name
    md = (out / "summary.md").read_text(encoding="utf-8")
    assert "三路评测汇总" in md and "agent" in md


def test_incomplete_samples_excluded(tmp_path):
    make_sample(tmp_path / "batch_good")
    bad = tmp_path / "batch_bad" / "exp_20261214_000000_L3_cpu_x"
    bad.mkdir(parents=True)
    (bad / "metrics.csv").write_text(METRICS, encoding="utf-8")
    samples = sample_loader.discover_samples([tmp_path / "batch_good", tmp_path / "batch_bad"])
    names = [s.name for s in samples]
    assert "exp_20261214_230015_L3_cpu_product-service" in names
    assert "exp_20261214_000000_L3_cpu_x" in names
    out = tmp_path / "out"
    summary = runner.evaluate(samples, ["rule"], out, log=lambda *_: None)
    assert summary["sampleCount"] == 1
    assert len(summary["excluded"]) == 1
    assert summary["excluded"][0]["sampleId"] == "exp_20261214_000000_L3_cpu_x"


def test_evaluate_outputs_granularity_and_alert_relation(tmp_path):
    d = make_sample(tmp_path)
    # 给样本补上告警服务=根因，验证分类与细粒度字段落到产物
    label = json.loads((d / "label.json").read_text(encoding="utf-8"))
    label["alert_service"] = "product-service"
    (d / "label.json").write_text(json.dumps(label), encoding="utf-8")
    samples = sample_loader.discover_samples([tmp_path])
    out = tmp_path / "out"
    summary = runner.evaluate(samples, ["rule"], out, log=lambda *_: None)
    assert "granularity" in summary
    note = summary["granularity"]["note"]
    assert "network" in note and "net_delay" in note
    agg = summary["methods"]["rule"]
    assert agg["schema_type_hit_rate"] == 1.0
    assert agg["lab_type_hit_rate"] == 1.0
    assert agg["by_relation"]["simple"]["n_samples"] == 1
    rows = json.loads((out / "per_sample.json").read_text(encoding="utf-8"))
    assert rows[0]["relation"] == "simple"
    assert rows[0]["score"]["schema_type_hits"] == 1
    assert rows[0]["score"]["lab_type_hits"] == 1
    csv_text = (out / "per_sample.csv").read_text(encoding="utf-8-sig")
    header = csv_text.splitlines()[0]
    assert "relation" in header and "lab_type_hits" in header
    md = (out / "summary.md").read_text(encoding="utf-8")
    assert "schema" in md and "lab" in md and "simple" in md
