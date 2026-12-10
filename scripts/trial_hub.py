#!/usr/bin/env python3
"""A hub for citizen prediction trials: phones and browsers post readings and guesses, a board shows them live.

People predict one of their own tracks (heart rate, glucose) a few minutes ahead. The hub takes their
readings and guesses, scores each guess against the reading that comes, and serves a live board. It is the
"endpoint named in the trial file" of docs/citizen-trials.md: a trial is a small JSON file, and its id is the
SHA-256 of its canonical form. Standard library only, so it runs anywhere Python 3.11 does.

    uv run scripts/trial_hub.py --port 8540 --data data/output/trials [--admin-key KEY] [--public-url URL]

What it serves (all JSON unless said):
    POST /api/trials                 create a trial from its JSON body; header X-Admin-Key when the hub has a key
    GET  /t/<trial>/trial.json       the trial file
    POST /t/<trial>/join             {"name": "..."} -> {"who": pseudonym, "token": secret}
    POST /t/<trial>/records          a list of records, header "Authorization: Bearer <token>"
    GET  /t/<trial>/records?after=N  the public feed from a cursor: readings, guesses (hidden until due), scores
    GET  /t/<trial>/state            what the board draws
    GET  /t/<trial>/export.jsonl     every record and score, for pooled analysis
    GET  /t/<trial>                  the page a person without the app plays on
    GET  /t/<trial>/board            the board for the projector

A record: {"id": unique, "kind": "value" | "guess", "n": track, "t": epoch seconds, "v": number} and, for a
guess, "for_t": the moment it is about. The hub stamps who sent it and when it arrived. The rules it holds:
    - a guess must arrive about one horizon before its moment (the trial's slack either way);
    - the truth is the sender's own reading nearest that moment, taken and received after the guess;
    - "no change" (the sender's last reading before the guess) is scored beside every guess;
    - a guess's value stays out of the public feed until it is due, so nobody copies a neighbour.
The hub's clock decides, never the sender's. Results are self-reported readings: this is a game, not a proof.
"""
import argparse
import hashlib
import html
import json
import math
import re
import secrets
import threading
import time
import urllib.parse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

MAX_BODY = 256 * 1024
MAX_RECORDS_PER_POST = 500
MAX_PARTICIPANTS = 500
KEPT_VALUES = 240
ID_RE = re.compile(r'^[A-Za-z0-9_.:-]{1,64}$')

DEFAULTS = {
    'heart_rate': dict(unit='beats/min', horizon_s=180, low=30, high=230),
    'glucose': dict(unit='mg/dL', horizon_s=1800, low=30, high=450),
}


class Refused(Exception):
    """A request the hub will not take; the text is shown to the sender."""

    def __init__(self, text, status=400):
        super().__init__(text)
        self.status = status


def canonical(value):
    """The canonical JSON of a trial file: sorted keys, no spaces, UTF-8. This equals RFC 8785 (JCS) for the
    files the hub accepts, which hold strings, whole numbers, booleans, lists and objects with ASCII keys."""
    return json.dumps(value, sort_keys=True, separators=(',', ':'), ensure_ascii=False).encode('utf-8')


def trial_id(trial):
    return hashlib.sha256(canonical(trial)).hexdigest()


def normal_trial(body):
    """Checks a trial file and fills its defaults, so the same choices always give the same id."""
    if not isinstance(body, dict):
        raise Refused('A trial is a JSON object')
    title = str(body.get('title', '')).strip()[:80]
    if not title:
        raise Refused('A trial needs a title')
    rules = body.get('x-prediction')
    if not isinstance(rules, dict):
        raise Refused('A trial needs an "x-prediction" object')
    track = str(rules.get('track', ''))
    if not ID_RE.match(track):
        raise Refused('x-prediction.track is a short name such as heart_rate or glucose')
    base = DEFAULTS.get(track, {})

    def whole(key, fallback, least, most):
        raw = rules.get(key, base.get(key, fallback))
        if isinstance(raw, bool) or not isinstance(raw, int) or not least <= raw <= most:
            raise Refused(f'x-prediction.{key} is a whole number from {least} to {most}')
        return raw

    horizon = whole('horizon_s', 180, 30, 6 * 3600)
    low = whole('low', 0, -100000, 100000)
    high = whole('high', 1000, -100000, 100000)
    if high <= low:
        raise Refused('x-prediction.high must be above x-prediction.low')
    unit = str(rules.get('unit', base.get('unit', ''))).strip()[:24]
    if not unit:
        raise Refused('x-prediction.unit is needed for a track the hub does not know')
    return {
        'dot': '0.1',
        'type': 'Protocol',
        'title': title,
        'summary': str(body.get('summary', '')).strip()[:400],
        'organizer': str(body.get('organizer', '')).strip()[:80],
        'x-prediction': {
            'track': track,
            'unit': unit,
            'horizon_s': horizon,
            'slack_s': whole('slack_s', min(60, horizon // 3), 5, horizon),
            'truth_window_s': whole('truth_window_s', max(30, min(300, horizon // 6)), 5, 3600),
            'low': low,
            'high': high,
            'metric': 'absolute_error',
            'baseline': 'last_value',
        },
    }


class Trial:
    def __init__(self, tid, spec):
        self.id = tid
        self.spec = spec
        self.rules = spec['x-prediction']
        self.people = {}        # who -> {"name", "token"}
        self.by_token = {}      # token -> who
        self.records = []       # values and guesses, in arrival order
        self.ids = set()
        self.scores = {}        # guess id -> score
        self.feed = []          # what the public feed hands out, in order

    # ---- the rules ----

    def join(self, name, now):
        if len(self.people) >= MAX_PARTICIPANTS:
            raise Refused('This trial is full', 429)
        name = re.sub(r'\s+', ' ', str(name or '')).strip()[:24]
        who = 'p' + secrets.token_hex(4)
        token = secrets.token_urlsafe(24)
        return {'event': 'join', 'who': who, 'token': token, 'name': name or who, 'rt': now}

    def check(self, raw, who, now):
        """One record as the hub keeps it, or Refused with the reason."""
        if not isinstance(raw, dict):
            raise Refused('A record is a JSON object')
        rid, kind = raw.get('id'), raw.get('kind')
        if not isinstance(rid, str) or not ID_RE.match(rid):
            raise Refused('id is 1 to 64 letters, digits or _ . : -')
        if kind not in ('value', 'guess'):
            raise Refused('kind is "value" or "guess"')
        if raw.get('n') != self.rules['track']:
            raise Refused(f'this trial takes the track "{self.rules["track"]}"')

        def number(key):
            value = raw.get(key)
            if isinstance(value, bool) or not isinstance(value, (int, float)) or not math.isfinite(value):
                raise Refused(f'{key} is a number')
            return float(value)

        v, t = number('v'), number('t')
        if not self.rules['low'] <= v <= self.rules['high']:
            raise Refused(f'v is outside {self.rules["low"]} to {self.rules["high"]} {self.rules["unit"]}')
        record = {'event': 'record', 'id': rid, 'kind': kind, 'who': who, 'n': raw['n'], 't': t, 'v': v, 'rt': now}
        if kind == 'value':
            if t > now + 120:
                raise Refused('t is in the future by the hub\'s clock')
        else:
            for_t = number('for_t')
            lead, horizon, slack = for_t - now, self.rules['horizon_s'], self.rules['slack_s']
            if not horizon - slack <= lead <= horizon + slack:
                raise Refused(f'a guess is for {horizon} s ahead, give or take {slack} s; this one is {lead:.0f} s ahead')
            record['for_t'] = for_t
            record['t'] = now
        return record

    def apply(self, event):
        """Takes one accepted event into memory. The same events replayed in order rebuild the trial."""
        kind = event['event']
        if kind == 'join':
            self.people[event['who']] = {'name': event['name'], 'token': event['token']}
            self.by_token[event['token']] = event['who']
        elif kind == 'record':
            self.ids.add(event['id'])
            self.records.append(event)
            shown = {k: event[k] for k in ('id', 'kind', 'who', 'n', 't', 'rt')}
            if event['kind'] == 'value':
                shown['v'] = event['v']
            else:
                shown['for_t'] = event['for_t']
            self.feed.append(shown)
        elif kind == 'score':
            self.scores[event['guess']] = event
            self.feed.append({k: v for k, v in event.items() if k != 'event'} | {'kind': 'score'})

    def due(self, now):
        """Scores for every guess whose moment and truth window have passed and that has none yet."""
        window = self.rules['truth_window_s']
        out = []
        for guess in self.records:
            if guess['kind'] != 'guess' or guess['id'] in self.scores or now < guess['for_t'] + window:
                continue
            own = [r for r in self.records if r['kind'] == 'value' and r['who'] == guess['who']]
            after = [r for r in own if r['rt'] > guess['rt'] and r['t'] > guess['rt']
                     and abs(r['t'] - guess['for_t']) <= window]
            before = [r for r in own if r['rt'] <= guess['rt'] and r['t'] <= guess['rt']]
            truth = min(after, key=lambda r: abs(r['t'] - guess['for_t']), default=None)
            base = max(before, key=lambda r: r['t'], default=None)
            score = {'event': 'score', 'guess': guess['id'], 'who': guess['who'], 'n': guess['n'],
                     'for_t': guess['for_t'], 'made': guess['rt'], 'v': guess['v'], 'rt': now,
                     'status': 'scored' if truth else 'missing'}
            if base:
                score['base'] = base['v']
            if truth:
                score['truth'] = truth['v']
                score['error'] = abs(guess['v'] - truth['v'])
                if base:
                    score['base_error'] = abs(base['v'] - truth['v'])
            out.append(score)
        return out

    # ---- what readers get ----

    def state(self, now):
        people = []
        for who, person in self.people.items():
            values = [[r['t'], r['v']] for r in self.records if r['kind'] == 'value' and r['who'] == who][-KEPT_VALUES:]
            mine = [s for s in self.scores.values() if s['who'] == who]
            scored = [s for s in mine if s['status'] == 'scored']
            paired = [s for s in scored if 'base_error' in s]
            pending = [{'for_t': r['for_t'], 'made': r['rt']} for r in self.records
                       if r['kind'] == 'guess' and r['who'] == who and r['id'] not in self.scores]
            people.append({
                'who': who, 'name': person['name'], 'values': values, 'pending': pending,
                'guesses': [{k: s.get(k) for k in ('for_t', 'v', 'truth', 'error', 'base_error', 'status')} for s in mine][-30:],
                'locked': len(mine) + len(pending), 'scored': len(scored), 'missing': len(mine) - len(scored),
                'mean_error': sum(s['error'] for s in scored) / len(scored) if scored else None,
                'mean_base_error': sum(s['base_error'] for s in paired) / len(paired) if paired else None,
                'beat_base': sum(1 for s in paired if s['error'] < s['base_error']), 'paired': len(paired),
            })
        scored = [s for s in self.scores.values() if s['status'] == 'scored']
        paired = [s for s in scored if 'base_error' in s]
        return {
            'trial': self.id, 'title': self.spec['title'], 'rules': self.rules, 'now': now, 'people': people,
            'crowd': {
                'scored': len(scored), 'missing': len(self.scores) - len(scored),
                'mean_error': sum(s['error'] for s in scored) / len(scored) if scored else None,
                'mean_base_error': sum(s['base_error'] for s in paired) / len(paired) if paired else None,
            },
        }


class Hub:
    """Every trial, in memory and in one append-only file each. [clock] is injected so tests can move time."""

    def __init__(self, folder=None, clock=time.time, admin_key=None):
        self.folder = Path(folder) if folder else None
        self.clock = clock
        self.admin_key = admin_key
        self.trials = {}
        self.lock = threading.Lock()
        if self.folder:
            self.folder.mkdir(parents=True, exist_ok=True)
            for path in sorted(self.folder.glob('*.jsonl')):
                self._load(path)

    def _load(self, path):
        with path.open(encoding='utf-8') as lines:
            first = json.loads(next(lines))
            trial = Trial(first['id'], first['trial'])
            for line in lines:
                if line.strip():
                    trial.apply(json.loads(line))
        self.trials[trial.id] = trial

    def _write(self, trial, events, header=None):
        if not self.folder:
            return
        with (self.folder / f'{trial.id}.jsonl').open('a', encoding='utf-8') as out:
            if header:
                out.write(json.dumps(header) + '\n')
            for event in events:
                out.write(json.dumps(event) + '\n')

    def _trial(self, tid):
        trial = self.trials.get(tid)
        if not trial:
            raise Refused('No such trial', 404)
        return trial

    def _settle(self, trial, now):
        scores = trial.due(now)
        if scores:
            self._write(trial, scores)
            for score in scores:
                trial.apply(score)

    def create(self, body, key=None):
        if self.admin_key and not secrets.compare_digest(str(key or ''), self.admin_key):
            raise Refused('This hub needs its admin key to create a trial', 403)
        spec = normal_trial(body)
        tid = trial_id(spec)
        with self.lock:
            if tid not in self.trials:
                trial = Trial(tid, spec)
                self.trials[tid] = trial
                self._write(trial, [], header={'id': tid, 'trial': spec, 'created': self.clock()})
        return tid

    def spec(self, tid):
        with self.lock:
            return self._trial(tid).spec

    def join(self, tid, name):
        with self.lock:
            trial = self._trial(tid)
            event = trial.join(name, self.clock())
            self._write(trial, [event])
            trial.apply(event)
            return {'who': event['who'], 'token': event['token'], 'name': event['name']}

    def post(self, tid, token, records):
        if not isinstance(records, list) or len(records) > MAX_RECORDS_PER_POST:
            raise Refused(f'Send a list of at most {MAX_RECORDS_PER_POST} records')
        with self.lock:
            trial = self._trial(tid)
            who = trial.by_token.get(token or '')
            if not who:
                raise Refused('Join the trial first; the token is missing or unknown', 401)
            now = self.clock()
            accepted, duplicates, rejected, events = 0, 0, [], []
            seen = set()
            for raw in records:
                rid = raw.get('id') if isinstance(raw, dict) else None
                if isinstance(rid, str) and (rid in trial.ids or rid in seen):
                    duplicates += 1
                    continue
                try:
                    events.append(trial.check(raw, who, now))
                    seen.add(rid)
                    accepted += 1
                except Refused as refusal:
                    rejected.append({'id': rid, 'why': str(refusal)})
            self._write(trial, events)
            for event in events:
                trial.apply(event)
            self._settle(trial, now)
            return {'accepted': accepted, 'duplicates': duplicates, 'rejected': rejected, 'now': now}

    def feed(self, tid, after):
        with self.lock:
            trial = self._trial(tid)
            self._settle(trial, self.clock())
            after = max(0, after)
            return {'records': trial.feed[after:after + 2000], 'cursor': min(len(trial.feed), after + 2000)}

    def state(self, tid):
        with self.lock:
            trial = self._trial(tid)
            now = self.clock()
            self._settle(trial, now)
            return trial.state(now)

    def export(self, tid):
        with self.lock:
            trial = self._trial(tid)
            self._settle(trial, self.clock())
            lines = [json.dumps({'trial': trial.id, 'spec': trial.spec})]
            lines += [json.dumps({k: v for k, v in r.items() if k != 'event'}) for r in trial.records]
            lines += [json.dumps({k: v for k, v in s.items() if k != 'event'} | {'kind': 'score'}) for s in trial.scores.values()]
            return '\n'.join(lines) + '\n'

    def listing(self):
        with self.lock:
            return [{'id': t.id, 'title': t.spec['title'], 'track': t.rules['track'], 'people': len(t.people)}
                    for t in self.trials.values()]


# ---- pages ----

STYLE = """
:root{color-scheme:dark}
body{background:#000;color:#fff;font:16px/1.45 system-ui,sans-serif;margin:0;padding:16px;max-width:1100px;margin:auto}
h1{font-size:1.4rem;margin:.2em 0}h2{font-size:1.05rem;color:#9AA3A8;margin:1.2em 0 .4em}
.muted{color:#9AA3A8}a{color:#fff}
input,button,select{font:inherit;padding:.6em .8em;border-radius:10px;border:1px solid #9AA3A8;background:#000;color:#fff}
button{background:#fff;color:#000;border-color:#fff;font-weight:600}button:disabled{background:#333;color:#9AA3A8;border-color:#333}
.row{display:flex;gap:8px;flex-wrap:wrap;align-items:center;margin:.5em 0}.row input{flex:1;min-width:7em}
.card{border:1px solid #333;border-radius:14px;padding:12px 14px;margin:10px 0}
table{border-collapse:collapse;width:100%}td,th{text-align:left;padding:.3em .6em;border-bottom:1px solid #222}
th{color:#9AA3A8;font-weight:500}.good{color:#4CAF50}.bad{color:#F4511E}.big{font-size:2rem;font-weight:700}
canvas{width:100%;height:340px;background:#000;border:1px solid #333;border-radius:14px}
"""

INDEX = """<!doctype html><meta charset=utf-8><meta name=viewport content="width=device-width,initial-scale=1">
<title>Trial hub</title><style>__STYLE__</style>
<h1>Citizen prediction trials</h1>
<p class=muted>Guess your own heart rate or glucose a few minutes ahead. The reading that comes scores you.</p>
<h2>Trials on this hub</h2><div id=list class=muted>none yet</div>
<h2>Make a trial</h2>
<div class=card>
<div class=row><input id=title placeholder="Title, e.g. Squats and pulse" maxlength=80></div>
<div class=row><select id=track><option value=heart_rate>Heart rate, guess 3 minutes ahead</option>
<option value=glucose>Glucose, guess 30 minutes ahead</option></select>
<input id=horizon type=number placeholder="Seconds ahead (optional)" min=30></div>
<div class=row><input id=key placeholder="Admin key, if this hub has one" type=password><button id=make>Make it</button></div>
<div id=out class=muted></div></div>
<script>
const $=id=>document.getElementById(id);
fetch('api/trials').then(r=>r.json()).then(list=>{if(!list.length)return;const box=$('list');box.textContent='';
 for(const t of list){const p=document.createElement('p');const a=document.createElement('a');a.href='t/'+t.id;a.textContent=t.title;
 const b=document.createElement('a');b.href='t/'+t.id+'/board';b.textContent='board';
 p.append(a,' \\u00b7 '+t.track+' \\u00b7 '+t.people+' joined \\u00b7 ',b);box.append(p)}});
$('make').onclick=async()=>{const rules={track:$('track').value};const h=parseInt($('horizon').value);if(h)rules.horizon_s=h;
 const r=await fetch('api/trials',{method:'POST',headers:{'Content-Type':'application/json','X-Admin-Key':$('key').value},
  body:JSON.stringify({title:$('title').value,'x-prediction':rules})});const j=await r.json();
 if(!r.ok){$('out').textContent=j.error;return}location.href='t/'+j.id+'/board'};
</script>"""

PLAY = """<!doctype html><meta charset=utf-8><meta name=viewport content="width=device-width,initial-scale=1">
<title>__TITLE__</title><style>__STYLE__</style>
<h1>__TITLE__</h1><p class=muted id=what></p>
<div class=card id=joinbox><div class=row><input id=name placeholder="A nickname for the board" maxlength=24><button id=join>Join</button></div>
<p class=muted>Your readings and guesses go to this hub under the nickname. Nothing else leaves your phone.</p></div>
<div id=game hidden>
<div class=card><h2>1. Your reading now</h2><div class=row><input id=value type=number inputmode=decimal><button id=send>Send</button></div>
<p class=muted id=last></p></div>
<div class=card><h2>2. Your guess</h2><p class=muted id=ask></p>
<div class=row><input id=guess type=number inputmode=decimal><button id=lock>Lock in</button></div><p class=muted id=why></p></div>
<div class=card id=waitbox hidden><h2>Waiting</h2><div class=big id=count></div><p class=muted id=due></p></div>
<div class=card><h2>Your results</h2><div id=results class=muted>none yet</div></div>
<p><a href="__ID__/board">The board</a></p></div>
<div class=muted id=msg></div>
<script>
const T='__ID__',$=id=>document.getElementById(id);let rules,offset=0,me=JSON.parse(localStorage.getItem('trial:'+T)||'null'),pending=[];
const now=()=>Date.now()/1000+offset,uid=()=>T.slice(0,6)+'-'+Math.random().toString(36).slice(2,12)+Date.now().toString(36);
const clock=t=>new Date((t-offset)*1000).toLocaleTimeString();
async function send(rec){const r=await fetch(T+'/records',{method:'POST',headers:{'Content-Type':'application/json','Authorization':'Bearer '+me.token},body:JSON.stringify([rec])});
 const j=await r.json();if(!r.ok)throw new Error(j.error);if(j.rejected.length)throw new Error(j.rejected[0].why);return j}
function show(){$('joinbox').hidden=!!me;$('game').hidden=!me}
async function start(){const s=await (await fetch(T+'/state')).json();rules=s.rules;offset=s.now-Date.now()/1000;
 $('what').textContent='Guess your '+rules.track.replace('_',' ')+' '+Math.round(rules.horizon_s/60*10)/10+' minutes ahead, in '+rules.unit+'.';
 $('ask').textContent='Where will it be in '+Math.round(rules.horizon_s/60*10)/10+' minutes?';show();tick();setInterval(tick,1000);setInterval(refresh,3000);refresh()}
$('join').onclick=async()=>{const r=await fetch(T+'/join',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({name:$('name').value})});
 const j=await r.json();if(!r.ok){$('msg').textContent=j.error;return}me=j;localStorage.setItem('trial:'+T,JSON.stringify(me));show()};
$('send').onclick=async()=>{try{const v=parseFloat($('value').value);await send({id:uid(),kind:'value',n:rules.track,t:now(),v});
 $('last').textContent='Sent '+v+' '+rules.unit+' at '+clock(now());$('value').value='';$('msg').textContent=''}catch(e){$('msg').textContent=e.message}};
$('lock').onclick=async()=>{try{const v=parseFloat($('guess').value),for_t=now()+rules.horizon_s;
 await send({id:uid(),kind:'guess',n:rules.track,t:now(),v,for_t});pending.push({for_t,v});$('guess').value='';$('why').textContent='Locked: '+v+' '+rules.unit+' for '+clock(for_t);$('msg').textContent=''}
 catch(e){$('why').textContent=e.message}};
function tick(){const t=now();pending=pending.filter(p=>t<p.for_t+rules.truth_window_s);const next=pending[0];$('waitbox').hidden=!next;if(!next)return;
 const left=Math.round(next.for_t-t);$('count').textContent=left>0?Math.floor(left/60)+':'+String(left%60).padStart(2,'0'):'Now: send your reading';
 $('due').textContent='Your guess'+(next.v==='?'?'':' of '+next.v)+' is for '+clock(next.for_t)+'. Send your reading at that moment.'}
async function refresh(){if(!me)return;const s=await (await fetch(T+'/state')).json();const mine=s.people.find(p=>p.who===me.who);if(!mine)return;if(!pending.length)pending=mine.pending.map(p=>({for_t:p.for_t,v:'?'}));
 const box=$('results');if(!mine.guesses.length){box.textContent='none yet';return}box.textContent='';const table=document.createElement('table');
 table.innerHTML='<tr><th>For</th><th>Guess</th><th>Real</th><th>Off by</th><th>No change off by</th></tr>';
 for(const g of mine.guesses.slice().reverse()){const tr=document.createElement('tr');const cells=[clock(g.for_t),g.v,g.truth??'no reading',g.error==null?'':g.error.toFixed(0),g.base_error==null?'':g.base_error.toFixed(0)];
  cells.forEach((c,i)=>{const td=document.createElement('td');td.textContent=c;if(i===3&&g.error!=null&&g.base_error!=null)td.className=g.error<g.base_error?'good':'bad';tr.append(td)});table.append(tr)}
 box.append(table)}
start();
</script>"""

BOARD = """<!doctype html><meta charset=utf-8><meta name=viewport content="width=device-width,initial-scale=1">
<title>__TITLE__: board</title><style>__STYLE__</style>
<div class=row style="justify-content:space-between"><div><h1>__TITLE__</h1><p class=muted id=what></p></div><div id=qr></div></div>
<canvas id=chart width=1100 height=340></canvas>
<div class=row><div class=card><span class=muted>Guesses scored</span><div class=big id=scored>0</div></div>
<div class=card><span class=muted>The room is off by</span><div class=big id=err>-</div></div>
<div class=card><span class=muted>"No change" is off by</span><div class=big id=base>-</div></div>
<div class=card><span class=muted>No reading came</span><div class=big id=missing>0</div></div></div>
<h2>Leaderboard</h2><table id=table></table>
<p class=muted>Join: <span id=url></span></p>
<script>
const T='__ID__',$=id=>document.getElementById(id);const colours=['#4CAF50','#FDD835','#FB8C00','#F4511E','#fff','#9AA3A8','#42A5F5','#AB47BC','#26A69A','#EC407A'];
$('url').textContent=location.href.replace(/\\/board$/,'');fetch('qr.svg').then(r=>r.ok?r.text():'').then(s=>{if(s)$('qr').innerHTML=s});
function draw(s){const c=$('chart'),g=c.getContext('2d'),W=c.width,H=c.height;g.clearRect(0,0,W,H);const span=Math.max(600,s.rules.horizon_s*4),from=s.now-span,to=s.now+s.rules.horizon_s*1.2;
 let lo=Infinity,hi=-Infinity;for(const p of s.people){for(const [t,v] of p.values)if(t>=from){lo=Math.min(lo,v);hi=Math.max(hi,v)}for(const q of p.guesses)if(q.for_t>=from){lo=Math.min(lo,q.v);hi=Math.max(hi,q.v)}}
 if(!isFinite(lo)){lo=s.rules.low;hi=s.rules.high}const pad=Math.max(5,(hi-lo)*.15);lo-=pad;hi+=pad;const x=t=>40+(W-50)*(t-from)/(to-from),y=v=>H-24-(H-40)*(v-lo)/(hi-lo);
 g.strokeStyle='#333';g.fillStyle='#9AA3A8';g.font='12px system-ui';for(let i=0;i<=4;i++){const v=lo+(hi-lo)*i/4;g.beginPath();g.moveTo(40,y(v));g.lineTo(W-10,y(v));g.stroke();g.fillText(v.toFixed(0),4,y(v)+4)}
 g.strokeStyle='#9AA3A8';g.setLineDash([4,4]);g.beginPath();g.moveTo(x(s.now),10);g.lineTo(x(s.now),H-24);g.stroke();g.setLineDash([]);g.fillText('now',x(s.now)-10,H-8);
 s.people.forEach((p,i)=>{const col=colours[i%colours.length];g.strokeStyle=col;g.fillStyle=col;g.lineWidth=2;g.beginPath();let first=true;
  for(const [t,v] of p.values){if(t<from)continue;first?g.moveTo(x(t),y(v)):g.lineTo(x(t),y(v));first=false}g.stroke();
  for(const [t,v] of p.values)if(t>=from){g.beginPath();g.arc(x(t),y(v),3,0,7);g.fill()}
  for(const q of p.guesses)if(q.for_t>=from){g.beginPath();g.arc(x(q.for_t),y(q.v),6,0,7);g.lineWidth=2;g.stroke()}
  for(const q of p.pending){g.beginPath();g.moveTo(x(q.for_t),H-30);g.lineTo(x(q.for_t),H-24);g.stroke()}})}
function table(s){const rows=s.people.filter(p=>p.locked).sort((a,b)=>(a.mean_error??1e9)-(b.mean_error??1e9));const t=$('table');
 t.innerHTML='<tr><th></th><th>Who</th><th>Off by, on average</th><th>Beat "no change"</th><th>Scored</th><th>Waiting</th></tr>';
 rows.forEach((p,i)=>{const tr=document.createElement('tr');[p.mean_error==null?'':i+1,p.name,p.mean_error==null?'-':p.mean_error.toFixed(1)+' '+s.rules.unit,p.paired?p.beat_base+' of '+p.paired:'-',p.scored,p.pending.length]
  .forEach(c=>{const td=document.createElement('td');td.textContent=c;tr.append(td)});t.append(tr)})}
async function refresh(){try{const s=await (await fetch('state')).json();$('what').textContent=s.people.length+' joined \\u00b7 guessing '+s.rules.track.replace('_',' ')+' '+Math.round(s.rules.horizon_s/60*10)/10+' min ahead';
 $('scored').textContent=s.crowd.scored;$('missing').textContent=s.crowd.missing;$('err').textContent=s.crowd.mean_error==null?'-':s.crowd.mean_error.toFixed(1);
 $('base').textContent=s.crowd.mean_base_error==null?'-':s.crowd.mean_base_error.toFixed(1);draw(s);table(s)}catch(e){}}
refresh();setInterval(refresh,2000);
</script>"""


def page(template, trial=None):
    text = template.replace('__STYLE__', STYLE)
    if trial:
        text = text.replace('__TITLE__', html.escape(trial['title'])).replace('__ID__', trial['id'])
    return text


def qr_svg(text):
    """A QR code when the optional `segno` package is there; None otherwise, and the board shows the address."""
    try:
        import io
        import segno
    except ImportError:
        return None
    out = io.BytesIO()
    segno.make(text, error='m').save(out, kind='svg', scale=4, dark='#000', light='#fff', border=2, xmldecl=False)
    return out.getvalue().decode('utf-8')


def handler_for(hub, public_url=None):
    class Handler(BaseHTTPRequestHandler):
        server_version = 'TrialHub/0.1'

        def log_message(self, *_):
            pass

        def _send(self, status, body, kind='application/json'):
            data = body if isinstance(body, bytes) else (body if isinstance(body, str) else json.dumps(body)).encode('utf-8')
            self.send_response(status)
            self.send_header('Content-Type', kind + '; charset=utf-8')
            self.send_header('Content-Length', str(len(data)))
            self.send_header('Cache-Control', 'no-store')
            self.send_header('Access-Control-Allow-Origin', '*')
            self.send_header('Access-Control-Allow-Headers', 'Content-Type, Authorization, X-Admin-Key')
            self.end_headers()
            self.wfile.write(data)

        def _body(self):
            length = int(self.headers.get('Content-Length') or 0)
            if length > MAX_BODY:
                raise Refused('The request is too large', 413)
            try:
                return json.loads(self.rfile.read(length) or b'null')
            except (ValueError, UnicodeDecodeError):
                raise Refused('The body is not JSON')

        def _base(self):
            return (public_url or f'http://{self.headers.get("Host", "localhost")}').rstrip('/')

        def _route(self, method):
            url = urllib.parse.urlsplit(self.path)
            parts = [p for p in url.path.split('/') if p]
            query = urllib.parse.parse_qs(url.query)
            if method == 'GET' and not parts:
                return self._send(200, page(INDEX), 'text/html')
            if parts == ['api', 'trials']:
                if method == 'GET':
                    return self._send(200, hub.listing())
                tid = hub.create(self._body(), self.headers.get('X-Admin-Key'))
                return self._send(201, {'id': tid, 'url': f'{self._base()}/t/{tid}'})
            if len(parts) >= 2 and parts[0] == 't':
                tid, rest = parts[1], parts[2:]
                if method == 'GET' and not rest:
                    return self._send(200, page(PLAY, hub.spec(tid) | {'id': tid}), 'text/html')
                if method == 'GET' and rest == ['board']:
                    return self._send(200, page(BOARD, hub.spec(tid) | {'id': tid}), 'text/html')
                if method == 'GET' and rest == ['trial.json']:
                    return self._send(200, canonical(hub.spec(tid)))
                if method == 'GET' and rest == ['state']:
                    return self._send(200, hub.state(tid))
                if method == 'GET' and rest == ['records']:
                    after = query.get('after', ['0'])[0]
                    return self._send(200, hub.feed(tid, int(after) if after.isdigit() else 0))
                if method == 'GET' and rest == ['export.jsonl']:
                    return self._send(200, hub.export(tid), 'application/x-ndjson')
                if method == 'GET' and rest == ['qr.svg']:
                    hub.spec(tid)
                    svg = qr_svg(f'{self._base()}/t/{tid}')
                    return self._send(200, svg, 'image/svg+xml') if svg else self._send(404, {'error': 'No QR library on this hub'})
                if method == 'POST' and rest == ['join']:
                    body = self._body()
                    return self._send(200, hub.join(tid, body.get('name') if isinstance(body, dict) else ''))
                if method == 'POST' and rest == ['records']:
                    token = (self.headers.get('Authorization') or '').removeprefix('Bearer ').strip()
                    return self._send(200, hub.post(tid, token, self._body()))
            raise Refused('Not found', 404)

        def _safely(self, method):
            try:
                self._route(method)
            except Refused as refusal:
                self._send(refusal.status, {'error': str(refusal)})

        def do_GET(self):
            self._safely('GET')

        def do_POST(self):
            self._safely('POST')

        def do_OPTIONS(self):
            self._send(204, b'')

    return Handler


def main():
    parser = argparse.ArgumentParser(description=__doc__.split('\n')[0])
    parser.add_argument('--port', type=int, default=8540)
    parser.add_argument('--host', default='0.0.0.0')
    parser.add_argument('--data', default='data/output/trials', help='folder for one append-only file per trial')
    parser.add_argument('--admin-key', help='when set, creating a trial needs this key')
    parser.add_argument('--public-url', help='the address people reach the hub at, for links and the QR code')
    args = parser.parse_args()
    hub = Hub(args.data, admin_key=args.admin_key)
    server = ThreadingHTTPServer((args.host, args.port), handler_for(hub, args.public_url))
    print(f'Trial hub on http://{args.host}:{args.port}, {len(hub.trials)} trial(s) loaded from {args.data}')
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass


if __name__ == '__main__':
    main()
