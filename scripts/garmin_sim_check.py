#!/usr/bin/env python3
"""The Garmin bridge (full build) against the gluco-garmin watch app in Garmin's Connect IQ simulator.

    uv run scripts/garmin_sim_check.py PHONE_APK --garmin-repo DIR --sdk DIR --image FILE.sif
        [--device fr265] [--seconds 120] [--expect-from-watch] [--serial emulator-5554] [--out DIR]

PHONE_APK is a debug build of the full phone app (scripts/fetch_extra.py first). It is installed on the phone
emulator, started on demo data and told to reach the watch through the simulator (the debug build's marker file
`files/garmin-tethered`, with adb port 7381 forwarded). --garmin-repo is a gluco-garmin checkout whose
`bin/gluco-DEVICE.prg` is built; --sdk is the Connect IQ SDK; --image is an Apptainer image that holds what the
simulator needs to run without a display (Xvfb, xdotool, ImageMagick's import).

Inside the image the simulator starts, its adb connection is started from the menu before the watch app loads (so
the watch's first message finds the phone), and the watch app is loaded with monkeydo. For --seconds after that the
phone app is brought to the front every 20 seconds, as a person looking at it would, and the simulator's window is
captured. The verdict is read from the phone's log (tag GlucoGarmin):

1. Connect IQ came up in the tethered mode and the simulator connected;
2. the phone sent a snapshot on connect and went on sending, every one answered SUCCESS;
3. it never sent more than --most-per-minute to one watch app (a loop once sent about 115 a second);
4. messages from the watch are counted; with --expect-from-watch none is a failure.

Emulator only: the installed phone app is removed first, with its data. Screenshots of the simulator and the phone,
and the log, go to --out. Exit status 0 when 1 to 3 (and 4, when asked) held. This checks the phone against the
simulator; no Garmin watch is involved.
"""
import argparse
import os
import re
import shlex
import subprocess
import sys
import threading
import time
from datetime import datetime
from pathlib import Path

import run_paired as p
from default_model_check import require_emulator
from model_import_check import shot

PKG = p.PHONE_PKG
PORT = 7381  # where a tethered Connect IQ app on the phone looks for the simulator
LINE = re.compile(r'^(\d\d-\d\d \d\d:\d\d:\d\d\.\d{3}) ([VDIWE])/GlucoGarmin\(\s*\d+\): (.*)$')
# The simulator's menu bar on the 1280x1024 screen the image is started with: this click opens the adb Connection
# menu, and its first entry, reached with Down and Return, starts the connection.
MENU_CLICK = (341, 12)
ON_CONNECT = 5  # seconds within which a connected watch must have its first snapshot


def say(message):
    print(f'[garmin] {message}', flush=True)


def read_log(text):
    """The bridge's lines from `logcat -v time` as (seconds, level, message); seconds count from the first line."""
    found, first = [], None
    for line in text.splitlines():
        hit = LINE.match(line)
        if not hit:
            continue
        at = datetime.strptime('2000-' + hit.group(1), '%Y-%m-%d %H:%M:%S.%f')  # the log carries no year
        first = first or at
        if at < first:  # the year turned between two lines
            at = at.replace(year=2001)
        seconds = (at - first).total_seconds()
        found.append((seconds, hit.group(2), hit.group(3)))
    return found


def summary(lines):
    """What the log shows, as a dictionary the verdict and the report read."""
    got = {'mode': None, 'connected': None, 'sent': {}, 'failed': [], 'received': 0, 'warnings': []}
    for seconds, level, message in lines:
        ready = re.match(r'Connect IQ ready \((\w+)\)', message)
        sent = re.match(r'Sent to .+ ([0-9A-Fa-f]{32}): (\w+)$', message)
        if ready:
            got['mode'] = ready.group(1)
        elif message.endswith(': CONNECTED') and got['connected'] is None:
            got['connected'] = seconds
        elif sent and sent.group(2) == 'SUCCESS':
            got['sent'].setdefault(sent.group(1), []).append(seconds)
        elif sent:
            got['failed'].append(message)
        elif re.match(r'From .+: \d+ message\(s\)$', message):
            got['received'] += int(re.search(r'(\d+) message\(s\)$', message).group(1))
        elif level in 'WE':
            got['warnings'].append(message)
    return got


def busiest_minute(times):
    """The most entries of [times] (seconds, ascending) that fall within any 60 seconds."""
    most, start = 0, 0
    for end, at in enumerate(times):
        while at - times[start] >= 60:
            start += 1
        most = max(most, end - start + 1)
    return most


def verdict(got, rounds=2, most_per_minute=6, expect_from_watch=False):
    """What is wrong with a run, as sentences; empty when it passed."""
    problems = []
    if got['mode'] != 'TETHERED':
        problems.append(f'Connect IQ did not come up tethered (mode {got["mode"]}); is files/garmin-tethered read by this build?')
    if got['connected'] is None:
        problems.append('the simulator never connected')
        return problems + [f'warning in the log: {w}' for w in got['warnings']]
    if not any(0 <= at - got['connected'] <= ON_CONNECT for times in got['sent'].values() for at in times):
        problems.append(f'no snapshot reached the watch within {ON_CONNECT} s of connecting')
    if not got['sent']:
        problems.append('no snapshot was answered SUCCESS')
    for app, times in got['sent'].items():
        if len(times) < rounds:
            problems.append(f'watch app {app} got {len(times)} snapshot(s), expected at least {rounds}')
        if busiest_minute(times) > most_per_minute:
            problems.append(f'watch app {app} got {busiest_minute(times)} snapshots within a minute, more than {most_per_minute}')
    problems += [f'not delivered: {line}' for line in got['failed']]
    problems += [f'warning in the log: {line}' for line in got['warnings']]
    if expect_from_watch and not got['received']:
        problems.append('no message from the watch reached the phone')
    return problems


def driver(sdk, device, prg, out, seconds, serial, platform_tools):
    """The script run inside the image, under Xvfb: the simulator, its adb connection, the watch app, screenshots."""
    q = shlex.quote
    name = Path(prg).stem.upper()
    return f"""#!/bin/bash
export PATH={q(str(platform_tools))}:$PATH ANDROID_SERIAL={q(serial)}
OUT={q(str(out))}
# The watch app starts as on a watch that never ran it.
rm -f /tmp/com.garmin.connectiq/GARMIN/APPS/DATA/{name}.* /tmp/com.garmin.connectiq/GARMIN/sys.nfm
{q(str(sdk))}/bin/simulator > "$OUT/simulator.log" 2>&1 & sim=$!
sleep 12
shot() {{ import -window root "$OUT/sim-$1.jpg"; }}
xdotool mousemove {MENU_CLICK[0]} {MENU_CLICK[1]} click 1; sleep 2; shot 0-menu
xdotool key Down Return; sleep 6; shot 1-connecting
timeout {int(seconds) + 120} {q(str(sdk))}/bin/monkeydo {q(str(prg))} {q(device)} > "$OUT/monkeydo.log" 2>&1 &
sleep 22; shot 2-loaded
for i in $(seq 3 {3 + max(1, int(seconds) // 15)}); do
  sleep 15; shot $i
  kill -0 $sim 2>/dev/null || {{ echo "the simulator ended before picture $i"; break; }}
done
kill $sim 2>/dev/null
tail -5 "$OUT/simulator.log"
"""


def binds(*paths):
    """The folders the image must see, each once, as Apptainer's comma-separated list."""
    seen = []
    for path in paths:
        real = str(Path(path).expanduser().resolve())
        if real not in seen and Path(real).exists():
            seen.append(real)
    return ','.join(seen)


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument('apk', type=Path, help='debug build of the full phone app')
    parser.add_argument('--garmin-repo', type=Path, required=True, help='gluco-garmin checkout with bin/gluco-DEVICE.prg')
    parser.add_argument('--sdk', type=Path, required=True, help='the Connect IQ SDK folder (with bin/simulator)')
    parser.add_argument('--image', type=Path, required=True, help='Apptainer image with Xvfb, xdotool and import')
    parser.add_argument('--device', default='fr265')
    parser.add_argument('--seconds', type=int, default=120, help='how long the watch app runs once loaded')
    parser.add_argument('--most-per-minute', type=int, default=6)
    parser.add_argument('--expect-from-watch', action='store_true')
    parser.add_argument('--garmin-home', type=Path, default=Path('~/.Garmin'), help="Garmin's folder of device files")
    parser.add_argument('--serial', default=p.PHONE)
    parser.add_argument('--out', type=Path, default=Path('data/output/screenshots/garmin-sim'))
    args = parser.parse_args()
    s = args.serial
    repo, sdk = args.garmin_repo.resolve(), args.sdk.resolve()
    prg = repo / 'bin' / f'gluco-{args.device}.prg'
    absent = [str(path) for path in (args.apk, prg, sdk / 'bin' / 'simulator', sdk / 'bin' / 'monkeydo', args.image) if not path.is_file()]
    if absent:
        sys.exit(f'Not found: {", ".join(absent)}')
    require_emulator(s)
    out = args.out.resolve()
    out.mkdir(parents=True, exist_ok=True)

    p.adb(s, 'uninstall', PKG, check=False)
    say('phone install: ' + p.adb(s, 'install', '-r', '-d', str(args.apk), timeout=600).strip()[-40:])
    p.adb(s, 'shell', f"run-as {PKG} sh -c 'mkdir -p files && touch files/garmin-tethered'")
    p.adb(s, 'forward', f'tcp:{PORT}', f'tcp:{PORT}')
    p.adb(s, 'logcat', '-c', check=False)
    p.adb(s, 'shell', 'am', 'start', '-S', '-W', '-n', f'{PKG}/.MainActivity', '--es', 'source', 'DEMO')
    time.sleep(15)

    # The phone refreshes when it comes to the front, so it is brought there while the simulator is connected.
    done = threading.Event()

    def to_front():
        while not done.wait(20):
            p.adb(s, 'shell', 'am', 'start', '-n', f'{PKG}/.MainActivity', check=False)
    threading.Thread(target=to_front, daemon=True).start()

    script = out / 'driver.sh'
    platform_tools = Path(p.ADB).resolve().parent
    script.write_text(driver(sdk, args.device, prg, out, args.seconds, s, platform_tools))
    environment = dict(os.environ, APPTAINER_BIND=binds(repo, sdk, out, platform_tools, args.garmin_home))
    say(f'simulator and gluco-{args.device} for {args.seconds} s')
    ran = subprocess.run(['apptainer', 'exec', str(args.image), 'xvfb-run', '-a', '-s', '-screen 0 1280x1024x24', 'bash', str(script)],
                         cwd=repo, env=environment, capture_output=True, text=True, timeout=args.seconds + 400)
    done.set()
    for line in (ran.stdout + ran.stderr).splitlines()[-8:]:
        say('simulator: ' + line)
    shot(s, out, 'phone')
    p.adb(s, 'forward', '--remove', f'tcp:{PORT}', check=False)
    log = p.adb(s, 'logcat', '-d', '-v', 'time', '-s', 'GlucoGarmin', check=False)
    (out / 'phone-garmin.log').write_text(log)

    got = summary(read_log(log))
    say(f'mode {got["mode"]}; connected {"never" if got["connected"] is None else "yes"}; '
        + '; '.join(f'app {app[:8]}: {len(times)} snapshots, at most {busiest_minute(times)} a minute' for app, times in got['sent'].items())
        + f'; from the watch: {got["received"]} message(s)')
    problems = verdict(got, most_per_minute=args.most_per_minute, expect_from_watch=args.expect_from_watch)
    for problem in problems:
        say('FAILED: ' + problem)
    say('PASSED' if not problems else f'{len(problems)} problem(s)')
    sys.exit(1 if problems else 0)


if __name__ == '__main__':
    main()
