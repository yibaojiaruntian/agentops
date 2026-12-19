"""工具集：query_metrics / query_logs 走 Java 工具网关，其余三个为 Mock。"""
from __future__ import annotations

import json
from typing import Any

from agentops_agent.tool_registry import _optional_params, _params, tool


class ConsoleGateway:
    """Java 工具网关客户端：POST {consoleBaseUrl}/api/agent/tools/{tool}。"""

    def __init__(self, base_url: str, timeout: float = 15.0) -> None:
        self.base_url = base_url.rstrip("/")
        self.timeout = timeout

    def call(self, tool_name: str, payload: dict[str, Any]) -> str:
        import httpx

        try:
            resp = httpx.post(
                f"{self.base_url}/api/agent/tools/{tool_name}",
                json=payload,
                timeout=self.timeout,
            )
        except Exception as e:  # noqa: BLE001 —— 工具层必须兜住网络异常
            return "Error: 工具网关不可达: " + type(e).__name__ + ": " + str(e)
        if resp.status_code != 200:
            return "Error: 工具网关返回 " + str(resp.status_code) + ": " + resp.text[:300]
        try:
            body = resp.json()
        except Exception:  # noqa: BLE001
            return "Error: 工具网关返回不是 JSON"
        if body.get("code") != 0:
            return "Error: " + str(body.get("message") or "工具网关返回错误")
        data = body.get("data")
        return json.dumps(data, ensure_ascii=False)


# 网关实例在运行时注入（每次任务一个），默认 None 时返回明确错误
_gateway: ConsoleGateway | None = None


def set_gateway(gateway: ConsoleGateway | None) -> None:
    global _gateway
    _gateway = gateway


def _summarize_series(s: dict[str, Any]) -> dict[str, Any]:
    """把一条时序压成统计摘要（首/末/最小/最大/均值 + 首尾点），
    避免完整序列撑爆上下文。"""
    pts = s.get("points") or []
    values = [float(p.get("value")) for p in pts
              if isinstance(p, dict) and p.get("value") is not None]
    out: dict[str, Any] = {
        "metric": s.get("metric"),
        "labels": s.get("labels") or {},
        "pointCount": len(pts),
    }
    if values:
        out["first"] = values[0]
        out["last"] = values[-1]
        out["min"] = min(values)
        out["max"] = max(values)
        out["mean"] = round(sum(values) / len(values), 6)
        out["points"] = pts[:2] + (pts[-1:] if len(pts) > 2 else [])
    return out


def _summarize_metrics(data: dict[str, Any]) -> dict[str, Any]:
    series = data.get("series") or []
    out: dict[str, Any] = {
        "tool": data.get("tool"),
        "source": data.get("source"),
        "mock": data.get("mock"),
        "seriesCount": len(series),
        "series": [_summarize_series(s) for s in series[:5] if isinstance(s, dict)],
    }
    if data.get("error"):
        out["error"] = data["error"]
    return out


def _summarize_logs(data: dict[str, Any]) -> dict[str, Any]:
    logs = data.get("logs") or []
    samples = []
    for item in logs[:3]:
        if not isinstance(item, dict):
            continue
        samples.append({
            "service": item.get("service"),
            "timestamp": item.get("timestamp"),
            "lineNumber": item.get("lineNumber"),
            "message": str(item.get("message") or "")[:300],
        })
    out: dict[str, Any] = {
        "tool": data.get("tool"),
        "source": data.get("source"),
        "mock": data.get("mock"),
        "matchCount": data.get("matchCount") or len(logs),
        "truncated": data.get("truncated"),
        "samples": samples,
    }
    if data.get("error"):
        out["error"] = data["error"]
    return out

def _call_gateway(tool_name: str, payload: dict[str, Any], summarize=None) -> str:
    if _gateway is None:
        return "Error: 未配置工具网关（consoleBaseUrl）"
    raw = _gateway.call(tool_name, payload)
    if raw.startswith("Error") or summarize is None:
        return raw
    try:
        data = json.loads(raw)
    except Exception:  # noqa: BLE001
        return raw
    if not isinstance(data, dict):
        return raw
    return json.dumps(summarize(data), ensure_ascii=False)


@tool(
    "query_metrics",
    "查询某个服务在时间窗口内的 Prometheus 指标时序，返回指标名、标签与数据点。",
    _params(
        service="服务名，如 product-service",
        metric="指标名，如 http_server_requests_seconds 或 process_cpu_usage",
        start="开始时间 ISO（如 2026-12-16T13:20:00），可留空",
        end="结束时间 ISO，可留空",
    ),
)
def query_metrics(service: str = "", metric: str = "", start: str = "", end: str = "") -> str:
    payload = {"service": service or None, "metric": metric or None,
               "start": start or None, "end": end or None}
    return _call_gateway("query_metrics", payload, summarize=_summarize_metrics)


@tool(
    "query_logs",
    "按服务与关键字检索日志，返回匹配行与命中计数。",
    _params(
        service="服务名",
        keywords="关键字，多个用逗号分隔",
        start="开始时间 ISO，可留空",
        end="结束时间 ISO，可留空",
    ),
)
def query_logs(service: str = "", keywords: str = "", start: str = "", end: str = "") -> str:
    kw = [k.strip() for k in (keywords or "").split(",") if k.strip()]
    payload = {"service": service or None, "keywords": kw,
               "start": start or None, "end": end or None}
    return _call_gateway("query_logs", payload, summarize=_summarize_logs)


@tool(
    "get_service_state",
    "查询服务状态（健康、重启次数、CPU/内存）。当前为 Mock 骨架，返回 mock=true。",
    _optional_params(service="服务名"),
)
def get_service_state(service: str = "") -> str:
    data = {
        "mock": True,
        "source": "service-state-skeleton",
        "service": service or "unknown",
        "status": "UNKNOWN",
        "restartCount": 0,
        "cpuPercent": None,
        "memoryMb": None,
        "note": "服务状态采集尚未接入真实源（M2 骨架），结果仅作结构占位",
    }
    return json.dumps(data, ensure_ascii=False)


@tool(
    "get_trace",
    "按 traceId 或服务查询调用链（边、span 耗时、错误）。当前为 Mock 骨架，返回 mock=true。",
    _optional_params(traceId="trace 标识，可留空", service="服务名，可留空"),
)
def get_trace(traceId: str = "", service: str = "") -> str:
    data = {
        "mock": True,
        "source": "trace-skeleton",
        "traceId": traceId or "mock-trace-1",
        "service": service or "unknown",
        "spans": [
            {"service": service or "unknown", "name": "mock-span",
             "durationMs": 0, "hasError": False},
        ],
        "note": "调用链工具尚未接入实时重建（M3 保持骨架），结果仅作结构占位",
    }
    return json.dumps(data, ensure_ascii=False)


@tool(
    "get_deploy_history",
    "查询服务最近的部署/配置变更。当前为 Mock 骨架，返回 mock=true。",
    _optional_params(service="服务名"),
)
def get_deploy_history(service: str = "") -> str:
    data = {
        "mock": True,
        "source": "deploy-history-skeleton",
        "service": service or "unknown",
        "changes": [],
        "note": "部署历史 v1 为 Mock，不对接真实 git/配置",
    }
    return json.dumps(data, ensure_ascii=False)
