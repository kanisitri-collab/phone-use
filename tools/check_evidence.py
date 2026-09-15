"""Check published measurement arithmetic and unchanged evidence-image hashes."""
import hashlib
import json
from pathlib import Path
import statistics

ROOT = Path(__file__).resolve().parents[1]
EVIDENCE = ROOT / 'evidence'

def require(condition, message):
    if not condition:
        raise SystemExit(message)

checked = 0
for path in sorted((EVIDENCE / 'traces').glob('*.json')):
    data = json.loads(path.read_text(encoding='utf-8'))
    rows = sorted(data['records'], key=lambda r: (r['start_ms'], -r['end_ms']))
    for row in rows:
        require(row['end_ms'] - row['start_ms'] == row['duration_ms'] >= 0, f'{path.name}: invalid duration')
    merged = []
    for row in rows:
        if merged and row['start_ms'] <= merged[-1][1]:
            merged[-1][1] = max(merged[-1][1], row['end_ms'])
        else:
            merged.append([row['start_ms'], row['end_ms']])
    total = sum(end - start for start, end in merged)
    require(total == data['native_union_ms'], f'{path.name}: native union does not match')
    # Completion timestamps and durations are rounded independently in the native log.
    # A child's reconstructed start can precede its parent by one millisecond.
    top = [row for row in rows if not any(parent is not row and parent['tool'] == 'run_actions'
           and parent['start_ms'] <= row['start_ms'] + 2
           and parent['end_ms'] >= row['end_ms'] - 2 for parent in rows)]
    require(len(top) == data['top_level_calls'], f'{path.name}: top-level count does not match')
    gaps = [b['start_ms'] - a['end_ms'] for a, b in zip(top, top[1:])]
    require(gaps == data['inter_call_gaps_ms'], f'{path.name}: request gaps do not match')
    require((statistics.median(gaps) if gaps else None) == data['median_gap_ms'], f'{path.name}: median gap does not match')
    outcome = data['outcome']
    if outcome.get('passed'):
        require(outcome['reported'] == outcome['observed'], f'{path.name}: successful exact-value outcome disagrees')
    checked += 1

historical = json.loads((EVIDENCE / 'historical-tests.json').read_text())
for run in historical['runs']:
    t = run['totals']
    require(t['passed'] + t['failures'] + t['errors'] + t['skipped'] == t['tests'], f"{run['build']}: test accounting does not match")

provenance = json.loads((EVIDENCE / 'provenance.json').read_text())
images = 0
for entry in provenance['sources']:
    if 'public_image' not in entry:
        continue
    image = EVIDENCE / entry['public_image']
    require(hashlib.sha256(image.read_bytes()).hexdigest() == entry['sha256'], f'{image.name}: evidence image changed')
    images += 1

pair = json.loads((EVIDENCE / 'capture-pair.json').read_text())
times = {sample['variant']: sample['elapsed_ms'] for sample in pair['samples']}
print(json.dumps({'trace_arithmetic_passed': checked, 'historical_test_totals_passed': len(historical['runs']),
                  'unchanged_image_hashes_passed': images,
                  'single_pair_capture_ratio': round(times['combined'] / times['clean'], 3)}))
