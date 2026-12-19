"""LLM 客户端：DeepSeek / OpenAI 兼容通道的调用与计费。

【通道】默认直连 DeepSeek 官方 https://api.deepseek.com，base_url 可配置到任意兼容站。
【费用口径】DeepSeek 官方价目表（元 / 百万 tokens），空闲时段为高峰的一半；
  高峰为北京时间工作日 9:00-12:00 与 14:00-18:00，其余算空闲。
  deepseek-chat 不在当前价目表里，按 deepseek-flash 档位计价（保守估计）。
【密钥】只在运行时读取，不写入代码、日志、数据库或接口返回。
"""
from __future__ import annotations

import os
from datetime import datetime
from datetime import time as dtime
from pathlib import Path
from typing import Any

from agentops_agent.config import Config

DEFAULT_BASE_URL = "https://api.deepseek.com"

PRICE_TABLE: dict[str, dict[str, dict[str, float]]] = {
    "deepseek-flash": {
        "idle": {"input_miss": 1.0, "input_hit": 0.02, "output": 4.0},
        "peak": {"input_miss": 2.0, "input_hit": 0.04, "output": 8.0},
    },
    "deepseek-v4-pro": {
        "idle": {"input_miss": 4.5, "input_hit": 0.15, "output": 13.5},
        "peak": {"input_miss": 9.0, "input_hit": 0.30, "output": 27.0},
    },
}
PRICE_ALIAS = {"deepseek-chat": "deepseek-flash"}


def read_api_key(env_path: str | None = None, key_name: str = "DEEPSEEK_API_KEY") -> str | None:
    """取 API key：先看进程环境变量，再看 .env 文件。只返回字符串，不打印。"""
    val = os.environ.get(key_name)
    if val:
        return val.strip()
    if env_path and os.path.exists(env_path):
        for line in Path(env_path).read_text(encoding="utf-8").splitlines():
            line = line.strip()
            if not line or line.startswith("#") or "=" not in line:
                continue
            name, _, value = line.partition("=")
            if name.strip() == key_name:
                return value.strip().strip('"').strip("'")
    return None


def resolve_api_key(cfg: Config) -> str | None:
    """按优先级解析密钥：配置 llm.apiKey → 环境变量 / .env。占位符视为未配置。"""
    configured = cfg.text("llm.apiKey", "").strip()
    if configured and "在这里填" not in configured and configured != "***":
        return configured
    env_name = cfg.text("llm.apiKeyEnv", "DEEPSEEK_API_KEY")
    env_file = cfg.text("llm.envFile", "D:/item/ops-agent/.env")
    return read_api_key(env_file, env_name)


def is_peak(now: datetime | None = None) -> bool:
    """是否处于官方定义的高峰时段（北京时间）。"""
    now = now or datetime.now()
    if now.weekday() >= 5:
        return False
    t = now.time()
    return (dtime(9, 0) <= t < dtime(12, 0)) or (dtime(14, 0) <= t < dtime(18, 0))


def is_official_deepseek(base_url: str | None) -> bool:
    return "api.deepseek.com" in (base_url or "")


def resolve_price(model: str) -> tuple[str, dict[str, float], str]:
    """返回 (价目档位名, 单价 dict, 空闲或高峰)。"""
    key = PRICE_ALIAS.get(model, model)
    if key not in PRICE_TABLE:
        key = "deepseek-flash"
    band = "peak" if is_peak() else "idle"
    return key, dict(PRICE_TABLE[key][band]), band


def estimate_cost(
        usage: dict[str, Any], model: str,
        base_url: str = DEFAULT_BASE_URL) -> dict[str, Any]:
    """按官方单价把 usage 换算成费用（元）。非官方通道返回 None。"""
    prompt_tokens = int(usage.get("prompt_tokens") or 0)
    completion_tokens = int(usage.get("completion_tokens") or 0)
    hit = int(usage.get("prompt_cache_hit_tokens") or 0)
    miss = int(usage.get("prompt_cache_miss_tokens") or 0)
    if not hit and not miss:
        miss = prompt_tokens  # 接口没给缓存明细时全部按未命中计（偏保守）
    base: dict[str, Any] = {
        "model_reported": model,
        "prompt_tokens": prompt_tokens,
        "prompt_cache_hit_tokens": hit,
        "prompt_cache_miss_tokens": miss,
        "completion_tokens": completion_tokens,
    }
    if not is_official_deepseek(base_url):
        base["cost_yuan"] = None
        base["note"] = "非 DeepSeek 官方通道，单价未知，费用未计入预算估算"
        return base
    price_key, price, band = resolve_price(model)
    cost = (
        miss / 1e6 * price["input_miss"]
        + hit / 1e6 * price["input_hit"]
        + completion_tokens / 1e6 * price["output"]
    )
    base["price_tier"] = price_key
    base["band"] = band
    base["price_per_1m_yuan"] = price
    base["cost_yuan"] = round(cost, 6)
    return base


class LLMClient:
    """对 openai SDK 的一层薄封装：只负责调用与 usage 提取，不负责业务判断。"""

    def __init__(self, api_key: str, model: str, base_url: str = DEFAULT_BASE_URL,
                 timeout: float = 180.0) -> None:
        from openai import OpenAI

        self.model = model
        self.base_url = base_url
        self._client = OpenAI(api_key=api_key, base_url=base_url, timeout=timeout)

    def chat(self, messages: list[dict[str, Any]], tools: list[dict[str, Any]] | None = None,
             temperature: float = 0.0, max_tokens: int = 2000) -> dict[str, Any]:
        """调一次 chat completions，返回 {message, usage, raw}。"""
        kwargs: dict[str, Any] = {
            "model": self.model,
            "messages": messages,
            "temperature": temperature,
            "max_tokens": max_tokens,
        }
        if tools:
            kwargs["tools"] = tools
        resp = self._client.chat.completions.create(**kwargs)
        msg = resp.choices[0].message
        usage = {}
        if getattr(resp, "usage", None) is not None:
            usage = {
                "prompt_tokens": getattr(resp.usage, "prompt_tokens", 0),
                "completion_tokens": getattr(resp.usage, "completion_tokens", 0),
                "prompt_cache_hit_tokens": getattr(
                    getattr(resp.usage, "prompt_tokens_details", None), "cached_tokens", 0) or 0,
                "prompt_cache_miss_tokens": max(
                    0,
                    int(getattr(resp.usage, "prompt_tokens", 0) or 0)
                    - int(getattr(getattr(resp.usage, "prompt_tokens_details", None),
                                  "cached_tokens", 0) or 0),
                ),
            }
        model_reported = getattr(resp, "model", None) or self.model
        return {"message": msg, "usage": usage, "model_reported": model_reported}


def make_client(cfg: Config) -> LLMClient | None:
    """从配置构造客户端；密钥缺失返回 None（调用方负责报错/降级）。"""
    key = resolve_api_key(cfg)
    if not key:
        return None
    model = cfg.text("llm.agentModel", "") or cfg.text("llm.model", "deepseek-chat")
    base_url = cfg.text("llm.baseUrl", DEFAULT_BASE_URL)
    return LLMClient(api_key=key, model=model, base_url=base_url)
