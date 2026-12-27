import csv, re
from pathlib import Path
base = Path('D:/graduation thesis/server-data-1217')
for name in ['exp_20261214_232053_L3_control_none', 'exp_20261214_231308_L3_net_loss_order-service']:
    d = base / name
    if not d.exists(): continue
    print(name)
    log = (d / 'experiment.log').read_text(encoding='utf-8', errors='replace')
    print([x for x in log.splitlines() if 'latency_ms' in x][-5:])
