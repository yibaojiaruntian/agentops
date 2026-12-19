
from agentops_agent.config import Config
from agentops_agent.llm_client import (
    estimate_cost,
    read_api_key,
    resolve_api_key,
    resolve_price,
)


def _cfg(tmp_path, **extra):
    (tmp_path / 'project.template.json').write_text('{}', encoding='utf-8')
    import json

    (tmp_path / 'user.project.json').write_text(json.dumps(extra), encoding='utf-8')
    return Config(tmp_path)


def test_read_api_key_from_env_file(tmp_path, monkeypatch):
    env_file = tmp_path / '.env'
    env_file.write_text('OTHER=1\nDEEPSEEK_API_KEY="sk-abc"\n', encoding='utf-8')
    monkeypatch.delenv('DEEPSEEK_API_KEY', raising=False)
    assert read_api_key(str(env_file), 'DEEPSEEK_API_KEY') == 'sk-abc'


def test_read_api_key_process_env_wins(tmp_path, monkeypatch):
    env_file = tmp_path / '.env'
    env_file.write_text('DEEPSEEK_API_KEY=from-file\n', encoding='utf-8')
    monkeypatch.setenv('DEEPSEEK_API_KEY', 'from-env')
    assert read_api_key(str(env_file), 'DEEPSEEK_API_KEY') == 'from-env'


def test_read_api_key_missing_returns_none(tmp_path, monkeypatch):
    monkeypatch.delenv('DEEPSEEK_API_KEY', raising=False)
    assert read_api_key(str(tmp_path / 'nope.env'), 'DEEPSEEK_API_KEY') is None


def test_resolve_api_key_priority_config_then_env(tmp_path, monkeypatch):
    monkeypatch.delenv('DEEPSEEK_API_KEY', raising=False)
    cfg = _cfg(tmp_path, llm={'apiKey': 'sk-config', 'apiKeyEnv': 'DEEPSEEK_API_KEY'})
    assert resolve_api_key(cfg) == 'sk-config'


def test_resolve_api_key_rejects_placeholder(tmp_path, monkeypatch):
    monkeypatch.delenv('DEEPSEEK_API_KEY', raising=False)
    # envFile 指向不存在的路径，避免测试读到开发机真实的 .env
    cfg = _cfg(tmp_path, llm={'apiKey': '在这里填你的 key', 'apiKeyEnv': 'DEEPSEEK_API_KEY',
                              'envFile': str(tmp_path / 'nope.env')})
    assert resolve_api_key(cfg) is None


def test_estimate_cost_idle_band(monkeypatch):
    from agentops_agent import llm_client

    monkeypatch.setattr(llm_client, 'is_peak', lambda now=None: False)
    usage = {'prompt_tokens': 1000, 'completion_tokens': 500}
    cost = estimate_cost(usage, 'deepseek-flash', 'https://api.deepseek.com')
    expected = 1000 / 1e6 * 1.0 + 500 / 1e6 * 4.0
    assert abs(cost['cost_yuan'] - expected) < 1e-9
    assert cost['band'] == 'idle'


def test_estimate_cost_uses_cache_split(monkeypatch):
    from agentops_agent import llm_client

    monkeypatch.setattr(llm_client, 'is_peak', lambda now=None: False)
    usage = {
        'prompt_tokens': 1000,
        'completion_tokens': 100,
        'prompt_cache_hit_tokens': 800,
        'prompt_cache_miss_tokens': 200,
    }
    cost = estimate_cost(usage, 'deepseek-flash', 'https://api.deepseek.com')
    expected = 800 / 1e6 * 0.02 + 200 / 1e6 * 1.0 + 100 / 1e6 * 4.0
    assert abs(cost['cost_yuan'] - expected) < 1e-9


def test_estimate_cost_non_official_is_none():
    cost = estimate_cost({'prompt_tokens': 1000, 'completion_tokens': 10}, 'deepseek-flash',
                         'https://relay.example.com')
    assert cost['cost_yuan'] is None


def test_resolve_price_unknown_model_falls_back_to_flash(monkeypatch):
    from agentops_agent import llm_client

    monkeypatch.setattr(llm_client, 'is_peak', lambda now=None: False)
    tier, price, band = resolve_price('some-model')
    assert tier == 'deepseek-flash'
    assert band == 'idle'
    assert price['output'] == 4.0
