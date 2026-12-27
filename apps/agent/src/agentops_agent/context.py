"""上下文构建：事故 + 告警 + 工具观察 → 模型 messages；脱敏与标签隔离。"""
from __future__ import annotations

from dataclasses import dataclass
from datetime import datetime, timedelta
from typing import Any

# 与旧 Agent context_builder.py 一致的泄漏词表（命中即拒绝发起模型调用）
LEAK_WORDS = (
    "label.json",
    "root_cause_type",  # 实验标签字段（root_cause_service 是输出契约字段名，不算标签）
    "限流",
    "NanoCpus",
    "cpu_inject",
    "recover.sh",
    "EXP-2026",
    "0.70 核",
    "注入故障",
    "cpu_product-service",
    "intensity=",
    "fault=",
    "target=",
    # 运维动作泄漏（2026-12-26 阶段 A 发现）：动作行与中间件运维命令会把根因服务名带进上下文
    "docker exec",
    "rabbitmqctl",
    "执行:",
)

INJECTION_LINE_MARKERS = ("注入故障", "注入 ", "intensity=", "fault=", "target=", "cpu_inject")

MAX_CONTEXT_CHARS = 12000

# 与 Java 工具网关 agent.timeWindow.* 同一组默认值
DEFAULT_PRE_MARGIN_SECONDS = 60
DEFAULT_POST_MARGIN_SECONDS = 60
DEFAULT_MAX_WINDOW_SECONDS = 600

SYSTEM_PROMPT = (
    "你是一个智能运维诊断助手。你只能通过调用提供的工具获取观测数据，然后基于观测给出根因判断。"
    "不要猜测未观测到的事实；无法确定的项写入 not_obtained。\n"
    "区分「查询为空」与「未获取」：查询成功但没有匹配记录"
    "（如 matchCount=0、seriesCount=0）是正常空结果，"
    "只说明该数据源里没有对应数据；"
    "数据源缺失、查询失败或被标为 notObtained（含中间件队列快照 notObtained）"
    "才写入 not_obtained 并说明原因。"
    "不得把未获取当作正常或排除依据，也不得把正常空结果写成 not_obtained。\n"
    "诊断流程（SOP）：\n"
    "1. 先看事故与告警，确认告警服务、指标、阈值与异常症状（延迟/错误/资源）。\n"
    "2. 检查异常服务及其拓扑邻居的服务状态与部署历史，排除资源瓶颈与近期变更。\n"
    "资源判据（必须遵守）：判断 cpu 时，主判据是 get_service_state 返回的容器级 CPU 证据"
    "（containerCpuSaturationPeakPercent 窗口峰值用量/配额、containerCpuUsagePeakCores、"
    "containerCpuQuotaCores、containerCpuThrottledRatioPercent CFS 节流周期占比，以及跨服务相对基线"
    "containerCpuPeerMedianPeakCores / containerCpuRelativeRatio）；"
    "JVM 的 process_cpu_usage（cpuPercent / cpuWindowPeakPercent / cpuPeerMedianPeakPercent"
    " / cpuRelativeRatio）只作辅助参考，不得作为确认或排除 cpu 的主判据，"
    "不得仅因绝对 CPU 使用率低于 0.85 或查询当刻状态正常就排除 cpu；"
    "也可用 query_metrics 查询 process_container_cpu_usage_seconds、"
    "process_container_cpu_quota_cores、process_container_cpu_throttled_periods；"
    "判断 memory 时，必须检查容器内存与 tmpfs/shmem 峰值"
    "（containerMemoryPeakMb / containerShmemPeakMb / containerMemoryLimitMb），"
    "不得仅因 JVM 堆或 GC 正常就排除 memory；"
    "上述字段缺失或为 null 时必须写入 not_obtained，不得当作资源正常的排除依据。\n"
    "排查 MQ / 异步链路时，调用 get_service_state(service=\"rabbitmq\") "
    "查看 RabbitMQ 中间件只读状态"
    "（appRunning、version、队列 messages_ready / unacknowledged / consumers）；"
    "应用停止时队列快照会标 notObtained（reason=app_stopped），不能当作队列为空或正常。"
    "根因可以是中间件 rabbitmq，不要只局限在业务服务。\n"
    "判断 CPU 争抢或宿主负载时，调用 get_service_state(service=\"host\") 查看宿主只读快照"
    "（load1/load5/load15、cpuPercent 整机 CPU%、cpuCores、memAvailableMb、swapUsedMb）；"
    "宿主项 notObtained 时写入 not_obtained，不得当作负载正常。\n"
    "3. 用指标、日志、调用链验证假设，并与上下游服务对照；把排除项写入 ruled_out。\n"
    "调用链可调用 get_trace 查看逐 span 明细（durationMs/selfTimeMs/errorType/startOffsetMs）"
    "与按服务聚合 byService（selfRatio）；用它区分根因服务自耗时高（计算耗时）"
    "与上游服务主要是等待下游（自耗时占比低）。\n"
    "4. 证据足够或到达轮次/预算边界时立即停止取证并提交结论；证据不足就如实给 abstain，"
    "不要把猜测写成 likely。\n"
    "轮次预算：工具调用轮次有上限，必须至少预留 1 轮用于提交结论；"
    "连续 3 轮工具返回空或错误会收到软提醒，"
    "连续 5 轮会收到硬提醒并被强制提交。\n"
    "提交方式：优先调用 submit_conclusion 工具提交结构化结论；"
    "也可以不再调用工具，直接输出 JSON 结论。"
    "两种方式都必须符合输出契约。\n"
    "工作方式：先调用工具取证；一旦证据足够判断，就不要再调用任何工具，直接输出 JSON 结论。\n"
    "传播链：propagation_path 表示故障传播方向（原因→症状），"
    "例如 rabbitmq 停止导致 order-service 发布失败写 "
    "{\"from\":\"rabbitmq\",\"to\":\"order-service\"}；"
    "它与调用方向（调用方→被调用方）不同，不要写反，无法确定时留空数组。\n"
    "输出契约（MUST 是合法 JSON，且只输出 JSON、不要用代码块包裹）：\n"
    "{\n"
    "  \"verdict\": \"likely\" | \"possible\" | \"unlikely\" | \"abstain\",\n"
    "  \"confidence\": \"strong\" | \"moderate\" | \"weak\",\n"
    "  \"root_cause_service\": \"服务名或 null\",\n"
    "  \"fault_type\": \"cpu\" | \"memory\" | \"network\" | \"mq\" | "
    "\"slow_sql\" | \"disk\" | \"exception\" | null,\n"
    "  \"evidence\": [{\"source\": \"...\", \"locator\": \"...\", \"observation\": \"...\"}],\n"
    "  \"ruled_out\": [{\"item\": \"...\", \"basis\": \"...\"}],\n"
    "  \"not_obtained\": [\"...\"],\n"
    "  \"propagation_path\": [{\"from\": \"原因服务\", \"to\": \"症状服务\"}],\n"
    "  \"explanation\": \"推理说明\",\n"
    "  \"next_steps\": [\"处置建议\"]\n"
    "}\n"
    "证据不足以定论时 verdict 取 abstain，不要把猜测写成 likely。"
)


@dataclass(frozen=True)
class EffectiveWindow:
    """事故生效时间窗（与 Java 工具网关 resolveTimeWindow 同口径）。"""
    start: datetime
    end: datetime
    requested_end: datetime
    clamped: bool
    clamp_reason: str | None


def parse_time(value: Any) -> datetime | None:
    """解析事故时间（ISO-8601，本地时间或带偏移）；缺失或非法返回 None。"""
    if value is None:
        return None
    text = str(value).strip()
    if not text:
        return None
    if text.endswith(("Z", "z")):
        text = text[:-1] + "+00:00"
    try:
        parsed = datetime.fromisoformat(text)
    except ValueError:
        return None
    if parsed.tzinfo is not None:
        parsed = parsed.astimezone().replace(tzinfo=None)
    return parsed


def resolve_effective_window(
        incident: dict[str, Any], now: datetime,
        pre_margin_seconds: int = DEFAULT_PRE_MARGIN_SECONDS,
        post_margin_seconds: int = DEFAULT_POST_MARGIN_SECONDS,
        max_window_seconds: int = DEFAULT_MAX_WINDOW_SECONDS) -> EffectiveWindow | None:
    """计算事故生效时间窗；缺少有效开始时间返回 None。

    公式与 Java 工具网关一致：
    start = started_at - pre，anchor_end = resolved_at ?? now，
    end = min(anchor_end, started_at + maxWindow) + post。
    """
    started_at = parse_time(incident.get("started_at"))
    if started_at is None:
        return None
    resolved_at = parse_time(incident.get("resolved_at"))
    anchor_end = resolved_at or now
    start = started_at - timedelta(seconds=pre_margin_seconds)
    requested_end = anchor_end + timedelta(seconds=post_margin_seconds)
    max_end = started_at + timedelta(seconds=max_window_seconds)
    clamped = anchor_end > max_end
    end = max_end + timedelta(seconds=post_margin_seconds) if clamped else requested_end
    return EffectiveWindow(start=start, end=end, requested_end=requested_end,
                           clamped=clamped,
                           clamp_reason="max_window" if clamped else None)


def _format_time(value: datetime) -> str:
    return value.strftime("%Y-%m-%d %H:%M:%S")


def _format_offset(now: datetime) -> str:
    offset = now.astimezone().utcoffset()
    if offset is None:
        return ""
    total_minutes = int(offset.total_seconds() // 60)
    sign = "+" if total_minutes >= 0 else "-"
    hours, minutes = divmod(abs(total_minutes), 60)
    return f"UTC{sign}{hours:02d}:{minutes:02d}"


def render_time_context(
        incident: dict[str, Any], now: datetime | None = None, *,
        pre_margin_seconds: int = DEFAULT_PRE_MARGIN_SECONDS,
        post_margin_seconds: int = DEFAULT_POST_MARGIN_SECONDS,
        max_window_seconds: int = DEFAULT_MAX_WINDOW_SECONDS) -> str:
    """渲染服务端当前时间、事故生效时间窗与时间参数约定（写入系统提示词）。"""
    now = now or datetime.now()
    offset_label = _format_offset(now)
    now_label = _format_time(now) + (f"（{offset_label}）" if offset_label else "")
    lines = [
        "时间上下文（由服务端注入，权威；不要自行猜测或推算时间）：",
        "- 当前时间（服务端本地）：" + now_label,
    ]
    window = resolve_effective_window(
        incident, now, pre_margin_seconds, post_margin_seconds, max_window_seconds)
    if window is None:
        lines.append("- 事故开始时间：未提供或格式非法")
        lines.append("- 事故生效时间窗：不可用（事故缺少有效开始时间；后端将使用默认时间窗）")
    else:
        started_at = parse_time(incident.get("started_at"))
        resolved_at = parse_time(incident.get("resolved_at"))
        lines.append("- 事故开始时间：" + _format_time(started_at))
        if resolved_at is not None:
            lines.append("- 事故结束时间：" + _format_time(resolved_at) + "（已解决）")
        else:
            lines.append("- 事故结束时间：未结束（以当前时间为结束锚点）")
        lines.append("- 事故生效时间窗："
                     + _format_time(window.start) + " ~ " + _format_time(window.end))
        requested_line = ("- 请求时间窗（requestedWindow）："
                          + _format_time(window.start) + " ~ "
                          + _format_time(window.requested_end))
        if window.clamped:
            requested_line += "（请求窗口未截断；因 max_window 截断后生效窗口见上）"
        lines.append(requested_line)
        if window.clamped:
            lines.append(
                "- 时间窗说明：结束锚点晚于「开始时间 + " + str(max_window_seconds)
                + " 秒」，生效结束时间已按 max_window 截断为「开始时间 + "
                + str(max_window_seconds) + " 秒 + " + str(post_margin_seconds) + " 秒」。")
        else:
            lines.append(
                "- 时间窗口径：开始 = 事故开始时间 - " + str(pre_margin_seconds)
                + " 秒；结束 = 结束锚点 + " + str(post_margin_seconds)
                + " 秒；结束锚点晚于「开始时间 + " + str(max_window_seconds)
                + " 秒」时按 max_window 截断。")
    lines.append(
        "- 时间参数约定：调用 query_metrics、query_logs、get_trace 时不要传 start/end（留空），"
        "后端会自动按事故生效时间窗注入；query_alerts 也无需传时间，后端同样按事故时间窗查询。"
        "不要自行猜测当前时间或事故日期；只有需要查看该时间窗之外时段时才显式传 start/end，"
        "且不得晚于当前时间 60 秒以上；显式传 start/end 时必须在参数或结论中说明理由。")
    return "\n".join(lines)


def page_incident(incident: dict[str, Any]) -> str:
    """把事故字段渲染成一段中文说明（只取事故自身字段，不含任何评测标签）。"""
    lines = ["事故信息："]
    for key, label in (
        ("title", "标题"),
        ("service_name", "影响服务"),
        ("severity", "严重级别"),
        ("started_at", "开始时间"),
        ("status", "状态"),
    ):
        value = incident.get(key)
        if value:
            lines.append("  - " + label + "：" + str(value))
    return "\n".join(lines)


def _alert_text(value: Any) -> str:
    return "未知" if value is None or value == "" else str(value)


def render_alerts(alerts: list[dict[str, Any]]) -> str:
    """按结构化告警字段渲染；缺失字段标注「未知」，不读取顶层扁平键。"""
    if not alerts:
        return "原始告警：无"
    lines = ["原始告警（" + str(len(alerts)) + " 条）："]
    for a in alerts:
        parts = [
            "alert_name=" + _alert_text(a.get("alert_name")),
            "service=" + _alert_text(a.get("service")),
        ]
        for field in ("severity", "status", "metric", "value", "threshold", "scale",
                      "starts_at", "ends_at", "summary"):
            parts.append(field + "=" + _alert_text(a.get(field)))
        labels = a.get("labels")
        if isinstance(labels, dict) and labels:
            rendered = ",".join(
                f"{k}={v}" for k, v in sorted(labels.items())
                if k is not None and v is not None
            )
            if rendered:
                parts.append("labels=" + rendered)
        lines.append("  - " + " ".join(parts))
    return "\n".join(lines)


def render_round_budget(max_rounds: int) -> str:
    """轮次预算说明（写入系统提示词，与 loop 的 max_rounds 同口径）。"""
    total = max(1, int(max_rounds))
    tool_rounds = max(0, total - 1)
    return ("- 本次诊断轮次预算：最多 " + str(total) + " 轮模型调用，其中最后一轮为强制提交轮；"
            "工具调用轮次最多 " + str(tool_rounds) + " 轮，请至少预留 1 轮用于提交结论。")


def build_messages(
        incident: dict[str, Any],
        alerts: list[dict[str, Any]] | None = None, *,
        now: datetime | None = None,
        pre_margin_seconds: int = DEFAULT_PRE_MARGIN_SECONDS,
        post_margin_seconds: int = DEFAULT_POST_MARGIN_SECONDS,
        max_window_seconds: int = DEFAULT_MAX_WINDOW_SECONDS,
        max_rounds: int = 8) -> list[dict[str, Any]]:
    """拼出初始 messages：system 提示（含服务端时间上下文）+ 用户上下文。"""
    time_context = render_time_context(
        incident, now, pre_margin_seconds=pre_margin_seconds,
        post_margin_seconds=post_margin_seconds, max_window_seconds=max_window_seconds)
    user = page_incident(incident) + "\n" + render_alerts(alerts or [])
    user += ("\n请调用工具获取观测数据；证据足够后调用 submit_conclusion "
             "或直接输出 JSON 结论（不要再调用工具）。")
    system = SYSTEM_PROMPT + "\n\n" + time_context + "\n\n" + render_round_budget(max_rounds)
    return [
        {"role": "system", "content": system},
        {"role": "user", "content": user},
    ]


def append_observation(
        messages: list[dict[str, Any]], tool_name: str,
        observation: str) -> list[dict[str, Any]]:
    """新增一步观察（用于把已有观察回灌上下文）。"""
    out = list(messages)
    out.append({"role": "assistant", "content": "调用工具 " + tool_name})
    out.append({"role": "user", "content": "工具 " + tool_name + " 的观察：\n" + observation})
    return out


def redact_experiment_log(text: str) -> str:
    """丢弃带注入/恢复关键词的实验日志行（与旧 Agent 的脱敏口径一致）。"""
    kept = []
    for line in text.splitlines():
        if any(marker in line for marker in INJECTION_LINE_MARKERS):
            continue
        kept.append(line)
    return "\n".join(kept)


def truncate_context(text: str, limit: int = MAX_CONTEXT_CHARS) -> str:
    if len(text) <= limit:
        return text
    half = limit // 2
    return text[:half] + "\n...[中间省略 " + str(len(text) - limit) + " 字符]...\n" + text[-half:]


def external_context_text(messages: list[dict[str, Any]]) -> str:
    """抽出「外部上下文」文本：排除我们自己的 system 提示词。

    标签隔离检查的对象是喂给模型的观测数据（事故/告警/工具观察），
    不是我们写的提示词——提示词本身要描述输出契约的字段名。
    """
    parts = [str(m.get("content") or "") for m in messages if m.get("role") != "system"]
    return "\n".join(parts)


def check_no_leak(text: str) -> list[str]:
    """返回命中的泄漏词列表；空列表表示通过。"""
    hits = []
    lowered = text.lower()
    for word in LEAK_WORDS:
        if word.lower() in lowered:
            hits.append(word)
    return hits
