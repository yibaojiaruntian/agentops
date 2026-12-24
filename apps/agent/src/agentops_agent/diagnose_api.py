"""诊断接口：POST /diagnose（接收任务并后台执行）、GET /diagnose/{taskId}（查询状态）。"""
from __future__ import annotations

import logging
import threading
import uuid
from typing import Any

from fastapi import APIRouter
from pydantic import BaseModel

from agentops_agent import context, contract, loop
from agentops_agent.config import Config
from agentops_agent.llm_client import DEFAULT_BASE_URL, make_client
from agentops_agent.schemas import AppError, ErrorCode, ok

logger = logging.getLogger("agentops_agent.diagnose")

router = APIRouter()

# 进程内任务状态（v1 诊断是一次性异步任务，不落盘）
_tasks: dict[str, dict[str, Any]] = {}
_lock = threading.Lock()


class CallbackConfig(BaseModel):
    url: str
    token: str


class DiagnoseRequest(BaseModel):
    incidentId: int | None = None
    taskId: int | None = None
    incident: dict[str, Any] | None = None
    alerts: list[dict[str, Any]] = []
    model: str | None = None
    maxRounds: int | None = None
    maxBudgetYuan: float | None = None
    callback: CallbackConfig | None = None


def _post_callback(url: str, token: str, payload: dict[str, Any]) -> None:
    """回写 Java；失败只记日志不重试（Java 侧有任务状态可查）。"""
    import httpx

    try:
        resp = httpx.post(
            url.rstrip("/") + ("/complete" if not url.endswith("/complete") else ""),
            json=payload,
            headers={"X-Internal-Token": token},
            timeout=15.0,
        )
        if resp.status_code >= 300:
            logger.warning("回调 %s 返回 %s: %s", url, resp.status_code, resp.text[:200])
    except Exception as e:  # noqa: BLE001
        logger.warning("回调 %s 失败: %s", url, type(e).__name__)


def _post_step(url: str, token: str, step: dict[str, Any]) -> None:
    import httpx

    try:
        httpx.post(url.rstrip("/") + "/steps", json=step,
                   headers={"X-Internal-Token": token}, timeout=15.0)
    except Exception as e:  # noqa: BLE001
        logger.warning("步骤回调失败: %s", type(e).__name__)


def _cfg_mapping(cfg) -> dict:
    data = getattr(cfg, "data", None)
    return data if isinstance(data, dict) else {}


def time_window_settings(cfg) -> dict[str, int]:
    """读取 agent.timeWindow 配置（与 Java 工具网关同一组默认值）。"""
    return {
        "pre_margin_seconds": cfg.integer("agent.timeWindow.preMarginSeconds", 60),
        "post_margin_seconds": cfg.integer("agent.timeWindow.postMarginSeconds", 60),
        "max_window_seconds": cfg.integer("agent.timeWindow.maxWindowSeconds", 600),
    }


def _ensure_gateway(cfg_data: dict, incident_id: int | None = None) -> None:
    """为本次任务接入工具网关（工具 → Java 工具网关 → 连接器）。"""
    from agentops_agent.tools import ConsoleGateway, set_gateway

    server = cfg_data.get("server") or {}
    base_url = server.get("consoleBaseUrl") or "http://localhost:8088"
    set_gateway(ConsoleGateway(base_url, incident_id=incident_id))


def _run_task(task_id: str, req: DiagnoseRequest) -> None:
    """后台执行：上下文 → 循环 → 回写。任何异常都转成 FAILED 回调。"""
    with _lock:
        if task_id in _tasks:
            _tasks[task_id]["status"] = "RUNNING"
    started = __import__("time").time()
    try:
        cfg = Config()
        _ensure_gateway(_cfg_mapping(cfg), req.incidentId)
        client = make_client(cfg)
        if client is None:
            raise RuntimeError("LLM 未配置：缺少 apiKey / DEEPSEEK_API_KEY")
        if req.model:
            client.model = req.model
        max_rounds = req.maxRounds
        if max_rounds is None:
            max_rounds = cfg.integer("agent.maxRounds", 8)
        messages = context.build_messages(
            req.incident or {}, req.alerts or [], **time_window_settings(cfg),
            max_rounds=max_rounds)
        max_budget = req.maxBudgetYuan if req.maxBudgetYuan is not None else float(
            cfg.text("llm.maxBudgetYuanPerRun", "0.08") or 0.08)
        result = loop.run_loop(client, messages, (req.incident or {}).get("service_name", ""),
                               max_rounds=max_rounds, max_budget=max_budget,
                               base_url=cfg.text("llm.baseUrl", DEFAULT_BASE_URL))
        report = result["report"]
        # 步骤回写：每轮一条（origin=agent），失败不影响主流程
        if req.callback:
            for step in result.get("steps") or []:
                _post_step(req.callback.url, req.callback.token, step)
        duration_ms = int((__import__("time").time() - started) * 1000)
        payload = {
            "taskId": req.taskId,
            "status": "COMPLETED" if report.get("verdict") != "abstain" else "COMPLETED",
            "report": report,
            "steps": result["steps"],
            "evidence": report.get("ledger", {}).get("evidence", []),
            "cost": result["cost"],
            "model": result["model"],
            "durationMs": duration_ms,
        }
        if req.callback:
            _post_callback(req.callback.url, req.callback.token, payload)
        with _lock:
            _tasks[task_id].update({"status": "COMPLETED", "result": payload})
    except Exception as e:  # noqa: BLE001
        logger.exception("诊断任务 %s 失败", task_id)
        payload = {"taskId": req.taskId, "status": "FAILED",
                   "error": type(e).__name__ + ": " + str(e)}
        if req.callback:
            _post_callback(req.callback.url, req.callback.token, payload)
        with _lock:
            _tasks[task_id].update({"status": "FAILED", "error": payload["error"]})


@router.post("/diagnose")
def submit(req: DiagnoseRequest) -> dict:
    if req.incidentId is None or req.taskId is None or not req.incident:
        raise AppError(ErrorCode.VALIDATION_BAD_REQUEST, "缺少 incidentId / taskId / incident")
    trace_id = uuid.uuid4().hex
    task_key = str(req.taskId)
    with _lock:
        _tasks[task_key] = {
            "taskId": req.taskId, "traceId": trace_id, "status": "QUEUED", "error": None,
        }
    thread = threading.Thread(target=_run_task, args=(task_key, req), daemon=True)
    thread.start()
    return ok({"taskId": req.taskId, "traceId": trace_id, "status": "QUEUED"})


@router.get("/diagnose/{task_id}")
def status(task_id: str) -> dict:
    with _lock:
        task = _tasks.get(str(task_id))
        if task is None:
            # 也允许用 traceId 查询（提交时返回过）
            task = next((t for t in _tasks.values() if t.get("traceId") == task_id), None)
        if task is None:
            raise AppError(ErrorCode.VALIDATION_NOT_FOUND, "诊断任务不存在: " + str(task_id))
        return ok(dict(task))


def reset_for_tests() -> None:
    with _lock:
        _tasks.clear()


# contract 模块含 validate_and_normalize，导入后再导出一次便于测试与外部引用
__all__ = ["router", "reset_for_tests", "contract"]
