import json
from pathlib import Path
import sys
sys.path.insert(0, 'D:/graduation thesis/agentops/apps/agent/src')
from agentops_agent.eval import scoring

base = Path('D:/graduation thesis/agentops/eval_results/live_verify_20261224')
offline = json.loads((base / 'offline_rule_llm' / 'per_sample.json').read_text(encoding='utf-8-sig'))

mapping = [
    ('incident_20261224_211237', 'cpu1'),
    ('incident_20261224_211957', 'cpu2'),
    ('incident_20261224_213247', 'mem1'),
    ('incident_20261224_213837', 'mem2'),
    ('incident_20261224_214427', 'net1'),
    ('incident_20261224_214857', 'net2'),
]
live_rows = []
print('=== LIVE AGENT ===')
for sample_id, tag in mapping:
    sample = Path('D:/graduation thesis/server-data-live') / sample_id
    label = scoring.load_label(sample)
    py = json.loads((base / f'{tag}_py_result.json').read_text(encoding='utf-8-sig'))
    result = py['data']['result']
    report = result['report']
    conclusion = dict(report)
    conclusion['cost_yuan'] = result.get('cost') or 0.0
    conclusion['duration_ms'] = result.get('durationMs') or 0
    score = scoring.score_trials([conclusion], label)
    live_rows.append({'method': 'live_agent', 'sampleId': sample_id, 'relation': scoring.alert_relation(label), 'score': score})
    t = score['trials'][0]
    print(f"{sample_id} [{tag}] rel={t['alert_relation']} exp={t['expected_service']}/{t['expected_fault_type']} got={t['got_service']}/{t['got_fault_type']} raw={t['got_raw_fault_type']} verdict={t['verdict']} conf={t['confidence']} schema={t['schema_type_match']} lab={t['lab_type_match']} abstain={t['abstained']} evid={t['evidence_count']} cost={t['cost_yuan']} dur={t['duration_ms']}")

print('\n=== OFFLINE rule/llm per sample ===')
for method in ('rule', 'llm'):
    for row in offline:
        if row['method'] != method:
            continue
        t = row['score']['trials'][0]
        sid = row['sampleId']
        c = row['score']['conclusions'][0]
        print(f"{method} {sid} rel={row.get('relation')} exp={t['expected_service']}/{t['expected_fault_type']} got={t['got_service']}/{t['got_fault_type']} raw={t['got_raw_fault_type']} verdict={t['verdict']} conf={t['confidence']} schema={t['schema_type_match']} lab={t['lab_type_match']} abstain={t['abstained']} evid={t['evidence_count']} cost={t['cost_yuan']} dur={t['duration_ms']} expl={(c.get('explanation') or '')[:120]}")

# aggregates
rule_rows = [r for r in offline if r['method'] == 'rule']
llm_rows = [r for r in offline if r['method'] == 'llm']
aggs = {
    'rule': scoring.aggregate(rule_rows, 'rule'),
    'llm': scoring.aggregate(llm_rows, 'llm'),
    'live_agent': scoring.aggregate(live_rows, 'live_agent'),
}
print('\n=== AGGREGATES ===')
for name, agg in aggs.items():
    print(name, json.dumps({k: agg[k] for k in ['n_samples','root_cause_service_hit_rate','schema_type_hit_rate','lab_type_hit_rate','both_hit_rate','both_lab_hit_rate','abstain_rate','misdiagnosis_rate','evidence_count_avg','cost_yuan_total','duration_ms_avg']}, ensure_ascii=False))
    print(' by_relation', json.dumps(agg['by_relation'], ensure_ascii=False))
(base / 'live_agent_per_sample.json').write_text(json.dumps(live_rows, ensure_ascii=False, indent=2), encoding='utf-8')
(base / 'three_way_summary.json').write_text(json.dumps({'granularity': __import__('agentops_agent.eval.runner', fromlist=['GRANULARITY']).GRANULARITY, 'methods': aggs}, ensure_ascii=False, indent=2), encoding='utf-8')
