"""三路评测 runner：规则基线（rule）/ LLM 单轮（llm）/ 工具增强 Agent（agent）。

用法（默认只跑免费规则路）：
    python -m agentops_agent.eval.runner --samples-root "D:/graduation thesis/server-data-1217"

涉及真实模型的两路必须显式指定 --methods 并带 --budget-yuan 预算上限：
    python -m agentops_agent.eval.runner --samples-root ... \
        --methods rule,llm,agent --budget-yuan 1.0

约束：
- label.json 只在结论产生后由 scoring.load_label 读取；规则基线与上下文构建不读 label。
- 运行模型路前先打印预估费用上限，预估超限直接拒绝执行；累计费用达到上限立即停止。
- 产物写到 --out-dir：summary.json / summary.md / per_sample.json / per_sample.csv。
"""
from __future__ import annotations

import argparse
import csv
import json
import sys
import time
from datetime import datetime
from pathlib import Path
from typing import Any

from agentops_agent import context, contract, loop
from agentops_agent.config import Config
from agentops_agent.eval import rule_baseline, sample_loader, scoring
from agentops_agent.eval.data_loader import build_context
from agentops_agent.eval.offline_gateway import OfflineSampleGateway
from agentops_agent.llm_client import DEFAULT_BASE_URL, estimate_cost, make_client

SUPPORTED_METHODS = ("rule", "llm", "agent")
MODEL_METHODS = ("llm", "agent")

# 评测产物统一标注的粒度口径
GRANULARITY = {
    "schema": ("contract-vocabulary: net_delay/net_loss/mem/mq_block "
               "normalized to network/memory/mq"),
    "labSubtype": ("raw_fault_type must equal injected subtype for net_delay/net_loss; "
                   "other types use schema equivalence"),
    "note": ("当前输出契约 fault_type 枚举只含 network，不含 net_delay/net_loss；"
             "schema 命中表示命中到 network，"
             "lab 子类型命中要求模型原始输出携带 net_delay/net_loss。"),
}

# 单样本单次预估费用（元）：用于运行前估算上限，实际按 usage 计费。
# 2026-12-27 按同项目实测校准（阶段 A 有效轮，4 样本 × R=3）：
#   LLM 单次实测 0.0052~0.0136 元（均值约 0.0085）；Agent 单次实测 0.0159~0.0245 元（均值约 0.019）。
# 这里取约 3 倍实测均值作保守值，既不过度拒绝合理批量，也留足超支余量。
ESTIMATED_COST_PER_SAMPLE = {"llm": 0.025, "agent": 0.05}


class BudgetExceededError(RuntimeError):
    """预算守卫拒绝执行。"""


def _abstain_conclusion(explanation: str, cost_yuan: float = 0.0,
                        duration_ms: int = 0) -> dict[str, Any]:
    return {
        "verdict": "abstain",
        "confidence": "weak",
        "root_cause_service": None,
        "fault_type": None,
        "evidence": [],
        "explanation": explanation,
        "cost_yuan": round(cost_yuan, 6),
        "duration_ms": duration_ms,
    }


def _to_conclusion(report: dict[str, Any], cost_yuan: float, duration_ms: int) -> dict[str, Any]:
    out = dict(report)
    out.setdefault("root_cause_service", None)
    out.setdefault("fault_type", None)
    if "raw_fault_type" not in out:
        out["raw_fault_type"] = out.get("fault_type")
    out.setdefault("evidence", [])
    out.setdefault("verdict", "abstain")
    out.setdefault("confidence", "weak")
    out["cost_yuan"] = round(float(cost_yuan or 0.0), 6)
    out["duration_ms"] = int(duration_ms)
    return out


def run_rule_sample(sample_dir: str | Path) -> dict[str, Any]:
    """规则基线：确定性、不调模型、不读 label。"""
    started = time.time()
    result = rule_baseline.diagnose(str(sample_dir))
    duration_ms = int((time.time() - started) * 1000)
    conclusion = _to_conclusion({
        "verdict": result.get("verdict"),
        "confidence": result.get("confidence"),
        "root_cause_service": result.get("root_cause_service"),
        "fault_type": result.get("fault_type"),
        "evidence": result.get("evidence") or [],
        "explanation": "; ".join(result.get("reasoning") or []),
        "rules_fired": result.get("rules_fired") or [],
    }, 0.0, duration_ms)
    return conclusion


def run_llm_sample(sample_dir: str | Path, client: Any,
                   base_url: str = DEFAULT_BASE_URL) -> dict[str, Any]:
    """LLM 单轮：同一输出契约提示词 + 样本观测上下文，不提供工具。"""
    started = time.time()
    ctx = build_context(str(sample_dir), redact_log=True, style="neutral")
    observation = ctx["text"]
    leaks = context.check_no_leak(observation)
    if leaks:
        return _abstain_conclusion(
            "观测上下文命中标签泄漏词，已拒绝发起模型调用: " + ", ".join(leaks),
            0.0, int((time.time() - started) * 1000))
    messages = [
        {"role": "system", "content": context.SYSTEM_PROMPT
            + "\n本轮不提供工具，请直接根据给定观测上下文输出 JSON 结论。"},
        {"role": "user", "content": observation + "\n请只输出 JSON 结论。"},
    ]
    resp = client.chat(messages, tools=None, max_tokens=3000)
    usage = resp.get("usage") or {}
    model = resp.get("model_reported") or getattr(client, "model", "deepseek-chat")
    cost_info = estimate_cost(usage, model, base_url)
    cost_yuan = cost_info.get("cost_yuan") or 0.0
    msg = resp.get("message")
    if isinstance(msg, dict):
        content = msg.get("content") or ""
    else:
        content = getattr(msg, "content", "") or ""
    raw = loop._extract_json(content)
    if raw is None:
        report = _abstain_conclusion("模型输出不是合法 JSON，无法解析结论")
    else:
        report, _errors = contract.validate_and_normalize(raw)
    duration_ms = int((time.time() - started) * 1000)
    return _to_conclusion(report, cost_yuan, duration_ms)


def run_agent_sample(sample_dir: str | Path, client: Any,
                     max_rounds: int = 8, max_budget: float = 0.08,
                     base_url: str = DEFAULT_BASE_URL) -> dict[str, Any]:
    """工具增强 Agent：复用 run_loop + 5 个工具协议，网关换成样本离线网关。"""
    from agentops_agent.tools import set_gateway

    started = time.time()
    gateway = OfflineSampleGateway(sample_dir)
    set_gateway(gateway)
    try:
        incident = {
            "title": "离线评测样本",
            "service_name": "unknown",
            "severity": "medium",
            "status": "firing",
        }
        messages = context.build_messages(incident, [])
        result = loop.run_loop(client, messages, "unknown", max_rounds=max_rounds,
                               max_budget=max_budget, base_url=base_url)
        report = result.get("report") or {"verdict": "abstain", "confidence": "weak",
                                          "root_cause_service": None, "fault_type": None,
                                          "evidence": [], "explanation": "无结论"}
        duration_ms = int((time.time() - started) * 1000)
        out = _to_conclusion(report, result.get("cost") or 0.0, duration_ms)
        out["rounds"] = result.get("rounds", 0)
        return out
    finally:
        set_gateway(None)


def _estimate_cost(methods: list[str], n_samples: int, runs: int) -> float:
    per = sum(ESTIMATED_COST_PER_SAMPLE[m] for m in methods if m in MODEL_METHODS)
    return round(n_samples * runs * per, 4)


def _budget_plan(methods: list[str], samples: list[sample_loader.SampleInfo],
                 runs: int, budget_yuan: float | None, log) -> dict[str, Any]:
    needs_model = any(m in MODEL_METHODS for m in methods)
    estimate = _estimate_cost(methods, len(samples), runs)
    plan = {"needsModel": needs_model, "estimateYuan": estimate,
            "limitYuan": budget_yuan, "allowed": True}
    if needs_model:
        if budget_yuan is None or budget_yuan <= 0:
            plan["allowed"] = False
            plan["reason"] = "涉及真实模型调用（llm/agent）必须通过 --budget-yuan 指定正数预算上限"
            raise BudgetExceededError(plan["reason"])
        model_names = [m for m in methods if m in MODEL_METHODS]
        per_map = {m: ESTIMATED_COST_PER_SAMPLE[m] for m in model_names}
        log(f"[budget] 涉及模型的方法 {model_names}：样本 {len(samples)} × 运行 {runs} 次"
            f" × 单次预估 {per_map} 元 ≈ {estimate:.4f} 元，预算上限 {budget_yuan:.4f} 元")
        if estimate > budget_yuan:
            plan["allowed"] = False
            plan["reason"] = (
                f"预估费用 {estimate:.4f} 元超过预算上限 {budget_yuan:.4f} 元，拒绝执行")
            raise BudgetExceededError(plan["reason"])
    return plan


def evaluate(samples: list[sample_loader.SampleInfo], methods: list[str],
             out_dir: str | Path, runs: int = 1, budget_yuan: float | None = None,
             client: Any | None = None, client_factory=None,
             max_rounds: int = 8, log=print) -> dict[str, Any]:
    """运行三路评测并写出产物，返回 summary 字典。"""
    for m in methods:
        if m not in SUPPORTED_METHODS:
            raise ValueError("不支持的方法: " + m)
    if runs < 1:
        raise ValueError("runs 必须 >= 1")

    complete = [s for s in samples if s.complete]
    excluded = [{"sampleId": s.name, "path": str(s.path), "missing": s.missing}
                for s in samples if not s.complete]
    plan = _budget_plan(methods, complete, runs, budget_yuan, log)

    model_client = client
    base_url = DEFAULT_BASE_URL
    spent_total = 0.0
    if any(m in MODEL_METHODS for m in methods) and model_client is None:
        if client_factory is not None:
            model_client = client_factory()
        else:
            cfg = Config()
            model_client = make_client(cfg)
            base_url = cfg.text("llm.baseUrl", DEFAULT_BASE_URL)
        if model_client is None:
            raise RuntimeError("LLM 未配置：缺少 apiKey / DEEPSEEK_API_KEY")
    if model_client is not None:
        base_url = getattr(model_client, "base_url", base_url)

    method_aggs: dict[str, dict[str, Any]] = {}
    per_sample_rows: list[dict[str, Any]] = []
    skipped: list[dict[str, Any]] = []

    for method in methods:
        conclusions_by_sample: dict[str, list[dict[str, Any]]] = {}
        for sample in complete:
            if method == "rule":
                conclusions_by_sample[sample.name] = [run_rule_sample(sample.path)]
                continue
            trials: list[dict[str, Any]] = []
            for _run in range(runs):
                if spent_total >= (budget_yuan or 0) and method in MODEL_METHODS:
                    skipped.append({"method": method, "sampleId": sample.name,
                                    "reason": "累计费用达到预算上限"})
                    log(f"[budget] 累计费用 {spent_total:.6f} 元达到上限 "
                        f"{budget_yuan or 0:.6f} 元，停止后续模型调用")
                    break
                if method == "llm":
                    c = run_llm_sample(sample.path, model_client, base_url)
                else:
                    c = run_agent_sample(sample.path, model_client, max_rounds=max_rounds,
                                         base_url=base_url)
                spent_total += float(c.get("cost_yuan") or 0.0)
                trials.append(c)
            if trials:
                conclusions_by_sample[sample.name] = trials

        scored_rows: list[dict[str, Any]] = []
        # 结论全部产生后才读取 label 做对照打分
        for sample in complete:
            trials = conclusions_by_sample.get(sample.name)
            if not trials:
                continue
            label = scoring.load_label(sample.path)
            score = scoring.score_trials(trials, label)
            row = {
                "method": method,
                "sampleId": sample.name,
                "samplePath": str(sample.path),
                "category": scoring.sample_category(label),
                "relation": scoring.alert_relation(label),
                "labelCorrected": bool(label and label.get("_label_corrected")),
                "score": score,
            }
            scored_rows.append(row)
            per_sample_rows.append(row)
        agg = scoring.aggregate(scored_rows, method)
        method_aggs[method] = agg

    summary = {
        "generatedAt": datetime.now().isoformat(timespec="seconds"),
        "granularity": GRANULARITY,
        "methodsRequested": methods,
        "sampleCount": len(complete),
        "excluded": excluded,
        "budget": {**plan, "spentYuan": round(spent_total, 6)},
        "skipped": skipped,
        "methods": method_aggs,
    }
    _write_outputs(Path(out_dir), summary, per_sample_rows)
    return summary


def _write_outputs(out_dir: Path, summary: dict[str, Any],
                   per_sample_rows: list[dict[str, Any]]) -> None:
    out_dir.mkdir(parents=True, exist_ok=True)
    (out_dir / "summary.json").write_text(
        json.dumps(summary, ensure_ascii=False, indent=2), encoding="utf-8")
    (out_dir / "per_sample.json").write_text(
        json.dumps(per_sample_rows, ensure_ascii=False, indent=2), encoding="utf-8")
    with open(out_dir / "per_sample.csv", "w", newline="", encoding="utf-8-sig") as f:
        writer = csv.writer(f)
        writer.writerow(["method", "sample_id", "category", "n_trials", "verdict",
                         "confidence", "root_cause_service", "fault_type",
                         "expected_service", "expected_fault_type",
                         "service_hits", "type_hits", "both_hits", "abstains",
                         "misdiagnosis_trials", "evidence_count_avg",
                         "cost_yuan_total", "duration_ms_total",
                         "relation", "schema_type_hits", "lab_type_hits", "both_lab_hits"])
        for row in per_sample_rows:
            score = row["score"]
            trials = score["trials"]
            last_trial = trials[-1]
            conclusions = score["conclusions"]
            last_conclusion = conclusions[-1] if conclusions else {}
            misdiag = sum(1 for t in trials if t["gave_conclusion"] and not t["correct"])
            writer.writerow([
                row["method"], row["sampleId"], row["category"], score["n_trials"],
                last_conclusion.get("verdict"), last_conclusion.get("confidence"),
                last_conclusion.get("root_cause_service"), last_conclusion.get("fault_type"),
                last_trial.get("expected_service"), last_trial.get("expected_fault_type"),
                score["service_hits"], score["type_hits"], score["both_hits"],
                score["abstains"], misdiag,
                round(sum(score["evidence_counts"]) / max(1, score["n_trials"]), 2),
                score["cost_yuan_total"], score["duration_ms_total"],
                row.get("relation", "unknown"),
                score.get("schema_type_hits", score["type_hits"]),
                score.get("lab_type_hits", 0),
                score.get("both_lab_hits", 0),
            ])
    (out_dir / "summary.md").write_text(_render_markdown(summary), encoding="utf-8")


def _pct(v: float | None) -> str:
    return "-" if v is None else f"{v * 100:.1f}%"


def _render_markdown(summary: dict[str, Any]) -> str:
    budget = summary["budget"]
    limit = "-" if budget["limitYuan"] is None else f"{budget['limitYuan']:.4f} 元"
    lines = [
        "# 三路评测汇总",
        "",
        f"- 生成时间：{summary['generatedAt']}",
        f"- 完整样本数：{summary['sampleCount']}；排除不完整样本：{len(summary['excluded'])}",
        f"- 预算：预估 {budget['estimateYuan']:.4f} 元 / 上限 {limit}"
        f" / 实际 {budget['spentYuan']:.6f} 元",
        "",
        "| 方法 | 样本数 | 服务命中 | 类型命中(schema/network) | 类型命中(lab子类型) "
        "| 同时命中(schema) | 同时命中(lab) | 弃权率 | 误诊率 "
        "| 证据数均值 | 费用(元) | 平均耗时(ms) |",
        "| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |",
    ]
    for method, agg in summary["methods"].items():
        lines.append(
            f"| {method} | {agg['n_samples']} "
            f"| {_pct(agg['root_cause_service_hit_rate'])} "
            f"| {_pct(agg['schema_type_hit_rate'])} "
            f"| {_pct(agg['lab_type_hit_rate'])} "
            f"| {_pct(agg['both_hit_rate'])} "
            f"| {_pct(agg['both_lab_hit_rate'])} "
            f"| {_pct(agg['abstain_rate'])} "
            f"| {_pct(agg['misdiagnosis_rate'])} "
            f"| {agg['evidence_count_avg']:.2f} "
            f"| {agg['cost_yuan_total']:.6f} "
            f"| {agg['duration_ms_avg']:.1f} |")
    lines += ["", "## 按告警服务与根因关系分类", "",
              "| 方法 | 关系 | 样本数 | trials | 服务命中 | 类型命中(schema) "
              "| 类型命中(lab) | 同时命中(lab) | 弃权率 | 误诊率 |",
              "| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |"]
    relation_labels = {
        "simple": "simple（简单：告警服务=根因）",
        "cascade": "cascade（级联：告警服务≠根因）",
        "unknown": "unknown（缺告警服务标注）",
        "control": "control（对照）",
    }
    for method, agg in summary["methods"].items():
        for rel, stats in (agg.get("by_relation") or {}).items():
            lines.append(
                f"| {method} | {relation_labels.get(rel, rel)} | {stats['n_samples']} "
                f"| {stats['n_trials']} "
                f"| {_pct(stats['root_cause_service_hit_rate'])} "
                f"| {_pct(stats['schema_type_hit_rate'])} "
                f"| {_pct(stats['lab_type_hit_rate'])} "
                f"| {_pct(stats['both_lab_hit_rate'])} "
                f"| {_pct(stats['abstain_rate'])} "
                f"| {_pct(stats['misdiagnosis_rate'])} |")
    gran = summary.get("granularity") or GRANULARITY
    lines += ["", "## 粒度说明", "",
              f"- schema 粒度：{gran['schema']}",
              f"- lab 子类型粒度：{gran['labSubtype']}",
              f"- 说明：{gran['note']}"]
    if summary.get("skipped"):
        lines += ["", "## 跳过的样本", ""]
        for s in summary["skipped"]:
            lines.append(f"- {s['method']} / {s['sampleId']}：{s['reason']}")
    return "\n".join(lines) + "\n"


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="AgentOps 三路评测 runner")
    parser.add_argument("--samples-root", action="append", required=True,
                        help="样本根目录（可重复；根目录本身是样本或包含 exp_*/incident_* 子目录）")
    parser.add_argument("--methods", default="rule",
                        help="逗号分隔的方法：rule / llm / agent（默认 rule）")
    parser.add_argument("--out-dir", default="eval_results", help="产物输出目录")
    parser.add_argument("--runs", type=int, default=1, help="每个样本每路运行次数")
    parser.add_argument("--budget-yuan", type=float, default=None,
                        help="模型路预算上限（元）；包含 llm/agent 时必填")
    parser.add_argument("--max-rounds", type=int, default=5, help="agent 路最大工具调用轮数")
    parser.add_argument("--limit", type=int, default=None, help="只跑前 N 个样本（调试用）")
    args = parser.parse_args(argv)

    methods = [m.strip() for m in args.methods.split(",") if m.strip()]
    samples = sample_loader.discover_samples(args.samples_root)
    if args.limit is not None:
        samples = samples[:args.limit]
    try:
        summary = evaluate(samples, methods, args.out_dir, runs=args.runs,
                           budget_yuan=args.budget_yuan, max_rounds=args.max_rounds)
    except (BudgetExceededError, ValueError, RuntimeError) as e:
        print("错误: " + str(e), file=sys.stderr)
        return 2
    print(_render_markdown(summary))
    print("产物目录: " + str(Path(args.out_dir).resolve()))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
