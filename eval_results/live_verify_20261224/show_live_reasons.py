import json
from pathlib import Path
base = Path('D:/graduation thesis/agentops/eval_results/live_verify_20261224')
for tag in ['cpu1','cpu2','mem1','mem2','net1','net2']:
    py = json.loads((base / f'{tag}_py_result.json').read_text(encoding='utf-8-sig'))
    r = py['data']['result']
    rep = r['report']
    steps = r.get('steps') or []
    print('---', tag, 'steps=', len(steps), 'rounds=', max([s.get('round',0) for s in steps], default=0), 'cost=', r.get('cost'), 'dur=', r.get('durationMs'))
    print('verdict=', rep.get('verdict'), 'conf=', rep.get('confidence'), 'svc=', rep.get('root_cause_service'), 'type=', rep.get('fault_type'), 'raw=', rep.get('raw_fault_type'))
    print('expl=', (rep.get('explanation') or '')[:300].replace('\n',' '))
    print('evidence=', len(rep.get('evidence') or []), 'ruled_out=', len(rep.get('ruled_out') or []), 'not_obtained=', len(rep.get('not_obtained') or []))
