"""FastAPI 入口：/health + /diagnose + 统一响应体与错误处理。"""
from __future__ import annotations

import logging

from fastapi import FastAPI, Request
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse
from starlette.exceptions import HTTPException as StarletteHTTPException

from agentops_agent import diagnose_api
from agentops_agent.config import Config
from agentops_agent.schemas import HTTP_STATUS, AppError, ErrorCode, error, ok

logger = logging.getLogger("agentops_agent")
app = FastAPI(title="AgentOps 诊断引擎", version="0.1.0")
app.include_router(diagnose_api.router)


@app.exception_handler(AppError)
async def handle_app_error(_: Request, exc: AppError) -> JSONResponse:
    return JSONResponse(status_code=HTTP_STATUS[exc.code], content=error(exc.code, exc.message))


@app.exception_handler(RequestValidationError)
async def handle_validation(_: Request, exc: RequestValidationError) -> JSONResponse:
    code = ErrorCode.VALIDATION_BAD_REQUEST
    # 记录校验失败明细，便于定位调用方字段问题（不含请求体原文）
    logger.warning("请求校验失败: %s", exc.errors())
    return JSONResponse(status_code=HTTP_STATUS[code], content=error(code, "请求参数不合法"))


@app.exception_handler(StarletteHTTPException)
async def handle_http(_: Request, exc: StarletteHTTPException) -> JSONResponse:
    if exc.status_code == 404:
        code = ErrorCode.VALIDATION_NOT_FOUND
    else:
        code = ErrorCode.SYSTEM_INTERNAL_ERROR
    return JSONResponse(status_code=HTTP_STATUS[code], content=error(code, str(exc.detail)))


@app.exception_handler(Exception)
async def handle_unexpected(_: Request, exc: Exception) -> JSONResponse:
    logger.exception("unhandled error: %s", type(exc).__name__)
    code = ErrorCode.SYSTEM_INTERNAL_ERROR
    return JSONResponse(status_code=HTTP_STATUS[code], content=error(code))


@app.get("/health")
def health() -> dict:
    cfg = Config()
    return ok({
        "status": "UP",
        "service": "agentops-agent",
        "llmConfigured": cfg.llm_configured(),
    })
