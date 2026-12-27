"""评测输入泄漏的回归测试（2026-12-26 阶段 A 发现）。"""
from __future__ import annotations

import json
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "src"))

from agentops_agent import context as ctxmod
from agentops_agent.eval import data_loader
from agentops_agent.eval.offline_gateway import OfflineSampleGateway

OPS_LOG = """[17:59:34] 步骤 5/6 恢复故障
[17:59:34] 执行: docker exec rabbitmq rabbitmqctl status
Status of node rabbit@cba31537f761 ...
Runtime

Plugins
Enabled plugin file: /etc/rabbitmq/enabled_plugins
 * rabbitmq_prometheus
 * rabbitmq_management_agent
[17:59:35] 执行: docker exec rabbitmq rabbitmqctl list_queues name messages_ready
[17:59:36] 压测汇总
---- 压测汇总 ----
total: 235
"""


def test_ops_action_block_is_dropped_whole():
    kept, dropped = data_loader.redact_experiment_log(OPS_LOG)
    joined = "\n".join(kept)
    assert "rabbitmqctl" not in joined
    assert "rabbitmq_prometheus" not in joined
    assert "Status of node rabbit@" not in joined
    assert "Enabled plugin file" not in joined
    # 动作行之后的正常内容必须保留
    assert "压测汇总" in joined
    assert dropped >= 6


def test_ops_action_block_does_not_leak_service_name():
    kept, _dropped = data_loader.redact_experiment_log(OPS_LOG)
    joined = "\n".join(kept).lower()
    assert "rabbitmq" not in joined


def test_leak_selfcheck_blocks_ops_commands():
    assert "docker exec" in ctxmod.check_no_leak("执行: docker exec rabbitmq rabbitmqctl status")
    assert "rabbitmqctl" in ctxmod.check_no_leak("rabbitmqctl status output")


def test_offline_query_logs_reports_not_obtained(tmp_path: Path):
    sample = tmp_path / "exp_20261226_010101_L3_none_none"
    sample.mkdir()
    (sample / "experiment.log").write_text(OPS_LOG, encoding="utf-8")
    (sample / "metrics.csv").write_text("timestamp,metric,value\n", encoding="utf-8")
    (sample / "docker_stats.csv").write_text("timestamp,container,cpu_percent\n", encoding="utf-8")
    (sample / "traces.json").write_text(json.dumps({"traces": {}}), encoding="utf-8")
    gateway = OfflineSampleGateway(sample)
    out = json.loads(gateway.call("query_logs", {"keywords": []}))
    assert out.get("notObtained") is True
    assert out.get("reason") == "sample_has_no_service_logs"
    assert out.get("matchCount") == 0
    assert out.get("logs") == []
    assert "rabbitmq" not in json.dumps(out, ensure_ascii=False)


def test_redaction_keeps_neutral_log_content():
    kept, _dropped = data_loader.redact_experiment_log(
        "chain: L3\nmethod: POST\ntotal: 235\nsuccess: 235\n"
    )
    assert any("total: 235" in k for k in kept)


def test_tool_summary_keeps_not_obtained_marker(tmp_path: Path, monkeypatch):
    """经 tools.query_logs 摘要后，未获取标注不能被丢掉。"""
    from agentops_agent import tools as tools_mod

    sample = tmp_path / "exp_20261226_010101_L3_none_none"
    sample.mkdir()
    (sample / "experiment.log").write_text(OPS_LOG, encoding="utf-8")
    (sample / "metrics.csv").write_text("timestamp,metric,value\n", encoding="utf-8")
    (sample / "docker_stats.csv").write_text("timestamp,container,cpu_percent\n", encoding="utf-8")
    (sample / "traces.json").write_text(json.dumps({"traces": {}}), encoding="utf-8")
    tools_mod.set_gateway(OfflineSampleGateway(sample))
    try:
        out = json.loads(tools_mod.query_logs())
    finally:
        tools_mod.set_gateway(None)
    assert out.get("notObtained") is True
    assert out.get("reason") == "sample_has_no_service_logs"
