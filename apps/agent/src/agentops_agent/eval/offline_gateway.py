"""离线样本工具网关：与在线 Java 工具网关相同的 call(tool_name, payload) 协议，
从评测样本五件套的四个观测文件读数（绝不读取 label.json，也不把样本目录名带进返回内容，
因为目录名本身包含故障类型与目标服务，属于答案泄漏）。
"""
from __future__ import annotations

import json
from collections import defaultdict
from pathlib import Path
from typing import Any

from agentops_agent.eval import data_loader

SOURCE = "offline_sample"


class OfflineSampleGateway:
    """评测用工具网关：reader 只访问 metrics/traces/docker/experiment.log 四个文件。"""

    def __init__(self, sample_dir: str | Path) -> None:
        self.sample_dir = Path(sample_dir)

    def call(self, tool_name: str, payload: dict[str, Any]) -> str:
        try:
            if tool_name == "query_metrics":
                data = self._query_metrics(payload or {})
            elif tool_name == "query_logs":
                data = self._query_logs(payload or {})
            elif tool_name == "get_service_state":
                data = self._service_state(payload or {})
            elif tool_name == "get_trace":
                data = self._get_trace(payload or {})
            elif tool_name == "get_deploy_history":
                data = {"tool": tool_name, "source": SOURCE, "mock": True, "deployments": []}
            elif tool_name == "query_alerts":
                data = {"tool": tool_name, "source": SOURCE, "mock": True,
                        "alerts": [], "note": "离线样本不含告警数据"}
            elif tool_name == "get_topology":
                data = self._get_topology(payload or {})
            else:
                return "Error: 未知工具: " + str(tool_name)
            return json.dumps(data, ensure_ascii=False)
        except Exception as e:  # noqa: BLE001 —— 工具层兜住异常，与在线网关一致
            return "Error: " + type(e).__name__ + ": " + str(e)

    def _query_metrics(self, payload: dict[str, Any]) -> dict[str, Any]:
        metric = str(payload.get("metric") or "").strip()
        service = str(payload.get("service") or "").strip()
        if not metric:
            return {"tool": "query_metrics", "source": SOURCE, "mock": False,
                    "series": [], "error": "缺少指标名 metric"}
        rows = data_loader.parse_metrics(str(self.sample_dir / "metrics.csv"))
        grouped = defaultdict(list)
        for r in rows:
            if r["name"] != metric:
                continue
            labels = r["labels"]
            if service and labels.get("service") != service:
                continue
            key = (r["name"], tuple(sorted(labels.items())))
            grouped[key].append((r["ts"], r["value"]))
        series = []
        for (name, labels_items), pts in list(grouped.items())[:5]:
            pts.sort()
            series.append({
                "metric": name,
                "labels": dict(labels_items),
                "points": [{"timestamp": ts, "value": val} for ts, val in pts],
            })
        return {"tool": "query_metrics", "source": SOURCE, "mock": False, "series": series}

    def _query_logs(self, payload: dict[str, Any]) -> dict[str, Any]:
        keywords = payload.get("keywords") or []
        if isinstance(keywords, str):
            keywords = [k.strip() for k in keywords.split(",") if k.strip()]
        keys = [str(k).lower() for k in keywords if str(k).strip()]
        text = (self.sample_dir / "experiment.log").read_text(encoding="utf-8", errors="replace")
        kept, _dropped = data_loader.redact_experiment_log(text)
        matched = [ln for ln in kept if not keys or any(k in ln.lower() for k in keys)]
        logs = [
            {"service": None, "timestamp": None, "lineNumber": idx + 1, "message": line[:300]}
            for idx, line in enumerate(matched[:20])
        ]
        return {
            "tool": "query_logs",
            "source": SOURCE,
            "mock": False,
            "matchCount": len(matched),
            "truncated": len(matched) > 20,
            "logs": logs,
        }

    def _service_state(self, payload: dict[str, Any]) -> dict[str, Any]:
        service = str(payload.get("service") or "").strip()
        stats = data_loader.parse_docker_stats(str(self.sample_dir / "docker_stats.csv"))
        states = []
        for r in stats:
            container = r["container"]
            if service and service not in container:
                continue
            states.append({
                "service": container,
                "status": "observed",
                "restartCount": None,
                "cpuPercent": round(r["cpu_avg"], 2),
                "memoryMb": round(r["mem_max"], 1),
                "mock": False,
            })
        return {"tool": "get_service_state", "source": SOURCE, "mock": False,
                "serviceStates": states}

    def _get_topology(self, payload: dict[str, Any]) -> dict[str, Any]:
        """从 traces.json 聚合服务依赖拓扑（与在线 TraceTopologyService 同口径：
        节点=出现过的服务，边=父 span 服务 -> 子 span 服务）。离线样本没有外部拓扑源，
        这里返回的是样本内实测调用关系，不是占位数据。"""
        service = str(payload.get("service") or "").strip()
        doc = json.loads((self.sample_dir / "traces.json").read_text(encoding="utf-8"))
        span_counts: dict[str, int] = {}
        edge_calls: dict[tuple[str, str], int] = {}

        def walk(span: Any) -> None:
            if not isinstance(span, dict):
                return
            svc = span.get("service")
            if svc:
                span_counts[svc] = span_counts.get(svc, 0) + 1
            for child in span.get("children") or []:
                if isinstance(child, dict):
                    child_svc = child.get("service")
                    if svc and child_svc and child_svc != svc:
                        key = (svc, child_svc)
                        edge_calls[key] = edge_calls.get(key, 0) + 1
                    walk(child)

        for t in (doc.get("traces") or {}).values():
            for sp in t.get("spans") or []:
                walk(sp)

        nodes = [{"service": s, "kind": "service"} for s in sorted(span_counts)]
        edges = [
            {"from": a, "to": b, "kind": "trace", "callCount": n}
            for (a, b), n in sorted(edge_calls.items(), key=lambda kv: (-kv[1], kv[0]))
        ]
        if service:
            nodes = [n for n in nodes if n["service"] == service]
            edges = [e for e in edges if e["from"] == service or e["to"] == service]
        return {"tool": "get_topology", "source": SOURCE, "mock": False,
                "topology": {"nodes": nodes, "edges": edges, "source": "trace"}}

    def _get_trace(self, payload: dict[str, Any]) -> dict[str, Any]:
        trace_id = str(payload.get("traceId") or "").strip()
        service = str(payload.get("service") or "").strip()
        doc = json.loads((self.sample_dir / "traces.json").read_text(encoding="utf-8"))
        traces = []
        for tid, t in (doc.get("traces") or {}).items():
            spans = t.get("spans") or []
            services: set[str] = set()

            def _walk(span: Any, acc: set[str]) -> None:
                if isinstance(span, dict):
                    if span.get("service"):
                        acc.add(span["service"])
                    for c in span.get("children") or []:
                        _walk(c, acc)

            for sp in spans:
                _walk(sp, services)
            if trace_id and tid != trace_id:
                continue
            if service and service not in services:
                continue
            root_service = None
            if spans and isinstance(spans[0], dict):
                root_service = spans[0].get("service")
            traces.append({
                "traceId": tid,
                "service": root_service,
                "spanCount": t.get("spanCount") or len(spans),
                "durationMs": t.get("durationMs"),
                "hasError": bool(t.get("hasError")),
            })
        traces.sort(key=lambda x: -(x.get("durationMs") or 0))
        return {"tool": "get_trace", "source": SOURCE, "mock": False, "traces": traces[:10]}


class EmptySampleGateway:
    """占位：某些测试或异常路径无需读取样本文件。"""

    def call(self, tool_name: str, payload: dict[str, Any]) -> str:
        return "Error: 离线样本网关不可用: " + str(tool_name)
