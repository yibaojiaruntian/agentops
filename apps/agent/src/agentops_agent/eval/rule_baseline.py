# ruff: noqa
# -*- coding: utf-8 -*-
r"""规则基线诊断器 —— 不用任何大模型，只用 4 个导出文件里现成的统计量下结论。

用法（一条命令，对任意样本目录）
--------------------------------
    python "D:\graduation thesis\cascade-fault-lab\agent\eval\rule_baseline.py" ^
        "D:\graduation thesis\exp_20261212_232337_L3_cpu_product-service"

    # 只输出机器可读 JSON
    python ...\rule_baseline.py <样本目录> --json

    # 把结果写文件
    python ...\rule_baseline.py <样本目录> --json --out result.json

设计原则
--------
1. **完全确定性**：所有阈值写死在代码里，规则命中顺序固定，不含随机数、不含模型调用，
   同一份输入永远得到同一份输出（可复现）。
2. **只读**：只读 metrics.csv / traces.json / docker_stats.csv / experiment.log，
   **绝不打开 label.json**（label 只在评测阶段事后对照）。
3. **同口径**：统计量的解析复用 agent/context_builder.py，与模型看到的上下文
   用的是同一套聚合逻辑，避免"模型和规则看的不是同一份数据"这种不公平。
4. **输出契约一致**：输出 root_cause_service / fault_type / verdict / confidence，
   取值与 prompt.py 里给模型的 schema 完全一样，方便逐样本对照。

规则（评估顺序：R5 -> R1 -> R2 -> R3 -> R4 -> R6 -> R7，第一条命中即定故障类型）
------------------------------------------------------------------------------------
R5 mq        : 有 MQ 发布 span 但没有消费 span（消息堆积、消费侧阻塞）
               根因服务 = 发布 span 报错时判中间件 rabbitmq，否则判消费侧 notify-service
               —— 排在最前，因为它比"有错误"更具体：RabbitMQ 停掉时发布端会报错，
                  根因其实是 MQ 而不是异常。
R1 exception : 窗口内"成规模"的失败：错误 trace 占全部 trace >= 5%
               根因服务 = 报错 span 最多的服务
               注意1：不用 http_server_requests_seconds 的 status 标签集合判错误——
                      那是 Micrometer 的累积定时器，历史实验出现过的 500/503 会被后续样本继承
               注意2：零星失败（占比 < 5%）不算应用异常。丢包/断链只会打掉零星请求，
                      它是"网络故障"的表现而不是"应用异常"，由 R6 判。
R2 cpu       : 某服务进程级 CPU 均值 >= 0.10，且 >= 同批其他服务中位数的 2.5 倍
               根因服务 = CPU 最高的服务
               注意：不用 max >= 0.9 这种单点判据。限核注入在整机饱和时
                     所有服务的 CPU 都会被压缩，单点冲高只是噪声，会造成误命中。
R3 memory    : 某 Java 服务容器内存峰值比同批其他 Java 服务高出 >= 40 MB
               且 >= 第二名的 1.15 倍；或窗口内净增长 >= 50 MB
               根因服务 = 该容器对应的服务
               注意：同时看"峰值落差"和"净增长"。采集窗口的起点可能落在注入之后，
                     此时净增长恒为 0，只有峰值落差能反映注入量。
R4 slow_sql  : 某服务 db_query_seconds 的 p95 峰值 >= 200 ms，且明显高于其他服务，
               且该服务的时间不是耗在"等网络"上
               根因服务 = 该服务
               注意：出网延迟会把 DB 调用一起拖慢，此时该服务大部分时间花在自己身上
                     （自耗时占比高）。若窗口内还存在客户端连接失败，
                     DB 慢是网络故障的症状，更不能判 slow_sql。
R5 mq        : 有发布无消费（mq_publish 存在但 mq_consume 缺失，
               或 notify-service 的 consume span 数为 0 而 publish span 数 > 0）
               根因服务 = notify-service
R6 network   : 前面都不命中，但自耗时占比最高的服务自耗时占比 >= 50%
               （出网延迟/丢包在本数据里都只表现为"调用方 span 变长"，
                 与 CPU 饱和在指标上同形，无法进一步区分）
               根因服务 = 自耗时占比最高的服务
R7 unknown   : 都不命中 -> 故障类型 unknown，根因服务仍给出自耗时占比最高的服务

若连自耗时都算不出来（例如 trace 的 durationMs 全为 null），
则退化为"span 平均耗时最高的服务"。
"""

from __future__ import annotations

import argparse
import json
import os
import statistics
import sys
from collections import defaultdict

from agentops_agent.eval import data_loader as context_builder
from agentops_agent.eval.fault_types import normalize_model_type


# ---------------------------------------------------------------------------
# 阈值（全部写死，便于在论文里逐条复现）
# ---------------------------------------------------------------------------
TH_ERR_RATE = 0.05          # R1：成规模失败的错误 trace 占比下限（低于它算零星失败，不算应用异常）
TH_CPU_AVG = 0.10           # R2：进程级 CPU 均值下限（排除全员都很闲时的噪声）
TH_CPU_RATIO = 2.5          # R2：某服务 CPU 均值相对其余服务中位数的倍数
TH_MEM_GROWTH_MB = 50.0     # R3：窗口内容器内存净增长 (MB)
TH_MEM_PEAK_GAP_MB = 40.0   # R3：目标容器内存峰值与同批其他 Java 服务的落差 (MB)
TH_MEM_PEAK_RATIO = 1.15    # R3：目标容器内存峰值相对第二名的倍数
TH_DB_P95_MS = 200.0        # R4：数据库查询 p95 峰值 (ms)
TH_DB_RATIO = 3.0           # R4：慢查询服务要比其他服务至少高 3 倍
TH_NET_SELF_RATIO = 0.70    # R6：自耗时占该服务 span 总耗时的比例下限
TH_NET_SELF_MS = 100.0      # R6：自耗时的绝对值下限 (ms)
# R2 容器 CPU 口径（D2 场景卡预注册阈值）：样本有 process_container_cpu_* 时优先使用
TH_CPU_SATURATION_PCT = 80.0   # 容器用量速率峰值 / 窗口最小配额 的饱和率下限 (%)
TH_CPU_THROTTLE_PCT = 50.0     # CFS 节流周期占比下限 (%)
TH_CPU_PEER_RATIO = 2.0        # 容器用量峰值相对同窗其他服务中位数的倍数下限

# 客户端连接失败类错误：出网链路问题的直接指纹
# （服务端自己抛的异常是 500/业务异常，不在这个集合里）
NETWORK_ERROR_TYPES = frozenset({
    "ResourceAccessException",
    "SocketTimeoutException",
    "ConnectException",
    "UnknownHostException",
    "NoRouteToHostException",
    "ReadTimeoutException",
    "ConnectionRefusedException",
})


# ---------------------------------------------------------------------------
# 特征提取
# ---------------------------------------------------------------------------

def extract_features(exp_dir: str) -> dict:
    """从 4 个导出文件里提取规则要用的统计量。只读，不碰 label.json。"""
    paths = {
        "metrics": os.path.join(exp_dir, "metrics.csv"),
        "traces": os.path.join(exp_dir, "traces.json"),
        "docker": os.path.join(exp_dir, "docker_stats.csv"),
        "log": os.path.join(exp_dir, "experiment.log"),
    }
    for name, p in paths.items():
        if not os.path.exists(p):
            raise FileNotFoundError("缺少输入文件：%s -> %s" % (name, p))

    metrics_rows = context_builder.parse_metrics(paths["metrics"])
    metrics = context_builder.aggregate_metrics(metrics_rows)

    doc, traces, flat = context_builder.parse_traces(paths["traces"])
    trace_agg = context_builder.aggregate_traces(doc, traces, flat)

    docker = context_builder.parse_docker_stats(paths["docker"])

    with open(paths["log"], encoding="utf-8") as f:
        log_lines = [l.rstrip() for l in f.read().splitlines() if l.strip()]
    load_summaries = context_builder.parse_load_summaries(log_lines)

    # -- 进程级 CPU（按服务）-------------------------------------------------
    cpu = {r["service"]: r for r in metrics["process_cpu"]}

    # -- 容器内存净增长（按容器）--------------------------------------------
    mem_growth = {}
    for r in docker:
        mem_growth[r["container"]] = {
            "first": r["mem_first"],
            "last": r["mem_last"],
            "max": r["mem_max"],
            "growth": r["mem_last"] - r["mem_first"],
            "cpu_avg": r["cpu_avg"],
            "cpu_max": r["cpu_max"],
        }

    # -- JVM 堆净增长（按服务）----------------------------------------------
    jvm_heap = {}
    for r in metrics["jvm"]:
        if r["area"] != "heap":
            continue
        cur = jvm_heap.get(r["service"])
        growth = r["last"] - r["first"]
        if cur is None or growth > cur["growth"]:
            jvm_heap[r["service"]] = {
                "first_mb": r["first"] / 1048576.0,
                "last_mb": r["last"] / 1048576.0,
                "max_mb": r["max"] / 1048576.0,
                "growth": growth,
            }

    # -- 数据库查询延迟（按服务，取 p95 峰值 ms）---------------------------
    db = {}
    for r in metrics["db"]:
        p95 = r.get("q095")
        if not p95:
            continue
        peak_ms = p95["max"] * 1000.0
        prev = db.get(r["service"])
        if prev is None or peak_ms > prev["p95_peak_ms"]:
            db[r["service"]] = {"op": r["op"], "p95_peak_ms": peak_ms, "p95_last_ms": p95["last"] * 1000.0}

    # -- 错误 span 按服务 / 按 span 统计 -------------------------------------
    err_by_service = defaultdict(int)
    err_by_span = defaultdict(int)
    publish_err = 0
    for s in flat:
        if (s.get("errorType") or "").strip():
            err_by_service[s["service"]] += 1
            err_by_span[(s["service"], s["spanName"])] += 1
            if "publish" in (s.get("spanName") or "").lower():
                publish_err += 1
    err_by_service = dict(err_by_service)
    err_by_span = {("%s|%s" % k): v for k, v in err_by_span.items()}

    # -- 错误类型明细（按 服务|errorType）----------------------------------
    err_by_type = defaultdict(int)
    net_err_by_service = defaultdict(int)
    for s in flat:
        et = (s.get("errorType") or "").strip()
        if not et:
            continue
        err_by_type[(s["service"], et)] += 1
        if et in NETWORK_ERROR_TYPES:
            net_err_by_service[s["service"]] += 1
    err_by_type = {("%s|%s" % k): v for k, v in err_by_type.items()}
    net_err_by_service = dict(net_err_by_service)

    # -- 调用链深度（根 span 深度为 0）：用来判断谁是上游 --------------------
    svc_depth = {}

    def _walk_depth(span, depth):
        svc = span.get("service")
        if svc is not None and depth < svc_depth.get(svc, 99):
            svc_depth[svc] = depth
        for child in span.get("children") or []:
            _walk_depth(child, depth + 1)

    for _t in (doc.get("traces") or {}).values():
        for _sp in _t.get("spans") or []:
            _walk_depth(_sp, 0)

    # -- 每个服务的自耗时画像 ------------------------------------------------
    # self_avg  = 该服务所有 span 的平均自耗时 (ms)
    # span_avg  = 该服务所有 span 的平均总耗时 (ms)
    # ratio     = 自耗时占总耗时的比例（接近 1 说明时间花在自己身上，不在下游）
    _svc_acc = defaultdict(lambda: {"self": 0.0, "dur": 0.0, "n": 0})
    for r in trace_agg["spans"]:
        acc = _svc_acc[r["service"]]
        acc["self"] += r.get("self_sum", 0.0)
        acc["dur"] += r["avg"] * r["count"]
        acc["n"] += r["count"]
    svc_self = {}
    for svc, acc in _svc_acc.items():
        if not acc["n"]:
            continue
        svc_self[svc] = {
            "self_avg": acc["self"] / acc["n"],
            "span_avg": acc["dur"] / acc["n"],
            "ratio": (acc["self"] / acc["dur"]) if acc["dur"] else None,
        }

    # -- 每个服务 span 的平均耗时（自耗时算不出来时的退路）------------------
    span_avg = defaultdict(float)
    span_count = defaultdict(int)
    for r in trace_agg["spans"]:
        span_avg[r["service"]] += r["avg"] * r["count"]
        span_count[r["service"]] += r["count"]
    span_avg = {s: (v / span_count[s] if span_count[s] else 0.0) for s, v in span_avg.items()}

    # -- MQ 发布 / 消费 span 数 ---------------------------------------------
    mq_publish = defaultdict(int)
    mq_consume = defaultdict(int)
    for r in trace_agg["spans"]:
        name = (r["span"] or "").lower()
        if "publish" in name:
            mq_publish[r["service"]] += r["count"]
        if "consume" in name:
            mq_consume[r["service"]] += r["count"]

    # -- HTTP 埋点里出现过的状态码/异常标签 --------------------------------
    http_label_sets = metrics["http_label_sets"]

    def _label_present(value) -> bool:
        """Prometheus 里"没有异常"的标签值是字符串 none / 空串 / false，要当成不存在。"""
        return str(value or "").strip().lower() not in ("", "none", "null", "false", "no")

    has_5xx_label = any(
        str(x[0] or "").strip().startswith("5")          # 状态码 5xx
        or _label_present(x[3])                          # exception 标签非空
        or _label_present(x[2]) and str(x[2]).strip().lower() == "true"   # error=true
        for x in http_label_sets
    )

    # -- 压测汇总（窗口内失败数）-------------------------------------------
    window = load_summaries[1] if len(load_summaries) >= 2 else (load_summaries[0] if load_summaries else {})
    try:
        load_failed = int(window.get("failed", 0) or 0)
        load_total = int(window.get("total", 0) or 0)
    except (TypeError, ValueError):
        load_failed, load_total = 0, 0

    return {
        "metrics": metrics,
        "traces": trace_agg,
        "docker": docker,
        "cpu": cpu,
        "container_cpu": {r["service"]: r for r in metrics.get("container_cpu", [])},
        "mq_publish_failures": {r["service"]: r.get("growth", 0.0)
                                for r in metrics.get("mq_publish_failures", [])},
        "mem_growth": mem_growth,
        "jvm_heap": jvm_heap,
        "db": db,
        "err_by_service": err_by_service,
        "err_by_span": err_by_span,
        "err_by_type": err_by_type,
        "net_err_by_service": net_err_by_service,
        "svc_depth": svc_depth,
        "svc_self": svc_self,
        "publish_err_spans": publish_err,
        "span_avg": span_avg,
        "mq_publish": dict(mq_publish),
        "mq_consume": dict(mq_consume),
        "has_5xx_label": has_5xx_label,
        "load_failed": load_failed,
        "load_total": load_total,
        "trace_count": trace_agg["trace_stats"]["count"],
        "error_traces": trace_agg["error_traces"],
    }


# ---------------------------------------------------------------------------
# 规则判定
# ---------------------------------------------------------------------------

def _top_service_by_self(trace_agg):
    """自耗时占比最高的服务；算不出来就退化为 span 平均耗时最高的服务。"""
    rows = [r for r in trace_agg["services"] if r.get("self_share") is not None]
    rows.sort(key=lambda r: -r["self_share"])
    if rows:
        return rows[0]["service"], rows[0]["self_share"], "self_share"
    rows = sorted(trace_agg["spans"], key=lambda r: -r["avg"])
    if rows:
        return rows[0]["service"], None, "span_avg"
    return None, None, "none"


def decide(f: dict) -> dict:
    """纯规则判定：输入 extract_features() 的特征字典，输出结论。

    拆出来是为了能对每条规则做单元自测（没有真实样本时也能验证分支逻辑）。
    """
    trace_agg = f["traces"]

    rules_fired = []
    reasoning = []
    fault_type = "unknown"
    root = None
    confidence = "inconclusive"
    verdict = "inconclusive"

    default_root, default_share, share_basis = _top_service_by_self(trace_agg)
    total_traces = f["trace_count"] or 1
    err_rate = f["error_traces"] / total_traces

    # ---- R5 mq（先于 R1 判定）-------------------------------------------
    # 为什么 MQ 排在异常前面：RabbitMQ 停掉时，发布端会报错，
    # 于是"有错误"成立，但根因其实是 MQ。先看"发得出、收不到"这个更具体的信号。
    publish_total = sum(f["mq_publish"].values())
    consume_total = sum(f["mq_consume"].values())
    if publish_total > 0 and consume_total == 0:
        fault_type = "mq"
        mq_fail_growth = sum(max(0.0, float(v or 0.0))
                             for v in (f.get("mq_publish_failures") or {}).values())
        if f.get("publish_err_spans", 0) > 0 or mq_fail_growth > 0:
            # 消息发不出去 -> 中间件不可用（发布 span 报错，或 mq_publish_failures_total 在窗口内增长）
            root = "rabbitmq"
            why = ("发布 span 报错 %d 次 / mq_publish_failures_total 增长 %.2f"
                   " -> 判定中间件 RabbitMQ 不可用"
                   % (f.get("publish_err_spans", 0), mq_fail_growth))
        else:
            # 发得出但没人消费 -> 消费侧被冻结/阻塞
            root = "notify-service"
            why = "发布成功但没有任何消费 span -> 判定消费侧 notify-service 被阻塞"
        rules_fired.append("R5_mq")
        reasoning.append("有 MQ 发布 span %d 个但消费 span 0 个 -> 判为 mq；%s"
                         % (publish_total, why))
        confidence, verdict = "strong", "confirmed"

    # ---- R1 exception ---------------------------------------------------
    # 只用"窗口内"的错误信号：trace 里的错误 + 压测失败数。
    # 不用 http_server_requests_seconds 的 status 标签集合——那是 Micrometer 的累积定时器，
    # 某个实验出过错之后，历史上出现过的 500/503 会一直留在 Prometheus 里，
    # 被后续每一个样本"继承"，用它判故障类型会被历史实验带偏。
    total_err_spans = sum(f["err_by_service"].values())
    net_err_total = sum((f.get("net_err_by_service") or {}).values())
    net_dominant = bool(total_err_spans) and net_err_total / total_err_spans >= 0.5
    if fault_type == "unknown" and err_rate >= TH_ERR_RATE and not net_dominant:
        fault_type = "exception"
        if f["err_by_service"]:
            root = max(f["err_by_service"].items(), key=lambda kv: kv[1])[0]
        rules_fired.append("R1_exception")
        reasoning.append(
            "窗口内错误 trace %d 条，占全部 trace %.1f%%（阈值 %.0f%%），"
            "且不是客户端连接失败主导 -> 判为 exception"
            % (f["error_traces"], err_rate * 100, TH_ERR_RATE * 100)
        )
        confidence, verdict = "strong", "confirmed"

    # ---- R2 cpu ---------------------------------------------------------
    # 两套口径：
    # 1) 容器级（优先，新采集批次有 process_container_cpu_*）：
    #    饱和率（用量速率峰值 / 最小配额）>= 80% + CFS 节流占比 >= 50% + 相对同窗其他服务中位数 >= 2.0。
    #    有容器指标但不满足则不命中，不拿 process_cpu_usage 硬凑（2 核争抢下 JVM 口径会骗人）。
    # 2) 回退：样本完全无容器指标（旧批次）才沿用进程级口径（avg >= 0.10 且 >= 中位 2.5 倍），并标注回退。
    if fault_type == "unknown":
        cc = f.get("container_cpu") or {}
        if cc:
            peaks = {svc: r.get("usage_peak_cores") for svc, r in cc.items()
                     if r.get("usage_peak_cores") is not None}
            cpu_candidates = []
            for svc, r in cc.items():
                sat = r.get("saturation_peak_percent")
                thr = r.get("throttled_ratio_percent")
                peak = r.get("usage_peak_cores")
                if sat is None or peak is None or sat < TH_CPU_SATURATION_PCT:
                    continue
                if thr is not None and thr < TH_CPU_THROTTLE_PCT:
                    continue
                others = [v for s2, v in peaks.items() if s2 != svc]
                med = statistics.median(others) if others else 0.0
                ratio = (peak / med) if med > 0 else (float("inf") if peak > 0 else 0.0)
                if med > 0 and ratio < TH_CPU_PEER_RATIO:
                    continue
                cpu_candidates.append((svc, r, sat, thr, ratio))
            if cpu_candidates:
                cpu_candidates.sort(key=lambda t: -t[2])
                svc, r, sat, thr, ratio = cpu_candidates[0]
                root = svc
                fault_type = "cpu"
                rules_fired.append("R2_cpu")
                throttle_note = ("CFS 节流 %.1f%%" % thr if thr is not None
                                 else "CFS 节流指标未获取（未参与判定）")
                reasoning.append(
                    "%s 容器 CPU 饱和率 %.1f%%（用量峰值 %.3f 核 / 配额 %s 核，阈值 %.0f%%），%s（阈值 %.0f%%），"
                    "相对同窗其他服务中位 %.2f 倍（阈值 %.1f）-> 判为 cpu"
                    % (root, sat, r["usage_peak_cores"], r.get("quota_cores"),
                       TH_CPU_SATURATION_PCT, throttle_note, TH_CPU_THROTTLE_PCT,
                       ratio, TH_CPU_PEER_RATIO)
                )
                confidence, verdict = "strong", "confirmed"
        else:
            avgs = {svc: r["avg"] for svc, r in f["cpu"].items()}
            cpu_candidates = []
            for svc, r in f["cpu"].items():
                others = sorted(v for s2, v in avgs.items() if s2 != svc)
                med = statistics.median(others) if others else 0.0
                if r["avg"] >= TH_CPU_AVG and med > 0 and r["avg"] >= med * TH_CPU_RATIO:
                    cpu_candidates.append((svc, r, med))
            if cpu_candidates:
                cpu_candidates.sort(key=lambda t: -t[1]["avg"])
                svc, r, med = cpu_candidates[0]
                root = svc
                fault_type = "cpu"
                rules_fired.append("R2_cpu")
                reasoning.append(
                    "%s 进程级 CPU avg=%.2f（其余服务中位数 %.2f，倍数阈值 %.1f，均值下限 %.2f）"
                    "-> 判为 cpu（回退 process_cpu_usage：样本无容器 CPU 指标）"
                    % (root, r["avg"], med, TH_CPU_RATIO, TH_CPU_AVG)
                )
                confidence, verdict = "strong", "confirmed"

    # ---- R3 memory ------------------------------------------------------
    if fault_type == "unknown":
        # 两个口径: 窗口内净增长, 以及"内存峰值相对同批其他服务的落差"。
        # 后者重要, 因为采集窗口的起点可能落在注入之后, 此时净增长恒为 0。
        svc_mem = {c: v["max"] for c, v in f["mem_growth"].items() if c.endswith("-service")}
        mem_candidates = []
        for c, v in f["mem_growth"].items():
            if not c.endswith("-service"):
                continue
            others = [m for name, m in svc_mem.items() if name != c]
            second = max(others) if others else 0.0
            gap = v["max"] - second
            ratio = (v["max"] / second) if second > 0 else float("inf")
            if v["growth"] >= TH_MEM_GROWTH_MB or (gap >= TH_MEM_PEAK_GAP_MB
                                                   and ratio >= TH_MEM_PEAK_RATIO):
                mem_candidates.append((c, v, gap, ratio))
        if mem_candidates:
            mem_candidates.sort(key=lambda t: -t[1]["max"])
            root, v, gap, ratio = mem_candidates[0]
            fault_type = "memory"
            rules_fired.append("R3_memory")
            reasoning.append(
                "%s 容器内存峰值 %.1f MB，比同批其他 Java 服务高出 %.1f MB（倍数 %.2f），"
                "窗口内净增长 %.1f MB -> 判为 memory"
                % (root, v["max"], gap, ratio, v["growth"])
            )
            confidence, verdict = "strong", "confirmed"

    # ---- R4 slow_sql ----------------------------------------------------
    if fault_type == "unknown" and f["db"]:
        peaks = sorted(((v["p95_peak_ms"], s) for s, v in f["db"].items()), reverse=True)
        if peaks:
            top_ms, top_svc = peaks[0]
            others = [p for p, _ in peaks[1:]]
            others_max = max(others) if others else 0.0
            if top_ms >= TH_DB_P95_MS and (others_max <= 0 or top_ms >= others_max * TH_DB_RATIO):
                # 区分"数据库真的慢"和"出网延迟把 DB 调用一起拖慢":
                # 前者该服务的时间花在数据库上（自耗时占比低）, 后者该服务在等网络（自耗时占比高）。
                _ss = (f.get("svc_self") or {}).get(top_svc) or {}
                _ratio = _ss.get("ratio")
                # 有客户端连接失败时, DB 慢是丢包/断链导致重试堆出来的症状, 不是病因。
                _net_errs = f.get("net_err_by_service") or {}
                if _net_errs:
                    reasoning.append(
                        "%s 的 db_query p95 峰值 %.1f ms 虽高，但同一窗口内存在客户端连接失败"
                        "（%s）-> DB 慢是网络故障的症状，不判 slow_sql"
                        % (top_svc, top_ms, ", ".join(sorted(_net_errs)))
                    )
                elif _ratio is not None and _ratio >= TH_NET_SELF_RATIO:
                    reasoning.append(
                        "%s 的 db_query p95 峰值 %.1f ms 虽高，但该服务 %.0f%% 的时间花在自己身上"
                        "（在等网络）-> 不判 slow_sql，交给网络规则"
                        % (top_svc, top_ms, _ratio * 100)
                    )
                else:
                    root = top_svc
                    fault_type = "slow_sql"
                    rules_fired.append("R4_slow_sql")
                    reasoning.append(
                        "%s 的 db_query p95 峰值 %.1f ms（阈值 %.0f ms，且是其他服务的 %.1f 倍），"
                        "且该服务时间不耗在等待网络上 -> 判为 slow_sql"
                        % (root, top_ms, TH_DB_P95_MS, (top_ms / others_max) if others_max else float("inf"))
                    )
                    confidence, verdict = "strong", "confirmed"

    # ---- R6 network -----------------------------------------------------
    if fault_type == "unknown":
        net_errs = f.get("net_err_by_service") or {}
        if net_errs:
            # 客户端连接失败 = 出网链路断了。多个服务同时报连接失败时,
            # 取调用链上最靠上游的那个 —— 它才是链路断掉的那一端。
            _depth = f.get("svc_depth") or {}
            root = sorted(net_errs.items(),
                          key=lambda kv: (_depth.get(kv[0], 99), -kv[1]))[0][0]
            fault_type = "network"
            rules_fired.append("R6_network")
            def _etype_of(key):
                """err_by_type 的键可能是 (服务, errorType) 元组, 也可能是 "服务|errorType" 字符串。"""
                if isinstance(key, (tuple, list)):
                    return str(key[1]) if len(key) > 1 else ""
                parts = str(key).split("|", 1)
                return parts[1] if len(parts) > 1 else ""

            _err_types = sorted({
                et for et in (_etype_of(k) for k in (f.get("err_by_type") or {}))
                if et in NETWORK_ERROR_TYPES
            })
            reasoning.append(
                "客户端连接失败（%s）出现在 %s 上（链路深度 %s）-> 判为 network（出网链路故障）"
                % (", ".join(_err_types) or "连接错误", root, _depth.get(root, "?"))
            )
            confidence, verdict = "strong", "confirmed"
        else:
            # 没有连接错误时, 看"时间花在自己身上"的绝对值:
            # 出网延迟会让调用方的 span 变长, 而这些时间既不在下游 span 里, 也不在数据库里。
            net_candidates = [(s, v) for s, v in (f.get("svc_self") or {}).items()
                              if v.get("ratio") is not None
                              and v["ratio"] >= TH_NET_SELF_RATIO
                              and v["self_avg"] >= TH_NET_SELF_MS]
            if net_candidates:
                net_candidates.sort(key=lambda t: -t[1]["self_avg"])
                root, _v = net_candidates[0]
                fault_type = "network"
                rules_fired.append("R6_network")
                reasoning.append(
                    "%s 的 %.0f%% 耗时花在自己身上（平均自耗时 %.0f ms，阈值 %.0f ms），"
                    "下游服务本身很快 -> 判为 network（出网延迟）"
                    % (root, _v["ratio"] * 100, _v["self_avg"], TH_NET_SELF_MS)
                )
                confidence, verdict = "moderate", "likely"

    # ---- R7 unknown -----------------------------------------------------
    if fault_type == "unknown":
        rules_fired.append("R7_unknown")
        root = None
        reasoning.append(
            "没有命中任何一条故障规则，也没有可归因的证据 -> 故障类型 unknown，"
            "不给根因服务（弃权优于硬猜）"
        )
        confidence, verdict = "inconclusive", "inconclusive"

    if root is None:
        confidence, verdict = "inconclusive", "inconclusive"

    # 对齐新输出契约（M3/M4）：verdict ∈ likely/possible/unlikely/abstain，confidence ∈ strong/moderate/weak
    verdict_map = {"confirmed": "likely", "inconclusive": "abstain",
                   "likely": "likely", "possible": "possible"}
    norm_type = normalize_model_type(fault_type)
    return {
        "verdict": verdict_map.get(verdict, "abstain"),
        "confidence": confidence if confidence in ("strong", "moderate", "weak") else "weak",
        "root_cause_service": root,
        "fault_type": None if norm_type == "unknown" else norm_type,
        "rules_fired": rules_fired,
        "reasoning": reasoning,
    }


def diagnose(exp_dir: str) -> dict:
    """规则基线诊断：返回与模型同 schema 的结论 + 命中了哪几条规则。"""
    f = extract_features(exp_dir)
    d = decide(f)
    err_rate = f["error_traces"] / (f["trace_count"] or 1)
    default_root, default_share, share_basis = _top_service_by_self(f["traces"])

    return {
        "method": "rule_baseline",
        "experiment_dir": os.path.abspath(exp_dir),
        "verdict": d["verdict"],
        "confidence": d["confidence"],
        "root_cause_service": d["root_cause_service"],
        "fault_type": d["fault_type"],
        "evidence": [
            {"source": "rule_baseline", "locator": rule, "observation": "规则命中"}
            for rule in d["rules_fired"]
        ],
        "rules_fired": d["rules_fired"],
        "reasoning": d["reasoning"],
        "key_features": {
            "error_traces": f["error_traces"],
            "trace_count": f["trace_count"],
            "error_rate": round(err_rate, 4),
            "load_failed": f["load_failed"],
            "load_total": f["load_total"],
            "top_self_share_service": default_root,
            "top_self_share": default_share,
            "self_share_basis": share_basis,
            "process_cpu": {
                s: {"max": round(r["max"], 4), "avg": round(r["avg"], 4)}
                for s, r in f["cpu"].items()
            },
            "container_cpu": {
                s: {"usage_peak_cores": r.get("usage_peak_cores"),
                    "quota_cores": r.get("quota_cores"),
                    "saturation_peak_percent": r.get("saturation_peak_percent"),
                    "throttled_ratio_percent": r.get("throttled_ratio_percent")}
                for s, r in (f.get("container_cpu") or {}).items()
            },
            "mq_publish_failures_growth": f.get("mq_publish_failures") or {},
            "container_mem_growth_mb": {
                c: round(v["growth"], 1) for c, v in f["mem_growth"].items()
            },
            "db_p95_peak_ms": {s: round(v["p95_peak_ms"], 1) for s, v in f["db"].items()},
            "mq_publish_spans": f["mq_publish"],
            "mq_consume_spans": f["mq_consume"],
            "error_spans_by_service": f["err_by_service"],
        },
    }


# ---------------------------------------------------------------------------
# CLI
# ---------------------------------------------------------------------------

def main():
    ap = argparse.ArgumentParser(
        description="规则基线诊断器（不调用大模型）：读 4 个导出文件 -> 输出 root_cause_service / fault_type")
    ap.add_argument("exp_dir", help="实验导出目录（含 metrics.csv/traces.json/docker_stats.csv/experiment.log）")
    ap.add_argument("--json", action="store_true", help="只输出 JSON（默认输出中文摘要 + JSON）")
    ap.add_argument("--out", default=None, help="把 JSON 结果写到指定文件")
    args = ap.parse_args()

    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8")

    result = diagnose(args.exp_dir)
    text = json.dumps(result, ensure_ascii=False, indent=2)

    if args.out:
        os.makedirs(os.path.dirname(os.path.abspath(args.out)), exist_ok=True)
        with open(args.out, "w", encoding="utf-8") as f:
            f.write(text + "\n")

    if args.json:
        print(text)
    else:
        print("=" * 72)
        print("规则基线诊断（无大模型） 样本: %s" % os.path.basename(os.path.abspath(args.exp_dir)))
        print("=" * 72)
        print("根因服务 root_cause_service : %s" % result["root_cause_service"])
        print("故障类型 fault_type         : %s" % result["fault_type"])
        print("结论强度 verdict/confidence : %s / %s" % (result["verdict"], result["confidence"]))
        print("命中规则                    : %s" % ", ".join(result["rules_fired"]))
        for line in result["reasoning"]:
            print("  - " + line)
        print("-" * 72)
        print(text)


if __name__ == "__main__":
    main()
