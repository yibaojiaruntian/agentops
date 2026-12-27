# ruff: noqa
# -*- coding: utf-8 -*-
"""上下文构造器 —— 把一次实验导出的 4 个文件压成一份紧凑的中文上下文。

本模块【只读】这 4 个文件：
    metrics.csv / traces.json / docker_stats.csv / experiment.log

本模块【绝不读】label.json。对照 label.json 由 run_diagnosis.py 在模型返回之后单独完成，
并且在构造上下文和拼接提示词之前会跑一次"泄漏自检"（见 run_diagnosis.check_no_leak）。

四个坑的处理方式（完整说明见 CONTRACT.md）：
  坑1 零报错样本  -> 上下文显式声明"零报错、唯一信号是延迟"，把延迟分布与慢 span 提到一等证据；
                      并要求模型在证据不足时如实给 inconclusive。
  坑2 CPU 口径    -> docker_stats 的 cpu_percent 标注为宿主机口径并给出换算说明，
                      同时给出 JVM 进程级 process_cpu_usage 作为对照口径，避免模型得出"CPU 不高"。
  坑3 traces 太大 -> 展平后按 (服务, span) 聚合耗时 / 可计算自耗时 / 分位数，只带最慢的几条链。
  坑4 metrics 噪声-> 剔除 /actuator/*，按 (指标名, 标签集) 把瞬时值聚成序列。

额外做了一个实验日志脱敏（默认开启）：experiment.log 里直接写了注入的故障类型与目标服务，
那是"答案泄漏"，会让评测失去意义。脱敏后日志里只剩压测汇总、采集信息等中性内容。
"""

from __future__ import annotations

import csv
import json
import re
import statistics
from collections import defaultdict

# ---------------------------------------------------------------------------
# 通用小工具
# ---------------------------------------------------------------------------

# 一行指标形如： http_server_requests_seconds{application="x",uri="/y"}
_METRIC_RE = re.compile(r'(\w+)="([^"]*)"')


def _pct(n: float) -> str:
    """把比例格式化成百分比字符串（保留 1 位小数）。"""
    return f"{n * 100:.1f}%"


def _ms(sec: float) -> str:
    """秒 -> 毫秒字符串。"""
    return f"{sec * 1000:.1f}"


def _series(rows, key_fn):
    """把若干行按 key 聚成按时间排序的 [(ts, value), ...]。

    key_fn 返回 None 表示这条记录不属于这一组，直接跳过。
    """
    out = defaultdict(list)
    for r in rows:
        key = key_fn(r)
        if key is None:
            continue
        out[key].append((r["ts"], r["value"]))
    for k in out:
        out[k].sort()
    return out


def _first_last(seq):
    """返回 (首值, 末值, 最小, 最大, 均值)。"""
    vals = [v for _, v in seq]
    return vals[0], vals[-1], min(vals), max(vals), statistics.mean(vals)


# ---------------------------------------------------------------------------
# 1. metrics.csv
# ---------------------------------------------------------------------------

def parse_metrics(path: str):
    """解析 metrics.csv：Prometheus 瞬时值，指标名 + 内联标签 + 数值。"""
    rows = []
    with open(path, newline="", encoding="utf-8") as f:
        for row in csv.DictReader(f):
            raw = row["metric"]
            name = raw.split("{", 1)[0]
            labels = dict(_METRIC_RE.findall(raw))
            rows.append(
                {
                    "ts": int(row["timestamp"]),
                    "name": name,
                    "labels": labels,
                    "value": float(row["value"]),
                }
            )
    return rows


def _is_actuator(labels) -> bool:
    """actuator 探针指标是噪声，不是业务流量。"""
    return labels.get("uri", "").startswith("/actuator")


def _counter_rate_peak(seq):
    """Counter 序列 (ts, value) -> 相邻差分/Δt 的最大速率；负增量视为计数器重置跳过。"""
    pts = sorted(seq)
    peak = None
    for (t1, v1), (t2, v2) in zip(pts, pts[1:]):
        dt = t2 - t1
        if dt <= 0 or v2 < v1:
            continue
        rate = (v2 - v1) / dt
        if peak is None or rate > peak:
            peak = rate
    return peak


def _counter_growth(seq):
    pts = sorted(seq)
    if len(pts) < 2:
        return 0.0
    return max(0.0, pts[-1][1] - pts[0][1])


def _container_cpu_summary(rows):
    """容器级 CPU（cgroup 指标）：用量速率峰值 cores、窗口最小配额、饱和率% 与 CFS 节流占比%。
    旧样本没有 process_container_cpu_* 指标时返回空列表，不补 0。"""
    usage = defaultdict(list)
    quota = defaultdict(list)
    periods = defaultdict(list)
    throttled = defaultdict(list)
    for r in rows:
        svc = r["labels"].get("service", "")
        if not svc:
            continue
        name = r["name"]
        if name == "process_container_cpu_usage_seconds":
            usage[svc].append((r["ts"], r["value"]))
        elif name == "process_container_cpu_quota_cores":
            quota[svc].append((r["ts"], r["value"]))
        elif name == "process_container_cpu_periods":
            periods[svc].append((r["ts"], r["value"]))
        elif name == "process_container_cpu_throttled_periods":
            throttled[svc].append((r["ts"], r["value"]))
    out = []
    for svc in sorted(set(usage) | set(quota) | set(periods) | set(throttled)):
        peak_cores = _counter_rate_peak(usage.get(svc, []))
        quota_vals = [v for _, v in sorted(quota.get(svc, [])) if v > 0]
        quota_cores = min(quota_vals) if quota_vals else None
        sat = (peak_cores / quota_cores * 100.0) if (peak_cores is not None and quota_cores) else None
        thr_ratio = None
        if periods.get(svc) and throttled.get(svc):
            p_delta = _counter_growth(periods[svc])
            t_delta = _counter_growth(throttled[svc])
            if p_delta > 0:
                thr_ratio = t_delta / p_delta * 100.0
        if peak_cores is None and quota_cores is None and thr_ratio is None:
            continue
        out.append({
            "service": svc,
            "usage_peak_cores": round(peak_cores, 4) if peak_cores is not None else None,
            "quota_cores": round(quota_cores, 4) if quota_cores is not None else None,
            "saturation_peak_percent": round(sat, 2) if sat is not None else None,
            "throttled_ratio_percent": round(thr_ratio, 2) if thr_ratio is not None else None,
            "usage_samples": len(usage.get(svc, [])),
        })
    out.sort(key=lambda r: -(r.get("usage_peak_cores") or 0.0))
    return out


def _mq_publish_failures(rows):
    """mq_publish_failures_total（Counter）按服务求窗口增长；无该指标返回空列表。"""
    series = defaultdict(list)
    for r in rows:
        if r["name"] != "mq_publish_failures_total":
            continue
        svc = r["labels"].get("service", "")
        if svc:
            key = (svc, tuple(sorted((k, v) for k, v in r["labels"].items() if k != "service")))
            series[key].append((r["ts"], r["value"]))
    growth = defaultdict(float)
    for (svc, _key), seq in series.items():
        growth[svc] += _counter_growth(seq)
    return [{"service": svc, "growth": round(g, 4)} for svc, g in sorted(growth.items())]


def aggregate_metrics(rows):
    """把 metrics.csv 聚合成几组业务视角的摘要。"""
    # -- 进程级 CPU（JVM 上报，0~1）--------------------------------------------
    cpu = _series(rows, lambda r: r["labels"].get("service", "") if r["name"] == "process_cpu_usage" else None)
    cpu_rows = []
    for svc, seq in cpu.items():
        if svc is None:
            continue
        first, last, lo, hi, avg = _first_last(seq)
        cpu_rows.append(
            {
                "service": svc,
                "first": first,
                "last": last,
                "min": lo,
                "max": hi,
                "avg": avg,
                "saturated_samples": sum(1 for _, v in seq if v >= 0.99),
            }
        )
    cpu_rows.sort(key=lambda r: -r["avg"])

    # -- HTTP 延迟（去 actuator）---------------------------------------------
    # 同一个 (service, method, uri, quantile) 可能有多组标签（不同实例 / 不同 status），
    # 同一时刻取其中最大的值作为代表（最坏情况），避免被平均掩盖。
    http_map = defaultdict(lambda: defaultdict(list))
    for r in rows:
        if r["name"] != "http_server_requests_seconds" or _is_actuator(r["labels"]):
            continue
        lb = r["labels"]
        k = (lb.get("service", ""), lb.get("method", ""), lb.get("uri", ""), lb.get("quantile", ""))
        http_map[k][r["ts"]].append(r["value"])
    http_rows = []
    for (svc, method, uri, q), by_ts in http_map.items():
        seq = sorted((ts, max(vals)) for ts, vals in by_ts.items())
        first, last, lo, hi, avg = _first_last(seq)
        http_rows.append(
            {
                "service": svc,
                "method": method,
                "uri": uri,
                "quantile": q,
                "n": len(seq),
                "first": first,
                "last": last,
                "min": lo,
                "max": hi,
                "avg": avg,
            }
        )
    http_rows.sort(key=lambda r: (r["service"], r["method"], r["uri"], r["quantile"]))

    # -- 数据库查询延迟 -------------------------------------------------------
    db = _series(
        rows,
        lambda r: (
            (r["labels"].get("service", ""), r["labels"].get("op", ""))
            if r["name"] == "db_query_seconds"
            else None
        ),
    )
    db_rows = []
    for (svc, op), seq in db.items():
        if svc is None:
            continue
        per_q = defaultdict(list)
        for r in rows:
            if r["name"] == "db_query_seconds" and r["labels"].get("service") == svc \
                    and r["labels"].get("op") == op:
                per_q[r["labels"].get("quantile", "")].append((r["ts"], r["value"]))
        item = {"service": svc, "op": op}
        for q, s2 in per_q.items():
            f2, l2, lo2, hi2, _ = _first_last(s2)
            item["q" + q.replace(".", "")] = {"first": f2, "last": l2, "max": hi2}
        db_rows.append(item)
    db_rows.sort(key=lambda r: (r["service"], r["op"]))

    # -- 连接池 / 缓存 / 消息队列 / 计数器 ------------------------------------
    hikari = _series(
        rows,
        lambda r: r["labels"].get("service", "") if r["name"] == "hikaricp_connections_active" else None,
    )
    hikari_rows = []
    for svc, seq in hikari.items():
        if svc is None:
            continue
        hikari_rows.append({"service": svc, "max": max(v for _, v in seq), "last": seq[-1][1]})
    hikari_rows.sort(key=lambda r: -r["max"])

    cache = _series(
        rows,
        lambda r: (r["labels"].get("service", ""), r["labels"].get("cache", ""))
        if r["name"] == "cache_hit_ratio"
        else None,
    )
    cache_rows = []
    for (svc, cname), seq in cache.items():
        if svc is None:
            continue
        f2, l2, lo2, hi2, _ = _first_last(seq)
        cache_rows.append({"service": svc, "cache": cname, "first": f2, "last": l2, "max": hi2})

    mq = _series(
        rows,
        lambda r: (r["labels"].get("service", ""), r["labels"].get("quantile", ""))
        if r["name"] in ("mq_publish_seconds", "mq_consume_seconds")
        else None,
    )
    mq_rows = []
    for (svc, q), seq in mq.items():
        if svc is None:
            continue
        mq_rows.append(
            {
                "service": svc,
                "quantile": q,
                "max": max(v for _, v in seq),
                "first": seq[0][1],
                "last": seq[-1][1],
            }
        )
    mq_rows.sort(key=lambda r: (r["service"], r["quantile"]))

    counters = {}
    for r in rows:
        if r["name"] in ("order_create_total", "payment_fail_total", "stock_deduct_fail_total"):
            counters.setdefault(r["name"], []).append((r["ts"], r["value"]))
    counter_summary = []
    for name, seq in counters.items():
        seq.sort()
        counter_summary.append({"name": name, "first": seq[0][1], "last": seq[-1][1], "max": max(v for _, v in seq)})
    counter_summary.sort(key=lambda r: r["name"])

    # -- JVM 内存 -------------------------------------------------------------
    # jvm_memory_used_bytes 是按内存池拆开上报的（heap: Eden/Survivor/Tenured；
    # nonheap: Metaspace、CodeHeap 等），这里按服务把同一时刻的池子求和，得到总量。
    jvm = _series(
        rows,
        lambda r: (r["labels"].get("service", ""), r["labels"].get("area", ""), r["labels"].get("id", ""))
        if r["name"] == "jvm_memory_used_bytes"
        else None,
    )
    pool_map = defaultdict(dict)   # (service, area) -> 内存池 id -> {ts: value}
    for (svc, area, pid), seq in jvm.items():
        if svc is None:
            continue
        pool_map[(svc, area)][pid] = {ts: v for ts, v in seq}
    jvm_rows = []
    for (svc, area), pools in pool_map.items():
        ts_set = set()
        for by_ts in pools.values():
            ts_set |= set(by_ts)
        series = sorted((ts, sum(pools[p].get(ts, 0) for p in pools)) for ts in ts_set)
        f2, l2, lo2, hi2, _ = _first_last(series)
        jvm_rows.append(
            {"service": svc, "area": area, "first": f2, "last": l2, "max": hi2, "min": lo2}
        )
    jvm_rows.sort(key=lambda r: (r["service"], r["area"]))

    # 全局异常口径：所有 http 埋点的 status/outcome/error/exception 取值集合
    http_label_sets = set()
    for r in rows:
        if r["name"] == "http_server_requests_seconds":
            lb = r["labels"]
            http_label_sets.add((lb.get("status"), lb.get("outcome"), lb.get("error"), lb.get("exception")))

    # 容器级 CPU（cgroup）与 MQ 发布失败计数：新采集批次才有，旧样本为空
    container_cpu_rows = _container_cpu_summary(rows)
    mq_failures = _mq_publish_failures(rows)

    return {
        "process_cpu": cpu_rows,
        "container_cpu": container_cpu_rows,
        "mq_publish_failures": mq_failures,
        "http": http_rows,
        "db": db_rows,
        "hikari": hikari_rows,
        "cache": cache_rows,
        "mq": mq_rows,
        "counters": counter_summary,
        "jvm": jvm_rows,
        "http_label_sets": sorted(x for x in http_label_sets),
        "total_rows": len(rows),
        "sample_points": len({r["ts"] for r in rows}),
    }


# ---------------------------------------------------------------------------
# 2. traces.json
# ---------------------------------------------------------------------------

def parse_traces(path: str):
    """展平 traces.json 的嵌套 span 树，并计算"可计算自耗时"。

    自耗时 = span 总耗时 - 直接子 span 耗时之和。
    注意：order-service 的 "POST /order" span 在全部 trace 里 durationMs 都是 null，
    这类 span（以及它的父 span gateway）无法算自耗时，必须排除，否则会算出负值。
    """
    with open(path, encoding="utf-8") as f:
        doc = json.load(f)

    flat = []

    def walk(span):
        flat.append(span)
        for child in span.get("children") or []:
            walk(child)

    traces = []
    for t in doc["traces"].values():
        for s in t["spans"]:
            walk(s)
        traces.append(t)

    for s in flat:
        children = s.get("children") or []
        s["_child_durs"] = [c["durationMs"] for c in children]
        s["_self_computable"] = s["durationMs"] is not None and all(
            d is not None for d in s["_child_durs"]
        )
        s["_self"] = (
            s["durationMs"] - sum(s["_child_durs"]) if s["_self_computable"] else None
        )

    return doc, traces, flat


def aggregate_traces(doc, traces, flat):
    """按 (服务, span) 聚合耗时、自耗时，并统计错误。"""
    # -- 每个 (service, spanName) 的耗时分布 --------------------------------
    agg = defaultdict(list)
    self_agg = defaultdict(list)
    for s in flat:
        key = (s["service"], s["spanName"])
        if s["durationMs"] is not None:
            agg[key].append(s["durationMs"])
        if s["_self_computable"]:
            self_agg[key].append(s["_self"])

    span_rows = []
    for key, durs in agg.items():
        durs_sorted = sorted(durs)
        item = {
            "service": key[0],
            "span": key[1],
            "count": len(durs),
            "avg": statistics.mean(durs),
            "p50": durs_sorted[len(durs_sorted) // 2],
            "p95": durs_sorted[min(len(durs_sorted) - 1, int(len(durs_sorted) * 0.95))],
            "max": max(durs),
        }
        if key in self_agg:
            sv = self_agg[key]
            item["self_avg"] = statistics.mean(sv)
            item["self_sum"] = sum(sv)
        span_rows.append(item)

    # 自耗时占比只在"可计算"的 span 之间比较
    total_self = sum(v for vs in self_agg.values() for v in vs) or 1
    for item in span_rows:
        item["self_share"] = item.get("self_sum", 0) / total_self if "self_sum" in item else None

    # -- 服务维度自耗时合计 --------------------------------------------------
    svc_self = defaultdict(float)
    for key, vs in self_agg.items():
        svc_self[key[0]] += sum(vs)
    service_rows = []
    for svc, total in svc_self.items():
        service_rows.append({"service": svc, "self_sum": total, "self_share": total / total_self})
    service_rows.sort(key=lambda r: -r["self_share"])

    # -- trace 级别 ---------------------------------------------------------
    durations = sorted(t["durationMs"] for t in traces if t["durationMs"] is not None)
    if durations:
        trace_stats = {
            "count": len(traces),
            "avg": statistics.mean(durations),
            "p50": durations[len(durations) // 2],
            "p95": durations[min(len(durations) - 1, int(len(durations) * 0.95))],
            "max": max(durations),
            "min": durations[0],
        }
    else:
        trace_stats = {"count": len(traces), "avg": 0, "p50": 0, "p95": 0,
                       "max": 0, "min": 0}

    # 按时间分四段，看延迟随时间怎么走
    ordered = sorted(traces, key=lambda t: t["spans"][0]["timestamp"] if t.get("spans") else "")
    quarters = []
    n = len(ordered)
    for i in range(4):
        part = ordered[i * n // 4:(i + 1) * n // 4]
        if not part:
            continue
        ds = sorted(t["durationMs"] for t in part if t["durationMs"] is not None)
        if ds:
            quarters.append(
                {
                    "idx": i + 1,
                    "from": part[0]["spans"][0]["timestamp"],
                    "to": part[-1]["spans"][0]["timestamp"],
                    "count": len(ds),
                    "avg": statistics.mean(ds),
                    "p95": ds[min(len(ds) - 1, int(len(ds) * 0.95))],
                }
            )

    # -- 错误统计 -----------------------------------------------------------
    error_traces = sum(1 for t in traces if t.get("hasError"))
    error_spans = sum(1 for s in flat if (s.get("errorType") or "").strip())

    # errorType 明细：类型名是这批样本里最强的信号（MQ 挂 / 网络断 / 业务异常），
    # 只给条数等于把类型名丢了，模型只能把"有报错"一律当成异常。traces.json 里本来就有这个字段。
    error_type_counts = defaultdict(int)
    error_span_rows = defaultdict(int)
    for s in flat:
        et = (s.get("errorType") or "").strip()
        if not et:
            continue
        error_type_counts[et] += 1
        error_span_rows[(s["service"], s["spanName"], et)] += 1
    error_types = [
        {"errorType": k, "count": v}
        for k, v in sorted(error_type_counts.items(), key=lambda kv: -kv[1])
    ]
    error_span_detail = [
        {"service": k[0], "span": k[1], "errorType": k[2], "count": v}
        for k, v in sorted(error_span_rows.items(), key=lambda kv: -kv[1])
    ]

    # -- 数据缺口：哪些 span 缺 duration -------------------------------------
    missing = defaultdict(int)
    for s in flat:
        if s["durationMs"] is None:
            missing[(s["service"], s["spanName"])] += 1

    # -- 调用拓扑（按父子关系推断）-----------------------------------------
    topology = {}
    for s in flat:
        if not s.get("parentSpanId"):
            topology.setdefault("root", set()).add((s["service"], s["spanName"]))
    child_map = defaultdict(list)
    for s in flat:
        child_map[(s["service"], s["spanName"])].append(s)
    edges = set()
    for s in flat:
        for c in s.get("children") or []:
            edges.add(((s["service"], s["spanName"]), (c["service"], c["spanName"])))
    top_edges = sorted(edges)

    return {
        "meta": {k: v for k, v in doc.items() if k != "traces"},
        "spans": span_rows,
        "services": service_rows,
        "trace_stats": trace_stats,
        "quarters": quarters,
        "error_traces": error_traces,
        "error_spans": error_spans,
        "error_types": error_types,
        "error_span_detail": error_span_detail,
        "missing_duration": [{"service": k[0], "span": k[1], "count": v} for k, v in missing.items()],
        "edges": top_edges,
        "span_count": len(flat),
    }


def slowest_traces(traces, flat_by_trace, k=3):
    """取最慢的 k 条 trace，渲染成调用链树。"""
    ordered = sorted(traces, key=lambda t: -(t["durationMs"] or 0))[:k]
    out = []

    def render(span, depth):
        dur = span["durationMs"]
        dur_s = "?" if dur is None else f"{dur}ms"
        out.append("   " * depth + f"- {span['service']} | {span['spanName']} ({dur_s})")
        for c in span.get("children") or []:
            render(c, depth + 1)

    for t in ordered:
        out.append(f"traceId={t['traceId']}  总耗时={t['durationMs']}ms  span数={t['spanCount']}")
        for s in t["spans"]:
            render(s, 1)
    return out


# ---------------------------------------------------------------------------
# 3. docker_stats.csv
# ---------------------------------------------------------------------------

def parse_docker_stats(path: str):
    """按容器聚合内存与 CPU。

    口径提醒：cpu_percent 是宿主机视角（100% ≈ 1 个核），不是容器配额利用率。
    """
    rows = []
    with open(path, newline="", encoding="utf-8") as f:
        for row in csv.DictReader(f):
            rows.append(
                {
                    "ts": int(row["timestamp"]),
                    "container": row["container"],
                    "mem": float(row["mem_usage_mb"]),
                    "cpu": float(row["cpu_percent"]),
                }
            )
    agg = defaultdict(list)
    for r in rows:
        agg[r["container"]].append(r)
    out = []
    for c, rs in agg.items():
        rs.sort(key=lambda r: r["ts"])
        mems = [r["mem"] for r in rs]
        cpus = [r["cpu"] for r in rs]
        out.append(
            {
                "container": c,
                "samples": len(rs),
                "mem_first": mems[0],
                "mem_last": mems[-1],
                "mem_max": max(mems),
                "cpu_min": min(cpus),
                "cpu_max": max(cpus),
                "cpu_avg": statistics.mean(cpus),
                "cpu_last": cpus[-1],
            }
        )
    out.sort(key=lambda r: -r["cpu_avg"])
    return out


# ---------------------------------------------------------------------------
# 3b. host_stats.csv（宿主只读快照，可选增强文件，缺文件不算错误）
# ---------------------------------------------------------------------------

def _to_float(value):
    try:
        return float(str(value).strip())
    except (TypeError, ValueError):
        return None


def parse_host_stats(path: str):
    """解析宿主快照 CSV：timestamp,load1,load5,load15,cpu_percent,cpu_cores,
    mem_total_mb,mem_available_mb,swap_total_mb,swap_used_mb。

    文件不存在或为空返回空列表；缺关键列或非法数值的行跳过，不补 0。
    """
    try:
        with open(path, newline="", encoding="utf-8") as f:
            reader = csv.DictReader(f)
            rows = []
            for row in reader:
                if not row or not row.get("timestamp"):
                    continue
                ts = _to_float(row.get("timestamp"))
                if ts is None:
                    continue
                cores = _to_float(row.get("cpu_cores"))
                rows.append({
                    "timestamp": int(ts),
                    "load1": _to_float(row.get("load1")),
                    "load5": _to_float(row.get("load5")),
                    "load15": _to_float(row.get("load15")),
                    "cpu_percent": _to_float(row.get("cpu_percent")),
                    "cpu_cores": int(cores) if cores is not None else None,
                    "mem_total_mb": _to_float(row.get("mem_total_mb")),
                    "mem_available_mb": _to_float(row.get("mem_available_mb")),
                    "swap_total_mb": _to_float(row.get("swap_total_mb")),
                    "swap_used_mb": _to_float(row.get("swap_used_mb")),
                })
            rows.sort(key=lambda r: r["timestamp"])
            return rows
    except (OSError, ValueError):
        return []


# ---------------------------------------------------------------------------
# 4. experiment.log（含脱敏）
# ---------------------------------------------------------------------------

# 会暴露"注入的是什么故障、打在哪个服务"的行：整行丢弃。
_LOG_DROP_PATTERNS = [
    r"\[INFO\s*\]",                 # chaos 脚本输出：注入/限流/恢复细节
    r"chaos",                       # chaos 脚本 / 实验编号
    r"^\s*EXP-",                    # 独立一行的实验编号
    r"注入",                          # 注入故障
    r"恢复故障", r"恢复校验", r"已解除", r"回填恢复时间",
    r"cpu_inject", r"recover\.sh", r"watchdog",
    r"NanoCpus",
    # 运维动作与其输出块（2026-12-26 阶段 A 泄漏修复）：
    # "执行: docker exec rabbitmq rabbitmqctl status" 及其输出块会把根因中间件名
    # 直接带进观测上下文，必须整块丢弃。
    r"docker exec", r"rabbitmqctl",
    # 实验目录名本身就是 exp_<日期>_<时间>_<链路>_<故障类型>_<目标服务>，
    # 日志里"实验目录: ..."/"归档产物到 ..."这两行会直接把答案带进上下文，必须整行丢掉。
    r"exp_\d{8}_\d{6}",
    # 实时窗口快照目录 incident_<日期>_<时间>：同样带样本目录名，泄漏自检会拦，整行丢掉。
    r"incident_\d{8}_\d{6}",
]

# 会暴露目标服务/故障类型的关键字值对：整行丢弃。
_LOG_DROP_KEYWORDS = [
    "fault=", "target=", "intensity=",
    "cpu_product-service", "0.70 核", "限流",
]

# 这几行没有信息量（可由 traces.json 自行生成），丢弃以省 token。
_LOG_DROP_SECTIONS = ["最长的 10 条调用链"]

# 运维动作行：带时间戳前缀的 "执行: <命令>"，其后跟着若干无时间戳前缀的命令输出。
_OPS_ACTION_RE = re.compile(r"^\[\d{2}:\d{2}:\d{2}\]\s*执行:")
_TIMESTAMP_PREFIX_RE = re.compile(r"^\[\d{2}:\d{2}:\d{2}\]")


def redact_experiment_log(text: str):
    """脱敏 experiment.log：去掉注入/恢复信息，只保留中性内容。

    返回 (保留的行, 被丢弃的行数)。
    """
    kept, dropped = [], 0
    in_top_chain = False
    in_ops_block = False
    for line in text.splitlines():
        s = line.rstrip()
        if not s:
            continue
        # 运维动作块：动作行本身 + 其后所有无时间戳前缀的输出行整块丢弃。
        if _TIMESTAMP_PREFIX_RE.match(s):
            in_ops_block = False
        if _OPS_ACTION_RE.match(s):
            in_ops_block = True
            dropped += 1
            continue
        if in_ops_block:
            dropped += 1
            continue
        # "最长的 10 条调用链" 整段去掉（我们自己会从 traces 重新生成）
        if any(k in s for k in _LOG_DROP_SECTIONS):
            in_top_chain = True
            dropped += 1
            continue
        if in_top_chain:
            if s.startswith("traceId=") or s.lstrip().startswith(("-", "|", "`")) or s.startswith("   "):
                dropped += 1
                continue
            in_top_chain = False
        if any(re.search(p, s, re.IGNORECASE) for p in _LOG_DROP_PATTERNS):
            dropped += 1
            if "步骤" in s:
                # 用中性占位行说明这一步被移除，避免日志看起来缺章
                kept.append("[实验过程的一步与故障注入/恢复相关，已从上下文移除]")
            continue
        if any(k in s for k in _LOG_DROP_KEYWORDS):
            dropped += 1
            continue
        kept.append(s)
    return kept, dropped


def parse_load_summaries(kept_lines):
    """从日志里抽出两段压测汇总（预热段 / 观测窗口段）。"""
    blocks, cur = [], None
    for line in kept_lines:
        if line.strip() == "---- 压测汇总 ----":
            cur = {}
            continue
        if cur is not None:
            if ":" in line and not line.startswith("["):
                k, _, v = line.partition(":")
                cur[k.strip()] = v.strip()
            else:
                if cur:
                    blocks.append(cur)
                cur = None
    if cur:
        blocks.append(cur)
    return blocks


# ---------------------------------------------------------------------------
# 组装上下文
# ---------------------------------------------------------------------------

def build_context(exp_dir: str, redact_log: bool = True, style: str = "existing"):
    """读取 4 个文件，返回结构化上下文 dict。

    style="existing"（默认）：第 1 步那版上下文，含针对已知坑的口径提醒（逐字保持不变）。
    style="neutral"：评测用的中性上下文，数字与表格完全一样，只去掉指向具体坑的引导句。
    """
    import os

    paths = {
        "metrics": os.path.join(exp_dir, "metrics.csv"),
        "traces": os.path.join(exp_dir, "traces.json"),
        "docker": os.path.join(exp_dir, "docker_stats.csv"),
        "log": os.path.join(exp_dir, "experiment.log"),
    }
    for name, p in paths.items():
        if not os.path.exists(p):
            raise FileNotFoundError(f"缺少输入文件：{name} -> {p}")

    metrics_rows = parse_metrics(paths["metrics"])
    metrics = aggregate_metrics(metrics_rows)

    doc, traces, flat = parse_traces(paths["traces"])
    trace_agg = aggregate_traces(doc, traces, flat)

    docker = parse_docker_stats(paths["docker"])

    with open(paths["log"], encoding="utf-8") as f:
        log_text = f.read()
    if redact_log:
        kept_lines, dropped = redact_experiment_log(log_text)
    else:
        kept_lines, dropped = [l.rstrip() for l in log_text.splitlines() if l.strip()], 0
    load_blocks = parse_load_summaries(kept_lines)

    ctx = {
        "source_dir": exp_dir,
        "log_redacted": redact_log,
        "log_dropped_lines": dropped,
        "metrics": metrics,
        "traces": trace_agg,
        "docker": docker,
        "log_lines": kept_lines,
        "load_summaries": load_blocks,
        "slowest_chains": slowest_traces(traces, None, k=3),
    }
    ctx["style"] = style
    ctx["text"] = render_context(ctx, style=style)
    return ctx


def render_context(ctx, style: str = "existing") -> str:
    """把结构化上下文渲染成给模型看的紧凑中文文本。

    style="neutral" 时，下面 5 处"针对本样本已知坑"的引导句会被替换成中性表述或直接去掉，
    但**所有数字、表格、拓扑、错误计数完全不变**。差异清单见 agent/eval/EVAL.md。
    """
    L = []
    add = L.append
    neutral = (style == "neutral")

    m = ctx["metrics"]
    t = ctx["traces"]

    # ---- 一、场景与压测 ----------------------------------------------------
    add("【一、场景与观测窗口】")
    add("- 调用链 L3 = POST http://localhost:8080/api/order（同步下单）；每条 trace 固定经过 "
        "gateway → order → product → payment → product →(异步) notify。")
    add(f"- 观测窗口：压测持续 60 秒，期间并发压测不间断；指标每约 6 秒采一次瞬时值，"
        f"共 {m['sample_points']} 个采样点；容器资源每 5 秒采一次。")
    if len(ctx["load_summaries"]) >= 2:
        warm, win = ctx["load_summaries"][0], ctx["load_summaries"][1]
        add(f"- 预热段（窗口之前，{warm.get('duration_s')}s，并发 {warm.get('concurrency')}）："
            f"请求 {warm.get('total')}，成功 {warm.get('success')}，失败 {warm.get('failed')}，"
            f"avg {warm.get('avg_latency_ms')} ms，p95 {warm.get('p95_latency_ms')} ms，"
            f"p99 {warm.get('p99_latency_ms')} ms，qps {warm.get('qps')}")
        add(f"- 观测窗口内（{win.get('duration_s')}s，并发 {win.get('concurrency')}）："
            f"请求 {win.get('total')}，成功 {win.get('success')}，失败 {win.get('failed')}，"
            f"avg {win.get('avg_latency_ms')} ms，p95 {win.get('p95_latency_ms')} ms，"
            f"p99 {win.get('p99_latency_ms')} ms，qps {win.get('qps')}")
    if not neutral:
        add("- 口径提醒：预热段并发与窗口内并发不同，且没有“同并发、无故障”的基线，"
            "因此两个 avg 不能直接相减当作故障带来的延迟增量。")
    add("")

    # ---- 二、错误与失败 ----------------------------------------------------
    add("【二、错误与失败计数】")
    add(f"- trace 中标记 hasError=true 的 trace：{t['error_traces']} / {t['trace_stats']['count']}；"
        f"errorType 非空的 span：{t['error_spans']} / {t['span_count']}。")
    if t.get("error_types"):
        add("- errorType 明细（按类型）："
            + "；".join(f"{e['errorType']} × {e['count']}" for e in t["error_types"]))
        add("- 报错 span 分布（服务 | span | errorType × 次数）："
            + "；".join(f"{e['service']} | {e['span']} | {e['errorType']} × {e['count']}"
                        for e in t["error_span_detail"][:12]))
    else:
        add("- errorType 明细：本次没有任何 span 带 errorType。")
    add("- 所有 HTTP 埋点的标签取值集合 (status, outcome, error, exception)："
        + "; ".join(str(x) for x in m["http_label_sets"]))
    for c in m["counters"]:
        add(f"- 计数器 {c['name']}：{c['first']} → {c['last']}（窗口内最大 {c['max']}）")
    if not neutral:
        add("- 结论口径：本次样本“零报错”，唯一异常信号是延迟抬升；"
            "因此请以延迟分布、慢 span、进程 CPU 使用率作为主要证据，不要去找不存在的异常堆栈。")
    add("")

    # ---- 三、进程级 CPU ----------------------------------------------------
    add("【三、进程级 CPU 使用率（JVM 上报的 process_cpu_usage，0~1 的比例）】")
    if neutral:
        add("- 口径：JVM 进程自己上报的 CPU 占用，取值 0~1。")
    else:
        add("- 口径：这是 JVM 进程自己上报的 CPU 占用（相对该进程可用 CPU 的比例），"
            "越接近 1 表示越接近跑满；与下一节 docker stats 的宿主机口径不是一回事。")
    add(f"{'service':<18}{'首点':>8}{'末点':>8}{'最小':>8}{'最大':>8}{'均值':>8}{'命中满刻度次数':>14}")
    for r in m["process_cpu"]:
        add(f"{r['service']:<18}{r['first']:>8.4f}{r['last']:>8.4f}{r['min']:>8.4f}"
            f"{r['max']:>8.4f}{r['avg']:>8.4f}{r['saturated_samples']:>14}")
    add("")

    # ---- 四、容器资源 ------------------------------------------------------
    add("【四、容器资源（docker stats）】")
    if neutral:
        add("- 口径：cpu_percent 来自 docker stats 的宿主机视角，100% 约等于 1 个核。")
    else:
        add("- 口径警告：cpu_percent 是【宿主机视角】（100% ≈ 1 个核），不是容器 CPU 配额利用率。"
            "若某容器被 cgroup 限核（例如配额 0.7 核），它即使把自己跑满，宿主机占比也只有 ~70%；"
            "反过来配额越大占比越低。所以“百分比不高”并不能推出“该容器 CPU 不饱和”。"
            "本次未采集各容器的 CPU 配额上限、cgroup 的 CPU 节流（throttling）计数与宿主机核数。")
    add(f"{'container':<18}{'mem首(MB)':>10}{'mem末(MB)':>10}{'mem峰(MB)':>10}"
        f"{'cpu%最小':>9}{'cpu%最大':>9}{'cpu%均值':>9}")
    for r in ctx["docker"]:
        add(f"{r['container']:<18}{r['mem_first']:>10.1f}{r['mem_last']:>10.1f}{r['mem_max']:>10.1f}"
            f"{r['cpu_min']:>9.2f}{r['cpu_max']:>9.2f}{r['cpu_avg']:>9.2f}")
    add("")

    # ---- 五、HTTP 延迟 -----------------------------------------------------
    add("【五、HTTP 延迟（Prometheus http_server_requests_seconds，已剔除 /actuator/* 噪声，单位秒）】")
    add("- 同一 endpoint 若存在多组标签（不同实例等），同一时刻取其中最大的值代表（最坏情况）。")
    by_endpoint = defaultdict(dict)
    for r in m["http"]:
        by_endpoint[(r["service"], r["method"], r["uri"])][r["quantile"]] = r
    add(f"{'service':<17}{'method':<7}{'uri':<22}{'quantile':>9}{'首→末(ms)':>22}{'峰值(ms)':>12}")
    for (svc, method, uri), qmap in sorted(by_endpoint.items()):
        for q in ("0.95", "0.99"):
            r = qmap.get(q)
            if not r:
                continue
            arrow = _ms(r["first"]) + " → " + _ms(r["last"])
            add(f"{svc:<17}{method:<7}{uri:<22}{q:>9}{arrow:>22}{_ms(r['max']):>12}")
    add("")

    # ---- 六、数据库 --------------------------------------------------------
    add("【六、数据库查询延迟（db_query_seconds，单位秒）】")
    for r in m["db"]:
        p50 = r.get("q05")
        p95 = r.get("q095")
        p99 = r.get("q099")
        if p95 is None:
            continue
        zero = "（全程为 0，无该操作记录）" if (p95["max"] == 0 and p99["max"] == 0) else ""
        add(f"- {r['service']} / op={r['op']}：p50 {_ms(p50['first'])}→{_ms(p50['last'])} ms，"
            f"p95 {_ms(p95['first'])}→{_ms(p95['last'])} ms（峰 {_ms(p95['max'])}），"
            f"p99 {_ms(p99['first'])}→{_ms(p99['last'])} ms（峰 {_ms(p99['max'])}）{zero}")
    add("")

    # ---- 七、连接池/缓存/MQ/内存 ------------------------------------------
    add("【七、连接池 / 缓存 / 消息队列 / JVM 内存】")
    for r in m["hikari"]:
        add(f"- HikariCP 活跃连接 {r['service']}：峰值 {r['max']:.0f}，末点 {r['last']:.0f}")
    for r in m["cache"]:
        add(f"- 缓存命中率 {r['service']}（cache={r['cache']}）：{_pct(r['first'])} → {_pct(r['last'])}"
            f"（峰 {_pct(r['max'])}）")
    for r in m["mq"]:
        add(f"- MQ {r['service']}（quantile={r['quantile']}）：{_ms(r['first'])}→{_ms(r['last'])} ms，峰 {_ms(r['max'])} ms")
    for r in m["jvm"]:
        if r["area"] == "heap":
            add(f"- JVM 堆 {r['service']}（Eden+Survivor+Tenured 合计）："
                f"{r['first'] / 1048576:.1f} MB → {r['last'] / 1048576:.1f} MB（峰 {r['max'] / 1048576:.1f} MB）")
        else:
            add(f"- JVM 非堆 {r['service']}（Metaspace+CodeHeap 等合计）："
                f"{r['first'] / 1048576:.1f} MB → {r['last'] / 1048576:.1f} MB")
    add("")

    # ---- 八、调用链聚合 ----------------------------------------------------
    add("【八、调用链与 span 聚合（traces.json，由服务日志还原）】")
    add(f"- 规模：{t['meta'].get('traceCount')} 条 trace / {t['meta'].get('spanCount')} 个 span"
        f"（其中被过滤掉的 actuator span {t['meta'].get('actuatorSpanCount')} 个）。")
    add("- 拓扑（每条 trace 固定 7 个 span）：")
    for (a, b) in t["edges"]:
        add(f"    {a[0]} · {a[1]}  →  {b[0]} · {b[1]}")
    add(f"{'service':<17}{'span':<28}{'次数':>6}{'均耗时':>9}{'p95':>7}{'最大':>7}"
        f"{'自耗时(均)':>12}{'自耗时占比':>11}")
    for r in sorted(t["spans"], key=lambda x: (x["service"], x["span"])):
        self_avg = f"{r['self_avg']:.1f}ms" if "self_avg" in r else "不可计算"
        share = _pct(r["self_share"]) if r.get("self_share") is not None else "-"
        add(f"{r['service']:<17}{r['span']:<28}{r['count']:>6}{r['avg']:>8.1f}ms"
            f"{r['p95']:>7}{r['max']:>7}{self_avg:>12}{share:>11}")
    add("- 自耗时 = span 总耗时 - 直接子 span 耗时之和，只在 span 及其子 span 的耗时都存在时才可计算。")
    add(f"{'service':<17}{'可计算自耗时合计(ms)':>22}{'占比':>9}")
    for r in t["services"]:
        add(f"{r['service']:<17}{r['self_sum']:>22.0f}{_pct(r['self_share']):>9}")
    ts = t["trace_stats"]
    add(f"- trace 端到端耗时：均值 {ts['avg']:.1f} ms，p50 {ts['p50']} ms，p95 {ts['p95']} ms，"
        f"最大 {ts['max']} ms，最小 {ts['min']} ms。")
    if t["quarters"]:
        add("- 窗口内按时间四分段（Q1→Q4，每段 15 秒）的 trace 端到端均值："
            + " → ".join(f"{q['avg']:.1f}" for q in t["quarters"]) + " ms")
    add("- 最慢的 3 条调用链（括号内为 span 耗时）：")
    for line in ctx["slowest_chains"]:
        add("    " + line)
    add("")

    # ---- 九、边界 ----------------------------------------------------------
    add("【九、数据边界（本次没拿到 / 不能直接比较的东西）】")
    for md in t["missing_duration"]:
        add(f"- {md['service']} · {md['span']} 的 durationMs 在全部 {md['count']} 条 trace 里都是 null"
            f" → 该 span 自身耗时不可计算，其父 span 的自耗时也随之不可计算。")
    if not neutral:
        add("- 未采集：容器 CPU 配额上限、cgroup 的 CPU 节流（throttling）计数、宿主机核数 → 无法把 docker 的 cpu_percent "
            "换算成“配额利用率”。")
    add("- 未采集：GC 次数与停顿、线程池队列深度、连接池等待时长、HTTP 客户端连接池等更细的指标。")
    add("- 没有“同一并发、同一链路、无故障”的基线延迟，也没有故障恢复后的对照窗口。")
    add("- metrics.csv 是 Prometheus 瞬时值快照，不是完整时序；traces.json 由日志还原，"
        "字段完整度不等同于真实 APM 采集。")
    add("")

    # ---- 十、日志原文（脱敏后） --------------------------------------------
    add("【十、实验过程日志（已去掉与故障注入/恢复相关的内容）】")
    for line in ctx["log_lines"]:
        add("    " + line)
    add("")

    return "\n".join(L)
