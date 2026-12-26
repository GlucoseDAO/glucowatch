#!/usr/bin/env python3
"""Check a streamed trial end to end on several phone emulators: the host's phone streams, the others guess.

The host (the Galaxy S22-sized emulator, demo data: made-up glucose and heart rate) makes a trial in which everyone
guesses the host's readings and taps Stream my readings. Each participant phone has no glucose source at all: it
opens its own invitation, starts playing, sees the host's readings, locks a guess on both tracks and waits until
they are scored. The run passes when the host's branch on the server holds readings of both tracks, and every
participant's branch holds guesses and scores but no readings of its own.

Against a local IoTDB (`scripts/trial_iotdb.py start` and `setup`, as for `scripts/trial_screenshots.py`), or a real
one with `--url` and `--app-url` both set to its address. The host password is read from a file, never typed on the
command line. Nothing secret is on the screenshots: the host's own pages and the invitation links are not captured.

    uv run scripts/trial_stream_check.py --host-password-file FILE [--url URL --app-url URL] [--guests 2] [--no-build] [--keep]

Screenshots go to the gitignored data/output/screenshots/phone-galaxy-s22/ as stream-*.png and stream-overview.png.
"""
import argparse
import base64
import json
import os
import urllib.parse
import sys
import time
import zlib
from pathlib import Path

import phone_screenshots as phone
from trial_iotdb import DEFAULT_URL, Failed, Iotdb, find_trial, invitation, trial_path
from trial_rules import canonical, normal_trial
from trial_screenshots import open_trials

HOST = ('glucowatch_phone', 5554)
# Android 10 and a second Android 16 phone; the console ports stay even and inside 5554-5584 (AGENTS.md).
GUESTS = [('glucowatch_phone10', 5556), ('glucowatch_phone_b', 5558), ('glucowatch_phone_c', 5560)]


def file_link(path, title):
    """The trial file at [path] as the link the app opens (docs/trial-protocol.md), under [title] and a nonce of this run,
    so every run is a trial of its own."""
    trial = normal_trial(json.loads(path.read_text()) | {'title': title, 'x-nonce': f'run{int(time.time())}'})
    pack = zlib.compressobj(9, zlib.DEFLATED, -15)
    packed = pack.compress(canonical(trial)) + pack.flush()
    return trial, 'glucowatch://trial-file?f=' + base64.urlsafe_b64encode(packed).decode().rstrip('=')


def use(device):
    """Points the shared emulator helpers at one of the two phones."""
    phone.AVD, phone.PORT = device
    phone.SERIAL = f'emulator-{device[1]}'


def streamed_trials(db):
    """The short ids of the trials whose host has streamed something to this server."""
    try:
        devices = db.query('show devices root.trials.**').get('values', [[]])
    except Failed:
        return set()
    return {str(p).split('.')[2] for p in (devices[0] if devices else []) if '.phost.' in str(p)}


PROXY_KEYS = ('global_http_proxy_host', 'global_http_proxy_port', 'global_http_proxy_exclusion_list')


def network(through):
    """Gives the phone this machine's web proxy, or none. Android reads the three settings with the exclusion list
    only at start-up, so the device restarts (the same steps as scripts/trial_screenshots.py)."""
    for key in PROXY_KEYS + ('http_proxy',):
        phone.adb('shell', 'settings', 'delete', 'global', key, check=False)
    if not through:
        # Deleting the settings leaves a running phone on its old proxy; ":0" takes it off at once.
        phone.adb('shell', 'settings', 'put', 'global', 'http_proxy', ':0')
        return
    host, _, port = through.rpartition(':')
    for key, value in zip(PROXY_KEYS, (host, port, 'localhost,127.0.0.1')):
        phone.adb('shell', 'settings', 'put', 'global', key, value)
    phone.adb('reboot')
    time.sleep(10)
    deadline = time.time() + 240
    while time.time() < deadline:
        if phone.running() and phone.adb('shell', 'getprop', 'sys.boot_completed', check=False).strip() == '1':
            break
        time.sleep(3)
    else:
        sys.exit('A phone did not come back after the restart that applies the proxy')
    time.sleep(8)
    phone.adb('shell', 'wm', 'size', '1080x2340')
    phone.adb('shell', 'wm', 'density', '425')


def screen_text():
    """The text on the phone's screen, for checks that read what a person would."""
    phone.adb('shell', 'uiautomator', 'dump', '/sdcard/window.xml', check=False)
    return phone.adb('shell', 'cat', '/sdcard/window.xml', check=False)


def online():
    """Restarts Wi-Fi, which an emulator sometimes leaves unconnected after the restart that applies the proxy
    (one of three phones on 2026-12-11), and waits until Android says it is connected."""
    phone.adb('shell', 'svc', 'wifi', 'disable', check=False)
    time.sleep(2)
    phone.adb('shell', 'svc', 'wifi', 'enable', check=False)
    deadline = time.time() + 60
    while time.time() < deadline:
        if 'CONNECTED' in phone.adb('shell', 'dumpsys', 'connectivity', check=False).split('Active default network')[-1][:400].upper():
            return
        time.sleep(3)


def awake():
    """Keeps the screen on, and with it the Trials screen's sharing loop, while other phones are set up."""
    phone.adb('shell', 'input', 'keyevent', 'KEYCODE_WAKEUP', check=False)
    phone.adb('shell', 'wm', 'dismiss-keyguard', check=False)
    phone.adb('shell', 'svc', 'power', 'stayon', 'true', check=False)
    phone.adb('shell', 'settings', 'put', 'system', 'screen_off_timeout', '1800000', check=False)


def counts(db, tid):
    """Per branch of the trial: how many readings, guesses and scored points the server holds."""
    answer = db.query(f'select count(value), count(guess), count(error), count(given) from {trial_path(tid)}.** align by device')
    columns = answer.get('column_names') or answer.get('expressions') or []
    rows = list(zip(*answer.get('values', []))) if answer.get('values') else []
    found = {}
    for row in rows:
        record = dict(zip(columns, row))
        device = str(record.get('Device', ''))
        branch, _, series = device.removeprefix(trial_path(tid) + '.').partition('.')
        counted = {k: int(record.get(f'count({k})') or 0) for k in ('value', 'guess', 'error', 'given')}
        # An answer and the counts of answered questions are values too: only the glucose track holds readings.
        if series != 'glucose':
            counted['value'] = 0
        found[branch] = {k: found.get(branch, {}).get(k, 0) + v for k, v in counted.items()}
    return found


def overview(names):
    from PIL import Image
    width, gap = 330, 24
    height = round(2340 * width / 1080)
    sheet = Image.new('RGB', (gap + len(names) * (width + gap), height + 2 * gap), (0, 0, 0))
    for i, name in enumerate(names):
        image = Image.open(phone.OUT / f'{name}.png').convert('RGB').resize((width, height), Image.Resampling.LANCZOS)
        sheet.paste(image, (gap + i * (width + gap), gap))
    sheet.save(phone.OUT / 'stream-overview.png', optimize=True)
    print(f'[stream check] {(phone.OUT / "stream-overview.png").relative_to(phone.ROOT)}', flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__.split('\n')[0])
    parser.add_argument('--url', default=DEFAULT_URL, help='the IoTDB as this machine reaches it')
    parser.add_argument('--app-url', default='http://10.0.2.2:18080', help='the same IoTDB as the emulators reach it')
    parser.add_argument('--host-password-file', type=Path, required=True, help='a file holding the host login\'s password')
    parser.add_argument('--guests', type=int, default=2, choices=(1, 2, 3), help='how many participant phones')
    parser.add_argument('--guest-avds', default='', help='other virtual phones for the participants, by name with commas, up to three')
    parser.add_argument('--minutes', type=int, default=30, help='how long to wait for the guesses to be scored')
    parser.add_argument('--consent', action='store_true', help='the host adds a test consent form; participants agree, and the server must hold each agreement')
    parser.add_argument('--trial-file', type=Path, help='host this streamed trial file, with its questions, consent form and leaderboard choice, instead of the made-up one')
    parser.add_argument('--background', action='store_true',
                        help='every phone goes to its home screen once set up: streaming, reading and scoring must go on with the Trials screen closed')
    parser.add_argument('--no-build', action='store_true')
    parser.add_argument('--keep', action='store_true')
    args = parser.parse_args()

    password = args.host_password_file.read_text().strip()
    local = any(name in args.app_url for name in ('10.0.2.2', 'localhost', '127.0.0.1'))
    # A real server is reached through this machine's web proxy, when it has one; the phones get it as their own setting.
    proxy = next((os.environ[k] for k in ('https_proxy', 'HTTPS_PROXY', 'http_proxy', 'HTTP_PROXY') if os.environ.get(k)), '')
    through = '' if local else urllib.parse.urlsplit(proxy).netloc
    if local:
        # The emulator would send even its connection to this machine through the proxy (trial_screenshots.py).
        for key in ('https_proxy', 'HTTPS_PROXY', 'http_proxy', 'HTTP_PROXY'):
            os.environ.pop(key, None)
    host_db = Iotdb(args.url, 'host', password)
    title = f'Emulator check {time.strftime("%Y-%m-%d %H:%M")}'
    as_host = {'trialServer': args.app_url, 'trialUser': 'host', 'trialPassword': password, 'trialTitle': title}
    if args.trial_file:
        trial, as_host['trialFile'] = file_link(args.trial_file, title)
        if trial.get('x-subject') != 'host':
            sys.exit('This check needs a trial whose host streams: "x-subject": "host"')
        args.consent = 'x-consent' in trial
    guests = [(avd, port) for avd, (_, port) in zip(args.guest_avds.split(','), GUESTS)] if args.guest_avds else GUESTS[:args.guests]
    captured = []
    phone.OUT.mkdir(parents=True, exist_ok=True)

    def shot(device, name):
        use(device)
        if 'mWakefulness=Awake' not in phone.adb('shell', 'dumpsys', 'power', check=False):
            awake()   # the phone counts as unplugged, so "stay on" alone does not keep its screen lit
            time.sleep(3)
        phone.shot(name)
        captured.append(name)

    failures = []
    try:
        use(HOST)
        phone.boot()
        network(through)
        awake()
        phone.install(not args.no_build)
        phone.start_source('demo')
        before = streamed_trials(host_db)
        # Glucose only, a quarter hour ahead, streamed by the host.
        open_trials(auto='leave,host,stream' + (',consent' if args.consent else ''), extras=as_host)
        time.sleep(45)
        shot(HOST, 'stream-1-host-streaming')

        tid = None
        deadline = time.time() + 120
        while tid is None and time.time() < deadline:
            new = streamed_trials(host_db) - before
            if new:
                tid, _ = find_trial(host_db, sorted(new)[0])
            else:
                time.sleep(5)
        if tid is None:
            sys.exit('The host never streamed a reading to the server')
        print(f'[stream check] trial {tid[:12]}: the host streams', flush=True)
        for number, guest in enumerate(guests, 1):
            link = invitation(host_db, tid, args.app_url)
            use(guest)
            phone.boot()
            network(through)
            online()
            awake()
            phone.install(not args.no_build and number == 1)   # cleared: this phone has no glucose source at all
            open_trials(data=link)
            time.sleep(10)
            if 'could not be reached' in screen_text():
                print(f'[stream check] participant {number} could not reach the server: Wi-Fi restarted, invitation opened again', flush=True)
                online()
                open_trials(data=link)
                time.sleep(15)
            if number == 1:
                shot(guest, 'stream-2-guest-join')
            open_trials(auto='leave,start' + (',agree' if args.consent else ''), data=link)
            time.sleep(45)
            if number == 1:
                shot(guest, 'stream-3-guest-playing')
            open_trials(auto='guess')
            time.sleep(25)
            shot(guest, f'stream-4-guest{number}-guess-locked')

        if args.background:
            # From here on no phone shows the Trials screen: what happens, happens in the background rounds.
            for device in [HOST] + guests:
                use(device)
                phone.adb('shell', 'input', 'keyevent', 'KEYCODE_HOME', check=False)
            print('[stream check] every phone is on its home screen now', flush=True)
        print(f'[stream check] waiting up to {args.minutes} min for the guess to be scored', flush=True)
        deadline = time.time() + args.minutes * 60
        while time.time() < deadline:
            for device in [HOST] + guests:
                use(device)
                phone.adb('shell', 'input', 'keyevent', 'KEYCODE_WAKEUP', check=False)
                if args.background:
                    top = phone.adb('shell', 'dumpsys', 'activity', 'activities', check=False)
                    if 'TrialsActivity' in next((l for l in top.splitlines() if 'topResumedActivity' in l or 'mResumedActivity' in l), ''):
                        failures.append('a phone showed the Trials screen during the background part')
            found = counts(host_db, tid)
            if len(guests_found := {b: c for b, c in found.items() if b != 'phost'}) >= len(guests) and all(c['error'] > 0 for c in guests_found.values()):
                break
            time.sleep(30)
        for number, guest in enumerate(guests, 1):
            use(guest)
            open_trials(fresh=False)
            time.sleep(25)
            shot(guest, f'stream-5-guest{number}-scored')
            phone.adb('shell', 'input', 'swipe', '60', '1900', '60', '700', '400', check=False)
            time.sleep(2)
            shot(guest, f'stream-6-guest{number}-scored-lower')
            if number == 1:
                # Further down: the leaderboard of everyone in the trial.
                for _ in range(2):
                    phone.adb('shell', 'input', 'swipe', '60', '1900', '60', '500', '400', check=False)
                    time.sleep(1)
                time.sleep(4)
                shot(guest, 'stream-6b-guest1-leaderboard')
        use(HOST)
        open_trials(fresh=False)
        time.sleep(25)
        shot(HOST, 'stream-7-host-later')
        phone.adb('shell', 'input', 'swipe', '60', '1900', '60', '700', '400', check=False)
        time.sleep(2)
        shot(HOST, 'stream-8-host-later-lower')

        found = counts(host_db, tid)
        print(f'[stream check] on the server: {found}', flush=True)
        host = found.get('phost', {})
        guests_found = {b: c for b, c in found.items() if b != 'phost'}
        if host.get('value', 0) < 2:
            failures.append('the host branch holds fewer than two readings')
        if len(guests_found) < len(guests):
            failures.append(f'{len(guests_found)} participant branches on the server, {len(guests)} phones played')
        for branch, c in guests_found.items():
            if c['value']:
                failures.append(f'{branch} sent {c["value"]} readings of its own')
            if not c['guess']:
                failures.append(f'{branch} sent no guess')
            if not c['error']:
                failures.append(f'{branch} was not scored')
            if args.consent and not c['given']:
                failures.append(f'{branch} joined without a consent record')
        overview(captured)
    finally:
        for device in [HOST] + guests:
            use(device)
            if phone.running():
                network('')
        if not args.keep:
            for device in guests + [HOST]:
                use(device)
                phone.adb('emu', 'kill', check=False)
                phone.wait_until_closed(phone.PORT)
    if failures:
        sys.exit('[stream check] FAILED: ' + '; '.join(failures))
    print('[stream check] passed: the guest guessed the host\'s readings and was scored on them', flush=True)


if __name__ == '__main__':
    main()
