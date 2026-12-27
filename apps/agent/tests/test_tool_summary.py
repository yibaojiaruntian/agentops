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


def test_service_state_summary_includes_fault_evidence_fields(monkeypatch):
    import json

    import agentops_agent.tools as tools_mod

    recorded = []
    _use_gateway(monkeypatch, {
        'tool': 'get_service_state', 'mock': False, 'source': 'docker-state',
        'serviceStates': [
            {'service': 'product-service', 'status': 'running', 'restartCount': 0,
             'cpuPercent': 30.0, 'memoryMb': 2.0,
             'cpuWindowPeakPercent': 55.0, 'cpuPeerMedianPeakPercent': 20.0,
             'cpuRelativeRatio': 2.75, 'containerMemoryPeakMb': 350.0,
             'containerShmemPeakMb': 60.0, 'containerMemoryLimitMb': 380.0,
             'containerCpuUsagePeakCores': 0.7, 'containerCpuQuotaCores': 0.7,
             'containerCpuSaturationPeakPercent': 100.0, 'containerCpuPeerMedianPeakCores': 0.05,
             'containerCpuRelativeRatio': 14.0, 'containerCpuThrottledRatioPercent': 80.0,
             'mock': False},
            {'service': 'other-service', 'status': 'running', 'restartCount': 0,
             'cpuPercent': None, 'memoryMb': None, 'mock': False},
        ],
        'provenance': {'adapterType': 'docker-state', 'timeRangeSource': 'incident'},
    }, recorded)
    out = tools_mod.get_service_state('product-service')
    data = json.loads(out)
    first = data['serviceStates'][0]
    assert first['cpuWindowPeakPercent'] == 55.0
    assert first['cpuPeerMedianPeakPercent'] == 20.0
    assert first['cpuRelativeRatio'] == 2.75
    assert first['containerMemoryPeakMb'] == 350.0
    assert first['containerShmemPeakMb'] == 60.0
    assert first['containerMemoryLimitMb'] == 380.0
    assert first['containerCpuUsagePeakCores'] == 0.7
    assert first['containerCpuQuotaCores'] == 0.7
    assert first['containerCpuSaturationPeakPercent'] == 100.0
    assert first['containerCpuPeerMedianPeakCores'] == 0.05
    assert first['containerCpuRelativeRatio'] == 14.0
    assert first['containerCpuThrottledRatioPercent'] == 80.0
    assert data['provenance']['timeRangeSource'] == 'incident'
    second = data['serviceStates'][1]
    for key in ('cpuWindowPeakPercent', 'cpuPeerMedianPeakPercent', 'cpuRelativeRatio',
                'containerMemoryPeakMb', 'containerShmemPeakMb', 'containerMemoryLimitMb',
                'containerCpuUsagePeakCores', 'containerCpuQuotaCores',
                'containerCpuSaturationPeakPercent', 'containerCpuPeerMedianPeakCores',
                'containerCpuRelativeRatio', 'containerCpuThrottledRatioPercent'):
        assert key in second and second[key] is None, key


def test_service_state_summary_includes_rabbitmq_middleware(monkeypatch):
    import json

    import agentops_agent.tools as tools_mod

    recorded = []
    _use_gateway(monkeypatch, {
        'tool': 'get_service_state', 'mock': False, 'source': 'docker-state',
        'serviceStates': [],
        'middleware': {
            'service': 'rabbitmq', 'status': 'running', 'appRunning': False,
            'version': None, 'queues': [], 'notObtained': True,
            'reason': 'app_stopped', 'error': 'rabbitmq 应用未运行',
        },
    }, recorded)
    data = json.loads(tools_mod.get_service_state('rabbitmq'))
    mw = data['middleware']
    assert mw['service'] == 'rabbitmq'
    assert mw['status'] == 'running'
    assert mw['appRunning'] is False
    assert mw['queues'] == []
    assert mw['notObtained'] is True
    assert mw['reason'] == 'app_stopped'


def test_service_state_summary_includes_host_block(monkeypatch):
    import json

    import agentops_agent.tools as tools_mod

    recorded = []
    _use_gateway(monkeypatch, {
        'tool': 'get_service_state', 'mock': False, 'source': 'docker-state',
        'serviceStates': [],
        'host': {
            'load1': 1.83, 'load5': 1.52, 'load15': 1.2, 'cpuCores': 2,
            'cpuPercent': 91.5, 'memTotalMb': 3623, 'memAvailableMb': 1010,
            'swapTotalMb': 2048, 'swapUsedMb': 0, 'notObtained': False,
            'reason': None, 'error': None,
        },
    }, recorded)
    data = json.loads(tools_mod.get_service_state('host'))
    host = data['host']
    assert host['load1'] == 1.83
    assert host['cpuCores'] == 2
    assert host['cpuPercent'] == 91.5
    assert host['swapUsedMb'] == 0
    assert host['notObtained'] is False
    assert 'serviceStates' in data and data['serviceStates'] == []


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


def test_trace_summary_includes_span_details_and_by_service(monkeypatch):
    import json

    import agentops_agent.tools as tools_mod

    recorded = []
    trace = {
        'traceId': 't-1', 'service': 'gateway-service', 'spanCount': 3,
        'durationMs': 300, 'hasError': True,
        'spans': [
            {'spanId': 's1', 'parentSpanId': '', 'service': 'gateway-service',
             'spanName': 'POST /api/order', 'durationMs': 300, 'selfTimeMs': 220,
             'errorType': '', 'startOffsetMs': 0},
            {'spanId': 's2', 'parentSpanId': 's1', 'service': 'order-service',
             'spanName': 'POST /order', 'durationMs': 80, 'selfTimeMs': 10,
             'errorType': '', 'startOffsetMs': 4},
            {'spanId': 's3', 'parentSpanId': 's2', 'service': 'product-service',
             'spanName': 'POST /product/stock/deduct', 'durationMs': 70,
             'selfTimeMs': 70, 'errorType': 'DataAccessException', 'startOffsetMs': 8},
        ],
    }
    _use_gateway(monkeypatch, {'tool': 'get_trace', 'mock': False,
                               'source': 'log-trace', 'traces': [trace]}, recorded)
    data = json.loads(tools_mod.get_trace(service='gateway-service'))
    assert len(data['traces'][0]['spans']) == 3
    assert data['traces'][0]['spans'][2]['selfTimeMs'] == 70
    by = {x['service']: x for x in data['byService']}
    assert by['gateway-service']['totalSelfTimeMs'] == 220.0
    assert by['product-service']['totalSelfTimeMs'] == 70.0
    assert by['product-service']['errorTypes'] == {'DataAccessException': 1}
    assert data['byService'][0]['service'] == 'gateway-service'


def test_trace_summary_caps_spans_per_trace(monkeypatch):
    import json

    import agentops_agent.tools as tools_mod

    recorded = []
    spans = [{'spanId': 's' + str(i), 'parentSpanId': '', 'service': 'gateway-service',
              'spanName': 'GET /x', 'durationMs': 10, 'selfTimeMs': 10,
              'errorType': '', 'startOffsetMs': 0} for i in range(25)]
    trace = {'traceId': 't-1', 'service': 'gateway-service', 'spanCount': 25,
             'durationMs': 10, 'hasError': False, 'spans': spans}
    _use_gateway(monkeypatch, {'tool': 'get_trace', 'mock': False,
                               'source': 'log-trace', 'traces': [trace]}, recorded)
    data = json.loads(tools_mod.get_trace())
    assert len(data['traces'][0]['spans']) == 20
    assert data['byService'][0]['spanCount'] == 25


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


def test_metrics_summary_keeps_high_signature_series(monkeypatch):
    recorded = []
    series = []
    for i in range(5):
        series.append({'metric': 'http_server_requests_seconds',
                       'labels': {'status': '404', 'quantile': '0.95', 'slot': i},
                       'points': [{'timestampEpochSecond': 1, 'value': 0.0},
                                  {'timestampEpochSecond': 2, 'value': 0.0}]})
    for i in range(8):
        series.append({'metric': 'http_server_requests_seconds',
                       'labels': {'status': '200', 'slot': i},
                       'points': [{'timestampEpochSecond': 1, 'value': 0.001},
                                  {'timestampEpochSecond': 2, 'value': 0.002}]})
    series.append({'metric': 'http_server_requests_seconds',
                   'labels': {'status': '200', 'uri': '/api/product/1', 'quantile': '0.95'},
                   'points': [{'timestampEpochSecond': 1, 'value': 0.4},
                              {'timestampEpochSecond': 2, 'value': 0.407}]})
    series.append({'metric': 'http_server_requests_seconds',
                   'labels': {'status': '500', 'slot': 'x'},
                   'points': [{'timestampEpochSecond': 1, 'value': 0.0},
                              {'timestampEpochSecond': 2, 'value': 0.0}]})
    _use_gateway(monkeypatch, {'tool': 'query_metrics', 'mock': False,
                              'source': 'prometheus', 'series': series}, recorded)
    import json

    out = query_metrics('gateway-service', 'http_server_requests_seconds')
    data = json.loads(out)
    assert data['seriesCount'] == 15
    assert data['omittedSeriesCount'] == 10
    assert len(data['series']) == 5
    assert data['series'][0]['labels']['uri'] == '/api/product/1'
    assert data['series'][0]['max'] == 0.407


def test_metrics_summary_all_zero_series_keep_order_and_limit(monkeypatch):
    recorded = []
    series = [{'metric': 'http_server_requests_seconds',
               'labels': {'slot': i},
               'points': [{'timestampEpochSecond': 1, 'value': 0.0},
                          {'timestampEpochSecond': 2, 'value': 0.0}]} for i in range(8)]
    _use_gateway(monkeypatch, {'tool': 'query_metrics', 'mock': False,
                              'source': 'prometheus', 'series': series}, recorded)
    import json

    data = json.loads(query_metrics('gateway-service', 'http_server_requests_seconds'))
    assert len(data['series']) == 5
    assert data['omittedSeriesCount'] == 3
    assert [s['labels']['slot'] for s in data['series']] == [0, 1, 2, 3, 4]


def test_alert_observation_includes_structured_alert_fields(monkeypatch):
    import json

    import agentops_agent.tools as tools_mod

    recorded = []
    _use_gateway(monkeypatch, {
        'tool': 'query_alerts', 'mock': False, 'source': 'alert-history',
        'alerts': [{'fingerprint': 'alert-11', 'alertName': 'ServiceP95LatencyHigh',
                    'service': 'product-service', 'severity': 'high', 'status': 'firing',
                    'startsAt': '2026-12-16T21:20:02', 'endsAt': None,
                    'rule': 'http_latency', 'metric': 'p95_ms', 'value': 350.0,
                    'threshold': 200.0, 'scale': 1000.0, 'summary': 'product p95',
                    'labels': {'service': 'product-service', 'rule': 'http_latency',
                               'incidentId': '9002'}}],
    }, recorded)
    data = json.loads(tools_mod.query_alerts('product-service'))
    assert data['alertCount'] == 1
    item = data['alerts'][0]
    assert item['rule'] == 'http_latency'
    assert item['metric'] == 'p95_ms'
    assert item['value'] == 350.0
    assert item['threshold'] == 200.0
    assert item['scale'] == 1000.0
    assert item['labels']['incidentId'] == '9002'


def test_gateway_error_is_preserved_in_summary(monkeypatch):
    import json

    import agentops_agent.tools as tools_mod

    recorded = []
    _use_gateway(monkeypatch, {'tool': 'get_trace', 'mock': True,
                               'source': 'trace', 'traces': [], 'error': '上游超时'}, recorded)
    out = tools_mod.get_trace(service='payment-service')
    data = json.loads(out)
    assert data['error'] == '上游超时'
