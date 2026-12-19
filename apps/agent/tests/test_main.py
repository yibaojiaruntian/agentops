from fastapi.testclient import TestClient

from agentops_agent.config import Config
from agentops_agent.main import app

client = TestClient(app)


def test_health_returns_envelope():
    res = client.get("/health")
    assert res.status_code == 200
    body = res.json()
    assert body["code"] == 0
    assert body["message"] == "ok"
    assert body["data"]["status"] == "UP"
    assert body["data"]["service"] == "agentops-agent"


def test_unknown_path_returns_unified_error():
    res = client.get("/nope")
    assert res.status_code == 404
    body = res.json()
    assert body["code"] == 40401
    assert body["data"] is None


def test_config_deep_merge(tmp_path):
    (tmp_path / "project.template.json").write_text(
        '{"llm":{"apiKey":"","model":"deepseek-chat"},"server":{"agentPort":8000}}',
        encoding="utf-8",
    )
    (tmp_path / "user.project.json").write_text('{"llm":{"apiKey":"sk-test"}}', encoding="utf-8")
    cfg = Config(tmp_path)
    assert cfg.text("llm.model") == "deepseek-chat"
    assert cfg.text("llm.apiKey") == "sk-test"
    assert cfg.integer("server.agentPort") == 8000
    assert cfg.llm_configured() is True


def test_placeholder_api_key_not_configured(tmp_path, monkeypatch):
    # 隔离：不读开发机真实的 .env 与进程环境变量
    monkeypatch.delenv("DEEPSEEK_API_KEY", raising=False)
    (tmp_path / "project.template.json").write_text("{}", encoding="utf-8")
    import json

    (tmp_path / "user.project.json").write_text(json.dumps({
        "llm": {"apiKey": "在这里填你的 key", "envFile": str(tmp_path / "nope.env")},
    }, ensure_ascii=False), encoding="utf-8")
    assert Config(tmp_path).llm_configured() is False
