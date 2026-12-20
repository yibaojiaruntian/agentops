from agentops_agent import diagnose_api


def test_run_task_posts_steps_callback(monkeypatch):
    posted = []
    seen = {}

    class FakeLoopResult:
        pass

    def fake_run_loop(client, messages, service, max_rounds=5, max_budget=0.08,
                      base_url=None):
        import agentops_agent.tools as tools_mod
        seen['incident_id'] = getattr(tools_mod._gateway, 'incident_id', None)
        return {
            'report': {'verdict': 'likely', 'confidence': 'moderate',
                       'root_cause_service': 'payment-service', 'fault_type': 'cpu',
                       'explanation': 'x', 'next_steps': [], 'evidence': [],
                       'ledger': {'evidence': []}},
            'steps': [{'round': 1, 'title': 'query_metrics', 'tool': 'query_metrics',
                       'summary': 'obs', 'evidence_refs': 'E01'}],
            'cost': 0.01, 'model': 'deepseek-chat', 'rounds': 1,
        }

    monkeypatch.setattr(diagnose_api, 'make_client', lambda cfg: object())
    monkeypatch.setattr(diagnose_api.loop, 'run_loop', fake_run_loop)
    monkeypatch.setattr(diagnose_api, '_post_step', lambda url, token, step: posted.append(step))
    monkeypatch.setattr(diagnose_api, '_post_callback',
                        lambda url, token, payload: posted.append(payload))

    req = diagnose_api.DiagnoseRequest(
        incidentId=9003, taskId=6, incident={'title': 't', 'service_name': 'payment-service'},
        alerts=[], maxRounds=2, maxBudgetYuan=0.01,
        callback={'url': 'http://127.0.0.1:8088/api/internal/runs/6', 'token': 'tok'},
    )
    with diagnose_api._lock:
        diagnose_api._tasks['6'] = {'taskId': 6, 'status': 'QUEUED'}
    diagnose_api._run_task('6', req)

    steps = [p for p in posted if 'round' in p]
    assert len(steps) == 1
    assert steps[0]['tool'] == 'query_metrics'
    callbacks = [p for p in posted if 'status' in p]
    assert callbacks and callbacks[0]['status'] == 'COMPLETED'
    assert seen['incident_id'] == 9003
    from agentops_agent.tools import set_gateway
    set_gateway(None)
