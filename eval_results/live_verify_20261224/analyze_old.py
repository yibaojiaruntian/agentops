import csv, re
from pathlib import Path
base = Path('D:/graduation thesis/server-data-1217')
for name in ['exp_20261214_230554_L3_mem_order-service', 'exp_20261214_230746_L3_mem_product-service', 'exp_20261214_230015_L3_cpu_product-service']:
    d = base / name
    if not d.exists():
        continue
    log = (d / 'experiment.log').read_text(encoding='utf-8', errors='replace')
    m = re.findall(r'(avg_latency_ms: [0-9.]+|p95_latency_ms: [0-9.]+|total: [0-9]+|concurrency: [0-9]+|duration_s: [0-9]+)', log)
    maxv = {}
    with open(d / 'metrics.csv', encoding='utf-8', errors='replace') as f:
        rows = csv.reader(f)
        next(rows)
        for row in rows:
            if len(row) < 3:
                continue
            metric = row[1]
            if 'quantile="0.95"' not in metric:
                continue
            mt = re.search(r'service="([^"]+)"', metric)
            if not mt:
                continue
            try:
                v = float(row[2])
            except Exception:
                continue
            svc = mt.group(1)
            if v > maxv.get(svc, 0):
                maxv[svc] = v
    print(name, 'log=', m[-6:], 'max_p95=', {k: round(v, 3) for k, v in maxv.items()})
