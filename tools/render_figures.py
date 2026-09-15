"""Render the README's measurement figures as self-contained SVG, using only stdlib."""
import hashlib
import json
from pathlib import Path
from xml.sax.saxutils import escape

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / 'docs/assets'
OUT.mkdir(parents=True, exist_ok=True)
BLUE, TEAL, INK, MUTED, GRID = '#2468c9', '#188778', '#192534', '#546273', '#dce3eb'

def text(x, y, value, size=17, fill=INK, weight=400, anchor='start'):
    return f'<text x="{x}" y="{y}" font-size="{size}" fill="{fill}" font-weight="{weight}" text-anchor="{anchor}">{escape(str(value))}</text>'

def rect(x,y,w,h,fill,rx=0):
    return f'<rect x="{x:.3f}" y="{y:.3f}" width="{w:.3f}" height="{h:.3f}" fill="{fill}" rx="{rx}"/>'

def line(x1,y1,x2,y2,color=GRID,width=1):
    return f'<line x1="{x1:.3f}" y1="{y1:.3f}" x2="{x2:.3f}" y2="{y2:.3f}" stroke="{color}" stroke-width="{width}"/>'

def svg(name, height, title, description, elements):
    body = (f'<svg xmlns="http://www.w3.org/2000/svg" width="1080" height="{height}" viewBox="0 0 1080 {height}" role="img" aria-labelledby="title desc">'
            f'<title id="title">{escape(title)}</title><desc id="desc">{escape(description)}</desc>'
            '<g font-family="Arial, Helvetica, sans-serif">' + rect(0,0,1080,height,'#ffffff') + ''.join(elements) + '</g></svg>')
    (OUT/name).write_text(body+'\n', encoding='utf-8')

pair_path = ROOT/'evidence/capture-pair.json'
trace_path = ROOT/'evidence/traces/beta11-clean-clock.json'
pair = json.loads(pair_path.read_text())
trace = json.loads(trace_path.read_text())
samples = {v['variant']:v for v in pair['samples']}
native = trace['native_union_ms']/1000
total = trace['ui_displayed_seconds']
residual = total-native

e=[text(38,46,'Capture got faster. The task still took 100 seconds.',27,weight=700),
   text(38,78,'Two measurements from the clean-capture iteration',17,MUTED),
   rect(32,105,486,315,'#f5f8fc',12),rect(538,105,510,315,'#f5f8fc',12),
   text(54,138,'ONE SCREEN OBSERVATION',14,MUTED,700),
   text(560,138,'ONE CHATGPT CLOCK TASK',14,MUTED,700)]
x0, scale = 54, 426/1500
for y, variant, label, color in [(192,'combined','Tree + annotated image',BLUE),(287,'clean','Clean native image',TEAL)]:
    value=samples[variant]['elapsed_ms']
    e += [text(54,y-17,label,17,weight=600),rect(x0,y,value*scale,25,color,3),
          text(x0+value*scale+9,y+19,f'{value:,.1f} ms',16,color,700)]
for value in [0,500,1000,1500]:
    x=x0+value*scale
    e += [line(x,337,x,344),text(x,363,f'{value:,}',13,MUTED,anchor='middle')]
e += [line(x0,337,x0+426,337),text(54,395,'5.986× faster in this same-screen pair',16,TEAL,700)]
e += [text(560,190,f'{total} s',44,weight=700),text(704,187,'10 phone requests',18,MUTED)]
tx,tw=560,458
e += [rect(tx,222,tw*native/total,36,BLUE),rect(tx+tw*native/total,222,tw*residual/total,36,'#c5ceda')]
for value in [0,20,40,60,80,100]:
    x=tx+tw*value/total
    e += [line(x,260,x,267),text(x,287,str(value),13,MUTED,anchor='middle')]
e += [text(1018,308,'seconds',13,MUTED,anchor='end'),
      rect(560,325,12,12,BLUE),text(580,337,f'{native:.3f} s inside phone handlers',16),
      rect(560,355,12,12,'#c5ceda'),text(580,367,f'{residual:.3f} s outside those handlers',16),
      text(580,394,'The remaining time was not attributed by layer.',14,MUTED),
      text(38,453,'Left: one local pair; clean 1080 × 2400, combined 315 × 700. The returned content differed.',15,MUTED),
      text(38,481,'Right: a separate beta11 task, Astra Light / Standard. Task time is ChatGPT’s displayed duration.',15,MUTED)]
svg('capture-and-task.svg',506,'Capture improvement and the remaining task time',
    'One local same-screen pair took1245.1ms for combined tree and image versus208ms for clean native capture. A separate100-second Clock task had1.513seconds of native handlers and98.487seconds outside those handlers. That residual is not a model-inference measurement.',e)

rows=trace['records']; left,right,axis=56,1020,194
px=lambda ms:left+(right-left)*ms/(total*1000)
e=[text(38,46,'A 100-second task, seen from the phone',27,weight=700),
   text(38,77,'Each marker is a request start. Labels show time inside that native handler.',17,MUTED),
   line(left,axis,right,axis,'#aab7c8',3)]
for sec in range(0,101,10):
    x=px(sec*1000)
    e += [line(x,axis-8,x,axis+8,'#aab7c8'),text(x,axis+34,str(sec),13,MUTED,anchor='middle')]
labels={'list_apps':'Find apps','open_app':'Open app','capture_screenshot':'Image','find_nodes':'Elements','tap':'Tap'}
for i,row in enumerate(rows):
    x=px(row['start_ms']); above=i%2==0; ly=118 if above else 277
    e += [line(x,axis,x,ly+8 if above else ly-24,BLUE),
          f'<circle cx="{x:.3f}" cy="{axis}" r="5.5" fill="{BLUE}"/>',
          text(x,ly,f'{i+1}. {labels[row["tool"]]}',14,INK,600,'middle'),
          text(x,ly+20,f'{row["duration_ms"]} ms',13,MUTED,anchor='middle')]
e += [text(56,350,'20.47 s before the first phone request',17,weight=600),
      text(56,379,'The three taps were followed by separate image requests about 4.5–5.0 s later.',17),
      text(56,411,'Gaps include work outside native handlers; this trace does not identify which layer caused each gap.',15,MUTED),
      text(1020,326,'Time since prompt (seconds)',13,MUTED,anchor='end')]
svg('request-timeline.svg',438,'Request timeline for the beta11 clean-capture task',
    'Ten native requests over a100-second displayed task. The first starts at20.474seconds. Three separate tap-to-image request gaps are4.985,4.671and4.535seconds. Request markers show starts, not scaled handler durations.',e)

provenance={'generator':'tools/render_figures.py','rendering':'Self-contained SVG with standard-library vector primitives; no generated research evidence.',
 'inputs':[{ 'path':p.relative_to(ROOT).as_posix(),'sha256':hashlib.sha256(p.read_bytes()).hexdigest()} for p in [pair_path,trace_path]],
 'outputs':['docs/assets/capture-and-task.svg','docs/assets/request-timeline.svg'],
 'conditions':'One local capture pair and one separate beta11 Clock run. Gaps/residual are not attributed to inference alone.'}
(OUT/'figure-data.json').write_text(json.dumps(provenance,indent=2)+'\n',encoding='utf-8')
print('Rendered two measured-data SVG figures.')
