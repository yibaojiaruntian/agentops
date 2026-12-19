#!/usr/bin/env python3
"""生成种子数据 SQL（幂等，可重复执行）。

数据来源全部是真实历史产物，不含任何构造的假数据：

- report_run_1.json       真实诊断报告（deepseek-chat，2026-12-16 13:21 事故窗口）
- summary.json            该次评测的汇总（模型、费用、轮次一致性）
- alerts_97.json          真实告警簇（4 条 p95_ms 告警）
- steps_reconstructed.json 由报告还原的调查步骤（origin=reconstructed）

用法：
    python generate_seed_sql.py            # 直接写出 seed.sql（UTF-8 无 BOM）
    mysql ... --execute="source seed.sql"

注意：不要用 PowerShell 的 `Get-Content ... | mysql` 导入，Windows PowerShell 5.1 的
$OutputEncoding 默认是 ASCII，中文会被替换成 `?`。
"""

from __future__ import annotations

import json
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
OUT_PATH = HERE / "seed.sql"

# 事故与告警使用固定 ID，便于幂等重放
INCIDENT_IDS = {
    "gateway-service": 9001,
    "product-service": 9002,
    "payment-service": 9003,
    "order-service": 9004,
}
ALERT_IDS = [9101, 9102, 9103, 9104]
REPORT_ID = 9201
STEP_ID_BASE = 9300
EVIDENCE_ID_BASE = 9400

EVENT_WINDOW = "2026-12-16 13:21:17"

TITLES = {
    "gateway-service": "网关 p95 延迟超阈值（2026-12-16 真实告警簇）",
    "product-service": "商品服务 p95 延迟超阈值（2026-12-16 真实告警簇）",
    "payment-service": "支付服务 p95 延迟超阈值（2026-12-16 真实告警簇）",
    "order-service": "订单服务 p95 延迟超阈值（2026-12-16 真实告警簇）",
}

# 严重级别：真实告警负载里没有 severity 字段，系统自身的默认值就是 medium
# （见 AlertPayloadParser.firstNonBlank(..., "medium") 与 AlertService.parseSeverity），
# 因此种子与系统默认行为保持一致，不额外抬高任何一条。
SEVERITY = {
    "gateway-service": "medium",
    "product-service": "medium",
    "payment-service": "medium",
    "order-service": "medium",
}

# 报告与步骤挂在根因服务的事故上（product-service）
ROOT_SERVICE = "product-service"

# 处置建议：真实诊断产物 run_1.json 只含 verdict / confidence / root_cause_service /
# fault_type / evidence / ruled_out / not_obtained / explanation 八个字段，并没有 next_steps。
# 这里一律取产物原值（缺失即为 NULL），不手工补写——手工补写会让种子里的
# 「真实诊断」报告包含真实产物里没有的内容，违反诚实性约束。


def sql_str(value):
    """转义为 MySQL 字符串字面量。"""
    if value is None:
        return "NULL"
    escaped = (
        value.replace("\\", "\\\\")
        .replace("'", "\\'")
        .replace("\n", "\\n")
        .replace("\r", "")
    )
    return "'" + escaped + "'"


def sql_json(value):
    return sql_str(json.dumps(value, ensure_ascii=False))


def load(name):
    return json.loads((HERE / name).read_text(encoding="utf-8"))


def evidence_type(source):
    """按来源文件推断证据类型（规格 6.6 的 metric/log/command/trace/event）。"""
    lowered = source.lower()
    if "trace" in lowered:
        return "trace"
    if "log" in lowered:
        return "log"
    if "metric" in lowered or "docker_stats" in lowered:
        return "metric"
    return "event"


def main():
    report = load("report_run_1.json")
    summary = load("summary.json")
    alerts_doc = load("alerts_97.json")
    steps_doc = load("steps_reconstructed.json")

    alerts = alerts_doc["alerts"]
    steps = steps_doc["steps"]
    evidence = report.get("evidence", [])

    out = []
    out.append("-- AgentOps M2.5 种子数据（真实历史诊断产物，幂等可重放）")
    out.append("-- 生成方式：python infra/db/seed/generate_seed_sql.py > infra/db/seed/seed.sql")
    out.append("-- 报告来源：2026-12-16 13:21 事故窗口，deepseek-chat，费用 0.032433 元")
    out.append("")
    out.append("USE agentops;")
    out.append("SET FOREIGN_KEY_CHECKS = 0;")
    out.append("")

    out.append("-- 清理上一次导入的种子数据")
    out.append("DELETE FROM evidence WHERE id BETWEEN {0} AND {1};".format(
        EVIDENCE_ID_BASE + 1, EVIDENCE_ID_BASE + 500))
    out.append("DELETE FROM diagnosis_step WHERE id BETWEEN {0} AND {1};".format(
        STEP_ID_BASE + 1, STEP_ID_BASE + 500))
    out.append("DELETE FROM diagnosis_report WHERE id = {0};".format(REPORT_ID))
    out.append("DELETE FROM alert WHERE id BETWEEN {0} AND {1};".format(
        ALERT_IDS[0], ALERT_IDS[-1]))
    out.append("DELETE FROM incident WHERE id BETWEEN {0} AND {1};".format(
        min(INCIDENT_IDS.values()), max(INCIDENT_IDS.values())))
    out.append("")

    out.append("-- 事故：同簇 4 条 p95 告警各成一条事故（不同服务，不同指纹）")
    for alert in alerts:
        service = alert["service"]
        inc_id = INCIDENT_IDS[service]
        fingerprint = "webhook|http_p95|{0}".format(service)
        summary_text = None
        root_cause = None
        next_steps = None
        status = "NEW"
        if service == ROOT_SERVICE:
            summary_text = report.get("explanation")
            root_cause = "{0} / {1}".format(
                report.get("root_cause_service"), report.get("fault_type"))
            next_steps = report.get("next_steps")
            status = "COMPLETED"
        # 事故开始时间取该条告警自己的 receivedAt（与系统 createOrReuse(startedAt=startsAt) 一致）
        started = alert["receivedAt"].replace("T", " ")
        out.append(
            "INSERT INTO incident (id, title, severity, urgency, priority, service_name, status, source,"
            " fingerprint, summary, root_cause, next_steps, runbook_link, started_at, resolved_at,"
            " review_status, review_note, reviewer, reviewed_at, created_at, updated_at) VALUES ("
            "{0}, {1}, {2}, {3}, {4}, {5}, {6}, {7}, {8}, {9}, {10}, {11}, NULL, {12}, "
            "{13}, 'pending', NULL, NULL, NULL, {12}, {12});".format(
                inc_id,
                sql_str(TITLES[service]),
                sql_str(SEVERITY[service]),
                sql_str(None),
                sql_str(None),
                sql_str(service),
                sql_str(status),
                sql_str("webhook"),
                sql_str(fingerprint),
                sql_str(summary_text),
                sql_str(root_cause),
                sql_str(next_steps),
                sql_str(started),
                sql_str(started if status == "COMPLETED" else None),
            )
        )
    out.append("")

    out.append("-- 原始告警：4 条真实 p95_ms 告警")
    for idx, alert in enumerate(alerts):
        service = alert["service"]
        alert_id = ALERT_IDS[idx]
        payload = {
            "ruleName": alert["ruleName"],
            "metric": alert["metric"],
            "value": alert["value"],
            "threshold": alert["threshold"],
            "consecutiveHits": alert["consecutiveHits"],
            "service": service,
        }
        received = alert["receivedAt"].replace("T", " ")
        out.append(
            "INSERT INTO alert (id, incident_id, source, alert_name, raw_payload, status,"
            " received_at, resolved_at, fingerprint) VALUES ("
            "{0}, {1}, {2}, {3}, {4}, {5}, {6}, {7}, {8});".format(
                alert_id,
                INCIDENT_IDS[service],
                sql_str("webhook"),
                sql_str(alert["ruleName"]),
                sql_json(payload),
                sql_str("resolved"),
                sql_str(received),
                sql_str(received),
                sql_str("webhook|http_p95|{0}".format(service)),
            )
        )
    out.append("")

    incident_id = INCIDENT_IDS[ROOT_SERVICE]
    evidence_items = [
        {
            "evidenceType": evidence_type(item.get("source", "")),
            "source": item.get("source", ""),
            "locator": item.get("locator", ""),
            "observation": item.get("observation", ""),
            "supports": "support",
        }
        for item in evidence
    ]
    ruled_out = [
        {"item": item.get("item", ""), "basis": item.get("basis", "")}
        for item in report.get("ruled_out", [])
    ]
    not_obtained = list(report.get("not_obtained", []))

    source_note = "来自 {0} 的真实诊断（deepseek-chat，费用 {1:.6f} 元，三轮结论一致）".format(
        EVENT_WINDOW, float(summary.get("total_cost_yuan", 0.0)))

    out.append("-- 诊断报告：真实历史产物（method=agent，model=deepseek-chat）")
    out.append(
        "INSERT INTO diagnosis_report (id, incident_id, method, verdict, confidence,"
        " root_cause_service, fault_type, evidence_json, ruled_out_json, not_obtained_json,"
        " explanation, next_steps, model, cost, duration_ms, source_note, created_at) VALUES ("
        "{0}, {1}, {2}, {3}, {4}, {5}, {6}, {7}, {8}, {9}, {10}, {11}, {12}, {13}, NULL, {14}, {15});".format(
            REPORT_ID, incident_id,
            sql_str("agent"),
            sql_str(report.get("verdict")),
            sql_str(report.get("confidence")),
            sql_str(report.get("root_cause_service")),
            sql_str(report.get("fault_type")),
            sql_json(evidence_items),
            sql_json(ruled_out),
            sql_json(not_obtained),
            sql_str(report.get("explanation")),
            sql_str(report.get("next_steps")),
            sql_str(summary.get("model_used")),
            "{0:.6f}".format(float(summary.get("total_cost_yuan", 0.0))),
            sql_str(source_note),
            sql_str(EVENT_WINDOW),
        )
    )
    out.append("")

    out.append("-- 证据条目：报告中的 8 条支持性证据")
    for idx, item in enumerate(evidence_items):
        out.append(
            "INSERT INTO evidence (id, incident_id, report_id, evidence_type, source, locator,"
            " observation, supports, created_at) VALUES ("
            "{0}, {1}, {2}, {3}, {4}, {5}, {6}, {7}, {8});".format(
                EVIDENCE_ID_BASE + 1 + idx, incident_id, REPORT_ID,
                sql_str(item["evidenceType"]),
                sql_str(item["source"]),
                sql_str(item["locator"]),
                sql_str(item["observation"]),
                sql_str(item["supports"]),
                sql_str(EVENT_WINDOW),
            )
        )
    out.append("")

    out.append("-- 调查步骤：由报告还原（origin=reconstructed，非原始工具调用日志）")
    for idx, step in enumerate(steps):
        out.append(
            "INSERT INTO diagnosis_step (id, incident_id, report_id, task_id, round, title, tool,"
            " summary, evidence_refs, origin, created_at) VALUES ("
            "{0}, {1}, {2}, NULL, {3}, {4}, {5}, {6}, {7}, {8}, {9});".format(
                STEP_ID_BASE + 1 + idx, incident_id, REPORT_ID,
                int(step.get("round", idx + 1)),
                sql_str(step.get("title")),
                sql_str(step.get("tool")),
                sql_str(step.get("summary")),
                sql_str(step.get("evidenceRefs") or None),
                sql_str("reconstructed"),
                sql_str(EVENT_WINDOW),
            )
        )
    out.append("")
    out.append("SET FOREIGN_KEY_CHECKS = 1;")
    out.append("")

    target = OUT_PATH
    target.write_text("\n".join(out), encoding="utf-8", newline="\n")
    sys.stdout.write("wrote {0} ({1} bytes, utf-8 without BOM)\n".format(target, target.stat().st_size))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
