"""上下文构建：事故 + 告警 + 工具观察 → 模型 messages；脱敏与标签隔离。"""
from __future__ import annotations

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
)

INJECTION_LINE_MARKERS = ("注入故障", "注入 ", "intensity=", "fault=", "target=", "cpu_inject")

MAX_CONTEXT_CHARS = 12000

SYSTEM_PROMPT = (
    "你是一个智能运维诊断助手。你只能通过调用提供的工具获取观测数据，然后基于观测给出根因判断。"
    "不要猜测未观测到的事实；无法确定的项写入 not_obtained。\n"
    "工作方式：先调用工具取证；一旦证据足够判断，就不要再调用任何工具，直接输出 JSON 结论。\n"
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
    "  \"explanation\": \"推理说明\",\n"
    "  \"next_steps\": [\"处置建议\"]\n"
    "}\n"
    "证据不足以定论时 verdict 取 abstain，不要把猜测写成 likely。"
)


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


def build_messages(
        incident: dict[str, Any],
        alerts: list[dict[str, Any]] | None = None) -> list[dict[str, Any]]:
    """拼出初始 messages：system 提示 + 用户上下文。"""
    user = page_incident(incident) + "\n" + render_alerts(alerts or [])
    user += "\n请调用工具获取观测数据；证据足够后直接输出 JSON 结论（不要再调用工具）。"
    return [
        {"role": "system", "content": SYSTEM_PROMPT},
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
