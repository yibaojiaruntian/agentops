"""工具调用循环：决策 → 执行工具 → 观察入账 → 再决策 → 输出结论。

参考 nami_study 的 loop.py：messages 数组 + client.chat.completions.create(model, messages, tools)；
模型不再返回 tool_calls 即结束；tool 消息按 tool_call_id 回填。

终止与兜底：
- 支持终端工具 submit_conclusion（由本循环拦截校验）；
- 最后一轮（max_rounds 的提交轮）或连续 5 轮空/错硬提醒后禁用工具并强制提交 JSON；
- 校验失败最多重试 2 次，仍失败输出带账本证据的兜底 inconclusive；
- 连续 3 轮空/错插入软提醒。
"""
from __future__ import annotations

import json
from typing import Any

from agentops_agent import contract
from agentops_agent.context import check_no_leak, external_context_text, truncate_context
from agentops_agent.evidence_ledger import Ledger
from agentops_agent.llm_client import DEFAULT_BASE_URL, estimate_cost
from agentops_agent.tool_registry import execute, get_schemas, is_terminal

MAX_VALIDATION_RETRIES = 2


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
    """弃权/兜底报告：从账本抢救已有证据、排除项与未获取项，不把它们置空。"""
    salvaged = ledger.salvage()
    return {
        "verdict": "abstain",
        "confidence": "weak",
        "root_cause_service": None,
        "fault_type": None,
        "evidence": salvaged["evidence"],
        "ruled_out": salvaged["ruled_out"],
        "not_obtained": salvaged["not_obtained"],
        "propagation_path": [],
        "explanation": reason,
        "next_steps": [],
        "contract_errors": [],
        "ledger": ledger.to_dict(),
    }


def _finalize_report(report: dict[str, Any], ledger: Ledger) -> dict[str, Any]:
    ledger.merge_model_evidence(report.get("evidence") or [])
    ledger.add_not_obtained(report.get("not_obtained") or [])
    report["ledger"] = ledger.to_dict()
    return report


def _is_empty_or_error(observation: Any) -> bool:
    """判断工具观察是否为空或错误（用于 loop guard 计数）。"""
    if observation is None:
        return True
    text = str(observation).strip()
    if not text:
        return True
    if text.startswith("Error"):
        return True
    try:
        parsed = json.loads(text)
    except Exception:  # noqa: BLE001
        return False
    if not isinstance(parsed, dict):
        return False
    if parsed.get("error"):
        return True
    data_keys = ("series", "logs", "traces", "serviceStates", "deployments", "alerts", "topology")
    count_keys = ("seriesCount", "matchCount", "traceCount", "alertCount", "stateCount",
                  "deploymentCount", "nodeCount", "edgeCount")
    for key in data_keys:
        if key in parsed:
            value = parsed.get(key)
            if isinstance(value, (list, dict)) and len(value) > 0:
                return False
            if isinstance(value, str) and value.strip():
                return False
    for key in count_keys:
        if key in parsed:
            try:
                if int(parsed.get(key) or 0) > 0:
                    return False
            except (TypeError, ValueError):
                pass
    return True


def _result(report: dict[str, Any], ledger: Ledger, cost: float, model: str,
            rounds: int) -> dict[str, Any]:
    return {
        "report": report,
        "steps": ledger.steps,
        "cost": round(cost, 6),
        "model": model,
        "rounds": rounds,
    }


def run_loop(client: Any, messages: list[dict[str, Any]], service: str,
             max_rounds: int = 8, max_budget: float = 0.08,
             base_url: str = DEFAULT_BASE_URL) -> dict[str, Any]:
    """执行工具调用循环，返回 report / steps / cost / model / rounds。

    终止条件：模型提交合法结论（直接 JSON 或 submit_conclusion）；达到 max_rounds 的强制提交轮；
    累计费用超 max_budget；校验重试超过 2 次。后几者以带证据的 abstain 降级并写明原因。
    """
    ledger = Ledger()
    tools = get_schemas()
    max_rounds = max(1, int(max_rounds))
    total_cost = 0.0
    rounds = 0
    model_reported = ""
    conversation = list(messages)
    submit_invalid = 0
    final_retries = 0
    consecutive_empty = 0
    hard_guard = False
    force_no_tools = False
    forced_announced = False
    final_failure_reason = ""

    # 发起第一次模型调用前做标签自检（只扫外部上下文，不含我们自己写的提示词）
    leaks = check_no_leak(external_context_text(conversation))
    if leaks:
        reason = "上下文命中标签泄漏词，已拒绝发起模型调用: " + ", ".join(leaks)
        return _result(_abstain_report(reason, ledger), ledger, 0.0, "", 0)

    while True:
        if rounds >= max_rounds:
            reason = "达到最大工具调用轮数（" + str(max_rounds) + " 轮），未能得出结论"
            return _result(_abstain_report(reason, ledger), ledger, total_cost,
                           model_reported, rounds)
        if total_cost >= max_budget:
            reason = "累计费用达到预算上限（" + str(max_budget) + " 元），已停止调用"
            return _result(_abstain_report(reason, ledger), ledger, total_cost,
                           model_reported, rounds)

        forced = hard_guard or force_no_tools or rounds >= max_rounds - 1
        if forced and not forced_announced:
            if hard_guard:
                reminder = ("连续 5 轮工具结果为空或错误，必须立即提交结论；本轮已禁用工具，"
                            "请直接输出符合契约的 JSON 结论。")
            else:
                reminder = "当前为最终提交轮：禁止再调用工具，请直接输出符合契约的 JSON 结论。"
            conversation.append({"role": "user", "content": reminder})
            forced_announced = True

        call_tools = None if forced else tools
        resp = client.chat(conversation, tools=call_tools)
        msg = resp.get("message")
        usage = resp.get("usage") or {}
        model_reported = resp.get("model_reported") or model_reported
        cost_info = estimate_cost(usage, model_reported or "deepseek-chat", base_url)
        total_cost += cost_info.get("cost_yuan") or 0.0
        if total_cost > max_budget:
            reason = "累计费用超过预算上限（" + str(max_budget) + " 元），已停止调用"
            return _result(_abstain_report(reason, ledger), ledger, total_cost,
                           model_reported, rounds)
        msg_dict = _msg_dict(msg)
        conversation.append(msg_dict)
        tool_calls = msg_dict.get("tool_calls") or []

        if forced or not tool_calls:
            text = msg_dict.get("content") or ""
            parsed_raw = _extract_json(text)
            errors: list[str]
            report: dict[str, Any] | None
            if parsed_raw is None:
                report = None
                errors = ["模型输出不是合法 JSON"]
            else:
                report, errors = contract.validate_and_normalize(parsed_raw)
            if not errors and report is not None:
                report = _finalize_report(report, ledger)
                return _result(report, ledger, total_cost, model_reported, rounds)
            if not final_failure_reason:
                if hard_guard:
                    final_failure_reason = "连续 5 轮工具结果为空或错误（硬提醒）"
                elif rounds >= max_rounds - 1:
                    final_failure_reason = "达到最大工具调用轮数（" + str(max_rounds) + " 轮）"
                else:
                    final_failure_reason = "结论输出不符合契约"
            final_retries += 1
            if final_retries > MAX_VALIDATION_RETRIES:
                reason = (final_failure_reason + "，未能提交合法结论（已重试 "
                          + str(MAX_VALIDATION_RETRIES) + " 次）: " + "; ".join(errors))
                return _result(_abstain_report(reason, ledger), ledger, total_cost,
                               model_reported, rounds)
            conversation.append({
                "role": "user",
                "content": ("上一个输出无法通过校验：" + "; ".join(errors)
                            + "。请修正并只输出合法 JSON 结论，不要调用工具。"),
            })
            force_no_tools = True
            continue

        # 执行本轮全部工具调用，逐条回填 tool 消息
        rounds += 1
        observations: list[str] = []
        for call in tool_calls:
            call_id = call.get("id") or "call_" + str(rounds)
            fn = call.get("function") or {}
            name = fn.get("name") or ""
            raw_args = fn.get("arguments") or "{}"
            try:
                args = json.loads(raw_args) if isinstance(raw_args, str) else raw_args
            except Exception:  # noqa: BLE001
                args = None

            if is_terminal(name):
                if not isinstance(args, dict):
                    terminal_errors = ["参数不是合法的 JSON 对象"]
                    terminal_report = None
                else:
                    terminal_report, terminal_errors = contract.validate_and_normalize(args)
                if not terminal_errors and terminal_report is not None:
                    terminal_report = _finalize_report(terminal_report, ledger)
                    return _result(terminal_report, ledger, total_cost, model_reported, rounds)
                submit_invalid += 1
                if submit_invalid > MAX_VALIDATION_RETRIES:
                    reason = ("结论提交校验连续失败（已重试 "
                              + str(MAX_VALIDATION_RETRIES) + " 次）: "
                              + "; ".join(terminal_errors))
                    return _result(_abstain_report(reason, ledger), ledger, total_cost,
                                   model_reported, rounds)
                content = ("Error: 结论校验失败（第" + str(submit_invalid)
                           + " 次），请修正后重新调用 submit_conclusion："
                           + "; ".join(terminal_errors))
                conversation.append({
                    "role": "tool",
                    "tool_call_id": call_id,
                    "content": content,
                })
                continue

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
            observations.append(observation)

        if observations:
            if all(_is_empty_or_error(obs) for obs in observations):
                consecutive_empty += 1
            else:
                consecutive_empty = 0
            if consecutive_empty == 3:
                soft = "连续 3 轮工具结果为空或错误，请调整查询策略或基于已有证据提交结论。"
                conversation.append({"role": "user", "content": soft})
            elif consecutive_empty >= 5 and not hard_guard:
                hard_guard = True
                conversation.append({
                    "role": "user",
                    "content": "连续 5 轮工具结果为空或错误，必须立即提交结论；下一轮将禁用工具。",
                })
