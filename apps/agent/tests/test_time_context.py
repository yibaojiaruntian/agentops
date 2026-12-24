from datetime import datetime

from agentops_agent.config import Config
from agentops_agent.context import SYSTEM_PROMPT, build_messages, parse_time
from agentops_agent.diagnose_api import time_window_settings
from agentops_agent.tool_registry import get_schemas

NOW = datetime(2026, 12, 24, 17, 58, 12)


def _system(incident, **kwargs):
    return build_messages(incident, [], now=NOW, **kwargs)[0]['content']


def test_injects_current_time_and_incident_effective_window():
    system = _system({'title': 't', 'service_name': 'gateway-service',
                      'started_at': '2026-12-24 17:55:18'})
    assert '2026-12-24 17:58:12' in system
    assert '事故开始时间：2026-12-24 17:55:18' in system
    assert '2026-12-24 17:54:18 ~ 2026-12-24 17:59:12' in system


def test_resolved_incident_anchors_window_end_to_resolved_at():
    system = _system({'title': 't', 'started_at': '2026-12-24T17:55:18',
                      'resolved_at': '2026-12-24T17:57:00'})
    assert '事故结束时间：2026-12-24 17:57:00（已解决）' in system
    assert '2026-12-24 17:54:18 ~ 2026-12-24 17:58:00' in system


def test_clamped_window_states_max_window_reason():
    system = _system({'title': 't', 'started_at': '2026-12-24 17:55:18',
                      'resolved_at': '2026-12-24 18:20:00'})
    assert '2026-12-24 17:54:18 ~ 2026-12-24 18:06:18' in system
    assert 'max_window' in system
    assert '截断' in system


def test_instruction_to_leave_time_params_empty_for_backend_injection():
    system = _system({'title': 't', 'started_at': '2026-12-24 17:55:18'})
    assert '不要传 start/end（留空）' in system
    assert '后端' in system
    for tool in ('query_metrics', 'query_logs', 'get_trace', 'query_alerts'):
        assert tool in system, tool
    assert '不要自行猜测当前时间或事故日期' in system


def test_requested_and_effective_window_both_rendered_and_explicit_reason():
    system = _system({'title': 't', 'started_at': '2026-12-24 17:55:18',
                      'resolved_at': '2026-12-24 18:20:00'})
    # 请求窗口结束时间 = resolved_at + post(60s) = 18:21:00；生效窗口被 max_window 截断为 18:06:18
    assert 'requestedWindow' in system
    assert '2026-12-24 17:54:18 ~ 2026-12-24 18:21:00' in system
    assert '2026-12-24 17:54:18 ~ 2026-12-24 18:06:18' in system
    assert '说明理由' in system


def test_build_messages_renders_round_budget():
    msgs = build_messages({'title': 't', 'started_at': '2026-12-24 17:55:18'}, [], now=NOW,
                          max_rounds=7)
    system = msgs[0]['content']
    assert '7' in system
    assert '预留 1 轮' in system or '至少预留 1 轮' in system


def test_missing_start_time_degrades_without_exception():
    system = _system({'title': 't', 'service_name': 's'})
    assert '2026-12-24 17:58:12' in system
    assert '不可用' in system
    assert '不要传 start/end（留空）' in system


def test_custom_margins_are_applied():
    system = _system({'title': 't', 'started_at': '2026-12-24 17:55:18'},
                     pre_margin_seconds=30, post_margin_seconds=30,
                     max_window_seconds=120)
    assert '2026-12-24 17:54:48 ~ 2026-12-24 17:57:48' in system


def test_parse_time_accepts_iso_variants_and_rejects_garbage():
    assert parse_time('2026-12-24T17:55:18') == datetime(2026, 12, 24, 17, 55, 18)
    assert parse_time('2026-12-24 17:55:18') == datetime(2026, 12, 24, 17, 55, 18)
    assert parse_time('2026-12-24T17:55:18+08:00') is not None
    assert parse_time('not-a-time') is None
    assert parse_time(None) is None


def test_system_prompt_constant_stays_base_prompt():
    assert '不要再调用任何工具' in SYSTEM_PROMPT
    assert '当前时间' not in SYSTEM_PROMPT


def test_tool_schemas_advise_leaving_time_params_empty():
    schemas = {s['function']['name']: s['function'] for s in get_schemas()}
    for name in ('query_metrics', 'query_logs', 'get_trace'):
        props = schemas[name]['parameters']['properties']
        assert '留空' in props['start']['description'], name
        assert '留空' in props['end']['description'], name
        assert '事故时间窗' in props['start']['description'], name


def test_time_window_settings_reads_config(tmp_path):
    (tmp_path / 'project.template.json').write_text(
        '{"agent": {"timeWindow": {"preMarginSeconds": 30, '
        '"postMarginSeconds": 30, "maxWindowSeconds": 120}}}',
        encoding='utf-8')
    assert time_window_settings(Config(tmp_path)) == {
        'pre_margin_seconds': 30,
        'post_margin_seconds': 30,
        'max_window_seconds': 120,
    }


def test_time_window_settings_defaults_when_missing(tmp_path):
    (tmp_path / 'project.template.json').write_text('{}', encoding='utf-8')
    assert time_window_settings(Config(tmp_path)) == {
        'pre_margin_seconds': 60,
        'post_margin_seconds': 60,
        'max_window_seconds': 600,
    }
