
from agentops_agent.config import default_config_dir


def test_default_config_dir_points_to_repo_config(monkeypatch):
    monkeypatch.delenv('AGENTOPS_CONFIG', raising=False)
    d = default_config_dir()
    # .../agentops/apps/agent/src/agentops_agent/config.py -> .../agentops/config
    assert d.name == 'config'
    assert (d.parent / 'apps' / 'agent').exists(), d
