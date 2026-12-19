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
