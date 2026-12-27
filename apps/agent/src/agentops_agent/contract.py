"""输出契约校验：把模型输出规整成可落库的结构化结论。

口径以 M2.5 已发布并已落库的 diagnosis-artifacts 为准：
  verdict      ∈ {likely, possible, unlikely, abstain}
  confidence   ∈ {strong, moderate, weak}
  fault_type   ∈ {cpu, memory, network, mq, slow_sql, disk, exception}
规格 8.3 里的 mem/oomkilled/net_delay/net_loss/mq_block 是旧口径，统一归到上面的集合。
"""
from __future__ import annotations

from typing import Any

ALLOWED_VERDICTS = {"likely", "possible", "unlikely", "abstain"}
ALLOWED_CONFIDENCE = {"strong", "moderate", "weak"}
ALLOWED_FAULT_TYPES = {"cpu", "memory", "network", "mq", "slow_sql", "disk", "exception"}

# 旧口径 → 新口径（规格 8.3 与 M2.5 已发布口径的冲突在 design.md 记过）
FAULT_TYPE_ALIASES = {
    "mem": "memory",
    "oomkilled": "memory",
    "oom": "memory",
    "net_delay": "network",
    "net_loss": "network",
    "mq_block": "mq",
    "slow-sql": "slow_sql",
}

REQUIRED_FIELDS = ("verdict", "confidence", "explanation")


def _abstain(explanation: str) -> dict[str, Any]:
    return {
        "verdict": "abstain",
        "confidence": "weak",
        "root_cause_service": None,
        "fault_type": None,
        "raw_fault_type": None,
        "evidence": [],
        "ruled_out": [],
        "not_obtained": [],
        "propagation_path": [],
        "explanation": explanation,
        "next_steps": [],
    }


def validate_and_normalize(raw: Any) -> tuple[dict[str, Any], list[str]]:
    """校验并补全模型输出。返回 (规整后的结论, 错误列表)。

    有无法补全的字段或非法枚举时，结论降级为 abstain，错误列表说明原因。
    """
    errors: list[str] = []
    if not isinstance(raw, dict):
        return _abstain("模型输出不是 JSON 对象"), ["输出不是 JSON 对象"]

    out: dict[str, Any] = dict(raw)

    # 评测粒度用：保留归一化前的原始故障类型（不改变 fault_type 归一化与校验）
    raw_fault_type = raw.get("fault_type")
    if isinstance(raw_fault_type, str):
        raw_fault_type = raw_fault_type.strip().lower() or None
    elif raw_fault_type is None:
        raw_fault_type = None
    else:
        raw_fault_type = str(raw_fault_type).strip().lower() or None
    out["raw_fault_type"] = raw_fault_type

    verdict = str(out.get("verdict") or "").strip().lower()
    if verdict not in ALLOWED_VERDICTS:
        errors.append("verdict 非法: " + repr(raw.get("verdict")))
        verdict = "abstain"
    out["verdict"] = verdict

    confidence = str(out.get("confidence") or "").strip().lower()
    if confidence not in ALLOWED_CONFIDENCE:
        errors.append("confidence 非法: " + repr(raw.get("confidence")))
        confidence = "weak"
    out["confidence"] = confidence

    fault_type = out.get("fault_type")
    if isinstance(fault_type, str):
        fault_type = fault_type.strip().lower()
        fault_type = FAULT_TYPE_ALIASES.get(fault_type, fault_type)
    if fault_type is not None and fault_type != "" and fault_type not in ALLOWED_FAULT_TYPES:
        errors.append("fault_type 非法: " + repr(raw.get("fault_type")))
        fault_type = None
    out["fault_type"] = fault_type or None

    service = out.get("root_cause_service")
    if isinstance(service, str):
        service = service.strip() or None
    out["root_cause_service"] = service

    explanation = out.get("explanation")
    if not isinstance(explanation, str) or not explanation.strip():
        errors.append("缺少 explanation")
    out["explanation"] = explanation if isinstance(explanation, str) else ""

    evidence = out.get("evidence")
    if evidence is None:
        evidence = []
    if not isinstance(evidence, list):
        errors.append("evidence 必须是数组")
        evidence = []
    normalized_evidence: list[dict[str, str]] = []
    for idx, item in enumerate(evidence):
        if not isinstance(item, dict):
            errors.append(f"evidence[{idx}] 不是对象")
            continue
        required_keys = ("source", "locator", "observation")
        missing = [k for k in required_keys if not str(item.get(k) or "").strip()]
        if missing:
            errors.append(f"evidence[{idx}] 缺少字段: {', '.join(missing)}")
            continue
        normalized_evidence.append({
            "source": str(item["source"]),
            "locator": str(item["locator"]),
            "observation": str(item["observation"]),
            "supports": str(item.get("supports") or "support"),
        })
    out["evidence"] = normalized_evidence

    ruled_out = out.get("ruled_out")
    if ruled_out is None:
        ruled_out = []
    if not isinstance(ruled_out, list):
        errors.append("ruled_out 必须是数组")
        ruled_out = []
    out["ruled_out"] = [
        {"item": str(i.get("item") or ""), "basis": str(i.get("basis") or "")}
        for i in ruled_out if isinstance(i, dict)
    ]

    not_obtained = out.get("not_obtained")
    if not_obtained is None:
        not_obtained = []
    if not isinstance(not_obtained, list):
        errors.append("not_obtained 必须是数组")
        not_obtained = []
    out["not_obtained"] = [str(x) for x in not_obtained]

    # 故障传播链（原因→症状方向），如 [{"from": "rabbitmq", "to": "order-service"}]；
    # 缺省为空数组，允许模型在证据不足时不填。
    propagation_path = out.get("propagation_path")
    if propagation_path is None:
        propagation_path = []
    if not isinstance(propagation_path, list):
        errors.append("propagation_path 必须是数组")
        propagation_path = []
    normalized_path: list[dict[str, str]] = []
    for idx, hop in enumerate(propagation_path):
        if not isinstance(hop, dict):
            errors.append(f"propagation_path[{idx}] 不是对象")
            continue
        hop_from = str(hop.get("from") or "").strip()
        hop_to = str(hop.get("to") or "").strip()
        if not hop_from or not hop_to:
            errors.append(f"propagation_path[{idx}] 缺少 from 或 to")
            continue
        if hop_from == hop_to:
            errors.append(f"propagation_path[{idx}] 不能指向自身: {hop_from}")
            continue
        normalized_path.append({"from": hop_from, "to": hop_to})
    out["propagation_path"] = normalized_path

    next_steps = out.get("next_steps")
    if next_steps is None:
        next_steps = []
    if isinstance(next_steps, str):
        next_steps = [next_steps]
    if not isinstance(next_steps, list):
        errors.append("next_steps 必须是数组")
        next_steps = []
    out["next_steps"] = [str(x) for x in next_steps]

    if errors:
        # 无法补全的问题一律降级 abstain；保留原有解释并附上错误摘要
        base = _abstain(out["explanation"] or "模型输出不符合契约")
        base["raw_fault_type"] = out.get("raw_fault_type")
        base["next_steps"] = out.get("next_steps", [])
        base["not_obtained"] = out.get("not_obtained", [])
        base["propagation_path"] = out.get("propagation_path", [])
        base["contract_errors"] = errors
        return base, errors

    return out, errors
