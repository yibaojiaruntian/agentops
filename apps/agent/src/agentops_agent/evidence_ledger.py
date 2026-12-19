"""证据账本：把每次工具观察结构化为证据与步骤，供回写 Java 与前端时间线消费。"""
from __future__ import annotations

import json
from typing import Any

TOOL_EVIDENCE_TYPE = {
    "query_metrics": "metric",
    "query_logs": "log",
    "get_trace": "trace",
    "get_service_state": "event",
    "get_deploy_history": "event",
}


def evidence_type_for(tool_name: str) -> str:
    return TOOL_EVIDENCE_TYPE.get(tool_name, "event")


class Ledger:
    """一次诊断任务的证据账本（内存态，任务结束回写 Java 后丢弃）。"""

    def __init__(self) -> None:
        self.steps: list[dict[str, Any]] = []
        self.evidence: list[dict[str, Any]] = []
        self._counters = {"support": 0, "rule_out": 0, "not_obtained": 0}

    def record(self, round_no: int, tool_name: str, args: dict[str, Any], observation: str,
               supports: str = "support") -> dict[str, Any]:
        """记录一次工具调用：生成一条证据 + 一条步骤。"""
        stance = supports if supports in self._counters else "support"
        self._counters[stance] += 1
        prefix = {"support": "E", "rule_out": "X", "not_obtained": "N"}[stance]
        n = self._counters[stance]
        ev_id = prefix + (f"{n:02d}" if prefix == "E" else str(n))
        locator = "round=" + str(round_no) + " " + self._short_args(args)
        ev = {
            "id": ev_id,
            "evidence_type": evidence_type_for(tool_name),
            "source": "tool:" + tool_name,
            "locator": locator,
            "observation": observation[:2000],
            "supports": stance,
        }
        self.evidence.append(ev)
        step = {
            "round": round_no,
            "title": tool_name + (": " + self._short_args(args) if args else ""),
            "tool": tool_name,
            "summary": observation[:2000],
            "evidence_refs": ev_id,
        }
        self.steps.append(step)
        return step

    def merge_model_evidence(self, items: list[dict[str, Any]]) -> None:
        """把模型结论里的证据并入账本（去重：同 source+locator 不重复加）。"""
        seen = {(e.get("source"), e.get("locator")) for e in self.evidence}
        for item in items or []:
            if not isinstance(item, dict):
                continue
            key = (item.get("source"), item.get("locator"))
            if key in seen:
                continue
            seen.add(key)
            self._counters["support"] += 1
            ev_id = f"E{self._counters['support']:02d}"
            self.evidence.append({
                "id": ev_id,
                "evidence_type": "event",
                "source": str(item.get("source") or ""),
                "locator": str(item.get("locator") or ""),
                "observation": str(item.get("observation") or ""),
                "supports": "support",
            })

    def add_not_obtained(self, items: list[str]) -> None:
        """把模型列出的未获取项并入账本（N 编号）。"""
        for text in items or []:
            self._counters["not_obtained"] += 1
            ev_id = "N" + str(self._counters["not_obtained"])
            self.evidence.append({
                "id": ev_id,
                "evidence_type": "not_obtained",
                "source": "not_obtained",
                "locator": "—",
                "observation": str(text),
                "supports": "not_obtained",
            })

    def to_dict(self) -> dict[str, Any]:
        return {"steps": list(self.steps), "evidence": list(self.evidence)}

    @staticmethod
    def _short_args(args: dict[str, Any]) -> str:
        if not args:
            return ""
        try:
            text = json.dumps(args, ensure_ascii=False, sort_keys=True)
        except Exception:  # noqa: BLE001
            text = str(args)
        return text[:200]
