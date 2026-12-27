"""工具集：五个工具全部经 Java 工具网关获取数据（未接真实源的骨架能力由 Java 返回 mock 标注）。"""
from __future__ import annotations

import json
from typing import Any

from agentops_agent.tool_registry import _optional_params, _params, tool


class ConsoleGateway:
    """Java 工具网关客户端：POST {consoleBaseUrl}/api/agent/tools/{tool}。"""

    def __init__(self, base_url: str, timeout: float = 15.0,
                 incident_id: int | None = None) -> None:
        self.base_url = base_url.rstrip("/")
        self.timeout = timeout
        self.incident_id = incident_id

    def call(self, tool_name: str, payload: dict[str, Any]) -> str:
        import httpx

        kwargs: dict[str, Any] = {"json": payload, "timeout": self.timeout}
        if self.incident_id is not None:
            kwargs["headers"] = {"X-Incident-Id": str(self.incident_id)}
        try:
            resp = httpx.post(
                f"{self.base_url}/api/agent/tools/{tool_name}",
                **kwargs,
            )
        except Exception as e:  # noqa: BLE001 —— 工具层必须兜住网络异常
            return "Error: 工具网关不可达: " + type(e).__name__ + ": " + str(e)
        if resp.status_code == 400:
            return ("Error: 工具网关返回 400: " + resp.text[:300]
                    + "；请检查参数，时间参数 start/end 请留空由后端按事故时间窗注入，"
                    "不要自行猜测或传入非法/未来时间。")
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


def _series_magnitude(item: dict[str, Any]) -> float:
    """序列的数值幅度：|min| 与 |max| 的较大者（供摘要排序）。"""
    try:
        return max(abs(float(item.get("min") or 0)), abs(float(item.get("max") or 0)))
    except (TypeError, ValueError):
        return 0.0


def _summarize_metrics(data: dict[str, Any]) -> dict[str, Any]:
    series = data.get("series") or []
    summarized = [_summarize_series(s) for s in series if isinstance(s, dict)]
    # 优先保留数值幅度大的序列；全零序列排在最后；同幅度保持原始顺序
    ranked = sorted(
        enumerate(summarized),
        key=lambda pair: (0 if _series_magnitude(pair[1]) > 0 else 1,
                          -_series_magnitude(pair[1]), pair[0]),
    )
    selected = [item for _, item in ranked[:5]]
    out: dict[str, Any] = {
        "tool": data.get("tool"),
        "source": data.get("source"),
        "mock": data.get("mock"),
        "seriesCount": len(series),
        "omittedSeriesCount": max(0, len(series) - len(selected)),
        "series": selected,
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
    # 未获取标注必须原样保留：离线样本没有业务日志时，模型要看到"未获取及原因"，
    # 而不是只看到空列表（2026-12-26 阶段 A 泄漏修复）。
    for key in ("notObtained", "notObtainedReason", "reason", "note"):
        if key in data and data.get(key) is not None:
            out[key] = data[key]
    return out

def _provenance_of(data: dict[str, Any]) -> dict[str, Any] | None:
    """提取溯源信息（实例、查询条件、时间窗、部分失败）；缺失或形状异常返回 None。"""
    prov = data.get("provenance")
    if not isinstance(prov, dict):
        return None
    out: dict[str, Any] = {}
    for key in ("adapterType", "connectorId", "connectorName", "environment",
                "query", "timeRange", "timeRangeDefaulted",
                "timeRangeSource", "requestedWindow", "effectiveWindow",
                "windowClamped", "clampReason",
                "notObtained", "notObtainedReason",
                "latencyMs", "partial", "partialReason", "fetchedAt"):
        if key in prov and prov.get(key) is not None:
            out[key] = prov.get(key)
    return out or None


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
    summary = summarize(data)
    if isinstance(summary, dict):
        # 溯源必须原样保留，模型与人复核都要能看到证据来源与条件
        prov = _provenance_of(data)
        if prov is not None:
            summary["provenance"] = prov
        # 未获取标注（如超出保留期）必须在摘要化后保留，不能被丢弃
        for key in ("notObtained", "notObtainedReason"):
            if key in data and data.get(key) is not None:
                summary[key] = data[key]
    return json.dumps(summary, ensure_ascii=False)


@tool(
    "query_metrics",
    "查询某个服务在时间窗口内的 Prometheus 指标时序，返回指标名、标签与数据点。",
    _params(
        service="服务名，如 product-service",
        metric="指标名，如 http_server_requests_seconds 或 process_cpu_usage",
        start="开始时间 ISO（如 2026-12-16T13:20:00）；建议留空，由后端按事故时间窗注入",
        end="结束时间 ISO；建议留空，由后端按事故时间窗注入",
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
        start="开始时间 ISO；建议留空，由后端按事故时间窗注入",
        end="结束时间 ISO；建议留空，由后端按事故时间窗注入",
    ),
)
def query_logs(service: str = "", keywords: str = "", start: str = "", end: str = "") -> str:
    kw = [k.strip() for k in (keywords or "").split(",") if k.strip()]
    payload = {"service": service or None, "keywords": kw,
               "start": start or None, "end": end or None}
    return _call_gateway("query_logs", payload, summarize=_summarize_logs)


def _summarize_service_states(data: dict[str, Any]) -> dict[str, Any]:
    states = data.get("serviceStates") or []
    items = []
    for s in states[:10]:
        if not isinstance(s, dict):
            continue
        items.append({
            "service": s.get("service"),
            "status": s.get("status"),
            "restartCount": s.get("restartCount"),
            "cpuPercent": s.get("cpuPercent"),
            "memoryMb": s.get("memoryMb"),
            "cpuWindowPeakPercent": s.get("cpuWindowPeakPercent"),
            "cpuPeerMedianPeakPercent": s.get("cpuPeerMedianPeakPercent"),
            "cpuRelativeRatio": s.get("cpuRelativeRatio"),
            "containerMemoryPeakMb": s.get("containerMemoryPeakMb"),
            "containerShmemPeakMb": s.get("containerShmemPeakMb"),
            "containerMemoryLimitMb": s.get("containerMemoryLimitMb"),
            "containerCpuUsagePeakCores": s.get("containerCpuUsagePeakCores"),
            "containerCpuQuotaCores": s.get("containerCpuQuotaCores"),
            "containerCpuSaturationPeakPercent": s.get("containerCpuSaturationPeakPercent"),
            "containerCpuPeerMedianPeakCores": s.get("containerCpuPeerMedianPeakCores"),
            "containerCpuRelativeRatio": s.get("containerCpuRelativeRatio"),
            "containerCpuThrottledRatioPercent": s.get("containerCpuThrottledRatioPercent"),
            "mock": s.get("mock"),
        })
    out: dict[str, Any] = {
        "tool": data.get("tool"),
        "source": data.get("source"),
        "mock": data.get("mock"),
        "stateCount": len(states),
        "serviceStates": items,
    }
    mw = data.get("middleware")
    if isinstance(mw, dict):
        out["middleware"] = {
            "service": mw.get("service"),
            "status": mw.get("status"),
            "appRunning": mw.get("appRunning"),
            "version": mw.get("version"),
            "queues": mw.get("queues") or [],
            "notObtained": bool(mw.get("notObtained")),
            "reason": mw.get("reason"),
            "error": mw.get("error"),
        }
    host = data.get("host")
    if isinstance(host, dict):
        out["host"] = {
            "load1": host.get("load1"),
            "load5": host.get("load5"),
            "load15": host.get("load15"),
            "cpuCores": host.get("cpuCores"),
            "cpuPercent": host.get("cpuPercent"),
            "memTotalMb": host.get("memTotalMb"),
            "memAvailableMb": host.get("memAvailableMb"),
            "swapTotalMb": host.get("swapTotalMb"),
            "swapUsedMb": host.get("swapUsedMb"),
            "notObtained": bool(host.get("notObtained")),
            "reason": host.get("reason"),
            "error": host.get("error"),
        }
    if data.get("error"):
        out["error"] = data["error"]
    return out


def _summarize_traces(data: dict[str, Any]) -> dict[str, Any]:
    traces = data.get("traces") or []
    items = []
    by_service: dict[str, dict[str, Any]] = {}
    for idx, t in enumerate(traces):
        if not isinstance(t, dict):
            continue
        spans = [s for s in (t.get("spans") or []) if isinstance(s, dict)]
        if idx < 10:
            items.append({
                "traceId": t.get("traceId"),
                "service": t.get("service"),
                "spanCount": t.get("spanCount"),
                "durationMs": t.get("durationMs"),
                "hasError": t.get("hasError"),
                "spans": [
                    {
                        "spanId": s.get("spanId"),
                        "parentSpanId": s.get("parentSpanId"),
                        "service": s.get("service"),
                        "spanName": s.get("spanName"),
                        "durationMs": s.get("durationMs"),
                        "selfTimeMs": s.get("selfTimeMs"),
                        "errorType": s.get("errorType"),
                        "startOffsetMs": s.get("startOffsetMs"),
                    }
                    for s in spans[:20]
                ],
            })
        for s in spans:
            svc = s.get("service")
            if not svc:
                continue
            acc = by_service.setdefault(svc, {
                "service": svc, "spanCount": 0,
                "totalDurationMs": 0.0, "totalSelfTimeMs": 0.0,
                "selfRatio": None, "errorTypes": {},
            })
            acc["spanCount"] += 1
            dur = s.get("durationMs")
            if isinstance(dur, (int, float)):
                acc["totalDurationMs"] += dur
            self_ms = s.get("selfTimeMs")
            if isinstance(self_ms, (int, float)):
                acc["totalSelfTimeMs"] += self_ms
            et = s.get("errorType")
            if isinstance(et, str) and et.strip():
                acc["errorTypes"][et.strip()] = acc["errorTypes"].get(et.strip(), 0) + 1
    for acc in by_service.values():
        total = acc["totalDurationMs"]
        if total > 0:
            acc["selfRatio"] = round(acc["totalSelfTimeMs"] / total, 4)
        acc["totalDurationMs"] = round(acc["totalDurationMs"], 1)
        acc["totalSelfTimeMs"] = round(acc["totalSelfTimeMs"], 1)
    out: dict[str, Any] = {
        "tool": data.get("tool"),
        "source": data.get("source"),
        "mock": data.get("mock"),
        "traceCount": len(traces),
        "traces": items,
        "byService": sorted(by_service.values(),
                            key=lambda x: -(x.get("totalSelfTimeMs") or 0)),
    }
    if data.get("error"):
        out["error"] = data["error"]
    return out


def _summarize_deployments(data: dict[str, Any]) -> dict[str, Any]:
    deployments = data.get("deployments") or []
    items = []
    for d in deployments[:10]:
        if not isinstance(d, dict):
            continue
        items.append({
            "service": d.get("service"),
            "version": d.get("version"),
            "changedAt": d.get("changedAt"),
            "summary": str(d.get("summary") or "")[:300],
        })
    out: dict[str, Any] = {
        "tool": data.get("tool"),
        "source": data.get("source"),
        "mock": data.get("mock"),
        "deploymentCount": len(deployments),
        "deployments": items,
    }
    if data.get("error"):
        out["error"] = data["error"]
    return out


@tool(
    "get_service_state",
    "查询服务状态（健康、重启次数、CPU/内存，以及事故窗口 CPU 峰值、跨服务相对基线、"
    "容器内存与 tmpfs/shmem 峰值）；service=rabbitmq 时返回中间件只读状态"
    "（容器状态、应用是否运行、版本、队列 messages_ready/unacknowledged/consumers；"
    "应用停止时队列标 notObtained 与原因，不伪造数值）；service=host 时返回宿主只读快照"
    "（load1/load5/load15、整机 cpuPercent、cpuCores、memTotalMb/memAvailableMb、"
    "swapTotalMb/swapUsedMb；SSH/解析失败标 notObtained 与原因）。经 Java 工具网关获取；"
    "数据源未接入时返回 mock=true 的占位结构。",
    _optional_params(service="服务名"),
)
def get_service_state(service: str = "") -> str:
    payload = {"service": service or None}
    return _call_gateway("get_service_state", payload, summarize=_summarize_service_states)


@tool(
    "get_trace",
    "按 traceId 或服务查询调用链条目（span 数、耗时、是否含错误），"
    "并返回逐 span 明细（spanId/parentSpanId/service/spanName/durationMs/selfTimeMs/"
    "errorType/startOffsetMs）与按服务聚合 byService（spanCount、totalDurationMs、"
    "totalSelfTimeMs、selfRatio、errorTypes）。经 Java 工具网关获取；"
    "优先按当前事故样本查询真实调用链。",
    _optional_params(traceId="trace 标识，可留空", service="服务名，可留空",
                     start="开始时间 ISO；建议留空，由后端按事故时间窗注入",
                     end="结束时间 ISO；建议留空，由后端按事故时间窗注入"),
)
def get_trace(traceId: str = "", service: str = "", start: str = "", end: str = "") -> str:
    payload = {"traceId": traceId or None, "service": service or None,
               "start": start or None, "end": end or None}
    return _call_gateway("get_trace", payload, summarize=_summarize_traces)


@tool(
    "get_deploy_history",
    "查询服务最近的部署/配置变更。经 Java 工具网关获取；未接入真实源时返回 mock=true 的占位结构。",
    _optional_params(service="服务名"),
)
def get_deploy_history(service: str = "") -> str:
    payload = {"service": service or None}
    return _call_gateway("get_deploy_history", payload, summarize=_summarize_deployments)


def _summarize_alerts(data: dict[str, Any]) -> dict[str, Any]:
    alerts = data.get("alerts") or []
    items = []
    for a in alerts[:10]:
        if not isinstance(a, dict):
            continue
        items.append({
            "fingerprint": a.get("fingerprint"),
            "alertName": a.get("alertName"),
            "service": a.get("service"),
            "severity": a.get("severity"),
            "status": a.get("status"),
            "startsAt": a.get("startsAt"),
            "endsAt": a.get("endsAt"),
            "rule": a.get("rule"),
            "metric": a.get("metric"),
            "value": a.get("value"),
            "threshold": a.get("threshold"),
            "scale": a.get("scale"),
            "summary": str(a.get("summary") or "")[:300],
            "labels": a.get("labels") or {},
        })
    out: dict[str, Any] = {
        "tool": data.get("tool"),
        "source": data.get("source"),
        "mock": data.get("mock"),
        "alertCount": len(alerts),
        "alerts": items,
    }
    if data.get("error"):
        out["error"] = data["error"]
    return out


def _summarize_topology(data: dict[str, Any]) -> dict[str, Any]:
    topo = data.get("topology") if isinstance(data.get("topology"), dict) else {}
    nodes = topo.get("nodes") or []
    edges = topo.get("edges") or []
    out: dict[str, Any] = {
        "tool": data.get("tool"),
        "source": data.get("source"),
        "mock": data.get("mock"),
        "nodeCount": len(nodes),
        "edgeCount": len(edges),
        "nodes": [
            {"service": n.get("service"), "kind": n.get("kind")}
            for n in nodes[:10] if isinstance(n, dict)
        ],
        "edges": [
            {"from": e.get("from"), "to": e.get("to"), "kind": e.get("kind")}
            for e in edges[:10] if isinstance(e, dict)
        ],
    }
    if data.get("error"):
        out["error"] = data["error"]
    return out


@tool(
    "query_alerts",
    "查询当前活动告警与告警规则（指纹、告警名、服务、级别、状态）。"
    "经 Java 工具网关获取；未接入真实告警源时返回 mock=true 的占位告警。",
    _optional_params(service="服务名，可留空"),
)
def query_alerts(service: str = "") -> str:
    payload = {"service": service or None}
    return _call_gateway("query_alerts", payload, summarize=_summarize_alerts)


_SUBMIT_CONCLUSION_SCHEMA = {
    "type": "object",
    "properties": {
        "verdict": {"type": "string", "enum": ["likely", "possible", "unlikely", "abstain"],
                    "description": "结论强度"},
        "confidence": {"type": "string", "enum": ["strong", "moderate", "weak"],
                       "description": "置信度"},
        "root_cause_service": {"type": ["string", "null"], "description": "根因服务名或 null"},
        "fault_type": {"type": ["string", "null"],
                       "enum": ["cpu", "memory", "network", "mq", "slow_sql", "disk",
                                "exception", None],
                       "description": "故障类型或 null"},
        "evidence": {
            "type": "array",
            "items": {
                "type": "object",
                "properties": {
                    "source": {"type": "string"},
                    "locator": {"type": "string"},
                    "observation": {"type": "string"},
                    "supports": {"type": "string"},
                },
                "required": ["source", "locator", "observation"],
            },
        },
        "ruled_out": {
            "type": "array",
            "items": {
                "type": "object",
                "properties": {"item": {"type": "string"}, "basis": {"type": "string"}},
            },
        },
        "not_obtained": {"type": "array", "items": {"type": "string"}},
        "propagation_path": {
            "type": "array",
            "description": "故障传播链（原因→症状方向），"
                           "如 [{\"from\":\"rabbitmq\",\"to\":\"order-service\"}]；不确定可留空",
            "items": {
                "type": "object",
                "properties": {
                    "from": {"type": "string", "description": "传播源（原因）"},
                    "to": {"type": "string", "description": "被影响方（症状）"},
                },
                "required": ["from", "to"],
            },
        },
        "explanation": {"type": "string", "description": "推理说明"},
        "next_steps": {"type": "array", "items": {"type": "string"}},
    },
    "required": ["verdict", "confidence", "explanation"],
}


@tool(
    "submit_conclusion",
    "提交最终诊断结论（终端工具）。调用后本轮工具循环结束；参数必须符合输出契约。",
    _SUBMIT_CONCLUSION_SCHEMA,
)
def submit_conclusion(**kwargs: Any) -> str:
    # 正常路径由 loop 拦截并校验；保留可执行实现以便注册表自检。
    return json.dumps({"submitted": True, "tool": "submit_conclusion"}, ensure_ascii=False)


@tool(
    "get_topology",
    "查询外部拓扑/服务目录（节点与依赖边），用于与受管拓扑做差异确认。"
    "经 Java 工具网关获取；未接入真实拓扑源时返回 mock=true 的空拓扑。",
    _optional_params(service="服务名，可留空"),
)
def get_topology(service: str = "") -> str:
    payload = {"service": service or None}
    return _call_gateway("get_topology", payload, summarize=_summarize_topology)
