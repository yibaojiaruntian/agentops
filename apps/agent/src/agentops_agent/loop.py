"""工具调用循环：决策 → 执行工具 → 观察入账 → 再决策 → 输出结论。

参考 nami_study 的 loop.py：messages 数组 + client.chat.completions.create(model, messages, tools)；
模型不再返回 tool_calls 即结束；tool 消息按 tool_call_id 回填。
"""
from __future__ import annotations

import json
from typing import Any

from agentops_agent import contract
from agentops_agent.context import check_no_leak, external_context_text, truncate_context
from agentops_agent.evidence_ledger import Ledger
from agentops_agent.llm_client import DEFAULT_BASE_URL, estimate_cost
from agentops_agent.tool_registry import execute, get_schemas


def _msg_dict(msg: Any) -> dict[str, Any]:
    """把 SDK 的 message 对象转成可回填 messages 的 dict。"""
    if hasattr(msg, "model_dump"):
        data = msg.model_dump(exclude_none=True)
    else:
        data = dict(msg)
    return data


def _extract_json(text: str) -> Any:
    """从模型文本中提取 JSON（容忍 ```json 代码块与前后说明）。"""
    if text is None:
        return None
    stripped = text.strip()
    if stripped.startswith("```"):
        lines = [ln for ln in stripped.splitlines() if not ln.strip().startswith("```")]
        stripped = "\n".join(lines).strip()
    try:
        return json.loads(stripped)
    except Exception:  # noqa: BLE001
        pass
    start = stripped.find("{")
    end = stripped.rfind("}")
    if start >= 0 and end > start:
        try:
            return json.loads(stripped[start:end + 1])
        except Exception:  # noqa: BLE001
            return None
    return None


def _abstain_report(reason: str, ledger: Ledger) -> dict[str, Any]:
    return {
        "verdict": "abstain",
        "confidence": "weak",
        "root_cause_service": None,
        "fault_type": None,
        "evidence": [],
        "ruled_out": [],
        "not_obtained": [],
        "explanation": reason,
        "next_steps": [],
        "contract_errors": [],
        "ledger": ledger.to_dict(),
    }


def run_loop(client: Any, messages: list[dict[str, Any]], service: str,
             max_rounds: int = 5, max_budget: float = 0.08,
             base_url: str = DEFAULT_BASE_URL) -> dict[str, Any]:
    """执行工具调用循环，返回 report / steps / cost / model / rounds。

    终止条件：模型不再调用工具；达到 max_rounds；累计费用超 max_budget；输出契约校验失败。
    后三者以 abstain 降级并在 explanation 写明原因。
    """
    ledger = Ledger()
    tools = get_schemas()
    total_cost = 0.0
    rounds = 0
    model_reported = ""
    conversation = list(messages)

    # 发起第一次模型调用前做标签自检（只扫外部上下文，不含我们自己写的提示词）
    leaks = check_no_leak(external_context_text(conversation))
    if leaks:
        return {
            "report": _abstain_report(
                "上下文命中标签泄漏词，已拒绝发起模型调用: " + ", ".join(leaks), ledger),
            "steps": [],
            "cost": 0.0,
            "model": "",
            "rounds": 0,
        }

    while True:
        if rounds >= max_rounds:
            return {
                "report": _abstain_report(
                    "达到最大工具调用轮数（" + str(max_rounds) + " 轮），未能得出结论", ledger),
                "steps": ledger.steps,
                "cost": round(total_cost, 6),
                "model": model_reported,
                "rounds": rounds,
            }
        # 预算检查：累计费用已达上限则停止后续调用
        if total_cost >= max_budget:
            return {
                "report": _abstain_report(
                    "累计费用达到预算上限（" + str(max_budget) + " 元），已停止调用", ledger),
                "steps": ledger.steps,
                "cost": round(total_cost, 6),
                "model": model_reported,
                "rounds": rounds,
            }

        resp = client.chat(conversation, tools=tools)
        msg = resp.get("message")
        usage = resp.get("usage") or {}
        model_reported = resp.get("model_reported") or model_reported
        cost_info = estimate_cost(usage, model_reported or "deepseek-chat", base_url)
        total_cost += cost_info.get("cost_yuan") or 0.0
        if total_cost > max_budget:
            # 本次调用已让累计费用越线：立即停止并按降级口径处理
            return {
                "report": _abstain_report(
                    "累计费用超过预算上限（" + str(max_budget) + " 元），已停止调用", ledger),
                "steps": ledger.steps,
                "cost": round(total_cost, 6),
                "model": model_reported,
                "rounds": rounds,
            }
        msg_dict = _msg_dict(msg)
        conversation.append(msg_dict)

        tool_calls = msg_dict.get("tool_calls") or []
        if not tool_calls:
            text = msg_dict.get("content") or ""
            parsed_raw = _extract_json(text)
            if parsed_raw is None:
                return {
                    "report": _abstain_report("模型输出不是合法 JSON，无法解析结论", ledger),
                    "steps": ledger.steps,
                    "cost": round(total_cost, 6),
                    "model": model_reported,
                    "rounds": rounds,
                }
            report, errors = contract.validate_and_normalize(parsed_raw)
            if errors:
                report["ledger"] = ledger.to_dict()
                return {
                    "report": report,
                    "steps": ledger.steps,
                    "cost": round(total_cost, 6),
                    "model": model_reported,
                    "rounds": rounds,
                }
            ledger.merge_model_evidence(report.get("evidence") or [])
            ledger.add_not_obtained(report.get("not_obtained") or [])
            report["ledger"] = ledger.to_dict()
            return {
                "report": report,
                "steps": ledger.steps,
                "cost": round(total_cost, 6),
                "model": model_reported,
                "rounds": rounds,
            }

        # 执行本轮全部工具调用，逐条回填 tool 消息
        rounds += 1
        for call in tool_calls:
            call_id = call.get("id") or "call_" + str(rounds)
            fn = call.get("function") or {}
            name = fn.get("name") or ""
            raw_args = fn.get("arguments") or "{}"
            try:
                args = json.loads(raw_args) if isinstance(raw_args, str) else raw_args
            except Exception:  # noqa: BLE001
                args = None
            if not isinstance(args, dict):
                observation = "Error: 参数不是合法的 JSON 对象"
                args = {}
            else:
                observation = execute(name, args)
            ledger.record(rounds, name, args, observation)
            conversation.append({
                "role": "tool",
                "tool_call_id": call_id,
                "content": truncate_context(observation, 4000),
            })
