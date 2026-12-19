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


def test_merge_model_evidence():
    ledger = Ledger()
    ledger.record(1, 'query_metrics', {}, 'obs-1')
    ledger.merge_model_evidence([
        {'source': 'traces.json', 'locator': 'loc-1', 'observation': 'obs-1'},
        {'source': 'metrics.csv', 'locator': 'loc-2', 'observation': 'obs-2'},
    ])
    # 工具观察形成的证据 + 模型结论里的证据
    assert len(ledger.evidence) >= 3


def test_ledger_serializes():
    ledger = Ledger()
    ledger.record(1, 'query_metrics', {'service': 'x'}, 'obs')
    d = ledger.to_dict()
    assert 'steps' in d and 'evidence' in d
    assert json.dumps(d)
