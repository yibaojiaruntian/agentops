"""统一响应体与错误码：{code, message, data}。"""
from __future__ import annotations

from enum import IntEnum
from typing import Any, Generic, TypeVar

from pydantic import BaseModel

T = TypeVar("T")


class ErrorCode(IntEnum):
    VALIDATION_BAD_REQUEST = 40001
    VALIDATION_NOT_FOUND = 40401
    AUTH_UNAUTHORIZED = 40101
    BUSINESS_CONFLICT = 40901
    SYSTEM_INTERNAL_ERROR = 50001


HTTP_STATUS: dict[ErrorCode, int] = {
    ErrorCode.VALIDATION_BAD_REQUEST: 400,
    ErrorCode.VALIDATION_NOT_FOUND: 404,
    ErrorCode.AUTH_UNAUTHORIZED: 401,
    ErrorCode.BUSINESS_CONFLICT: 409,
    ErrorCode.SYSTEM_INTERNAL_ERROR: 500,
}


class ApiResponse(BaseModel, Generic[T]):
    code: int = 0
    message: str = "ok"
    data: T | None = None


def ok(data: Any = None) -> dict[str, Any]:
    return {"code": 0, "message": "ok", "data": data}


def error(code: ErrorCode, message: str | None = None) -> dict[str, Any]:
    return {"code": int(code), "message": message or code.name, "data": None}


class AppError(Exception):
    def __init__(self, code: ErrorCode, message: str | None = None) -> None:
        super().__init__(message or code.name)
        self.code = code
        self.message = message or code.name
