"""工具注册表：装饰器注册、schema 导出、永不抛异常的执行入口。

参考 nami_study 的写法：@tool(name, description, parameters) 装饰器把函数登记进 TOOLS；
get_schemas() 直接产出 OpenAI function calling 需要的 tools 数组；
execute(name, args) 捕获一切异常、统一截断，只返回字符串。
"""
from __future__ import annotations

import json
from collections.abc import Callable
from typing import Any

MAX_OUTPUT = 8000  # 工具返回给模型的最大字符数

TOOLS: dict[str, dict[str, Any]] = {}

# 终端工具：由 loop 拦截做结论校验，不转发给数据源网关
TERMINAL_TOOLS = frozenset({"submit_conclusion"})


def is_terminal(name: str) -> bool:
    return name in TERMINAL_TOOLS


def tool(name: str, description: str, parameters: dict[str, Any] | None = None) -> Callable:
    """装饰器：把一个函数注册为工具。"""
    def decorator(func: Callable) -> Callable:
        TOOLS[name] = {
            "schema": {
                "type": "function",
                "function": {
                    "name": name,
                    "description": description,
                    "parameters": parameters or {"type": "object", "properties": {}},
                },
            },
            "func": func,
        }
        return func

    return decorator


def get_schemas() -> list[dict[str, Any]]:
    """返回给模型看的全部工具说明书。"""
    return [t["schema"] for t in TOOLS.values()]


def execute(name: str, args: Any) -> str:
    """执行工具，永远返回字符串，永远不抛出异常。"""
    if name not in TOOLS:
        return "Error: 不存在工具 '" + str(name) + "'，可用工具：" + ", ".join(TOOLS)
    if not isinstance(args, dict):
        return "Error: 参数必须是 JSON 对象"
    try:
        result = TOOLS[name]["func"](**args)
    except TypeError as e:
        return "Error: 参数不匹配: " + str(e)
    except Exception as e:  # noqa: BLE001 —— 工具层必须兜住一切异常
        return "Error: " + type(e).__name__ + ": " + str(e)
    if not isinstance(result, str):
        result = json.dumps(result, ensure_ascii=False)
    if len(result) > MAX_OUTPUT:
        result = result[:MAX_OUTPUT] + "\n...（已截断，共 " + str(len(result)) + " 字符）"
    return result


def _params(**props: str) -> dict[str, Any]:
    """简写：所有参数都是必填字符串。"""
    return {
        "type": "object",
        "properties": {k: {"type": "string", "description": v} for k, v in props.items()},
        "required": list(props),
    }


def _optional_params(**props: str) -> dict[str, Any]:
    return {
        "type": "object",
        "properties": {k: {"type": "string", "description": v} for k, v in props.items()},
        "required": [],
    }


def reset() -> None:
    """测试用：清空注册表。"""
    TOOLS.clear()
