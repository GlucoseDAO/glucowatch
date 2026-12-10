#!/usr/bin/env python3
"""Capture the phone's Trials screens against a running trial server, on the Galaxy S22-sized emulator.

A trial needs a server, so this runs beside `scripts/trial_iotdb.py`: start and set up the local IoTDB first,
then this script registers a trial there, opens it in GlucoPhone on the emulator, starts it, lets the app
share its readings and lock a guess, and captures each step. The app reaches the host's IoTDB at 10.0.2.2,
which debug builds may talk to over plain http.

    uv run scripts/trial_iotdb.py start && uv run scripts/trial_iotdb.py setup --phone-password P --student-password S
    uv run scripts/trial_screenshots.py --phone-password P [--source demo|dexcom] [--results-after 20] [--keep]

Output goes to the gitignored data/output/screenshots/phone-galaxy-s22/, as trials-*.png and trials-overview.png.
`--results-after N` waits N more minutes with the screen open, so the guesses are scored, and captures again.
"""
import argparse
import json
import os
import subprocess
import sys
import tempfile
import time
import urllib.parse
from pathlib import Path

import phone_screenshots as phone
from trial_iotdb import DEFAULT_URL, Failed, Iotdb, short, trial_path
from trial_rules import canonical, normal_trial, trial_id

# Short curves, so one run of the emulator sees a guess locked and scored: glucose 15 min in CGM steps,
# heart rate as the phone makes it (ten minutes in one-minute steps against a two-minute average).
TRIAL = {
    'title': 'Lunch and pulse',
    'summary': 'Guess your glucose and your pulse for the next minutes. Made-up participants play along.',
    'organizer': 'GlucoWatch development',
    'x-tracks': [
        {'track': 'glucose', 'horizon_s': 900},
        {'track': 'heart_rate', 'start_in_s': 60, 'horizon_s': 600, 'step_s': 60, 'smooth_s': 120},
    ],
}


def link(server, tid, user, password):
    quote = lambda text: urllib.parse.quote(text, safe='')
    return f'glucowatch://trial?s={quote(server)}&t={tid}&u={quote(user)}&p={quote(password)}'


def open_trials(auto=None, data=None, fresh=True):
    args = ['shell', 'am', 'start', '-W'] + (['-S'] if fresh else []) + ['-n', f'{phone.PKG}/.TrialsActivity']
    if data:
        # The shell on the device splits on &, so the link is quoted for it.
        args += ['-a', 'android.intent.action.VIEW', '-d', "'" + data + "'"]
    if auto:
        args += ['--es', 'trialAuto', auto]
    phone.adb(*args)


def swipe_up():
    phone.adb('shell', 'input', 'swipe', '540', '1900', '540', '700', '500')
    time.sleep(1.5)


def main():
    parser = argparse.ArgumentParser(description=__doc__.split('\n')[0])
    parser.add_argument('--url', default=DEFAULT_URL, help='the IoTDB as this machine reaches it')
    parser.add_argument('--app-url', default='http://10.0.2.2:18080', help='the same IoTDB as the emulator reaches it')
    parser.add_argument('--phone-password', required=True)
    parser.add_argument('--source', choices=('demo', 'dexcom'), default='demo')
    parser.add_argument('--results-after', type=int, default=0, help='minutes to wait for the guesses to be scored')
    parser.add_argument('--dashboard', action='store_true', help='also capture the trial\'s Grafana dashboard (scripts/trial_grafana.py is running)')
    parser.add_argument('--no-build', action='store_true')
    parser.add_argument('--keep', action='store_true')
    args = parser.parse_args()

    spec = normal_trial(TRIAL)
    tid = trial_id(spec)
    db = Iotdb(args.url, 'phone', args.phone_password)
    try:
        text = canonical(spec).decode().replace("'", "''")
        db.run(f"insert into root.trial_info.{short(tid)}(timestamp, protocol) values({int(time.time() * 1000)}, '{text}')")
    except Failed as failure:
        sys.exit(f'The trial could not be stored on {args.url}: {failure}')
    invite = link(args.app_url, tid, 'phone', args.phone_password)
    print(f'[trial screenshots] trial {tid[:12]} at {trial_path(tid)}', flush=True)

    # The emulator takes http_proxy from the environment and would then send every connection, the one to this
    # machine's IoTDB too, through that proxy. It is started without it; where the network needs a proxy to
    # reach a real source, Android gets it as its own setting, with this machine left out.
    proxy = next((os.environ[k] for k in ('https_proxy', 'HTTPS_PROXY', 'http_proxy', 'HTTP_PROXY') if os.environ.get(k)), '')
    with_proxy = dict(os.environ)   # for helpers that download, such as the dashboard picture
    for key in ('https_proxy', 'HTTPS_PROXY', 'http_proxy', 'HTTP_PROXY'):
        os.environ.pop(key, None)
    phone.OUT.mkdir(parents=True, exist_ok=True)
    phone.boot()
    captured = []
    through = urllib.parse.urlsplit(proxy).netloc if args.source != 'demo' else ''
    if through:
        # Host, port and the exclusion list are set as three settings: with the short `http_proxy` alone
        # Android ignored the list and sent the connection to this machine through the proxy too.
        host, _, port = through.rpartition(':')
        phone.adb('shell', 'settings', 'put', 'global', 'global_http_proxy_host', host)
        phone.adb('shell', 'settings', 'put', 'global', 'global_http_proxy_port', port)
        phone.adb('shell', 'settings', 'put', 'global', 'global_http_proxy_exclusion_list', '10.0.2.2,localhost,127.0.0.1')
        phone.adb('shell', 'settings', 'put', 'global', 'http_proxy', through)

    def shot(name):
        phone.shot(name)
        captured.append(name)

    def dashboard(name):
        if not args.dashboard:
            return
        out = phone.OUT / f'{name}.png'
        done = subprocess.run(['uv', 'run', '--no-project', '--python', '3.12', '--with', 'playwright', 'python',
                               str(Path(__file__).with_name('trial_grafana.py')), 'picture', tid, str(out)], capture_output=True, text=True, env=with_proxy)
        print(f'[trial screenshots] {done.stdout.strip() or done.stderr.strip()[-400:]}', flush=True)

    try:
        phone.install(not args.no_build)
        phone.start_source(args.source)
        shot('trials-0-home')
        phone.select_tab('Model')
        shot('trials-1-model')
        phone.select_tab('Home')

        open_trials(auto='leave')
        time.sleep(2)
        shot('trials-2-welcome')
        open_trials(auto='leave,make')
        time.sleep(2)
        shot('trials-3-make')
        open_trials(data=invite)
        time.sleep(6)
        shot('trials-4-join')
        open_trials(auto='leave,start', data=invite)
        time.sleep(14)
        shot('trials-5-running')
        open_trials(auto='guess')
        time.sleep(16)
        shot('trials-6-guess-locked')
        swipe_up()
        shot('trials-7-guess-locked-lower')
        dashboard('trials-grafana-guess-locked')
        if args.results_after > 0:
            print(f'[trial screenshots] waiting {args.results_after} min for the guesses to be scored', flush=True)
            deadline = time.time() + args.results_after * 60
            while time.time() < deadline:
                # A touch now and then keeps the screen on, and with it the sharing.
                phone.adb('shell', 'input', 'keyevent', 'KEYCODE_WAKEUP', check=False)
                time.sleep(30)
            open_trials(fresh=False)
            time.sleep(25)
            phone.adb('shell', 'input', 'swipe', '540', '700', '540', '1900', '400')
            time.sleep(1)
            shot('trials-8-results')
            swipe_up()
            shot('trials-9-results-lower')
            dashboard('trials-grafana-results')

        width, gap = 330, 24
        height = round(2340 * width / 1080)
        from PIL import Image, ImageDraw
        sheet = Image.new('RGB', (gap + len(captured) * (width + gap), height + 2 * gap), (0, 0, 0))
        for i, name in enumerate(captured):
            image = Image.open(phone.OUT / f'{name}.png').convert('RGB').resize((width, height), Image.Resampling.LANCZOS)
            sheet.paste(image, (gap + i * (width + gap), gap))
        sheet.save(phone.OUT / 'trials-overview.png', optimize=True)
        print(f'[trial screenshots] {(phone.OUT / "trials-overview.png").relative_to(phone.ROOT)}', flush=True)

        standing = db.query(f'select count(value), count(guess), count(error) from {trial_path(tid)}.** align by device')
        print('[trial screenshots] on the server: ' + json.dumps(standing.get('values', []))[:900], flush=True)
    finally:
        if through:
            # The AVD keeps its settings between runs: the next one must not inherit this proxy.
            phone.adb('shell', 'settings', 'put', 'global', 'http_proxy', ':0', check=False)
            for key in ('global_http_proxy_host', 'global_http_proxy_port', 'global_http_proxy_exclusion_list'):
                phone.adb('shell', 'settings', 'delete', 'global', key, check=False)
        if not args.keep:
            phone.adb('emu', 'kill', check=False)
            phone.wait_until_closed(phone.PORT)


if __name__ == '__main__':
    main()
