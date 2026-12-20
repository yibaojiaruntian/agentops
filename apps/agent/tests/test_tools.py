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
