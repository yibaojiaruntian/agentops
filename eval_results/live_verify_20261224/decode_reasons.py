import json
from pathlib import Path
base = Path('D:/graduation thesis/agentops/eval_results/live_verify_20261224')
def fix(s):
    try:
        return s.encode('latin-1').decode('utf-8')
    except Exception:
        return s
for tag in ['cpu1','cpu2','mem1','mem2','net1','net2']:
    py = json.loads((base / f'{tag}_py_result.json').read_text(encoding='utf-8-sig'))
    rep = py['data']['result']['report']
    print('---', tag)
    print(fix(rep.get('explanation') or '')[:420].replace('\n',' '))
