#!/usr/bin/env python3
"""A local Apache IoTDB for citizen trials: fetch and start it, set up trials, play made-up participants, watch them.

IoTDB is the time-series database the trials stream to (docs/citizen-trials.md). Phones write readings,
guesses and scores to it over its REST API or MQTT; students read it with Grafana, Python, REST or MQTT and
build their own dashboards. This script gives a developer the same thing on their own machine, and sets up a
real server the same way. Nothing of IoTDB is kept in the repository: `start` downloads the official release
into the gitignored `data/output/iotdb/` and checks its checksum. Standard library only; IoTDB itself needs Java 8+.

    uv run scripts/trial_iotdb.py start                      # download once, turn on REST and MQTT, start
    uv run scripts/trial_iotdb.py setup                      # the databases, the template and the three logins
    uv run scripts/trial_iotdb.py trial trial.json           # register a trial file; prints its id and path
    uv run scripts/trial_iotdb.py invite TRIAL --count 5 --password HOST    # one string per invited person
    uv run scripts/trial_iotdb.py demo TRIAL --people 6      # made-up people: an hour of history, then live
    uv run scripts/trial_iotdb.py board TRIAL                # a leaderboard in the terminal, a start for your own
    uv run scripts/trial_iotdb.py stop

`setup`, `trial`, `demo` and `board` take `--url` (default http://127.0.0.1:18080), so they work on any IoTDB.

How a trial is laid out, so every tool finds the same thing. Each person has one device per track:
    root.trials.t<id>.p<person>.<track>.value        a reading (heart_rate in beats/min, glucose in mg/dL)
    root.trials.t<id>.p<person>.<track>.guess        one point of a drawn curve, stored at the moment it is ABOUT
    root.trials.t<id>.p<person>.<track>.guess_made   beside each such point: when the curve was locked, epoch ms
    root.trials.t<id>.p<person>.<task>.asked_for     beside an answer: the time of day or the event it answers, epoch ms
    root.trials.t<id>.p<person>.<track>.truth        what really was at that moment, by the track's smoothing rule
    root.trials.t<id>.p<person>.<track>.error        |guess - truth| at that moment
    root.trials.t<id>.p<person>.<track>.base_error   the same for "no change", a flat line at the last value seen
    root.trial_info.t<id>.protocol                   the trial file itself, as text
    root.trial_claims.t<id>.p<person>.device         which phone took a per-person invitation, as a mark of its own in every trial
<id> is the first 12 hex digits of the trial file's SHA-256. A guess sits on the same time axis as the
readings, so a chart overlays the drawn curve and the real line with no extra work. One device template,
set once on `root.trials`, gives every track of every trial the same typed series, so a phone can start a new
trial with no step on the server, and queries across people work whatever each sender's JSON looked like.
"""
import argparse
import base64
import hashlib
import json
import math
import os
import platform
import random
import secrets
import shutil
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import zipfile
from pathlib import Path

from trial_rules import BadTrial, canonical, ends, grid, normal_trial, predicted, score, track_rules, trial_id

VERSION = '2.0.12'
ARCHIVE = f'apache-iotdb-{VERSION}-all-bin'
SHA512 = ('a6c5dd40a7220840f73176ef7fbcd2c4757be552a8604837f28a7e89ed3192d1'
          'd4bd2038d86904ed7edfb5a620b1b9863c6eed5619851486f5aac4c6bdfbe0d4')
MIRRORS = (f'https://dlcdn.apache.org/iotdb/{VERSION}/{ARCHIVE}.zip',
           f'https://archive.apache.org/dist/iotdb/{VERSION}/{ARCHIVE}.zip')
DEFAULT_URL = 'http://127.0.0.1:18080'
ROOT = Path(__file__).resolve().parent.parent / 'data' / 'output' / 'iotdb'
SETTINGS = {'enable_rest_service': 'true', 'enable_mqtt_service': 'true', 'mqtt_host': '0.0.0.0'}


class Failed(Exception):
    """Something IoTDB or the machine refused; the text is for the person at the terminal."""


# ---- the layout ----

def short(tid):
    return 't' + tid[:12]


def trial_path(tid):
    return f'root.trials.{short(tid)}'


def person_path(tid, who):
    if not who.isascii() or not who.isalnum():
        raise Failed('A person id is letters and digits')
    return f'{trial_path(tid)}.p{who}'


def track_path(tid, who, track):
    """The device one person's readings and guesses of one track are written to."""
    if not track.isascii() or not track.replace('_', '').isalnum():
        raise Failed('A track name is letters, digits and _')
    return f'{person_path(tid, who)}.{track}'


TEMPLATE = 'trial_track'
# Every series the app writes under root.trials. An invited person may write to their own branch but may not extend the
# template, so IoTDB refuses a series that is missing here: without `given` nobody could join a trial with a consent form.
TEMPLATE_FIELDS = {'value': 'FLOAT', 'guess': 'FLOAT', 'guess_made': 'INT64', 'truth': 'FLOAT', 'error': 'FLOAT', 'base_error': 'FLOAT',
                   'asked_for': 'INT64', 'given': 'FLOAT'}
TEMPLATE_SQL = f'create device template {TEMPLATE} (' + ', '.join(f'{name} {kind}' for name, kind in TEMPLATE_FIELDS.items()) + ')'
# A server set up by an earlier version gets the later series, one statement each: one that is there already refuses only itself.
TEMPLATE_ADD_SQL = [f'alter device template {TEMPLATE} add ({name} {TEMPLATE_FIELDS[name]})' for name in ('asked_for', 'given')]
WHOLE = ('guess_made', 'asked_for')


def insert_body(device, rows):
    """The REST `insertRecords` body for one device. [rows] are (epoch ms, {series: number}); `guess_made` and
    `asked_for` are whole numbers of milliseconds and everything else a decimal, as the template says."""
    kept = [(int(t), {k: v for k, v in values.items() if v is not None}) for t, values in rows]
    kept = [(t, values) for t, values in kept if values]
    return {
        'devices': [device] * len(kept),
        'timestamps': [t for t, _ in kept],
        'measurements_list': [list(values) for _, values in kept],
        'data_types_list': [['INT64' if name in WHOLE else 'FLOAT' for name in values] for _, values in kept],
        'values_list': [[int(v) if name in WHOLE else float(v) for name, v in values.items()] for _, values in kept],
        'is_aligned': False,
    }


# ---- talking to IoTDB ----

class Iotdb:
    def __init__(self, url=DEFAULT_URL, user='root', password='root'):
        self.url, self.user = url.rstrip('/'), user
        self.auth = 'Basic ' + base64.b64encode(f'{user}:{password}'.encode()).decode()
        local = urllib.request.ProxyHandler({}) if '127.0.0.1' in url or 'localhost' in url else urllib.request.ProxyHandler()
        self.opener = urllib.request.build_opener(local)

    def call(self, path, body=None):
        request = urllib.request.Request(self.url + path, json.dumps(body).encode() if body is not None else None,
                                         {'Content-Type': 'application/json', 'Authorization': self.auth})
        try:
            with self.opener.open(request, timeout=30) as answer:
                return json.loads(answer.read().decode())
        except urllib.error.HTTPError as error:
            raise Failed(f'IoTDB answered {error.code} to {self.user}: {error.read().decode()[:200]}')
        except (urllib.error.URLError, OSError) as error:
            raise Failed(f'IoTDB is not reachable at {self.url}: {error}')

    def up(self):
        try:
            return self.call('/ping').get('code') == 200
        except Failed:
            return False

    def run(self, sql, tolerate=()):
        answer = self.call('/rest/v2/nonQuery', {'sql': sql})
        if answer.get('code') != 200 and not any(text in str(answer.get('message', '')) for text in tolerate):
            raise Failed(f'{sql}\n  -> {answer.get("message")}')
        return answer

    def query(self, sql):
        answer = self.call('/rest/v2/query', {'sql': sql})
        if 'code' in answer and answer['code'] != 200:
            raise Failed(f'{sql}\n  -> {answer.get("message")}')
        return answer

    def insert(self, device, rows):
        body = insert_body(device, rows)
        if body['timestamps']:
            answer = self.call('/rest/v2/insertRecords', body)
            if answer.get('code') != 200:
                raise Failed(f'insert into {device}: {answer.get("message")}')


# ---- start and stop ----

def home(root=ROOT):
    return Path(root) / ARCHIVE


def fetch(root, zip_path=None):
    target = home(root)
    if target.is_dir():
        return target
    root.mkdir(parents=True, exist_ok=True)
    archive = Path(zip_path) if zip_path else root / f'{ARCHIVE}.zip'
    if not archive.is_file():
        for url in MIRRORS:
            print(f'Downloading {url} (about 120 MB)')
            try:
                with urllib.request.urlopen(url, timeout=120) as answer, archive.open('wb') as out:
                    shutil.copyfileobj(answer, out)
                break
            except (urllib.error.URLError, OSError) as error:
                print(f'  {error}')
                archive.unlink(missing_ok=True)
        else:
            raise Failed('The IoTDB release could not be downloaded from Apache')
    digest = hashlib.sha512(archive.read_bytes()).hexdigest()
    if digest != SHA512:
        raise Failed(f'{archive} does not match the checksum of IoTDB {VERSION}; delete it and try again')
    with zipfile.ZipFile(archive) as packed:
        packed.extractall(root)
    if os.name != 'nt':
        for script in (target / 'sbin').glob('*.sh'):
            script.chmod(0o755)
    return target


def configure(target, settings=SETTINGS):
    """Turns on REST and MQTT in the release's own settings file. Lines already there are left alone."""
    path = target / 'conf' / 'iotdb-system.properties'
    text = path.read_text(encoding='utf-8')
    present = {line.split('=', 1)[0].strip() for line in text.splitlines() if '=' in line and not line.lstrip().startswith('#')}
    missing = [f'{key}={value}' for key, value in settings.items() if key not in present]
    if missing:
        path.write_text(text.rstrip('\n') + '\n' + '\n'.join(missing) + '\n', encoding='utf-8')
    return missing


def launch(target, action):
    windows = platform.system() == 'Windows'
    script = target / 'sbin' / ('windows' if windows else '') / f'{action}-standalone.{"bat" if windows else "sh"}'
    env = dict(os.environ)
    env.setdefault('CONFIGNODE_JMX_OPTS', '-Xms256M -Xmx512M -XX:MaxDirectMemorySize=256M')
    env.setdefault('IOTDB_JMX_OPTS', '-Xms512M -Xmx2G -XX:MaxDirectMemorySize=1G')
    command = ['cmd', '/c', str(script)] if windows else ['bash', str(script)]
    with (target / f'{action}.log').open('w') as log:
        return subprocess.run(command, cwd=target, env=env, stdout=log, stderr=subprocess.STDOUT).returncode


def start(args):
    if not shutil.which('java') and not os.environ.get('JAVA_HOME'):
        raise Failed('IoTDB needs Java 8 or newer; none is on the PATH and JAVA_HOME is not set')
    db = Iotdb()
    if db.up():
        print(f'IoTDB is already up at {DEFAULT_URL}')
        return
    target = fetch(Path(args.root), args.zip)
    configure(target)
    launch(target, 'start')
    for _ in range(90):
        if db.up():
            print(f'IoTDB {VERSION} is up. REST: {DEFAULT_URL}   MQTT: port 1883   files: {target}')
            print('Next: uv run scripts/trial_iotdb.py setup')
            return
        time.sleep(2)
    raise Failed(f'IoTDB did not answer in 3 minutes; see {target / "logs"}')


def stop(args):
    target = home(Path(args.root))
    if not target.is_dir():
        raise Failed(f'No IoTDB under {args.root}')
    launch(target, 'stop')
    print('Stopped')


# ---- setting up ----

def setup(args):
    db = Iotdb(args.url, 'root', args.root_password)
    phone = args.phone_password or 'Phone-' + secrets.token_urlsafe(9)
    student = args.student_password or 'Read-' + secrets.token_urlsafe(9)
    exists = ('already', 'exist', 'has been')
    db.run('create database root.trials', exists)
    db.run('create database root.trial_info', exists)
    db.run('create database root.trial_claims', exists)
    db.run(TEMPLATE_SQL, exists + ('Duplicated',))
    for sql in TEMPLATE_ADD_SQL:
        db.run(sql, exists + ('Duplicated', 'duplicated'))
    db.run(f'set device template {TEMPLATE} to root.trials', exists + ('Template',))
    host = args.host_password or 'Host-' + secrets.token_urlsafe(9)
    for name, password in (('host', host), ('phone', phone), ('student', student)):
        made = db.run(f"create user {name} '{password}'", exists)
        if made.get('code') != 200:
            db.run(f"alter user {name} set password '{password}'")
    db.run('grant write_data, read_data, write_schema, read_schema on root.trials.** to user phone')
    db.run('grant write_data, read_data, write_schema, read_schema on root.trial_info.** to user phone')
    # A host makes a login per invited person and ties it to that person's branch. Creating logins needs
    # SECURITY, which is broad: a host can change other logins too. Give the host login only to people who
    # may administer this server.
    db.run('grant security on root.** to user host')
    for database in ('root.trials', 'root.trial_info', 'root.trial_claims'):
        db.run(f'grant write_data, read_data, write_schema, read_schema on {database}.** to user host with grant option')
    db.run('grant read_data, read_schema on root.trials.** to user student')
    db.run('grant read_data, read_schema on root.trial_info.** to user student')
    if args.new_root_password:
        db.run(f"alter user root set password '{args.new_root_password}'")
    print(f'IoTDB at {args.url} is set up for trials.')
    print(f'  a host makes trials and invitations as   host / {host}   (may administer logins: keep it to yourself)')
    print(f'  phones write as    phone   / {phone}   (one shared login, for a group link)')
    print(f'  students read as   student / {student}')
    if args.new_root_password:
        print('  the root password was changed')
    elif args.root_password == 'root':
        print('  root still has its default password: pass --new-root-password before this server meets the internet')


def register(args):
    """Stores a trial file on the server, so everyone who knows its id reads the same rules. The writing user
    may do it: a new trial needs nothing from the server's administrator."""
    db = Iotdb(args.url, args.user, args.password)
    try:
        spec = normal_trial(json.loads(Path(args.file).read_text(encoding='utf-8')))
    except (BadTrial, ValueError, OSError) as error:
        raise Failed(f'{args.file}: {error}')
    tid = trial_id(spec)
    text = canonical(spec).decode().replace("'", "''")
    db.run(f"insert into root.trial_info.{short(tid)}(timestamp, protocol) values({int(time.time() * 1000)}, '{text}')")
    print(f'{spec["title"]}\n  id    {tid}\n  path  {trial_path(tid)}')
    for rules in spec['x-tracks']:
        if rules['predict']:
            print(f'  {rules["track"]}: shared and guessed, a curve of {rules["horizon_s"]} s starting {rules["start_in_s"]} s '
                  f'after it is locked, a point every {rules["step_s"]} s')
        else:
            print(f'  {rules["track"]}: shared only')
    return tid


def claim_path(tid, who):
    return f'root.trial_claims.{short(tid)}.p{who}'


def readable(tid, spec, who):
    """What an invited person may read (core, IotdbClient.readable): the whole trial, or with the leaderboard off only their
    own branch, and the host's where everyone guesses the host's readings."""
    if spec.get('x-leaderboard') != 'off':
        return [trial_path(tid)]
    return [person_path(tid, who)] + ([person_path(tid, spec['x-subject'])] if spec.get('x-subject') else [])


def invitation(db, tid, app_url, who=None, password=None):
    """A host's step: a login for one invited person, held to that person's branch of the trial, and the one
    string that carries it. The same statements the app's host view sends (core, IotdbClient.invite)."""
    who = who or f'{secrets.randbits(32):08x}'
    password = password or 'T-' + ''.join(secrets.choice('abcdefghijkmnpqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789') for _ in range(20)) + '-9x'
    user, branch = f'u{who}', person_path(tid, who)
    db.run(f"create user {user} '{password}'")
    db.run(f'grant write_data, write_schema on {branch}.** to user {user}')
    for path in readable(tid, find_trial(db, tid)[1], who):
        db.run(f'grant read_data, read_schema on {path}.** to user {user}')
    db.run(f'grant read_data, read_schema on root.trial_info.{short(tid)}.** to user {user}')
    db.run(f'grant write_data, write_schema, read_data, read_schema on {claim_path(tid, who)}.** to user {user}')
    quote = lambda text: urllib.parse.quote(text, safe='')
    return f'glucowatch://trial?s={quote(app_url)}&t={tid}&u={quote(user)}&p={quote(password)}&w={who}'


def invite(args):
    db = Iotdb(args.url, args.user, args.password)
    tid, spec = find_trial(db, args.trial)
    print(f'{args.count} invitation(s) to "{spec["title"]}", one string per person:')
    for _ in range(args.count):
        print(invitation(db, tid, args.app_url or args.url))


def find_trial(db, wanted):
    """The full id, path and rules of a trial given its id, its short id or its path."""
    key = wanted.split('.')[-1]
    key = key if key.startswith('t') and len(key) == 13 else 't' + key[:12]
    answer = db.query(f'select last protocol from root.trial_info.{key}')
    if not answer.get('values') or not answer['values'][0]:
        raise Failed(f'No trial {wanted} on this IoTDB; register it with the "trial" command')
    spec = json.loads(answer['values'][1][0])
    if short(trial_id(spec)) != key:
        raise Failed(f'The trial file stored for {key} does not hash to it; it was changed or damaged')
    return trial_id(spec), spec


# ---- made-up participants ----

class Pretender:
    """One made-up participant: a pulse or a glucose that wanders, and drawn curves of mixed skill."""

    def __init__(self, rules, seed):
        self.rules = rules
        self.who = f'{random.Random(seed).getrandbits(32):08x}'   # the same person on every track
        self.random = random.Random(f'{seed}:{rules["track"]}')
        low, high = rules['low'], rules['high']
        self.swing = (high - low) * 0.12
        self.rest = low + (high - low) * self.random.uniform(0.2, 0.35)
        self.level = self.rest
        self.skill = self.random.uniform(0.15, 0.9)
        self.phase = self.random.uniform(0, 2 * math.pi)
        self.readings = []   # (seconds, value), what the scoring reads
        self.curve = None    # (locked seconds, [guess per grid moment]) while one is open

    def _target(self, t):
        """Where this person's level is heading at [t]: rest, with a slow wave on top."""
        return self.rest + self.swing * max(0.0, math.sin(t / (self.rules['horizon_s'] * 1.7) + self.phase))

    def reading(self, t):
        self.level += (self._target(t) - self.level) * 0.3 + self.random.gauss(0, self.swing * 0.05)
        self.level = min(self.rules['high'], max(self.rules['low'], self.level))
        return round(self.level, 1)

    def step(self, t, may_guess):
        """The rows this person writes at [t] seconds: a reading; a finished curve's truth and errors; a new curve."""
        value = self.reading(t)
        self.readings.append((t, value))
        self.readings = self.readings[-2000:]
        rows = [(t * 1000, {'value': value})]
        if self.curve and t >= ends(self.rules, self.curve[0]):
            locked, guesses = self.curve
            for point in score(self.rules, locked, guesses, self.readings)['points']:
                if point['truth'] is not None:
                    rows.append((point['t'] * 1000, {'truth': point['truth'], 'error': point['error'], 'base_error': point.get('base_error')}))
            self.curve = None
        if may_guess and self.curve is None:
            moments = grid(self.rules, t)
            clamp = lambda v: float(round(min(self.rules['high'], max(self.rules['low'], v))))
            guesses = [clamp(value + (self._target(m) - value) * self.skill + self.random.gauss(0, self.swing * (1 - self.skill) * 0.5))
                       for m in moments]
            self.curve = (t, guesses)
            rows += [(m * 1000, {'guess': g, 'guess_made': t * 1000}) for m, g in zip(moments, guesses)]
        return rows


class Replay:
    """A recorded person played back as a participant: their real readings, shifted in time so the recording
    runs up to now and then goes on, and guesses from the plainest rule there is, the recent trend carried on.
    The recording is a CSV with a `time` column (ISO or epoch seconds) and one column per track."""

    def __init__(self, rules, path, start, who):
        import csv
        from datetime import datetime, timezone
        self.rules, self.who = rules, who
        self.readings, self.curve, self.sent = [], None, 0
        rows = []
        with open(path, newline='', encoding='utf-8') as file:
            for row in csv.DictReader(file):
                value = (row.get(rules['track']) or '').strip()
                if not value:
                    continue
                stamp = row['time'].strip()
                t = float(stamp) if stamp.replace('.', '', 1).isdigit() else datetime.fromisoformat(stamp).replace(tzinfo=timezone.utc).timestamp()
                rows.append((t, float(value)))
        rows.sort()
        # The recording's first reading lands on [start]; everything after keeps its distance from it.
        self.rows = [(int(start + t - rows[0][0]), v) for t, v in rows] if rows else []

    def step(self, t, may_guess):
        """The rows this person writes at [t]: every recorded reading that has come due, scores, and maybe a guess."""
        rows = []
        while self.sent < len(self.rows) and self.rows[self.sent][0] <= t:
            at, value = self.rows[self.sent]
            self.sent += 1
            if self.rules['low'] <= value <= self.rules['high']:
                self.readings.append((at, value))
                rows.append((at * 1000, {'value': value}))
        if self.curve and t >= ends(self.rules, self.curve[0]) + self.rules['step_s']:
            locked, guesses, flat = self.curve
            result = score(self.rules, locked, guesses, self.readings, base=flat)
            if result['status'] == 'scored':
                rows += [(p['t'] * 1000, {'truth': p['truth'], 'error': p['error'], 'base_error': p.get('base_error')}) for p in result['points'] if p['truth'] is not None]
            self.curve = None
        recent = [r for r in self.readings if r[0] <= t][-4:]
        if may_guess and self.curve is None and recent and t - recent[-1][0] <= max(600, 2 * self.rules['step_s']):
            slope = (recent[-1][1] - recent[0][1]) / max(1, recent[-1][0] - recent[0][0]) if len(recent) > 1 else 0.0
            moments = grid(self.rules, t)
            clamp = lambda v: float(round(min(self.rules['high'], max(self.rules['low'], v))))
            # The trend fades out over the curve: a line carried on forever overshoots.
            guesses = [clamp(recent[-1][1] + slope * (m - t) * 0.5) for m in moments]
            self.curve = (t, guesses, recent[-1][1])
            rows += [(m * 1000, {'guess': g, 'guess_made': t * 1000}) for m, g in zip(moments, guesses)]
        return rows


def sample_every(rules):
    """How often a made-up person has a reading, in seconds: a CGM's five minutes, or a watch's few seconds."""
    return min(rules['step_s'], 300) if rules['smooth_s'] == 0 else max(5, rules['smooth_s'] // 6)


def demo(args):
    reader = Iotdb(args.url, 'student', args.student_password) if args.student_password else Iotdb(args.url, 'root', args.root_password)
    tid, spec = find_trial(reader, args.trial)
    writer = Iotdb(args.url, 'phone', args.phone_password) if args.phone_password else Iotdb(args.url, 'root', args.root_password)
    people = [[Pretender(rules, args.seed + i) for rules in spec['x-tracks']] for i in range(args.people)]
    now = int(time.time())
    for number, path in enumerate(args.replay or []):
        who = hashlib.sha256(Path(path).name.encode()).hexdigest()[:8]
        played = [Replay(rules, path, now - args.history * 60, who) for rules in spec['x-tracks']]
        people.append([p for p in played if p.rows])
        print(f'A recorded person from {Path(path).name} plays as p{who}: ' + ', '.join(f'{len(p.rows)} {p.rules["track"]} readings' for p in played if p.rows))
    for index, tracks in enumerate(people):
        for person in tracks:
            rows, every = [], sample_every(person.rules)
            for i, t in enumerate(range(now - args.history * 60, now, every)):
                rows += person.step(t, may_guess=person.rules['predict'] and (i + index * 3) % 4 == 0)
            device = track_path(tid, person.who, person.rules['track'])
            for start in range(0, len(rows), 400):
                writer.insert(device, rows[start:start + 400])
    names = ', '.join(rules['track'] + ('' if rules['predict'] else ' (shared only)') for rules in spec['x-tracks'])
    print(f'{args.people} made-up people in {trial_path(tid)}: {args.history} min of history written for {names}')
    if args.minutes <= 0:
        return
    print(f'Now live for {args.minutes} min; Ctrl-C to stop')
    due = {id(person): time.time() for tracks in people for person in tracks}
    tick, end = 0, time.time() + args.minutes * 60
    try:
        while time.time() < end:
            time.sleep(1)
            tick += 1
            for index, tracks in enumerate(people):
                for person in tracks:
                    if time.time() < due[id(person)]:
                        continue
                    due[id(person)] = time.time() + sample_every(person.rules)
                    rows = person.step(int(time.time()), may_guess=person.rules['predict'] and (tick + index) % 3 == 0)
                    writer.insert(track_path(tid, person.who, person.rules['track']), rows)
    except KeyboardInterrupt:
        pass


# ---- a board to start from ----

def standings(db, tid, track):
    """Per person but the host, who streams and does not play, for one track: how many points were scored, the mean error, the mean error of "no change",
    the latest reading."""
    devices = f'{trial_path(tid)}.*.{track}'
    table = db.query(f'select count(error), avg(error), avg(base_error) from {devices} align by device')
    latest = db.query(f'select last value from {devices}')
    last = {series.rsplit('.', 1)[0]: float(value) for series, value in zip(*(latest.get('values') or [[], []])[:2])}
    rows = []
    for device, count, error, base in zip(*(table.get('values') or [[], [], [], []])):
        if device.split('.')[-2] == 'phost':
            continue
        rows.append({'who': device.split('.')[-2], 'scored': count or 0, 'error': error, 'base_error': base, 'latest': last.get(device)})
    return sorted(rows, key=lambda r: (r['error'] is None, r['error'] or 0))


COMPLETION = ('completion_asked', 'completion_answered', 'completion_skipped')


def completions(db, tid):
    """Per person, how much of the trial's questions they did, as their phone last reported it: asked, answered,
    skipped, and when. Skips reach the server only as this count. A report cut short is left out, never mixed with an
    older one: the three counts of one report share one time."""
    root = trial_path(tid)
    answer = db.query('select last value from ' + ', '.join(f'{root}.*.{device}' for device in COMPLETION))
    found = {}
    for when, series, value in zip(answer.get('timestamps') or [], *(answer.get('values') or [[], []])[:2]):
        who, device = series[len(root) + 1:].split('.')[:2]
        found.setdefault(who, {})[device] = (int(float(value)), when)
    rows = []
    for who, got in found.items():
        if len(got) == len(COMPLETION) and len({when for _, when in got.values()}) == 1:
            asked, answered = got['completion_asked'][0], got['completion_answered'][0]
            rows.append({'who': who, 'asked': asked, 'answered': answered, 'skipped': got['completion_skipped'][0],
                         'percent': answered * 100 // asked if asked else None, 'at': max(v[1] for v in got.values())})
    return sorted(rows, key=lambda r: -(r['percent'] if r['percent'] is not None else -1))


def board(args):
    db = Iotdb(args.url, args.user, args.password)
    tid, spec = find_trial(db, args.trial)
    shown = [track_rules(spec, args.track)] if args.track else (predicted(spec) or spec.get('x-tracks') or [])
    number = lambda value: '-' if value is None else f'{value:.1f}'
    while True:
        print(f'\n{spec["title"]}  ({trial_path(tid)})  {time.strftime("%H:%M:%S")}')
        result = {}
        for rules in shown:
            rows = result[rules['track']] = standings(db, tid, rules['track'])
            print(f'  {rules["track"]}, {rules["unit"]}')
            print(f'  {"":>3} {"who":<10} {"off by":>8} {"no change":>10} {"scored":>7} {"now":>7}')
            for place, row in enumerate(rows, 1):
                print(f'  {place:>3} {row["who"]:<10} {number(row["error"]):>8} {number(row["base_error"]):>10} {row["scored"]:>7} {number(row["latest"]):>7}')
        if spec.get('x-tasks'):
            done = result['completion'] = completions(db, tid)
            print('  questions completed')
            print(f'  {"who":<10} {"done":>6} {"answered":>9} {"of":>4} {"skipped":>8}  as of')
            for row in done:
                percent = '-' if row['percent'] is None else f'{row["percent"]} %'
                print(f'  {row["who"]:<10} {percent:>6} {row["answered"]:>9} {row["asked"]:>4} {row["skipped"]:>8}  {time.strftime("%d %b %H:%M", time.localtime(row["at"] / 1000))}')
        if args.once:
            return result
        time.sleep(args.every)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.split('\n')[0])
    commands = parser.add_subparsers(dest='command', required=True)

    def server(sub):
        sub.add_argument('--url', default=DEFAULT_URL, help='the REST address of the IoTDB')
        sub.add_argument('--root-password', default='root')

    sub = commands.add_parser('start', help='download once, turn on REST and MQTT, start')
    sub.add_argument('--root', default=str(ROOT), help='where the release is unpacked')
    sub.add_argument('--zip', help='a release zip already downloaded')
    sub.set_defaults(run=start)
    sub = commands.add_parser('stop')
    sub.add_argument('--root', default=str(ROOT))
    sub.set_defaults(run=stop)
    sub = commands.add_parser('setup', help='the databases and the two users')
    server(sub)
    sub.add_argument('--host-password')
    sub.add_argument('--phone-password')
    sub.add_argument('--student-password')
    sub.add_argument('--new-root-password', help='change root\'s password; do this on any server others can reach')
    sub.set_defaults(run=setup)
    sub = commands.add_parser('trial', help='store a trial file on the server')
    sub.add_argument('file')
    sub.add_argument('--url', default=DEFAULT_URL)
    sub.add_argument('--user', default='root')
    sub.add_argument('--password', default='root')
    sub.set_defaults(run=register)
    sub = commands.add_parser('invite', help='one string per invited person, each with its own login')
    sub.add_argument('trial')
    sub.add_argument('--count', type=int, default=1)
    sub.add_argument('--url', default=DEFAULT_URL)
    sub.add_argument('--app-url', help='the server\'s address as the phones reach it, when it differs from --url')
    sub.add_argument('--user', default='host')
    sub.add_argument('--password', required=True)
    sub.set_defaults(run=invite)
    sub = commands.add_parser('demo', help='made-up participants')
    server(sub)
    sub.add_argument('trial')
    sub.add_argument('--people', type=int, default=6)
    sub.add_argument('--history', type=int, default=60, help='minutes of past data to write first')
    sub.add_argument('--minutes', type=int, default=30, help='how long to go on live; 0 writes the history only')
    sub.add_argument('--seed', type=int, default=7)
    sub.add_argument('--replay', action='append', help='a recorded person as one more participant: a CSV with a time column and one column per track; may be given several times')
    sub.add_argument('--phone-password')
    sub.add_argument('--student-password')
    sub.set_defaults(run=demo)
    sub = commands.add_parser('board', help='a leaderboard in the terminal')
    sub.add_argument('trial')
    sub.add_argument('--url', default=DEFAULT_URL)
    sub.add_argument('--user', default='student')
    sub.add_argument('--password', required=True)
    sub.add_argument('--track', help='one track; by default every track people guess')
    sub.add_argument('--every', type=int, default=5)
    sub.add_argument('--once', action='store_true')
    sub.set_defaults(run=board)

    args = parser.parse_args(argv)
    try:
        args.run(args)
    except (Failed, BadTrial) as failure:
        print(f'error: {failure}', file=sys.stderr)
        return 1
    return 0


if __name__ == '__main__':
    sys.exit(main())
