#!/usr/bin/env python3
"""A local Grafana on a trial's IoTDB: fetch and start it, with a starter dashboard for one trial.

Grafana is how a trial is looked at by many people at once: everyone's live line, each person's guess over
what really happened, and who is closest (docs/citizen-trials.md). This starts one on a developer's machine,
beside the local IoTDB of `scripts/trial_iotdb.py`, with Apache IoTDB's own Grafana data source and a
dashboard made for the trial. Nothing of Grafana is kept in the repository: `start` downloads the official
release and the plugin into the gitignored `data/output/grafana/` and checks their checksums.

    uv run scripts/trial_grafana.py start TRIAL --password READ_PASSWORD   # http://127.0.0.1:3000
    uv run scripts/trial_grafana.py stop
    uv run --with playwright scripts/trial_grafana.py picture TRIAL out.png    # the dashboard as an image

TRIAL is a trial's id (or its first 12 digits) on the IoTDB at --url. Grafana reads as the read-only user
(`student` by default), so a dashboard can never write. Anyone who opens the page may look without logging
in, since this is a local tool; the admin password is printed for editing and saving dashboards.
The dashboard is a starting point: open it, copy a panel, change the query. A panel's query has two parts,
what to select (`value`, `guess`, `error`, an aggregate such as `avg(error)`) and from which series
(`root.trials.t<id>.*.<track>`, the `*` standing for every person).
"""
import argparse
import hashlib
import json
import os
import platform
import secrets
import shutil
import signal
import subprocess
import sys
import tarfile
import time
import urllib.error
import urllib.request
import zipfile
from pathlib import Path

from trial_iotdb import DEFAULT_URL, Failed, Iotdb, find_trial, trial_path

VERSION = '12.3.0'
RELEASES = {  # platform -> (file suffix, sha256), from dl.grafana.com's own .sha256 files
    ('Linux', 'x86_64'): ('linux-amd64.tar.gz', 'dd34d03f8dbf815f153b638b793e6ab1b9d205b7c0a15dddd851332f0c9ac01c'),
    ('Linux', 'aarch64'): ('linux-arm64.tar.gz', 'd7823bb36a89d2f14a002e0a0332515936fd0e732313e0dc44b12da669ee5ff8'),
    ('Darwin', 'arm64'): ('darwin-arm64.tar.gz', '1840da06741952e48507b2839c6c6c8a8358725324efbebaa27ab38dec82f8b9'),
    ('Darwin', 'x86_64'): ('darwin-amd64.tar.gz', '8ffbbca133d2b8c350d7d13f7dfc4eeeba695396c39cc463100a6d57cc9a252c'),
    ('Windows', 'AMD64'): ('windows-amd64.zip', '79ea9c13c45af8f0ab91d214c1deb26dc5361885ab14dfc6fbc469438537078c'),
}
PLUGIN = 'apache-iotdb-datasource'
PLUGIN_VERSION = '1.0.1'
PLUGIN_SHA256 = '1af470fcb72788e80c83d93b739362e230c52fd345f31d53262a6a8b09913458'
PLUGIN_URL = f'https://grafana.com/api/plugins/{PLUGIN}/versions/{PLUGIN_VERSION}/download'
ROOT = Path(__file__).resolve().parent.parent / 'data' / 'output' / 'grafana'
PORT = 3000
COLOURS = ['#4CAF50', '#FDD835', '#FB8C00', '#F4511E', '#FFFFFF', '#9AA3A8', '#42A5F5', '#AB47BC']


def download(url, target, sha256):
    if not target.is_file():
        print(f'Downloading {url}')
        try:
            request = urllib.request.Request(url, headers={'User-Agent': 'glucowatch-dev'})
            with urllib.request.urlopen(request, timeout=180) as answer, target.open('wb') as out:
                shutil.copyfileobj(answer, out)
        except (urllib.error.URLError, OSError) as error:
            target.unlink(missing_ok=True)
            raise Failed(f'{url} could not be downloaded: {error}')
    if hashlib.sha256(target.read_bytes()).hexdigest() != sha256:
        raise Failed(f'{target} does not match its checksum; delete it and try again')


def fetch(root, archive=None, plugin_zip=None):
    """Grafana and the IoTDB data source, unpacked under [root]. Returns Grafana's home folder."""
    root.mkdir(parents=True, exist_ok=True)
    key = (platform.system(), platform.machine())
    if key not in RELEASES:
        raise Failed(f'No Grafana download is listed here for {key[0]} on {key[1]}')
    suffix, sha256 = RELEASES[key]
    home = next((p for p in root.glob('grafana-*') if (p / 'bin').is_dir()), None)
    if home is None:
        packed = Path(archive) if archive else root / f'grafana-{VERSION}.{suffix}'
        download(f'https://dl.grafana.com/oss/release/grafana-{VERSION}.{suffix}', packed, sha256)
        if suffix.endswith('.zip'):
            with zipfile.ZipFile(packed) as z:
                z.extractall(root)
        else:
            with tarfile.open(packed) as t:
                t.extractall(root, filter='data')
        home = next(p for p in root.glob('grafana-*') if (p / 'bin').is_dir())
    plugins = root / 'plugins'
    if not (plugins / PLUGIN / 'plugin.json').is_file():
        packed = Path(plugin_zip) if plugin_zip else root / f'{PLUGIN}-{PLUGIN_VERSION}.zip'
        download(PLUGIN_URL, packed, PLUGIN_SHA256)
        plugins.mkdir(exist_ok=True)
        with zipfile.ZipFile(packed) as z:
            z.extractall(plugins)
        if os.name != 'nt':
            for binary in (plugins / PLUGIN).glob('gpx_*'):
                binary.chmod(0o755)
    return home


# ---- the dashboard ----

def target(ref, select, tid, track, control=''):
    """One query of Apache IoTDB's Grafana data source: what to select, and from every person's series of a track."""
    return {'refId': ref, 'sqlType': 'SQL: Full Customized', 'expression': list(select),
            'prefixPath': [f'{trial_path(tid)}.*.{track}'], 'condition': '', 'control': control,
            'isDropDownList': False, 'paths': [], 'options': [], 'fillClauses': '', 'hide': False,
            'datasource': {'type': PLUGIN, 'uid': 'iotdb'}}


def panel(pid, title, kind, grid, targets, unit='', description='', overrides=(), options=None, custom=None):
    return {
        'id': pid, 'title': title, 'type': kind, 'gridPos': dict(zip('xywh', grid)), 'description': description,
        'datasource': {'type': PLUGIN, 'uid': 'iotdb'}, 'targets': targets,
        'fieldConfig': {'defaults': {'unit': unit, 'custom': custom or {}, 'color': {'mode': 'palette-classic'}},
                        'overrides': list(overrides)},
        'options': options or {},
        # root.trials.t<id>.p3a096533.glucose.value reads as "p3a096533 value" in a legend.
        'transformations': [{'id': 'renameByRegex', 'options': {'regex': r'^.*\.(p[0-9a-z]+)\.[A-Za-z0-9_]+\.([a-z_]+)\)?$', 'renamePattern': '$1 $2'}}],
    }


def by_name(pattern, properties):
    return {'matcher': {'id': 'byRegexp', 'options': pattern},
            'properties': [{'id': key, 'value': value} for key, value in properties.items()]}


def dashboard(tid, spec):
    """A starter dashboard for one trial: every person's line per track, guesses over the real line, and errors."""
    units = {'mg/dL': 'mg/dL', 'beats/min': 'bpm'}
    panels, y, pid = [], 0, 1
    for rules in spec['x-tracks']:
        track, unit = rules['track'], units.get(rules['unit'], rules['unit'])
        name = track.replace('_', ' ').capitalize()
        lines = {'lineWidth': 2, 'spanNulls': 3 * rules['step_s'] * 1000 if rules['smooth_s'] == 0 else 120000, 'showPoints': 'never'}
        if not rules['predict']:
            panels.append(panel(pid, f"{name}: everyone's line", 'timeseries', (0, y, 24, 8), [target('A', ['value'], tid, track)], unit,
                                'Shared while each person\'s trial runs. One line per person.', custom=lines))
            pid += 1; y += 8
            continue
        dashes = by_name('.* guess$', {'custom.lineStyle': {'fill': 'dash', 'dash': [8, 6]}, 'custom.lineWidth': 2, 'custom.showPoints': 'always', 'custom.pointSize': 5})
        panels.append(panel(pid, f'{name}: real lines, and the guesses drawn ahead of them', 'timeseries', (0, y, 24, 10),
                            [target('A', ['value', 'guess'], tid, track)], unit,
                            'Solid: what each person\'s sensor read. Dashed: the curve they drew, stored at the moments it is about, '
                            'so it runs ahead of the real line until that catches up.', overrides=[dashes], custom=lines))
        panels.append(panel(pid + 1, f'{name}: how far off each guess was', 'timeseries', (0, y + 10, 14, 8),
                            [target('A', ['error'], tid, track)], unit,
                            'The gap between a guess and what happened, at every point of a finished curve.',
                            custom={'drawStyle': 'points', 'pointSize': 6, 'showPoints': 'always'}))
        panels.append(panel(pid + 2, f'{name}: average error per person', 'bargauge', (14, y + 10, 10, 8),
                            [target('A', ['avg(error)'], tid, track)], unit,
                            'Lower is better. Over the time range chosen at the top right.',
                            options={'orientation': 'horizontal', 'displayMode': 'basic', 'reduceOptions': {'calcs': ['lastNotNull'], 'values': False}}))
        pid += 3; y += 18
    return {
        'uid': f'trial-{tid[:12]}', 'title': f'Trial: {spec["title"]}', 'tags': ['trial'], 'timezone': 'browser',
        'schemaVersion': 39, 'version': 1, 'refresh': '10s', 'time': {'from': 'now-45m', 'to': 'now+20m'},
        'description': f'{spec.get("summary", "")} Trial {tid[:12]}, series under {trial_path(tid)}.'.strip(),
        'panels': panels, 'editable': True, 'graphTooltip': 1,
    }


def all_trials():
    """One dashboard for every trial on the server: a Trial dropdown, filled live from root.trials, picks the
    branch. Streamed trials keep the host's readings under phost and the participants' guesses and errors
    under their own branches; the `*` in each path takes both."""
    def pick(ref, select, track):
        query = target(ref, select, '0' * 12, track)
        query['prefixPath'] = [f'root.trials.$trial.*.{track}']
        return query
    panels, y, pid = [], 0, 1
    for track, name, unit in (('glucose', 'Glucose', 'mg/dL'), ('heart_rate', 'Heart rate', 'bpm')):
        lines = {'lineWidth': 2, 'spanNulls': 900000, 'showPoints': 'never'}
        dashes = by_name('.* guess$', {'custom.lineStyle': {'fill': 'dash', 'dash': [8, 6]}, 'custom.showPoints': 'always', 'custom.pointSize': 5})
        panels.append(panel(pid, f'{name}: real lines and the guesses drawn ahead of them', 'timeseries', (0, y, 24, 10),
                            [pick('A', ['value', 'guess'], track)], unit,
                            'Solid: readings (in a streamed trial, the host\'s, as phost). Dashed: drawn guesses.',
                            overrides=[dashes], custom=lines))
        panels.append(panel(pid + 1, f'{name}: how far off each guess was', 'timeseries', (0, y + 10, 14, 8),
                            [pick('A', ['error'], track)], unit, custom={'drawStyle': 'points', 'pointSize': 6, 'showPoints': 'always'}))
        panels.append(panel(pid + 2, f'{name}: average error per person', 'bargauge', (14, y + 10, 10, 8),
                            [pick('A', ['avg(error)'], track)], unit, 'Lower is better.',
                            options={'orientation': 'horizontal', 'displayMode': 'basic', 'reduceOptions': {'calcs': ['lastNotNull'], 'values': False}}))
        pid += 3; y += 18
    source = {'type': PLUGIN, 'uid': 'iotdb'}
    # The answer may be full paths or bare names; the regex keeps the t<12 hex> part either way.
    trial = {'name': 'trial', 'label': 'Trial', 'type': 'query', 'datasource': source, 'refresh': 2,
             'query': 'show child nodes root.trials', 'definition': 'show child nodes root.trials',
             'regex': '/(t[0-9a-f]{12})$/', 'sort': 1, 'includeAll': False, 'multi': False}
    return {'uid': 'trials', 'title': 'Trials', 'tags': ['trial'], 'timezone': 'browser', 'schemaVersion': 39, 'version': 1,
            'refresh': '10s', 'time': {'from': 'now-3h', 'to': 'now+1h'}, 'templating': {'list': [trial]},
            'panels': panels, 'editable': True, 'graphTooltip': 1}


def board(args):
    Path(args.out).write_text(json.dumps(all_trials(), indent=1) + '\n', encoding='utf-8')
    print(f'wrote {args.out}')


def provision(root, url, user, password, tid, spec):
    base = root / 'provisioning'
    for folder in ('datasources', 'dashboards', 'plugins', 'alerting'):
        (base / folder).mkdir(parents=True, exist_ok=True)
    boards = root / 'dashboards'
    boards.mkdir(exist_ok=True)
    source = {'apiVersion': 1, 'datasources': [{
        'name': 'IoTDB', 'uid': 'iotdb', 'type': PLUGIN, 'access': 'proxy', 'isDefault': True, 'editable': True,
        'jsonData': {'url': url, 'username': user}, 'secureJsonData': {'password': password}}]}
    # JSON is YAML, so the provisioning files need no YAML writer.
    (base / 'datasources' / 'iotdb.yaml').write_text(json.dumps(source, indent=1))
    (base / 'dashboards' / 'trials.yaml').write_text(json.dumps({'apiVersion': 1, 'providers': [{
        'name': 'trials', 'type': 'file', 'allowUiUpdates': True, 'updateIntervalSeconds': 10, 'options': {'path': str(boards)}}]}, indent=1))
    (boards / f'trial-{tid[:12]}.json').write_text(json.dumps(dashboard(tid, spec), indent=1))


# ---- start and stop ----

def up(port=PORT):
    try:
        opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
        with opener.open(f'http://127.0.0.1:{port}/api/health', timeout=3) as answer:
            return json.loads(answer.read()).get('database') == 'ok'
    except (urllib.error.URLError, OSError, ValueError):
        return False


def start(args):
    root = Path(args.root)
    db = Iotdb(args.url, args.user, args.password)
    tid, spec = find_trial(db, args.trial)
    home = fetch(root, args.archive, args.plugin_zip)
    provision(root, args.url, args.user, args.password, tid, spec)
    address = f'http://127.0.0.1:{args.port}/d/trial-{tid[:12]}'
    if up(args.port):
        print(f'Grafana is already up; the dashboard was written and appears within 10 s: {address}')
        return
    admin = secrets.token_urlsafe(9)
    env = dict(os.environ, GF_PATHS_DATA=str(root / 'data'), GF_PATHS_LOGS=str(root / 'logs'), GF_PATHS_PLUGINS=str(root / 'plugins'),
               GF_PATHS_PROVISIONING=str(root / 'provisioning'), GF_SERVER_HTTP_PORT=str(args.port), GF_SERVER_HTTP_ADDR=args.host,
               GF_SECURITY_ADMIN_PASSWORD=admin, GF_AUTH_ANONYMOUS_ENABLED='true', GF_AUTH_ANONYMOUS_ORG_ROLE='Viewer',
               GF_USERS_DEFAULT_THEME='dark', GF_DASHBOARDS_MIN_REFRESH_INTERVAL='5s',
               # A local tool tells nobody that it runs.
               GF_ANALYTICS_REPORTING_ENABLED='false', GF_ANALYTICS_CHECK_FOR_UPDATES='false',
               GF_ANALYTICS_CHECK_FOR_PLUGIN_UPDATES='false', GF_NEWS_NEWS_FEED_ENABLED='false', GF_PLUGINS_PREINSTALL_DISABLED='true')
    binary = home / 'bin' / ('grafana.exe' if os.name == 'nt' else 'grafana')
    (root / 'logs').mkdir(exist_ok=True)
    with (root / 'logs' / 'start.log').open('w') as log:
        process = subprocess.Popen([str(binary), 'server', '--homepath', str(home)], cwd=home, env=env, stdout=log, stderr=subprocess.STDOUT,
                                   start_new_session=os.name != 'nt')
    (root / 'grafana.pid').write_text(str(process.pid))
    for _ in range(60):
        if up(args.port):
            print(f'Grafana {VERSION} is up: {address}\n  to edit and save: user admin, password {admin} (new at every first start)\n  it reads IoTDB at {args.url} as {args.user}')
            return
        if process.poll() is not None:
            break
        time.sleep(2)
    raise Failed(f'Grafana did not start; see {root / "logs" / "start.log"}')


def stop(args):
    pid_file = Path(args.root) / 'grafana.pid'
    if not pid_file.is_file():
        raise Failed('No Grafana was started from here')
    try:
        os.kill(int(pid_file.read_text()), signal.SIGTERM)
    except (ProcessLookupError, ValueError):
        pass
    pid_file.unlink()
    print('Stopped')


def picture(args):
    """The trial's dashboard as an image, through a headless Chromium (`playwright install chromium-headless-shell` once)."""
    try:
        from playwright.sync_api import sync_playwright
    except ImportError:
        raise Failed('This needs Playwright: uv run --with playwright scripts/trial_grafana.py picture ...')
    address = f'http://127.0.0.1:{args.port}/d/trial-{args.trial[:12]}?kiosk&refresh=5s&from={args.time_from}&to={args.time_to}'
    with sync_playwright() as play:
        browser = play.chromium.launch(args=['--no-proxy-server'])
        page = browser.new_page(viewport={'width': args.width, 'height': args.height}, device_scale_factor=1)
        page.goto(address, wait_until='domcontentloaded', timeout=60000)
        page.wait_for_timeout(args.wait * 1000)  # the panels load their data after the page itself
        page.screenshot(path=args.out, full_page=True)
        browser.close()
    print(f'{args.out}: {address}')


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.split('\n')[0])
    commands = parser.add_subparsers(dest='command', required=True)
    sub = commands.add_parser('start', help='download once, write the dashboard for a trial, start')
    sub.add_argument('trial')
    sub.add_argument('--url', default=DEFAULT_URL, help='the REST address of the IoTDB')
    sub.add_argument('--user', default='student')
    sub.add_argument('--password', required=True)
    sub.add_argument('--port', type=int, default=PORT)
    sub.add_argument('--host', default='127.0.0.1', help='0.0.0.0 lets others on the network open the dashboards')
    sub.add_argument('--root', default=str(ROOT))
    sub.add_argument('--archive', help='a Grafana release archive already downloaded')
    sub.add_argument('--plugin-zip', help='the IoTDB data source zip already downloaded')
    sub.set_defaults(run=start)
    sub = commands.add_parser('stop')
    sub.add_argument('--root', default=str(ROOT))
    sub.set_defaults(run=stop)
    sub = commands.add_parser('picture', help='the dashboard as an image')
    sub.add_argument('trial')
    sub.add_argument('out')
    sub.add_argument('--port', type=int, default=PORT)
    sub.add_argument('--width', type=int, default=1500)
    sub.add_argument('--height', type=int, default=1500)
    sub.add_argument('--wait', type=int, default=12, help='seconds to let the panels load')
    sub.add_argument('--time-from', default='now-45m')
    sub.add_argument('--time-to', default='now+20m')
    sub.set_defaults(run=picture)
    sub = commands.add_parser('board', help='write the one dashboard for every trial, with a Trial dropdown')
    sub.add_argument('out')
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
