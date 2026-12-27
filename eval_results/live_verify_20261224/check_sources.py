import json
from pathlib import Path
base = Path('D:/graduation thesis/agentops/eval_results/live_verify_20261224')
for tag in ['cpu1','mem1','net1','net2']:
    steps = json.loads((base / f'{tag}_steps.json').read_text(encoding='utf-8'))['data']
    print('===', tag, 'steps=', len(steps))
    seen = set()
    for s in steps:
        tool = s.get('tool') or (s.get('title') or '').split(':')[0]
        if tool in seen: continue
        seen.add(tool)
        txt = s.get('summary') or ''
        try:
            j = json.loads(txt)
            keys = {k: j.get(k) for k in ('tool','source','mock','traceCount','spanCount','stateCount','alertCount','series','notObtained') if k in j}
            prov = j.get('provenance') or {}
            keys['provenance'] = {k: prov.get(k) for k in ('adapterType','connectorName','timeRangeSource','windowClamped','notObtained','partial') if k in prov}
            print(tool, json.dumps(keys, ensure_ascii=False)[:300])
        except Exception:
            print(tool, txt[:160])
