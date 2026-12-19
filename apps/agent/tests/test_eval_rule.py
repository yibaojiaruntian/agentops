"""规则基线判定与 label 隔离测试。"""
from __future__ import annotations

from pathlib import Path

from agentops_agent.eval import rule_baseline, sample_loader


def base_features():
    return {
        "traces": {"services": [], "spans": []},
        "trace_count": 1,
        "error_traces": 0,
        "mq_publish": {},
        "mq_consume": {},
        "publish_err_spans": 0,
        "err_by_service": {},
        "net_err_by_service": {},
        "err_by_type": {},
        "svc_depth": {},
        "svc_self": {},
        "cpu": {},
        "mem_growth": {},
        "db": {},
    }


def test_cpu_rule_matches_new_contract():
    f = base_features()
    f["cpu"] = {
        "product-service": {"avg": 0.70, "max": 0.90},
        "order-service": {"avg": 0.10, "max": 0.20},
        "payment-service": {"avg": 0.12, "max": 0.20},
    }
    d = rule_baseline.decide(f)
    assert d["fault_type"] == "cpu"
    assert d["root_cause_service"] == "product-service"
    assert d["verdict"] == "likely"
    assert d["confidence"] == "strong"
    assert "R2_cpu" in d["rules_fired"]


def test_unknown_rule_abstains_with_null_fault_type():
    d = rule_baseline.decide(base_features())
    assert d["verdict"] == "abstain"
    assert d["confidence"] == "weak"
    assert d["fault_type"] is None
    assert d["root_cause_service"] is None
    assert "R7_unknown" in d["rules_fired"]


def test_rule_baseline_never_requires_label(tmp_path: Path):
    # 只有四个观测文件也能跑规则基线（规则不读 label.json）
    d = tmp_path / "exp_only_four"
    d.mkdir()
    (d / "metrics.csv").write_text("timestamp,metric,value\n", encoding="utf-8")
    (d / "traces.json").write_text(
        '{"traceCount":0,"spanCount":0,"traces":{}}', encoding="utf-8")
    (d / "docker_stats.csv").write_text(
        "timestamp,container,mem_usage_mb,cpu_percent\n", encoding="utf-8")
    (d / "experiment.log").write_text("", encoding="utf-8")
    info = sample_loader.validate_sample(d)
    assert not info.complete and "label.json" in info.missing
    result = rule_baseline.diagnose(str(d))
    assert result["verdict"] in ("abstain", "likely", "possible", "unlikely")
