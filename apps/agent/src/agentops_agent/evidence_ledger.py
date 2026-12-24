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
    "query_alerts": "alert",
    "get_topology": "topology",
}

# 溯源定位标识优先使用的字段
PROVENANCE_LOCATOR_KEYS = ("query", "timeRange")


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
        not_obtained_reason = self._not_obtained_reason(observation)
        if not_obtained_reason is not None:
            stance = "not_obtained"
        self._counters[stance] += 1
        prefix = {"support": "E", "rule_out": "X", "not_obtained": "N"}[stance]
        n = self._counters[stance]
        ev_id = prefix + (f"{n:02d}" if prefix == "E" else str(n))
        locator = self._locator(round_no, args, observation)
        ev = {
            "id": ev_id,
            "evidence_type": evidence_type_for(tool_name),
            "source": "tool:" + tool_name,
            "locator": locator,
            "observation": observation[:2000],
            "supports": stance,
        }
        if not_obtained_reason is not None:
            ev["not_obtained_reason"] = not_obtained_reason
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

    def salvage(self) -> dict[str, Any]:
        """弃权/兜底时从账本抢救已有内容：证据、排除项与未获取项都不再置空。"""
        evidence = [
            {
                "source": e.get("source"),
                "locator": e.get("locator"),
                "observation": e.get("observation"),
                "supports": e.get("supports"),
            }
            for e in self.evidence
        ]
        ruled_out = [
            {"item": e.get("locator") or e.get("id") or "", "basis": e.get("observation") or ""}
            for e in self.evidence if e.get("supports") == "rule_out"
        ]
        not_obtained = [
            str(e.get("observation"))
            for e in self.evidence
            if e.get("supports") == "not_obtained" and e.get("observation")
        ]
        for e in self.evidence:
            reason = str(e.get("not_obtained_reason") or "")
            if reason and reason not in not_obtained:
                not_obtained.append(reason)
        return {"evidence": evidence, "ruled_out": ruled_out, "not_obtained": not_obtained}

    def to_dict(self) -> dict[str, Any]:
        return {"steps": list(self.steps), "evidence": list(self.evidence)}

    @staticmethod
    def _not_obtained_reason(observation: str) -> str | None:
        """从工具观察中读取未获取标注：未获取返回原因（可为空串），否则返回 None。"""
        try:
            parsed = json.loads(observation)
        except Exception:  # noqa: BLE001 —— 观察不是 JSON 时视为未标记
            return None
        if not isinstance(parsed, dict):
            return None
        prov = parsed.get("provenance") if isinstance(parsed.get("provenance"), dict) else {}
        if parsed.get("notObtained") is True:
            return str(parsed.get("notObtainedReason") or prov.get("notObtainedReason") or "")
        if prov.get("notObtained") is True:
            return str(prov.get("notObtainedReason") or "")
        return None

    @staticmethod
    def _locator(round_no: int, args: dict[str, Any], observation: str) -> str:
        """定位标识优先使用溯源中的查询条件与生效时间窗，便于证据回溯到具体实例与查询。"""
        parts = ["round=" + str(round_no)]
        prov = None
        parsed = None
        try:
            parsed = json.loads(observation)
            if isinstance(parsed, dict) and isinstance(parsed.get("provenance"), dict):
                prov = parsed["provenance"]
        except Exception:  # noqa: BLE001 —— 观察不是 JSON 时回退到参数摘要
            prov = None
        if prov:
            query = str(prov.get("query") or "").strip()
            effective_window = str(prov.get("effectiveWindow") or "").strip()
            time_range = str(prov.get("timeRange") or "").strip()
            if query:
                parts.append("query=" + query[:200])
            if effective_window:
                parts.append("effectiveWindow=" + effective_window[:120])
            elif time_range:
                parts.append("timeRange=" + time_range[:120])
            if prov.get("partial"):
                parts.append("partial=" + str(prov.get("partialReason") or "")[:120])
            if prov.get("notObtained"):
                reason = str(prov.get("notObtainedReason") or "").strip()
                parts.append("notObtained=" + reason[:120] if reason else "notObtained")
        if isinstance(parsed, dict) and parsed.get("notObtained") is True:
            reason = str(parsed.get("notObtainedReason") or "").strip()
            marker = "notObtained=" + reason[:120] if reason else "notObtained"
            if not any(p.startswith("notObtained") for p in parts):
                parts.append(marker)
        if len(parts) > 1:
            return " ".join(parts)
        short = Ledger._short_args(args)
        return ("round=" + str(round_no) + " " + short).strip()

    @staticmethod
    def _short_args(args: dict[str, Any]) -> str:
        if not args:
            return ""
        try:
            text = json.dumps(args, ensure_ascii=False, sort_keys=True)
        except Exception:  # noqa: BLE001
            text = str(args)
        return text[:200]
