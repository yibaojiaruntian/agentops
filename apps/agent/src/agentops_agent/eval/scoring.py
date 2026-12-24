"""评测统一打分：三路方法共用同一套口径。

只在本模块的 load_label() 读取 label.json 的根因标注；
规则基线与观测上下文构建绝不读取 label（见 test_eval_framework 的隔离用例）。

指标口径沿用旧工程 EVAL.md，并对齐新输出契约：
  verdict ∈ likely / possible / unlikely / abstain；confidence ∈ strong / moderate / weak；
  故障类型映射见 fault_types.py（mem→memory、net_delay/net_loss→network、mq_block→mq）。
"""
from __future__ import annotations

import json
import os
from typing import Any

from agentops_agent.eval.fault_types import normalize_lab_type, normalize_model_type

CONCLUSION_KEYS = ("verdict", "confidence", "root_cause_service", "fault_type")

# 实验注入类型中需要区分到子类型的网络故障（契约词表统一是 network）
NETWORK_SUBTYPES = ("net_delay", "net_loss")


def _norm_type_token(value: Any) -> str:
    if value is None:
        return ""
    return str(value).strip().lower().replace("-", "_").replace(" ", "_")

_FIXES_CACHE: dict[str, dict[str, Any]] | None = None


def _label_fixes() -> dict[str, dict[str, Any]]:
    global _FIXES_CACHE
    if _FIXES_CACHE is None:
        path = os.path.join(os.path.dirname(os.path.abspath(__file__)), "label_fixes.json")
        try:
            with open(path, encoding="utf-8") as f:
                doc = json.load(f)
            _FIXES_CACHE = doc.get("修正项") or {}
        except Exception:
            _FIXES_CACHE = {}
    return _FIXES_CACHE


def load_label(exp_dir: str | os.PathLike) -> dict[str, Any] | None:
    """事后对照时才读 label.json；套用修正表并在结果里注明是否修正过。"""
    path = os.path.join(str(exp_dir), "label.json")
    if not os.path.exists(path):
        return None
    try:
        with open(path, encoding="utf-8") as f:
            label = json.load(f)
    except Exception:
        return None
    sample_id = os.path.basename(os.path.abspath(str(exp_dir)))
    fix = _label_fixes().get(sample_id)
    if fix:
        label = dict(label)
        label["_label_corrected"] = True
        label["_label_fix_reason"] = fix.get("reason")
        for key, value in fix.items():
            if key not in ("reason", "evidence"):
                label[key] = value
    return label


def label_expectation(label: dict[str, Any] | None) -> tuple[str | None, str, bool]:
    if not label:
        return None, "unknown", False
    svc = label.get("root_cause_service")
    ftype = normalize_lab_type(label.get("root_cause_type") or label.get("fault_type") or "")
    injected = label.get("injected", True)
    should = bool(svc) and bool(injected)
    return svc, ftype, should


def label_fault_type_lab(label: dict[str, Any] | None) -> str:
    if not label:
        return "none"
    return str(label.get("root_cause_type") or label.get("fault_type") or "none").strip().lower()


def label_alert_service(label: dict[str, Any] | None) -> str | None:
    """事后标注里的告警服务（兼容 alertService 写法）。"""
    if not label:
        return None
    svc = label.get("alert_service")
    if svc is None:
        svc = label.get("alertService")
    if svc is None:
        return None
    svc = str(svc).strip()
    return svc or None


def alert_relation(label: dict[str, Any] | None) -> str:
    """样本关系分类。

    告警服务=根因 -> simple；告警服务≠根因 -> cascade；缺标注 -> unknown；对照 -> control。
    """
    _svc, _ftype, should = label_expectation(label)
    if not should:
        return "control"
    alert_svc = label_alert_service(label)
    if not alert_svc:
        return "unknown"
    root_svc = str(label.get("root_cause_service") or "").strip()
    return "simple" if alert_svc == root_svc else "cascade"


def sample_category(label: dict[str, Any] | None) -> str:
    if not label:
        return "control"
    if not label.get("injected", True) or not label.get("root_cause_service"):
        return "control"
    if label_fault_type_lab(label) == "mq_block":
        return "mq_middleware"
    return "normal"


def judge(conclusion: dict[str, Any], label: dict[str, Any] | None) -> dict[str, Any]:
    """判断一次结论的对错（对齐新契约：abstain 表示弃权）。"""
    exp_svc, exp_type, should = label_expectation(label)
    exp_type_lab = label_fault_type_lab(label)
    got_svc = (conclusion.get("root_cause_service") or "").strip() or None
    got_type = normalize_model_type(conclusion.get("fault_type") or "")
    got_raw = conclusion.get("raw_fault_type")
    if got_raw is None:
        got_raw = conclusion.get("fault_type") or ""
    got_raw_norm = _norm_type_token(got_raw) or None
    verdict = (conclusion.get("verdict") or "").strip().lower()
    confidence = (conclusion.get("confidence") or "").strip().lower()

    abstained = verdict == "abstain" or got_svc is None or got_type == "unknown"
    if should:
        service_match = bool(got_svc) and got_svc == exp_svc
        schema_type_match = got_type == exp_type
        if _norm_type_token(exp_type_lab) in NETWORK_SUBTYPES:
            lab_type_match = bool(schema_type_match
                                  and got_raw_norm == _norm_type_token(exp_type_lab))
        else:
            lab_type_match = schema_type_match
    else:
        service_match = got_svc is None
        schema_type_match = got_type == "unknown"
        lab_type_match = schema_type_match
    type_match = schema_type_match

    evidence = conclusion.get("evidence")
    evidence_count = len(evidence) if isinstance(evidence, list) else 0
    cost = float(conclusion.get("cost_yuan") or 0.0)
    duration_ms = int(conclusion.get("duration_ms") or 0)

    return {
        "expected_service": exp_svc,
        "expected_fault_type": exp_type,
        "expected_fault_type_lab": exp_type_lab,
        "should_conclude": should,
        "alert_relation": alert_relation(label),
        "got_service": got_svc,
        "got_fault_type": got_type,
        "got_raw_fault_type": got_raw_norm,
        "verdict": verdict,
        "confidence": confidence,
        "gave_conclusion": not abstained,
        "abstained": abstained,
        "service_match": service_match,
        "schema_type_match": schema_type_match,
        "lab_type_match": lab_type_match,
        "type_match": type_match,
        "both_match": bool(service_match and type_match),
        "both_match_lab": bool(service_match and lab_type_match),
        "correct": (bool(service_match and type_match) if should
                    else bool(abstained and not got_svc)),
        "correct_lab": (bool(service_match and lab_type_match) if should
                        else bool(abstained and not got_svc)),
        "high_confidence": confidence == "strong",
        "evidence_count": evidence_count,
        "cost_yuan": cost,
        "duration_ms": duration_ms,
    }


def score_trials(conclusions: list[dict[str, Any]],
                 label: dict[str, Any] | None) -> dict[str, Any] | None:
    trials = [judge(c, label) for c in conclusions]
    if not trials:
        return None
    n = len(trials)
    signatures = {
        tuple((c.get(k) or "") if c.get(k) is not None else "" for k in CONCLUSION_KEYS)
        for c in conclusions
    }
    core = {
        ((c.get("root_cause_service") or ""), normalize_model_type(c.get("fault_type") or ""))
        for c in conclusions
    }
    return {
        "n_trials": n,
        "service_hits": sum(1 for t in trials if t["service_match"]),
        "schema_type_hits": sum(1 for t in trials if t["schema_type_match"]),
        "lab_type_hits": sum(1 for t in trials if t["lab_type_match"]),
        "type_hits": sum(1 for t in trials if t["type_match"]),
        "both_hits": sum(1 for t in trials if t["both_match"]),
        "both_lab_hits": sum(1 for t in trials if t["both_match_lab"]),
        "abstains": sum(1 for t in trials if t["abstained"]),
        "high_conf_trials": sum(1 for t in trials if t["high_confidence"]),
        "high_conf_errors": sum(1 for t in trials if t["high_confidence"] and not t["both_match"]),
        "fully_consistent": len(signatures) <= 1,
        "core_consistent": len(core) <= 1,
        "evidence_counts": [t["evidence_count"] for t in trials],
        "cost_yuan_total": round(sum(t["cost_yuan"] for t in trials), 6),
        "duration_ms_total": sum(t["duration_ms"] for t in trials),
        "trials": trials,
        "conclusions": conclusions,
    }


def aggregate(per_sample: list[dict[str, Any]], method_name: str) -> dict[str, Any]:
    """把多个样本的分样本记录汇总成方法级指标。"""
    total_trials = sum(s["score"]["n_trials"] for s in per_sample)
    svc_hits = sum(s["score"]["service_hits"] for s in per_sample)
    type_hits = sum(s["score"]["type_hits"] for s in per_sample)
    schema_hits = sum(
        s["score"].get("schema_type_hits", s["score"]["type_hits"]) for s in per_sample)
    lab_hits = sum(s["score"].get("lab_type_hits", 0) for s in per_sample)
    both_hits = sum(s["score"]["both_hits"] for s in per_sample)
    both_lab_hits = sum(s["score"].get("both_lab_hits", 0) for s in per_sample)
    abstains = sum(s["score"]["abstains"] for s in per_sample)
    high_conf = sum(s["score"]["high_conf_trials"] for s in per_sample)
    high_conf_err = sum(s["score"]["high_conf_errors"] for s in per_sample)

    n_samples = len(per_sample)
    consistent = sum(1 for s in per_sample if s["score"]["fully_consistent"])
    core_consistent = sum(1 for s in per_sample if s["score"]["core_consistent"])

    sample_svc = sum(1 for s in per_sample if s["score"]["service_hits"] == s["score"]["n_trials"])
    sample_type = sum(1 for s in per_sample if s["score"]["type_hits"] == s["score"]["n_trials"])
    sample_both = sum(1 for s in per_sample if s["score"]["both_hits"] == s["score"]["n_trials"])
    sample_lab = sum(1 for s in per_sample
                     if s["score"].get("lab_type_hits", 0) == s["score"]["n_trials"])
    sample_both_lab = sum(1 for s in per_sample
                          if s["score"].get("both_lab_hits", 0) == s["score"]["n_trials"])

    correct_conclusions = sum(
        1 for s in per_sample for t in s["score"]["trials"]
        if t["gave_conclusion"] and t["correct"])
    wrong_conclusions = sum(
        1 for s in per_sample for t in s["score"]["trials"]
        if t["gave_conclusion"] and not t["correct"])
    over_abstain = sum(
        1 for s in per_sample for t in s["score"]["trials"]
        if t["abstained"] and t["should_conclude"])
    proper_abstain = sum(
        1 for s in per_sample for t in s["score"]["trials"]
        if t["abstained"] and not t["should_conclude"])

    by_conf: dict[str, list[dict[str, Any]]] = {}
    for s in per_sample:
        for t in s["score"]["trials"]:
            by_conf.setdefault(t["confidence"] or "(空)", []).append(t)
    conf_table = {}
    for k, ts in by_conf.items():
        conf_table[k] = {
            "n": len(ts),
            "service_hit_rate": round(sum(1 for t in ts if t["service_match"]) / len(ts), 4),
            "type_hit_rate": round(sum(1 for t in ts if t["type_match"]) / len(ts), 4),
            "both_hit_rate": round(sum(1 for t in ts if t["both_match"]) / len(ts), 4),
        }

    def rate(a: float, b: float) -> float | None:
        return round(a / b, 4) if b else None

    # 按告警服务与根因关系分组（simple / cascade / unknown / control）
    rel_trials: dict[str, list[tuple[str, dict[str, Any]]]] = {}
    for s in per_sample:
        sid = str(s.get("sampleId") or "")
        for t in s["score"]["trials"]:
            rel = t.get("alert_relation") or s.get("relation") or "unknown"
            rel_trials.setdefault(rel, []).append((sid, t))
    by_relation: dict[str, dict[str, Any]] = {}
    for rel, items in sorted(rel_trials.items()):
        ts = [t for _sid, t in items]
        n = len(ts)
        by_relation[rel] = {
            "n_samples": len({sid for sid, _t in items}),
            "n_trials": n,
            "root_cause_service_hit_rate": rate(sum(1 for t in ts if t["service_match"]), n),
            "schema_type_hit_rate": rate(
                sum(1 for t in ts if t.get("schema_type_match", t["type_match"])), n),
            "lab_type_hit_rate": rate(sum(1 for t in ts if t.get("lab_type_match")), n),
            "both_hit_rate": rate(sum(1 for t in ts if t["both_match"]), n),
            "both_lab_hit_rate": rate(sum(1 for t in ts if t.get("both_match_lab")), n),
            "abstain_rate": rate(sum(1 for t in ts if t["abstained"]), n),
            "misdiagnosis_rate": rate(
                sum(1 for t in ts if t["gave_conclusion"] and not t["correct"]), n),
        }

    evidence_total = sum(sum(s["score"]["evidence_counts"]) for s in per_sample)
    cost_total = sum(s["score"]["cost_yuan_total"] for s in per_sample)
    duration_total = sum(s["score"]["duration_ms_total"] for s in per_sample)

    return {
        "method": method_name,
        "n_samples": n_samples,
        "n_trials": total_trials,
        "root_cause_service_hit_rate": rate(svc_hits, total_trials),
        "fault_type_hit_rate": rate(type_hits, total_trials),
        "both_hit_rate": rate(both_hits, total_trials),
        "root_cause_service_hits": svc_hits,
        "schema_type_hits": schema_hits,
        "schema_type_hit_rate": rate(schema_hits, total_trials),
        "lab_type_hits": lab_hits,
        "lab_type_hit_rate": rate(lab_hits, total_trials),
        "fault_type_hits": type_hits,
        "both_hits": both_hits,
        "both_lab_hits": both_lab_hits,
        "both_lab_hit_rate": rate(both_lab_hits, total_trials),
        "sample_level_lab_type_hit_rate": rate(sample_lab, n_samples),
        "sample_level_both_lab_hit_rate": rate(sample_both_lab, n_samples),
        "by_relation": by_relation,
        "sample_level_service_hit_rate": rate(sample_svc, n_samples),
        "sample_level_type_hit_rate": rate(sample_type, n_samples),
        "sample_level_both_hit_rate": rate(sample_both, n_samples),
        "fully_consistent_sample_rate": rate(consistent, n_samples),
        "core_consistent_sample_rate": rate(core_consistent, n_samples),
        "abstain_rate": rate(abstains, total_trials),
        "high_confidence_trials": high_conf,
        "high_confidence_error_rate": rate(high_conf_err, high_conf),
        "high_confidence_accuracy": rate(high_conf - high_conf_err, high_conf),
        "confidence_breakdown": conf_table,
        "correct_conclusion_count": correct_conclusions,
        "wrong_conclusion_count": wrong_conclusions,
        "over_abstain_count": over_abstain,
        "proper_abstain_count": proper_abstain,
        "misdiagnosis_rate": rate(wrong_conclusions, total_trials),
        "over_abstain_rate": rate(over_abstain, total_trials),
        "evidence_count_avg": round(evidence_total / total_trials, 2) if total_trials else 0.0,
        "cost_yuan_total": round(cost_total, 6),
        "cost_yuan_avg": round(cost_total / total_trials, 6) if total_trials else 0.0,
        "duration_ms_avg": round(duration_total / total_trials, 1) if total_trials else 0.0,
        "duration_ms_total": duration_total,
    }
