"""离线样本工具网关：与在线 Java 工具网关相同的 call(tool_name, payload) 协议，
从评测样本五件套的四个观测文件读数（绝不读取 label.json，也不把样本目录名带进返回内容，
因为目录名本身包含故障类型与目标服务，属于答案泄漏）。
"""
from __future__ import annotations

import json
import statistics
from collections import defaultdict
from datetime import datetime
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
        """离线样本没有服务业务日志：如实记未获取，不用实验流水账顶替。

        2026-12-26 阶段 A 发现：experiment.log 是实验流水账（含注入/恢复/运维动作），
        把它当业务日志返回会把"实验做了什么"喂给模型（曾泄漏 D1 的根因中间件名）。
        离线五件套不含服务业务日志，因此这里只记 notObtained。
        """
        return {
            "tool": "query_logs",
            "source": SOURCE,
            "mock": False,
            "notObtained": True,
            "reason": "sample_has_no_service_logs",
            "matchCount": 0,
            "truncated": False,
            "logs": [],
            "note": "离线五件套不含服务业务日志；experiment.log 是实验流水账，不作为业务日志返回",
        }

    def _service_state(self, payload: dict[str, Any]) -> dict[str, Any]:
        service = str(payload.get("service") or "").strip()
        if service.lower() == "host":
            return {"tool": "get_service_state", "source": SOURCE, "mock": False,
                    "serviceStates": [], "host": self._host_state()}
        stats = data_loader.parse_docker_stats(str(self.sample_dir / "docker_stats.csv"))
        metrics = data_loader.aggregate_metrics(
            data_loader.parse_metrics(str(self.sample_dir / "metrics.csv")))
        cc = {r["service"]: r for r in metrics.get("container_cpu", [])}
        peaks = {svc: r.get("usage_peak_cores") for svc, r in cc.items()
                 if r.get("usage_peak_cores") is not None}
        states = []
        for r in stats:
            container = r["container"]
            if service and service not in container:
                continue
            info = cc.get(container) or {}
            peak = info.get("usage_peak_cores")
            others = [v for s2, v in peaks.items() if s2 != container]
            med = statistics.median(others) if others else None
            ratio = round(peak / med, 2) if (peak is not None and med) else None
            states.append({
                "service": container,
                "status": "observed",
                "restartCount": None,
                "cpuPercent": round(r["cpu_avg"], 2),
                "memoryMb": round(r["mem_max"], 1),
                "containerCpuUsagePeakCores": peak,
                "containerCpuQuotaCores": info.get("quota_cores"),
                "containerCpuSaturationPeakPercent": info.get("saturation_peak_percent"),
                "containerCpuPeerMedianPeakCores": round(med, 4) if med is not None else None,
                "containerCpuRelativeRatio": ratio,
                "containerCpuThrottledRatioPercent": info.get("throttled_ratio_percent"),
                "mock": False,
            })
        return {"tool": "get_service_state", "source": SOURCE, "mock": False,
                "serviceStates": states}

    def _host_state(self) -> dict[str, Any]:
        """离线宿主摘要：读 host_stats.csv，取窗口峰值/谷值；缺文件标 notObtained 不伪造。"""
        rows = data_loader.parse_host_stats(str(self.sample_dir / "host_stats.csv"))
        if not rows:
            return {
                "load1": None, "load5": None, "load15": None, "cpuCores": None,
                "cpuPercent": None, "memTotalMb": None, "memAvailableMb": None,
                "swapTotalMb": None, "swapUsedMb": None,
                "notObtained": True, "reason": "host_stats_missing",
                "error": "样本不含 host_stats.csv",
            }

        def peak(key: str):
            vals = [r[key] for r in rows if r.get(key) is not None]
            return max(vals) if vals else None

        def trough(key: str):
            vals = [r[key] for r in rows if r.get(key) is not None]
            return min(vals) if vals else None

        last = rows[-1]
        return {
            "load1": peak("load1"),
            "load5": last.get("load5"),
            "load15": last.get("load15"),
            "cpuCores": last.get("cpu_cores"),
            "cpuPercent": peak("cpu_percent"),
            "memTotalMb": last.get("mem_total_mb"),
            "memAvailableMb": trough("mem_available_mb"),
            "swapTotalMb": last.get("swap_total_mb"),
            "swapUsedMb": peak("swap_used_mb"),
            "notObtained": False,
            "reason": None,
            "error": None,
            "sampleCount": len(rows),
        }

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

    @staticmethod
    def _flatten_spans(spans: list[Any]) -> list[dict[str, Any]]:
        flat: list[dict[str, Any]] = []

        def walk(span: Any) -> None:
            if isinstance(span, dict):
                flat.append(span)
                for child in span.get("children") or []:
                    walk(child)

        for span in spans:
            walk(span)
        return flat

    def _get_trace(self, payload: dict[str, Any]) -> dict[str, Any]:
        trace_id = str(payload.get("traceId") or "").strip()
        service = str(payload.get("service") or "").strip()
        doc = json.loads((self.sample_dir / "traces.json").read_text(encoding="utf-8"))
        traces = []
        for tid, t in (doc.get("traces") or {}).items():
            spans = t.get("spans") or []
            flat = self._flatten_spans(spans)
            services = {s.get("service") for s in flat if s.get("service")}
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
                "spans": self._trace_spans(flat),
            })
        traces.sort(key=lambda x: -(x.get("durationMs") or 0))
        return {"tool": "get_trace", "source": SOURCE, "mock": False, "traces": traces[:10]}

    @staticmethod
    def _trace_spans(flat: list[dict[str, Any]]) -> list[dict[str, Any]]:
        """把展平的 span 转成与在线 TraceSpan 同 schema：自耗时/相对起点偏移。"""
        ts_map: dict[int, datetime | None] = {}
        parsed: list[datetime] = []
        for s in flat:
            ts = None
            raw = s.get("timestamp")
            if isinstance(raw, str) and raw.strip():
                try:
                    ts = datetime.fromisoformat(raw.strip())
                except ValueError:
                    ts = None
            ts_map[id(s)] = ts
            if ts is not None:
                parsed.append(ts)
        min_ts = min(parsed) if parsed else None
        out = []
        for s in flat:
            dur = s.get("durationMs")
            self_ms = None
            if isinstance(dur, (int, float)):
                children_durs = [c.get("durationMs") for c in (s.get("children") or [])
                                 if isinstance(c, dict)]
                if all(isinstance(d, (int, float)) for d in children_durs):
                    self_ms = max(0, dur - sum(children_durs))
            ts = ts_map.get(id(s))
            offset = None
            if ts is not None and min_ts is not None:
                try:
                    offset = int((ts - min_ts).total_seconds() * 1000)
                except TypeError:
                    offset = None
            out.append({
                "spanId": s.get("spanId"),
                "parentSpanId": s.get("parentSpanId"),
                "service": s.get("service"),
                "spanName": s.get("spanName"),
                "durationMs": dur if isinstance(dur, (int, float)) else None,
                "selfTimeMs": self_ms,
                "errorType": s.get("errorType"),
                "startOffsetMs": offset,
            })
        out.sort(
            key=lambda x: -(
                x["durationMs"] if isinstance(x["durationMs"], (int, float)) else -1
            )
        )
        return out[:50]


class EmptySampleGateway:
    """占位：某些测试或异常路径无需读取样本文件。"""

    def call(self, tool_name: str, payload: dict[str, Any]) -> str:
        return "Error: 离线样本网关不可用: " + str(tool_name)
