#!/usr/bin/env python3
"""A local Apache IoTDB for citizen trials: fetch and start it, set up trials, play made-up participants, watch them.

IoTDB is the time-series database the trials stream to (docs/citizen-trials.md). Phones write readings,
guesses and scores to it over its REST API or MQTT; students read it with Grafana, Python, REST or MQTT and
build their own dashboards. This script gives a developer the same thing on their own machine, and sets up a
real server the same way. Nothing of IoTDB is kept in the repository: `start` downloads the official release
into the gitignored `data/output/iotdb/` and checks its checksum. Standard library only; IoTDB itself needs Java 8+.

    uv run scripts/trial_iotdb.py start                      # download once, turn on REST and MQTT, start
    uv run scripts/trial_iotdb.py setup                      # the database and the two users; prints their passwords
    uv run scripts/trial_iotdb.py trial trial.json           # register a trial file; prints its id and path
    uv run scripts/trial_iotdb.py demo TRIAL --people 6      # made-up people: an hour of history, then live
    uv run scripts/trial_iotdb.py board TRIAL                # a leaderboard in the terminal, a start for your own
    uv run scripts/trial_iotdb.py stop

`setup`, `trial`, `demo` and `board` take `--url` (default http://127.0.0.1:18080), so they work on any IoTDB.

How a trial is laid out, so every tool finds the same thing:
    root.trials.t<id>.p<person>.<track>       a reading, FLOAT (heart_rate in beats/min, glucose in mg/dL)
    root.trials.t<id>.p<person>.guess         one point of a drawn curve, stored at the moment it is ABOUT
    root.trials.t<id>.p<person>.guess_made    beside each such point: when the curve was locked, epoch ms
    root.trials.t<id>.p<person>.truth         what really was at that moment, by the trial's smoothing rule
    root.trials.t<id>.p<person>.error         |guess - truth| at that moment
    root.trials.t<id>.p<person>.base_error    the same for "no change", a flat line at the last value seen
    root.trial_info.t<id>.protocol            the trial file itself, as text
<id> is the first 12 hex digits of the trial file's SHA-256. A guess sits on the same time axis as the
readings, so a chart overlays the drawn curve and the real line with no extra work. A device template gives
every participant the same typed series, so queries across people work whatever each sender's JSON looked like.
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
import urllib.request
import zipfile
from pathlib import Path

from trial_rules import BadTrial, canonical, ends, grid, normal_trial, score, trial_id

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
    if not who.isalnum():
        raise Failed('A person id is letters and digits')
    return f'{trial_path(tid)}.p{who}'


def template_name(track):
    return f'trial_{track}'


def template_sql(track):
    return f'create device template {template_name(track)} ({track} FLOAT, guess FLOAT, guess_made INT64, truth FLOAT, error FLOAT, base_error FLOAT)'


def insert_body(device, rows):
    """The REST `insertRecords` body for one device. [rows] are (epoch ms, {series: number}); `guess_made` is
    a whole number of milliseconds and everything else a decimal, as the template says."""
    kept = [(int(t), {k: v for k, v in values.items() if v is not None}) for t, values in rows]
    kept = [(t, values) for t, values in kept if values]
    return {
        'devices': [device] * len(kept),
        'timestamps': [t for t, _ in kept],
        'measurements_list': [list(values) for _, values in kept],
        'data_types_list': [['INT64' if name == 'guess_made' else 'FLOAT' for name in values] for _, values in kept],
        'values_list': [[int(v) if name == 'guess_made' else float(v) for name, v in values.items()] for _, values in kept],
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
    for name, password in (('phone', phone), ('student', student)):
        made = db.run(f"create user {name} '{password}'", exists)
        if made.get('code') != 200:
            db.run(f"alter user {name} set password '{password}'")
    db.run('grant write_data, read_data, write_schema, read_schema on root.trials.** to user phone')
    db.run('grant write_data, read_data, write_schema, read_schema on root.trial_info.** to user phone')
    db.run('grant read_data, read_schema on root.trials.** to user student')
    db.run('grant read_data, read_schema on root.trial_info.** to user student')
    if args.new_root_password:
        db.run(f"alter user root set password '{args.new_root_password}'")
    print(f'IoTDB at {args.url} is set up for trials.')
    print(f'  phones write as    phone   / {phone}')
    print(f'  students read as   student / {student}')
    if args.new_root_password:
        print('  the root password was changed')
    elif args.root_password == 'root':
        print('  root still has its default password: pass --new-root-password before this server meets the internet')


def register(args):
    db = Iotdb(args.url, 'root', args.root_password)
    try:
        spec = normal_trial(json.loads(Path(args.file).read_text(encoding='utf-8')))
    except (BadTrial, ValueError, OSError) as error:
        raise Failed(f'{args.file}: {error}')
    tid = trial_id(spec)
    track = spec['x-prediction']['track']
    exists = ('already', 'exist', 'has been', 'Duplicated')
    db.run(template_sql(track), exists)
    db.run(f'set device template {template_name(track)} to {trial_path(tid)}', exists + ('Template',))
    text = canonical(spec).decode().replace("'", "''")
    db.run(f"insert into root.trial_info.{short(tid)}(timestamp, protocol) values({int(time.time() * 1000)}, '{text}')")
    rules = spec['x-prediction']
    print(f'{spec["title"]}\n  id    {tid}\n  path  {trial_path(tid)}\n  track {track}: a curve of {rules["horizon_s"]} s, '
          f'starting {rules["start_in_s"]} s after it is locked, a point every {rules["step_s"]} s')
    return tid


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
        self.random = random.Random(seed)
        self.who = f'{self.random.getrandbits(32):08x}'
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
        rows = [(t * 1000, {self.rules['track']: value})]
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


def sample_every(rules):
    """How often a made-up person has a reading, in seconds: a CGM's five minutes, or a watch's few seconds."""
    return min(rules['step_s'], 300) if rules['smooth_s'] == 0 else max(5, rules['smooth_s'] // 6)


def demo(args):
    reader = Iotdb(args.url, 'student', args.student_password) if args.student_password else Iotdb(args.url, 'root', args.root_password)
    tid, spec = find_trial(reader, args.trial)
    rules = spec['x-prediction']
    writer = Iotdb(args.url, 'phone', args.phone_password) if args.phone_password else Iotdb(args.url, 'root', args.root_password)
    people = [Pretender(rules, args.seed + i) for i in range(args.people)]
    every = sample_every(rules)
    now = int(time.time())
    for index, person in enumerate(people):
        rows = []
        for i, t in enumerate(range(now - args.history * 60, now, every)):
            rows += person.step(t, may_guess=(i + index * 3) % 4 == 0)
        for start in range(0, len(rows), 400):
            writer.insert(person_path(tid, person.who), rows[start:start + 400])
    print(f'{args.people} made-up people in {trial_path(tid)}: {args.history} min of history written, a reading every {every} s')
    if args.minutes <= 0:
        return
    print(f'Now live for {args.minutes} min; Ctrl-C to stop')
    tick, end = 0, time.time() + args.minutes * 60
    try:
        while time.time() < end:
            time.sleep(every)
            tick += 1
            for index, person in enumerate(people):
                writer.insert(person_path(tid, person.who), person.step(int(time.time()), may_guess=(tick + index) % 3 == 0))
    except KeyboardInterrupt:
        pass


# ---- a board to start from ----

def standings(db, tid):
    """Per person: how many guesses were scored, the mean error, the mean error of "no change", the latest reading."""
    path = trial_path(tid)
    table = db.query(f'select count(error), avg(error), avg(base_error) from {path}.* align by device')
    latest = db.query(f'select last * from {path}.*')
    last = {}
    for series, value in zip(*(latest.get('values') or [[], []])[:2]):
        device, name = series.rsplit('.', 1)
        if name not in ('guess', 'guess_made', 'truth', 'error', 'base_error'):
            last[device] = float(value)
    rows = []
    for device, count, error, base in zip(*(table.get('values') or [[], [], [], []])):
        rows.append({'who': device.rsplit('.', 1)[1], 'scored': count or 0, 'error': error, 'base_error': base, 'latest': last.get(device)})
    return sorted(rows, key=lambda r: (r['error'] is None, r['error'] or 0))


def board(args):
    db = Iotdb(args.url, args.user, args.password)
    tid, spec = find_trial(db, args.trial)
    unit = spec['x-prediction']['unit']
    while True:
        rows = standings(db, tid)
        print(f'\n{spec["title"]}  ({trial_path(tid)})  {time.strftime("%H:%M:%S")}')
        print(f'{"":>3} {"who":<10} {"off by":>8} {"no change":>10} {"scored":>7} {"now":>7}  {unit}')
        for place, row in enumerate(rows, 1):
            number = lambda value: '-' if value is None else f'{value:.1f}'
            print(f'{place:>3} {row["who"]:<10} {number(row["error"]):>8} {number(row["base_error"]):>10} {row["scored"]:>7} {number(row["latest"]):>7}')
        if args.once:
            return rows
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
    sub.add_argument('--phone-password')
    sub.add_argument('--student-password')
    sub.add_argument('--new-root-password', help='change root\'s password; do this on any server others can reach')
    sub.set_defaults(run=setup)
    sub = commands.add_parser('trial', help='register a trial file')
    server(sub)
    sub.add_argument('file')
    sub.set_defaults(run=register)
    sub = commands.add_parser('demo', help='made-up participants')
    server(sub)
    sub.add_argument('trial')
    sub.add_argument('--people', type=int, default=6)
    sub.add_argument('--history', type=int, default=60, help='minutes of past data to write first')
    sub.add_argument('--minutes', type=int, default=30, help='how long to go on live; 0 writes the history only')
    sub.add_argument('--seed', type=int, default=7)
    sub.add_argument('--phone-password')
    sub.add_argument('--student-password')
    sub.set_defaults(run=demo)
    sub = commands.add_parser('board', help='a leaderboard in the terminal')
    sub.add_argument('trial')
    sub.add_argument('--url', default=DEFAULT_URL)
    sub.add_argument('--user', default='student')
    sub.add_argument('--password', required=True)
    sub.add_argument('--every', type=int, default=5)
    sub.add_argument('--once', action='store_true')
    sub.set_defaults(run=board)

    args = parser.parse_args(argv)
    try:
        args.run(args)
    except Failed as failure:
        print(f'error: {failure}', file=sys.stderr)
        return 1
    return 0


if __name__ == '__main__':
    sys.exit(main())
