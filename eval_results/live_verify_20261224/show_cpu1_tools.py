import json
from pathlib import Path
base = Path('D:/graduation thesis/agentops/eval_results/live_verify_20261224')
for tag in ['cpu1']:
    py = json.loads((base / f'{tag}_py_result.json').read_text(encoding='utf-8-sig'))
    for s in py['data']['result']['steps']:
        print(s.get('round'), s.get('tool'), (s.get('title') or '')[:160])
