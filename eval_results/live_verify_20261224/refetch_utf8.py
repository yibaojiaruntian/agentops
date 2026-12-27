import json, urllib.request
from pathlib import Path
base = Path('D:/graduation thesis/agentops/eval_results/live_verify_20261224')
token = (Path('D:/graduation thesis/agentops/.live_token').read_text(encoding='ascii').strip())
maps = [('cpu1', 16, 9022), ('cpu2', 17, 9024), ('mem1', 18, 9025), ('mem2', 19, 9032), ('net1', 20, 9033), ('net2', 21, 9034)]
def get_json(url, headers=None):
    req = urllib.request.Request(url, headers=headers or {})
    with urllib.request.urlopen(req, timeout=15) as resp:
        return json.loads(resp.read().decode('utf-8'))
for tag, task, inc in maps:
    py = get_json(f'http://127.0.0.1:8000/diagnose/{task}')
    (base / f'{tag}_py_result.json').write_text(json.dumps(py, ensure_ascii=False, indent=2), encoding='utf-8')
    h = {'Authorization': 'Bearer ' + token, 'X-Org-Id': '1'}
    rep = get_json(f'http://127.0.0.1:8088/api/incidents/{inc}/report', h)
    (base / f'{tag}_report.json').write_text(json.dumps(rep, ensure_ascii=False, indent=2), encoding='utf-8')
    steps = get_json(f'http://127.0.0.1:8088/api/incidents/{inc}/steps', h)
    (base / f'{tag}_steps.json').write_text(json.dumps(steps, ensure_ascii=False, indent=2), encoding='utf-8')
    print(tag, 'ok', py['data']['status'], rep['data']['verdict'])
