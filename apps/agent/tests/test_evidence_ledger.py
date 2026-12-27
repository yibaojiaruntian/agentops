import json

from agentops_agent.evidence_ledger import Ledger


def test_tool_call_creates_step_and_evidence():
    ledger = Ledger()
    ledger.record(round_no=1, tool_name='query_metrics',
                  args={'service': 'product-service', 'metric': 'process_cpu_usage'},
                  observation=json.dumps({'series': [{'metric': 'process_cpu_usage'}]}),
                  supports='support')
    assert len(ledger.steps) == 1
    step = ledger.steps[0]
    assert step['round'] == 1
    assert step['tool'] == 'query_metrics'
    assert 'process_cpu_usage' in step['title'] or 'process_cpu_usage' in step['summary']
    assert len(ledger.evidence) == 1
    ev = ledger.evidence[0]
    assert ev['source'] == 'tool:query_metrics'
    assert ev['evidence_type'] == 'metric'
    assert ev['supports'] == 'support'
    assert step['evidence_refs']


def test_ledger_assigns_ids_by_stance():
    ledger = Ledger()
    ledger.record(1, 'query_metrics', {}, 'obs-1', supports='support')
    ledger.record(2, 'query_logs', {}, 'obs-2', supports='rule_out')
    ledger.record(3, 'get_trace', {}, 'obs-3', supports='not_obtained')
    ids = [e['id'] for e in ledger.evidence]
    assert ids[0].startswith('E')
    assert ids[1].startswith('X')
    assert ids[2].startswith('N')


def test_evidence_type_by_tool():
    from agentops_agent.evidence_ledger import evidence_type_for

    assert evidence_type_for('query_metrics') == 'metric'
    assert evidence_type_for('query_logs') == 'log'
    assert evidence_type_for('get_trace') == 'trace'
    assert evidence_type_for('get_service_state') == 'event'
    assert evidence_type_for('get_deploy_history') == 'event'
    assert evidence_type_for('query_alerts') == 'alert'
    assert evidence_type_for('get_topology') == 'topology'


def test_locator_prefers_provenance_query_and_time_range():
    """证据定位标识优先使用溯源中的查询条件与时间窗，便于回溯到具体实例与查询。"""
    ledger = Ledger()
    observation = json.dumps({
        'tool': 'query_logs', 'source': 'loki', 'matchCount': 0,
        'provenance': {'adapterType': 'loki', 'connectorId': 21,
                       'query': 'service="product-service"', 'timeRange': '默认窗口'}
    })
    ledger.record(1, 'query_logs', {'service': 'product-service'}, observation)
    locator = ledger.evidence[0]['locator']
    assert 'query=service="product-service"' in locator
    assert 'timeRange=默认窗口' in locator
    assert locator.startswith('round=1')


def test_locator_marks_partial_failure_reason():
    ledger = Ledger()
    observation = json.dumps({
        'tool': 'get_service_state', 'source': 'docker-state',
        'provenance': {'adapterType': 'docker-state', 'query': 'docker inspect x',
                       'partial': True, 'partialReason': 'Prometheus 指标暂不可用: 连接超时'}
    })
    ledger.record(2, 'get_service_state', {'service': 'x'}, observation)
    locator = ledger.evidence[0]['locator']
    assert 'partial=Prometheus 指标暂不可用: 连接超时' in locator


def test_locator_prefers_effective_window_over_time_range():
    ledger = Ledger()
    observation = json.dumps({
        'tool': 'query_logs', 'source': 'loki', 'matchCount': 0,
        'provenance': {'adapterType': 'loki', 'query': 'service="x"',
                       'timeRange': '默认窗口',
                       'effectiveWindow': '2026-12-22 08:56:07 ~ 2026-12-22 09:06:07'}
    })
    ledger.record(2, 'query_logs', {'service': 'x'}, observation)
    locator = ledger.evidence[0]['locator']
    assert 'query=service="x"' in locator
    assert 'effectiveWindow=2026-12-22 08:56:07 ~ 2026-12-22 09:06:07' in locator
    assert 'timeRange=' not in locator


def test_not_obtained_observation_recorded_with_reason():
    ledger = Ledger()
    observation = json.dumps({
        'tool': 'query_metrics', 'source': 'prometheus', 'series': [],
        'notObtained': True, 'notObtainedReason': 'retention_exceeded',
        'provenance': {'adapterType': 'prometheus', 'notObtained': True,
                       'notObtainedReason': 'retention_exceeded'}
    })
    ledger.record(3, 'query_metrics', {'service': 'x'}, observation)
    ev = ledger.evidence[0]
    assert ev['supports'] == 'not_obtained'
    assert ev['id'] == 'N1'
    assert ev['not_obtained_reason'] == 'retention_exceeded'
    assert 'notObtained=retention_exceeded' in ev['locator']


def test_locator_falls_back_to_args_when_no_provenance():
    ledger = Ledger()
    ledger.record(1, 'query_metrics', {'service': 'product-service', 'metric': 'up'},
                  json.dumps({'series': []}))
    locator = ledger.evidence[0]['locator']
    assert 'round=1' in locator
    assert 'product-service' in locator or 'up' in locator


def test_merge_model_evidence():
    ledger = Ledger()
    ledger.record(1, 'query_metrics', {}, 'obs-1')
    ledger.merge_model_evidence([
        {'source': 'traces.json', 'locator': 'loc-1', 'observation': 'obs-1'},
        {'source': 'metrics.csv', 'locator': 'loc-2', 'observation': 'obs-2'},
    ])
    # 工具观察形成的证据 + 模型结论里的证据
    assert len(ledger.evidence) >= 3


def test_salvage_keeps_evidence_ruled_out_and_not_obtained():
    ledger = Ledger()
    ledger.record(1, 'query_metrics', {'service': 'gateway-service'},
                  json.dumps({'series': [{'metric': 'p95_ms'}]}), supports='support')
    ledger.record(2, 'query_logs', {}, 'no errors', supports='rule_out')
    ledger.record(3, 'get_trace', {}, json.dumps({
        'notObtained': True, 'notObtainedReason': 'retention_exceeded'}), supports='support')
    salvaged = ledger.salvage()
    assert len(salvaged['evidence']) == 3
    assert salvaged['evidence'][0]['source'] == 'tool:query_metrics'
    assert len(salvaged['ruled_out']) == 1
    assert salvaged['not_obtained']
    assert 'retention_exceeded' in salvaged['not_obtained'][0]


def test_ledger_serializes():
    ledger = Ledger()
    ledger.record(1, 'query_metrics', {'service': 'x'}, 'obs')
    d = ledger.to_dict()
    assert 'steps' in d and 'evidence' in d
    assert json.dumps(d)


def test_normal_empty_query_is_not_marked_not_obtained():
    ledger = Ledger()
    ledger.record(1, 'query_logs', {'service': 'product-service'},
                  json.dumps({'tool': 'query_logs', 'source': 'loki', 'matchCount': 0,
                              'samples': [], 'error': None}))
    ev = ledger.evidence[0]
    assert ev['supports'] == 'support'
    assert ev['result_kind'] == 'normal_empty'
    assert 'not_obtained_reason' not in ev


def test_observed_query_has_observed_kind():
    ledger = Ledger()
    ledger.record(1, 'query_metrics', {'service': 'product-service'},
                  json.dumps({'tool': 'query_metrics', 'source': 'prometheus',
                              'seriesCount': 2, 'series': [{'metric': 'up'}]}))
    assert ledger.evidence[0]['result_kind'] == 'observed'


def test_rabbitmq_middleware_not_obtained_marks_not_obtained():
    ledger = Ledger()
    ledger.record(1, 'get_service_state', {'service': 'rabbitmq'}, json.dumps({
        'tool': 'get_service_state', 'source': 'docker-state', 'serviceStates': [],
        'middleware': {'service': 'rabbitmq', 'status': 'running', 'appRunning': False,
                       'queues': [], 'notObtained': True, 'reason': 'app_stopped'},
    }))
    ev = ledger.evidence[0]
    assert ev['supports'] == 'not_obtained'
    assert ev['result_kind'] == 'not_obtained'
    assert ev['not_obtained_reason'] == 'app_stopped'


def test_model_evidence_grounded_only_when_it_references_tool_observation():
    ledger = Ledger()
    ledger.record(1, 'query_metrics', {'service': 'product-service'},
                  json.dumps({'tool': 'query_metrics', 'source': 'prometheus',
                              'series': [{'metric': 'process_container_cpu_usage_seconds'}]}))
    locator = ledger.evidence[0]['locator']
    ledger.merge_model_evidence([
        {'source': 'query_metrics', 'locator': locator,
         'observation': 'process_container_cpu_usage_seconds 峰值 0.7'},
        {'source': 'invented-source', 'locator': 'round=9',
         'observation': '编造的依赖关系'},
    ])
    grounded, unknown = ledger.evidence[1], ledger.evidence[2]
    assert grounded['supports'] == 'support'
    assert grounded['grounding'] == 'grounded'
    assert grounded['grounded_ref'] == 'E01'
    assert unknown['supports'] == 'unknown'
    assert unknown['grounding'] == 'unknown'
    assert unknown['id'].startswith('U')


def test_salvage_keeps_grounding_marks():
    ledger = Ledger()
    ledger.record(1, 'query_metrics', {'service': 'x'}, json.dumps({'series': [{'metric': 'up'}]}))
    ledger.merge_model_evidence([{'source': 'fake', 'locator': 'x', 'observation': 'y'}])
    salvaged = ledger.salvage()
    assert any(e.get('grounding') == 'unknown' for e in salvaged['evidence'])
