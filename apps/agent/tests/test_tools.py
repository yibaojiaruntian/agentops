import json

from agentops_agent.tool_registry import TOOLS, execute, get_schemas, tool


def test_schema_shape():
    schemas = get_schemas()
    assert schemas, '应至少注册了一个工具'
    for s in schemas:
        assert s['type'] == 'function'
        fn = s['function']
        assert fn['name'] and fn['description']
        assert fn['parameters']['type'] == 'object'
        assert isinstance(fn['parameters']['properties'], dict)


def test_registered_tools_present():
    names = {s['function']['name'] for s in get_schemas()}
    assert {'query_metrics', 'query_logs', 'get_service_state', 'get_trace',
            'get_deploy_history'} <= names


def test_alerts_and_topology_tools_registered():
    """告警查询与拓扑查询工具必须注册并声明参数 schema。"""
    names = {s['function']['name'] for s in get_schemas()}
    assert {'query_alerts', 'get_topology'} <= names
    for name in ('query_alerts', 'get_topology'):
        schema = next(s for s in get_schemas() if s['function']['name'] == name)
        assert schema['function']['parameters']['type'] == 'object'


def test_alerts_tool_calls_gateway_and_keeps_mock_flag(monkeypatch):
    recorded = []
    data = {'tool': 'query_alerts', 'mock': True, 'source': 'alert-source',
            'alerts': [{'fingerprint': 'fp-1', 'alertName': 'HighCpu',
                        'service': 'product-service', 'severity': 'critical',
                        'status': 'firing', 'startsAt': '2026-12-22T10:00:00',
                        'summary': 'CPU 持续高于阈值'}]}
    mod = _stub_gateway(monkeypatch, recorded, data)
    out = mod.query_alerts('product-service')
    assert recorded and recorded[0][0].endswith('/api/agent/tools/query_alerts')
    parsed = json.loads(out)
    assert parsed['mock'] is True
    assert parsed['alertCount'] == 1
    assert parsed['alerts'][0]['alertName'] == 'HighCpu'


def test_topology_tool_calls_gateway_and_keeps_mock_flag(monkeypatch):
    recorded = []
    data = {'tool': 'get_topology', 'mock': True, 'source': 'service-catalog',
            'topology': {'nodes': [], 'edges': [], 'source': 'service-catalog'}}
    mod = _stub_gateway(monkeypatch, recorded, data)
    out = mod.get_topology('gateway-service')
    assert recorded and recorded[0][0].endswith('/api/agent/tools/get_topology')
    parsed = json.loads(out)
    assert parsed['mock'] is True
    assert parsed['nodeCount'] == 0
    assert parsed['edgeCount'] == 0


def test_summary_preserves_provenance(monkeypatch):
    """溯源必须原样保留到工具观察里，供模型与复核看到证据来源与条件。"""
    recorded = []
    data = {'tool': 'query_logs', 'mock': False, 'source': 'loki',
            'logs': [], 'matchCount': 0, 'truncated': False,
            'provenance': {'adapterType': 'loki', 'connectorId': 21,
                           'connectorName': 'Loki 日志', 'environment': 'default',
                           'query': 'service="product-service"', 'timeRange': '默认窗口',
                           'timeRangeDefaulted': True, 'latencyMs': 37,
                           'partial': False, 'fetchedAt': '2026-12-22T10:00:00'}}
    mod = _stub_gateway(monkeypatch, recorded, data)
    out = mod.query_logs('product-service', 'error')
    parsed = json.loads(out)
    assert 'provenance' in parsed
    assert parsed['provenance']['connectorId'] == 21
    assert parsed['provenance']['environment'] == 'default'
    assert parsed['provenance']['query'] == 'service="product-service"'
    assert parsed['provenance']['timeRangeDefaulted'] is True


def test_summary_keeps_partial_failure_visible(monkeypatch):
    recorded = []
    data = {'tool': 'get_service_state', 'mock': False, 'source': 'docker-state',
            'serviceStates': [{'service': 'product-service', 'status': 'running',
                               'restartCount': 0, 'cpuPercent': 12.0, 'memoryMb': 200.0}],
            'provenance': {'adapterType': 'docker-state', 'partial': True,
                           'partialReason': 'Prometheus 指标暂不可用: 连接超时'}}
    mod = _stub_gateway(monkeypatch, recorded, data)
    out = mod.get_service_state('product-service')
    parsed = json.loads(out)
    assert parsed['provenance']['partial'] is True
    assert '连接超时' in parsed['provenance']['partialReason']


def test_summary_without_provenance_stays_valid(monkeypatch):
    """旧网关无溯源字段时摘要仍可用，不引入 provenance 键。"""
    recorded = []
    data = {'tool': 'query_logs', 'mock': False, 'source': 'logfile',
            'logs': [], 'matchCount': 0}
    mod = _stub_gateway(monkeypatch, recorded, data)
    out = mod.query_logs('product-service', '')
    parsed = json.loads(out)
    assert 'provenance' not in parsed


def test_summary_preserves_time_window_provenance_and_not_obtained(monkeypatch):
    recorded = []
    data = {
        'tool': 'query_metrics', 'mock': False, 'source': 'prometheus',
        'series': [], 'notObtained': True, 'notObtainedReason': 'retention_exceeded',
        'provenance': {
            'adapterType': 'prometheus', 'connectorId': 9,
            'connectorName': 'Prometheus 指标', 'environment': 'default',
            'query': 'process_cpu_usage{service="x"}', 'timeRange': 'start ~ end',
            'timeRangeDefaulted': False, 'timeRangeSource': 'incident',
            'requestedWindow': '2026-12-22 08:56:07 ~ 2026-12-22 09:08:07',
            'effectiveWindow': '2026-12-22 08:56:07 ~ 2026-12-22 09:06:07',
            'windowClamped': True, 'clampReason': 'max_window',
            'notObtained': True, 'notObtainedReason': 'retention_exceeded',
            'partial': False, 'latencyMs': 12, 'fetchedAt': '2026-12-22T09:10:00',
        },
    }
    mod = _stub_gateway(monkeypatch, recorded, data)
    out = mod.query_metrics('x', 'process_cpu_usage')
    parsed = json.loads(out)
    assert parsed['notObtained'] is True
    assert parsed['notObtainedReason'] == 'retention_exceeded'
    prov = parsed['provenance']
    assert prov['timeRangeSource'] == 'incident'
    assert prov['requestedWindow'].startswith('2026-12-22 08:56:07')
    assert prov['effectiveWindow'].endswith('09:06:07')
    assert prov['windowClamped'] is True
    assert prov['clampReason'] == 'max_window'
    assert prov['notObtained'] is True
    assert prov['notObtainedReason'] == 'retention_exceeded'


def test_submit_conclusion_registered_with_contract_schema():
    names = {s['function']['name'] for s in get_schemas()}
    assert 'submit_conclusion' in names
    schema = next(s for s in get_schemas() if s['function']['name'] == 'submit_conclusion')
    fn = schema['function']
    props = fn['parameters']['properties']
    for field in ('verdict', 'confidence', 'fault_type', 'root_cause_service',
                  'evidence', 'ruled_out', 'not_obtained', 'explanation', 'next_steps'):
        assert field in props, field
    for field in ('verdict', 'confidence', 'explanation'):
        assert field in fn['parameters']['required'], field
    assert set(props['verdict']['enum']) == {'likely', 'possible', 'unlikely', 'abstain'}
    assert set(props['confidence']['enum']) == {'strong', 'moderate', 'weak'}
    assert 'network' in props['fault_type']['enum']


def test_summary_preserves_alert_structured_fields(monkeypatch):
    recorded = []
    data = {'tool': 'query_alerts', 'mock': False, 'source': 'alert-history', 'alerts': [{
        'fingerprint': 'alert-9136', 'alertName': 'ServiceP95LatencyHigh',
        'service': 'gateway-service', 'severity': 'high', 'status': 'firing',
        'startsAt': '2026-12-24T19:15:37', 'endsAt': '2026-12-24T19:18:57',
        'metric': 'p95_ms', 'value': '403', 'threshold': '200', 'scale': '1000',
        'summary': 'gateway p95 高',
    }]}
    mod = _stub_gateway(monkeypatch, recorded, data)
    parsed = json.loads(mod.query_alerts('gateway-service'))
    alert = parsed['alerts'][0]
    assert alert['metric'] == 'p95_ms'
    assert alert['value'] == '403'
    assert alert['threshold'] == '200'
    assert alert['scale'] == '1000'
    assert alert['endsAt'] == '2026-12-24T19:18:57'


def test_gateway_400_error_guides_time_params_blank(monkeypatch):
    import agentops_agent.tools as tools_mod

    class Resp400:
        status_code = 400
        text = '{"code":40001,"message":"参数校验错误: end 不能晚于当前时间"}'

    monkeypatch.setattr('httpx.post', lambda *a, **k: Resp400())
    out = tools_mod.ConsoleGateway('http://x').call('query_metrics', {})
    assert out.startswith('Error')
    assert '400' in out
    assert '留空' in out and '时间' in out


def test_execute_unknown_tool_returns_available_list():
    out = execute('no_such_tool', {})
    assert 'Error' in out
    assert 'query_metrics' in out


def test_execute_never_raises():
    @tool('boom', '测试用：必定抛异常', {'type': 'object', 'properties': {}, 'required': []})
    def boom():
        raise RuntimeError('kaboom')

    out = execute('boom', {})
    assert 'Error' in out and 'kaboom' in out
    TOOLS.pop('boom', None)


def test_execute_truncates_long_output():
    @tool('verbose', '测试用：返回超长文本', {'type': 'object', 'properties': {}, 'required': []})
    def verbose():
        return 'x' * (20000)

    out = execute('verbose', {})
    assert len(out) < 9000
    assert '截断' in out
    TOOLS.pop('verbose', None)


def test_execute_non_dict_args_rejected():
    out = execute('query_metrics', ['not', 'a', 'dict'])
    assert 'Error' in out


class _GatewayResp:
    def __init__(self, data):
        self.status_code = 200
        self._data = data
        self.text = '{}'

    def json(self):
        return {'code': 0, 'message': 'ok', 'data': self._data}


def _stub_gateway(monkeypatch, recorded, data):
    import agentops_agent.tools as tools_mod

    gw = tools_mod.ConsoleGateway('http://x')

    def fake_post(url, json=None, timeout=None):
        recorded.append((url, json))
        return _GatewayResp(data)

    monkeypatch.setattr('httpx.post', fake_post)
    tools_mod.set_gateway(gw)
    return tools_mod


def test_skeleton_tools_go_through_gateway_and_keep_mock_flag(monkeypatch):
    cases = [
        ('get_service_state', {'service': 'product-service'},
         {'tool': 'get_service_state', 'source': 'service-state', 'mock': True,
          'serviceStates': [{'service': 'product-service', 'status': 'UNKNOWN',
                             'restartCount': 0, 'cpuPercent': None, 'memoryMb': None,
                             'mock': True}]}),
        ('get_trace', {'traceId': 't-1', 'service': 'product-service'},
         {'tool': 'get_trace', 'source': 'trace', 'mock': True,
          'traces': [{'traceId': 't-1', 'service': 'product-service',
                      'spanCount': 4, 'durationMs': 128, 'hasError': False}]}),
        ('get_deploy_history', {'service': 'product-service'},
         {'tool': 'get_deploy_history', 'source': 'deploy-history', 'mock': True,
          'deployments': []}),
    ]
    for name, args, data in cases:
        recorded = []
        tools_mod = _stub_gateway(monkeypatch, recorded, data)
        try:
            out = execute(name, args)
            payload = json.loads(out)
            assert payload.get('mock') is True, (name, payload)
            assert payload.get('tool') == name
            assert len(recorded) == 1
            url, body = recorded[0]
            assert url.endswith('/api/agent/tools/' + name)
            assert body.get('service') == 'product-service'
        finally:
            tools_mod.set_gateway(None)

    # get_trace 的 traceId / start / end 必须透传给网关，不能被静默丢弃
    recorded = []
    tools_mod = _stub_gateway(monkeypatch, recorded, cases[1][2])
    try:
        get_trace_out = execute('get_trace', {
            'traceId': 't-9', 'service': 'x',
            'start': '2026-12-20T15:00:00', 'end': '2026-12-20T16:00:00',
        })
        assert json.loads(get_trace_out)['traceCount'] == 1
        body = recorded[0][1]
        assert body.get('traceId') == 't-9'
        assert body.get('start') == '2026-12-20T15:00:00'
        assert body.get('end') == '2026-12-20T16:00:00'
    finally:
        tools_mod.set_gateway(None)


def test_gateway_sends_incident_header_only_when_present(monkeypatch):
    import agentops_agent.tools as tools_mod

    calls = []

    class Resp:
        status_code = 200
        text = '{}'

        def json(self):
            return {'code': 0, 'message': 'ok', 'data': {'tool': 'get_trace', 'mock': False}}

    def fake_post(url, json=None, timeout=None, headers=None):
        calls.append(headers)
        return Resp()

    monkeypatch.setattr('httpx.post', fake_post)
    tools_mod.ConsoleGateway('http://x', incident_id=42).call('get_trace', {})
    tools_mod.ConsoleGateway('http://x').call('get_trace', {})
    assert calls == [{'X-Incident-Id': '42'}, None]


def test_skeleton_tools_require_gateway_when_unset(monkeypatch):
    import agentops_agent.tools as tools_mod

    tools_mod.set_gateway(None)
    for name in ('get_service_state', 'get_trace', 'get_deploy_history'):
        out = execute(name, {'service': 'product-service'})
        assert out.startswith('Error'), (name, out)
        assert '网关' in out
