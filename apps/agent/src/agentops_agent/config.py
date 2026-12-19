"""配置读取：config/project.template.json 与 config/user.project.json 深合并。

- 路径：环境变量 AGENTOPS_CONFIG 指向 user.project.json（或 config 目录），
  未设置时取仓库根下的 config/。
- 不在 import 时读取；只在构造 Config 时读取。
"""
from __future__ import annotations

import json
import os
from pathlib import Path
from typing import Any

PLACEHOLDER_MARK = "在这里填"


def _deep_merge(base: dict[str, Any], over: dict[str, Any]) -> dict[str, Any]:
    out = dict(base)
    for k, v in over.items():
        if isinstance(out.get(k), dict) and isinstance(v, dict):
            out[k] = _deep_merge(out[k], v)
        else:
            out[k] = v
    return out


def _load_json(path: Path) -> dict[str, Any]:
    if not path.exists():
        return {}
    return json.loads(path.read_text(encoding="utf-8"))


def default_config_dir() -> Path:
    env = os.environ.get("AGENTOPS_CONFIG")
    if env:
        p = Path(env)
        return p.parent if p.is_file() else p
    src = Path(__file__).resolve()
    # apps/agent/src/agentops_agent/config.py -> parents[4] = 仓库根（agentops/）
    # parents: [0]=agentops_agent [1]=src [2]=agent [3]=apps [4]=agentops
    return src.parents[4] / "config"


class Config:
    def __init__(self, config_dir: Path | None = None) -> None:
        self.dir = config_dir or default_config_dir()
        template = _load_json(self.dir / "project.template.json")
        user = _load_json(self.dir / "user.project.json")
        self.data: dict[str, Any] = _deep_merge(template, user)

    def text(self, path: str, default: str = "") -> str:
        cur: Any = self.data
        for seg in path.split("."):
            if not isinstance(cur, dict) or seg not in cur:
                return default
            cur = cur[seg]
        return cur if isinstance(cur, str) else default

    def integer(self, path: str, default: int = 0) -> int:
        cur: Any = self.data
        for seg in path.split("."):
            if not isinstance(cur, dict) or seg not in cur:
                return default
            cur = cur[seg]
        return cur if isinstance(cur, int) else default

    def llm_configured(self) -> bool:
        """LLM 是否可用：配置了 llm.apiKey，或在环境变量 / .env 里能找到密钥。"""
        key = self.text("llm.apiKey", "").strip()
        if key and PLACEHOLDER_MARK not in key and key != "***":
            return True
        from agentops_agent.llm_client import read_api_key

        env_name = self.text("llm.apiKeyEnv", "DEEPSEEK_API_KEY")
        env_file = self.text("llm.envFile", "D:/item/ops-agent/.env")
        return bool(read_api_key(env_file, env_name))
