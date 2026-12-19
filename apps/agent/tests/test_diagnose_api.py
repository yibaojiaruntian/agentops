
import pytest
from fastapi.testclient import TestClient

from agentops_agent import diagnose_api
from agentops_agent.main import app

client = TestClient(app)


@pytest.fixture(autouse=True)
def _reset():
    diagnose_api.reset_for_tests()
    yield
    diagnose_api.reset_for_tests()


def test_submit_returns_task_id_and_validates_incident():
    body = {
        'taskId': 1, 'incidentId': 9002, 'model': 'deepseek-chat',
        'incident': {'title': 't', 'service_name': 'product-service'},
        'alerts': [], 'maxRounds': 2, 'maxBudgetYuan': 0.01,
        'callback': {'url': 'http://127.0.0.1:8088/api/internal/runs/1', 'token': 'tok'},
    }
    res = client.post('/diagnose', json=body)
    assert res.status_code == 200
    payload = res.json()
    assert payload['code'] == 0
    assert payload['data']['taskId'] == 1


def test_submit_missing_fields_returns_40001():
    res = client.post('/diagnose', json={'incidentId': 9002})
    assert res.status_code == 400
    assert res.json()['code'] == 40001


def test_task_not_found_returns_40401():
    res = client.get('/diagnose/999')
    assert res.status_code == 404
    assert res.json()['code'] == 40401


def test_task_status_reports_queued():
    body = {
        'taskId': 5, 'incidentId': 9002, 'model': 'deepseek-chat',
        'incident': {'title': 't', 'service_name': 'product-service'},
        'alerts': [], 'maxRounds': 1, 'maxBudgetYuan': 0.01,
        'callback': {'url': 'http://127.0.0.1:1/none', 'token': 'tok'},
    }
    client.post('/diagnose', json=body)
    res = client.get('/diagnose/5')
    assert res.status_code == 200
    assert res.json()['data']['taskId'] == 5
    assert res.json()['data']['status'] in ('QUEUED', 'RUNNING', 'COMPLETED', 'FAILED')
