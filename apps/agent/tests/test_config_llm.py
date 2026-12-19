import json

from agentops_agent.config import Config


def _cfg(tmp_path, **extra):
    (tmp_path / 'project.template.json').write_text('{}', encoding='utf-8')
    (tmp_path / 'user.project.json').write_text(json.dumps(extra), encoding='utf-8')
    return Config(tmp_path)


def test_llm_configured_true_when_key_only_in_env_file(tmp_path, monkeypatch):
    monkeypatch.delenv('DEEPSEEK_API_KEY', raising=False)
    env_file = tmp_path / '.env'
    env_file.write_text('DEEPSEEK_API_KEY=sk-from-file\n', encoding='utf-8')
    cfg = _cfg(tmp_path, llm={'apiKey': '', 'apiKeyEnv': 'DEEPSEEK_API_KEY',
                              'envFile': str(env_file)})
    assert cfg.llm_configured() is True


def test_llm_configured_false_when_nothing_configured(tmp_path, monkeypatch):
    monkeypatch.delenv('DEEPSEEK_API_KEY', raising=False)
    cfg = _cfg(tmp_path, llm={'apiKey': '', 'apiKeyEnv': 'DEEPSEEK_API_KEY',
                              'envFile': str(tmp_path / 'nope.env')})
    assert cfg.llm_configured() is False
