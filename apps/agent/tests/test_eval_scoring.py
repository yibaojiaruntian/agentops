"""统一评分与故障类型映射测试。"""
from __future__ import annotations

import json

from agentops_agent.eval import scoring
from agentops_agent.eval.fault_types import normalize_lab_type, normalize_model_type


def test_fault_type_mapping():
    assert normalize_lab_type("mem") == "memory"
    assert normalize_lab_type("net_delay") == "network"
    assert normalize_lab_type("net_loss") == "network"
    assert normalize_lab_type("mq_block") == "mq"
    assert normalize_model_type("MQ_BLOCK") == "mq"
    assert normalize_model_type("") == "unknown"


def label_norm(svc="product-service", ftype="cpu"):
    return {"root_cause_service": svc, "root_cause_type": ftype, "injected": True}


def test_judge_hit_and_misdiagnosis():
    hit = scoring.judge({"verdict": "likely", "confidence": "strong",
                         "root_cause_service": "product-service", "fault_type": "cpu",
                         "evidence": [{"source": "x"}], "cost_yuan": 0.01, "duration_ms": 120},
                        label_norm())
    assert hit["service_match"] and hit["type_match"] and hit["both_match"]
    assert hit["correct"] and not hit["abstained"]
    assert hit["evidence_count"] == 1
    assert hit["cost_yuan"] == 0.01 and hit["duration_ms"] == 120

    wrong = scoring.judge({"verdict": "likely", "confidence": "strong",
                           "root_cause_service": "order-service", "fault_type": "cpu"},
                          label_norm())
    assert wrong["gave_conclusion"] and not wrong["correct"]
    assert wrong["high_confidence"]


def test_judge_abstain_counts():
    abstain = scoring.judge({"verdict": "abstain", "confidence": "weak",
                             "root_cause_service": None, "fault_type": None}, label_norm())
    assert abstain["abstained"] and not abstain["gave_conclusion"]
    assert not abstain["service_match"] and not abstain["type_match"]


def test_control_sample_abstain_is_correct():
    control = {"injected": False, "root_cause_service": None, "root_cause_type": "none"}
    proper = scoring.judge({"verdict": "abstain", "confidence": "weak",
                            "root_cause_service": None, "fault_type": None}, control)
    assert proper["abstained"] and proper["correct"] and not proper["should_conclude"]
    guess = scoring.judge({"verdict": "likely", "confidence": "strong",
                           "root_cause_service": "order-service", "fault_type": "cpu"}, control)
    assert guess["gave_conclusion"] and not guess["correct"]


def test_score_trials_and_aggregate_with_cost_evidence():
    conclusions = [
        {"verdict": "likely", "confidence": "strong", "root_cause_service": "product-service",
         "fault_type": "cpu", "evidence": [{}, {}], "cost_yuan": 0.02, "duration_ms": 200},
        {"verdict": "likely", "confidence": "strong", "root_cause_service": "product-service",
         "fault_type": "cpu", "evidence": [{}], "cost_yuan": 0.03, "duration_ms": 300},
    ]
    score = scoring.score_trials(conclusions, label_norm())
    assert score["service_hits"] == 2 and score["both_hits"] == 2
    assert score["cost_yuan_total"] == 0.05
    assert score["duration_ms_total"] == 500
    agg = scoring.aggregate([{"sampleId": "s1", "score": score}], "llm")
    assert agg["both_hit_rate"] == 1.0
    assert agg["misdiagnosis_rate"] == 0.0
    assert agg["abstain_rate"] == 0.0
    assert agg["evidence_count_avg"] == 1.5
    assert agg["cost_yuan_total"] == 0.05
    assert agg["duration_ms_avg"] == 250.0


def test_load_label_applies_fix_table_without_touching_file(tmp_path):
    sample = tmp_path / "exp_20261213_230823_L4_mq_block_notify-service"
    sample.mkdir()
    original = {"root_cause_service": "notify-service", "root_cause_type": "mq_block",
                "injected": True}
    (sample / "label.json").write_text(json.dumps(original), encoding="utf-8")
    label = scoring.load_label(sample)
    assert label["root_cause_service"] == "rabbitmq"
    assert label.get("_label_corrected") is True
    # 原始文件不被修改
    raw = json.loads((sample / "label.json").read_text(encoding="utf-8"))
    assert raw["root_cause_service"] == "notify-service"
