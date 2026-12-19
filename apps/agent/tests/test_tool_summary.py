from agentops_agent.tools import query_logs, query_metrics


class _Resp:
    def __init__(self, data):
        self.status_code = 200
        self._data = data
        self.text = '{}'

    def json(self):
        return {'code': 0, 'message': 'ok', 'data': self._data}


def _use_gateway(monkeypatch, data, recorded):
    import agentops_agent.tools as tools_mod

    gw = tools_mod.ConsoleGateway('http://x')

    def fake_post(url, json=None, timeout=None):
        recorded.append(json)
        return _Resp(data)

    monkeypatch.setattr('httpx.post', fake_post)
    tools_mod.set_gateway(gw)


def test_metrics_observation_is_compact_summary_not_full_series(monkeypatch):
    recorded = []
    series = [{'metric': 'http_server_requests_seconds',
               'labels': {'application': 'payment-service'},
               'points': [{'timestampEpochSecond': i, 'value': 0.1 + i} for i in range(200)]}]
    _use_gateway(monkeypatch, {'tool': 'query_metrics', 'mock': False,
                              'source': 'prometheus', 'series': series}, recorded)
    out = query_metrics('payment-service', 'http_server_requests_seconds')
    assert len(out) < 2000
    import json

    data = json.loads(out)
    assert data['seriesCount'] == 1
    s = data['series'][0]
    assert 'points' not in s or len(s['points']) <= 3
    assert s['first'] is not None and s['last'] is not None
    assert s['min'] is not None and s['max'] is not None


def test_logs_observation_is_compact(monkeypatch):
    recorded = []
    logs = [{'service': 'payment-service', 'file': 'app.log', 'lineNumber': i,
             'timestamp': '2026-12-16T13:00:00', 'message': 'x' * 300} for i in range(50)]
    _use_gateway(monkeypatch, {'tool': 'query_logs', 'mock': False,
                              'source': 'logfile', 'logs': logs, 'matchCount': 50}, recorded)
    out = query_logs('payment-service', 'error')
    assert len(out) < 2000
    import json

    data = json.loads(out)
    assert data['matchCount'] == 50
    assert len(data['samples']) <= 3

def test_service_state_observation_is_compact(monkeypatch):
    import json

    import agentops_agent.tools as tools_mod

    recorded = []
    _use_gateway(monkeypatch, {'tool': 'get_service_state', 'mock': True,
                               'source': 'service-state',
                               'serviceStates': [{'service': 'payment-service', 'status': 'UNKNOWN',
                                                  'restartCount': 0, 'cpuPercent': None,
                                                  'memoryMb': None, 'mock': True}] * 30}, recorded)
    out = tools_mod.get_service_state('payment-service')
    data = json.loads(out)
    assert data['mock'] is True
    assert data['stateCount'] == 30
    assert len(data['serviceStates']) == 10
    assert data['serviceStates'][0]['mock'] is True


def test_trace_observation_is_compact(monkeypatch):
    import json

    import agentops_agent.tools as tools_mod

    recorded = []
    traces = [{'traceId': 't-' + str(i), 'service': 'payment-service',
               'spanCount': 4, 'durationMs': 100 + i, 'hasError': False} for i in range(25)]
    _use_gateway(monkeypatch, {'tool': 'get_trace', 'mock': False,
                               'source': 'trace', 'traces': traces}, recorded)
    out = tools_mod.get_trace(service='payment-service')
    data = json.loads(out)
    assert data['mock'] is False
    assert data['traceCount'] == 25
    assert len(data['traces']) == 10
    assert data['traces'][0]['traceId'] == 't-0'


def test_deploy_observation_is_compact(monkeypatch):
    import json

    import agentops_agent.tools as tools_mod

    recorded = []
    deployments = [{'service': 'payment-service', 'version': 'v' + str(i),
                    'changedAt': '2026-12-16T13:00:00', 'summary': 'x' * 500} for i in range(15)]
    _use_gateway(monkeypatch, {'tool': 'get_deploy_history', 'mock': True,
                               'source': 'deploy-history', 'deployments': deployments}, recorded)
    out = tools_mod.get_deploy_history('payment-service')
    data = json.loads(out)
    assert data['mock'] is True
    assert data['deploymentCount'] == 15
    assert len(data['deployments']) == 10
    assert len(data['deployments'][0]['summary']) == 300


def test_gateway_error_is_preserved_in_summary(monkeypatch):
    import json

    import agentops_agent.tools as tools_mod

    recorded = []
    _use_gateway(monkeypatch, {'tool': 'get_trace', 'mock': True,
                               'source': 'trace', 'traces': [], 'error': '上游超时'}, recorded)
    out = tools_mod.get_trace(service='payment-service')
    data = json.loads(out)
    assert data['error'] == '上游超时'
