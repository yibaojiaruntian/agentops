from agentops_agent.context import build_messages, check_no_leak, truncate_context


def test_normal_context_passes_leak_check():
    incident = {
        'title': '商品服务 p95 延迟超阈值',
        'service_name': 'product-service',
        'started_at': '2026-12-16 13:21:17',
        'severity': 'medium',
    }
    alerts = [{'alert_name': 'http_p95', 'service': 'product-service',
               'metric': 'p95_ms', 'value': 350.22, 'threshold': 200}]
    msgs = build_messages(incident, alerts)
    assert msgs[0]['role'] == 'system'
    assert msgs[1]['role'] == 'user'
    assert 'product-service' in msgs[1]['content']
    assert 'http_p95' in msgs[1]['content']
    assert check_no_leak(msgs[1]['content']) == []


def test_leak_words_are_detected():
    hits = check_no_leak('参考 label.json 与 root_cause_type')
    assert any('label.json' in h for h in hits)
    assert any('root_cause_type' in h for h in hits)


def test_experiment_log_redaction():
    from agentops_agent.context import redact_experiment_log

    raw = '正常行\n[2026-12-16] 注入故障 cpu 到 product-service intensity=0.7\n恢复完成\n'
    out = redact_experiment_log(raw)
    assert '注入故障' not in out
    assert '正常行' in out


def test_truncate_context_keeps_head_and_tail():
    text = 'a' * 10000 + 'TAIL'
    out = truncate_context(text, limit=200)
    assert len(out) <= 300
    assert '省略' in out


def test_messages_include_tool_observation_when_given():
    from agentops_agent.context import append_observation

    msgs = build_messages({'title': 't', 'service_name': 's'}, [])
    msgs2 = append_observation(msgs, 'query_metrics', '{"series": []}')
    assert len(msgs2) == len(msgs) + 2
    assert msgs2[-2]['role'] == 'assistant'
    assert msgs2[-1]['role'] == 'user'
    assert 'query_metrics' in msgs2[-1]['content']
