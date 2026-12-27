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


def test_cpu_rule_uses_container_saturation_throttle_and_peer_ratio():
    f = base_features()
    # 进程级 CPU 不明显（2 核争抢下 JVM 口径会被压缩），容器级证据应直接命中
    f["cpu"] = {
        "product-service": {"avg": 0.22, "max": 0.28},
        "order-service": {"avg": 0.06, "max": 0.08},
        "payment-service": {"avg": 0.06, "max": 0.08},
        "gateway-service": {"avg": 0.05, "max": 0.07},
    }
    f["container_cpu"] = {
        "product-service": {"usage_peak_cores": 0.70, "quota_cores": 0.70,
                            "saturation_peak_percent": 99.93,
                            "throttled_ratio_percent": 68.79},
        "order-service": {"usage_peak_cores": 0.24, "quota_cores": 2.0,
                          "saturation_peak_percent": 12.0, "throttled_ratio_percent": 0.0},
        "payment-service": {"usage_peak_cores": 0.22, "quota_cores": 2.0,
                            "saturation_peak_percent": 11.0, "throttled_ratio_percent": 0.0},
        "gateway-service": {"usage_peak_cores": 0.20, "quota_cores": 2.0,
                            "saturation_peak_percent": 10.0, "throttled_ratio_percent": 0.0},
    }
    d = rule_baseline.decide(f)
    assert d["fault_type"] == "cpu"
    assert d["root_cause_service"] == "product-service"
    assert "R2_cpu" in d["rules_fired"]
    assert any("容器 CPU 饱和率" in line for line in d["reasoning"])


def test_container_metrics_without_saturation_do_not_fall_back_to_process_cpu():
    """有容器指标但不饱和/不节流 -> 不命中 cpu，也不回退进程级口径硬凑。"""
    f = base_features()
    f["cpu"] = {
        "product-service": {"avg": 0.90, "max": 1.0},
        "order-service": {"avg": 0.10, "max": 0.2},
        "payment-service": {"avg": 0.10, "max": 0.2},
    }
    f["container_cpu"] = {
        "product-service": {"usage_peak_cores": 0.30, "quota_cores": 2.0,
                            "saturation_peak_percent": 15.0, "throttled_ratio_percent": 0.0},
        "order-service": {"usage_peak_cores": 0.20, "quota_cores": 2.0,
                          "saturation_peak_percent": 10.0, "throttled_ratio_percent": 0.0},
    }
    d = rule_baseline.decide(f)
    assert d["fault_type"] != "cpu"
    assert d["verdict"] == "abstain"


def test_contention_peers_are_not_misjudged_without_saturation():
    """多服务争抢 CPU（相对比高但人人不饱和、不节流）时不得误判 peer 为根因。"""
    f = base_features()
    f["container_cpu"] = {
        "product-service": {"usage_peak_cores": 0.55, "quota_cores": 2.0,
                            "saturation_peak_percent": 27.5, "throttled_ratio_percent": 2.0},
        "order-service": {"usage_peak_cores": 0.45, "quota_cores": 2.0,
                          "saturation_peak_percent": 22.5, "throttled_ratio_percent": 1.0},
        "payment-service": {"usage_peak_cores": 0.40, "quota_cores": 2.0,
                            "saturation_peak_percent": 20.0, "throttled_ratio_percent": 0.0},
    }
    d = rule_baseline.decide(f)
    assert d["fault_type"] != "cpu"


def test_container_throttle_missing_still_uses_saturation_with_note():
    f = base_features()
    f["container_cpu"] = {
        "product-service": {"usage_peak_cores": 0.70, "quota_cores": 0.70,
                            "saturation_peak_percent": 99.0, "throttled_ratio_percent": None},
        "order-service": {"usage_peak_cores": 0.20, "quota_cores": 2.0,
                          "saturation_peak_percent": 10.0, "throttled_ratio_percent": None},
    }
    d = rule_baseline.decide(f)
    assert d["fault_type"] == "cpu"
    assert d["root_cause_service"] == "product-service"
    assert any("CFS 节流指标未获取" in line for line in d["reasoning"])


def test_r5_mq_uses_publish_failure_counter_growth():
    f = base_features()
    f["mq_publish"] = {"order-service": 100}
    f["mq_consume"] = {}
    f["mq_publish_failures"] = {"order-service": 50.0}
    d = rule_baseline.decide(f)
    assert d["fault_type"] == "mq"
    assert d["root_cause_service"] == "rabbitmq"
    assert "R5_mq" in d["rules_fired"]


def test_diagnose_reads_container_cpu_metrics_from_sample(tmp_path: Path):
    d = tmp_path / "exp_container_cpu"
    d.mkdir()
    metrics = [
        "timestamp,metric,value",
        '1,"process_cpu_usage{service=""product-service""}",0.2',
        '2,"process_cpu_usage{service=""product-service""}",0.25',
        '1,"process_cpu_usage{service=""order-service""}",0.05',
        '2,"process_cpu_usage{service=""order-service""}",0.06',
        '1,"process_container_cpu_usage_seconds{service=""product-service""}",0.0',
        '2,"process_container_cpu_usage_seconds{service=""product-service""}",0.7',
        '1,"process_container_cpu_usage_seconds{service=""order-service""}",0.0',
        '2,"process_container_cpu_usage_seconds{service=""order-service""}",0.2',
        '1,"process_container_cpu_usage_seconds{service=""payment-service""}",0.0',
        '2,"process_container_cpu_usage_seconds{service=""payment-service""}",0.18',
        '1,"process_container_cpu_quota_cores{service=""product-service""}",0.7',
        '2,"process_container_cpu_quota_cores{service=""product-service""}",2.0',
        '1,"process_container_cpu_quota_cores{service=""order-service""}",2.0',
        '2,"process_container_cpu_quota_cores{service=""order-service""}",2.0',
        '1,"process_container_cpu_quota_cores{service=""payment-service""}",2.0',
        '2,"process_container_cpu_quota_cores{service=""payment-service""}",2.0',
        '1,"process_container_cpu_periods{service=""product-service""}",100',
        '2,"process_container_cpu_periods{service=""product-service""}",200',
        '1,"process_container_cpu_throttled_periods{service=""product-service""}",0',
        '2,"process_container_cpu_throttled_periods{service=""product-service""}",70',
    ]
    (d / "metrics.csv").write_text("\n".join(metrics) + "\n", encoding="utf-8")
    (d / "traces.json").write_text('{"traceCount":0,"spanCount":0,"traces":{}}', encoding="utf-8")
    (d / "docker_stats.csv").write_text(
        "timestamp,container,mem_usage_mb,cpu_percent\n", encoding="utf-8")
    (d / "experiment.log").write_text("", encoding="utf-8")
    result = rule_baseline.diagnose(str(d))
    assert result["fault_type"] == "cpu"
    assert result["root_cause_service"] == "product-service"
    container_cpu = result["key_features"]["container_cpu"]["product-service"]
    assert container_cpu["saturation_peak_percent"] == 100.0
    assert container_cpu["throttled_ratio_percent"] == 70.0
