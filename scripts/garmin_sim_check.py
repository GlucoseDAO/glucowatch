#!/usr/bin/env python3
"""The Garmin bridge (full build) against the gluco-garmin watch app in Garmin's Connect IQ simulator.

    uv run scripts/garmin_sim_check.py PHONE_APK --garmin-repo DIR --sdk DIR --image FILE.sif
        [--device fr265] [--field] [--seconds 120] [--expect-from-watch] [--serial emulator-5554] [--out DIR]

PHONE_APK is a debug build of the full phone app (scripts/fetch_extra.py first). It is installed on the phone
emulator, started on demo data and told to reach the watch through the simulator (the debug build's marker file
`files/garmin-tethered`, with adb port 7381 forwarded). --garmin-repo is a gluco-garmin checkout whose
`bin/gluco-DEVICE.prg` is built; --sdk is the Connect IQ SDK; --image is an Apptainer image that holds what the
simulator needs to run without a display (Xvfb, xdotool, ImageMagick's import).

Inside the image the simulator starts, its adb connection is started from the menu before the watch app loads (so
the watch's first message finds the phone), and the watch app is loaded with monkeydo. For --seconds after that the
phone app is brought to the front every 20 seconds, as a person looking at it would, and the simulator's window is
captured. The verdict is read from the phone's log (tag GlucoGarmin):

1. Connect IQ came up in the tethered mode and the simulator stayed connected for a minute or more;
2. the watch app, by its id in the checkout's manifest.xml, answered a snapshot within 5 seconds of connecting and
   another 25 seconds or more later; no answer was anything but SUCCESS, and none came outside a connection;
3. no watch app was sent more than --most-per-minute (a loop once sent about 115 a second);
4. the simulator wrote a file of the watch app during the run (it was loaded), and neither it nor the loader failed;
5. messages from the watch are counted; with --expect-from-watch none is a failure.

What this proves is narrow: the phone's library was told SUCCESS for snapshots sent to the loaded watch app. The
log has a line per answer, not per attempt, so a send that was never answered is not seen, and no line says what
the watch drew: look at the simulator's pictures for that.

Emulator only: the installed phone app is removed first, with its data. Screenshots of the simulator and the phone,
and the log, go to --out. Exit status 0 when 1 to 4 (and 5, when asked) held. This checks the phone against the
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
GLANCE_TAP = (300, 320)  # on the glance's text, in the same window
ON_CONNECT = 5  # seconds within which a connected watch must have its first snapshot
LATER = 25      # seconds after it by which the loaded watch app must have answered another
LASTED = 60     # seconds the connection must hold
SIM_FILES = '/tmp/com.garmin.connectiq'  # where the simulator keeps the watch's files


def say(message):
    print(f'[garmin] {message}', flush=True)


def read_log(text, since=None):
    """The bridge's lines from `logcat -v time` as (seconds, level, message); seconds count from the first line kept.
    Lines stamped before [since] (the phone's own `MM-DD HH:MM:SS` when the run began) are dropped: they are an
    earlier run's, left where the log could not be cleared."""
    found, first = [], None
    begun = datetime.strptime('2000-' + since, '%Y-%m-%d %H:%M:%S') if since else None
    for line in text.splitlines():
        hit = LINE.match(line)
        if not hit:
            continue
        at = datetime.strptime('2000-' + hit.group(1), '%Y-%m-%d %H:%M:%S.%f')  # the log carries no year
        if begun and at < begun and (begun - at).days < 300:  # more than that apart is the year turning
            continue
        first = first or at
        if at < first:
            at = at.replace(year=2001)
        found.append(((at - first).total_seconds(), hit.group(2), hit.group(3)))
    return found


def app_id(manifest):
    """The application id in a Connect IQ manifest, as the phone's log writes it: 32 capital hex digits."""
    found = re.search(r'<iq:application\s[^>]*\bid="([0-9a-fA-F-]{32,36})"', manifest)
    if not found:
        raise ValueError('no application id in the manifest')
    return found.group(1).replace('-', '').upper()


def summary(lines):
    """What the log shows, as a dictionary the verdict and the report read. A snapshot counts only when its SUCCESS
    came while the watch was connected, from the connected watch."""
    got = {'mode': None, 'connections': [], 'sent': {}, 'failed': [], 'stray': [], 'received': {}, 'warnings': []}
    name, last = None, 0.0
    for seconds, level, message in lines:
        last = seconds
        ready = re.match(r'Connect IQ ready \((\w+)\)', message)
        status = re.match(r'(.+): ([A-Z_]+)$', message) if not message.startswith(('Sent to ', 'From ', 'Send #')) else None
        sent = re.match(r'Sent to (.+) ([0-9A-Fa-f]{32}): (\w+)$', message)
        if ready:
            got['mode'] = ready.group(1)
        elif status and status.group(2) == 'CONNECTED':
            if name is None:
                name = status.group(1)
                got['connections'].append([seconds, None])
        elif status and status.group(1) == name:
            got['connections'][-1][1] = seconds
            name = None
        elif sent and sent.group(3) != 'SUCCESS':
            got['failed'].append(message)
        elif sent and sent.group(1) == name:
            got['sent'].setdefault(sent.group(2).upper(), []).append(seconds)
        elif sent:
            got['stray'].append(message)
        elif re.match(r'From .+, app ([0-9A-Fa-f]{32}|SIMULATOR): \d+ message\(s\)$', message):
            # Counted per watch app, and only from the connected watch while it is connected.
            heard = re.match(r'From (.+), app ([0-9A-Fa-f]{32}|SIMULATOR): (\d+) message', message)
            if heard.group(1) == name:
                got['received'].setdefault(heard.group(2).upper(), []).extend([seconds] * int(heard.group(3)))
        elif level in 'WE':
            got['warnings'].append(message)
    if name is not None:
        got['connections'][-1][1] = last
    return got


def busiest_minute(times):
    """The most entries of [times] (seconds, ascending) that fall within any 60 seconds."""
    most, start = 0, 0
    for end, at in enumerate(times):
        while at - times[start] >= 60:
            start += 1
        most = max(most, end - start + 1)
    return most


def rounds(times):
    """[times] with answers less than a second apart counted once: two callbacks of one send are one round."""
    kept = []
    for at in times:
        if not kept or at - kept[-1] >= 1:
            kept.append(at)
    return kept


def verdict(got, app, most_per_minute=6, expect_from_watch=False):
    """What is wrong with a run, as sentences; empty when it passed. [app] is the watch app's id: a snapshot the data
    field alone answered is no proof for the app. It asks for a connection of at least LASTED seconds, a snapshot
    answered within ON_CONNECT seconds of its start and another, a round of its own, at least LATER seconds on."""
    problems = []
    if got['mode'] != 'TETHERED':
        problems.append(f'Connect IQ did not come up tethered (mode {got["mode"]}); is files/garmin-tethered read by this build?')
    if not got['connections']:
        problems.append('the simulator never connected')
        return problems + [f'warning in the log: {w}' for w in got['warnings']]
    start, end = max(got['connections'], key=lambda c: c[1] - c[0])
    if end - start < LASTED:
        problems.append(f'the longest connection lasted {end - start:.0f} s, under {LASTED} s')
    mine = [at for at in rounds(got['sent'].get(app, [])) if start <= at <= end]
    first = next((at for at in mine if at - start <= ON_CONNECT), None)
    if not mine:
        problems.append(f'the watch app {app} answered no snapshot; answered: {sorted(got["sent"]) or "none"}')
    elif first is None:
        problems.append(f'no snapshot reached the watch app within {ON_CONNECT} s of connecting')
    elif not any(at - first >= LATER for at in mine):
        problems.append(f'the watch app answered no further snapshot {LATER} s or more after the first')
    for name, times in got['sent'].items():
        if busiest_minute(times) > most_per_minute:
            problems.append(f'watch app {name} got {busiest_minute(times)} snapshots within a minute, more than {most_per_minute}')
    problems += [f'not delivered: {line}' for line in got['failed']]
    problems += [f'answered outside a connection: {line}' for line in got['stray']]
    problems += [f'warning in the log: {line}' for line in got['warnings']]
    if expect_from_watch and not heard_in(got, app, start, end):
        problems.append(f'no message from the watch app {app} reached the phone during the judged connection')
    return problems


def heard_in(got, app, start, end):
    """How many messages from [app] reached the phone between [start] and [end]: both directions are judged on
    the same connection, the longest one."""
    # The library's simulator link names no app on an incoming message (the bridge logs it as SIMULATOR): it is the
    # one program the simulator runs, which this check loaded itself.
    return sum(1 for name in (app, 'SIMULATOR') for at in got['received'].get(name, []) if start <= at <= end)


def judged(got):
    """The connection the verdict judges, as (start, end): the longest; None when there was none."""
    return tuple(max(got['connections'], key=lambda c: c[1] - c[0])) if got['connections'] else None


def loaded(fresh, prg):
    """Whether the simulator's files written during the run include one of the watch app's own (its copy or its
    stored data, named after the PRG): the sign that the app was loaded and ran in this run."""
    stem = Path(prg).stem.upper()
    return any(Path(line.strip()).name.upper().split('.')[0] == stem for line in fresh.splitlines() if line.strip())


def driver(sdk, device, prg, out, seconds, serial, platform_tools):
    """The script run inside the image, under Xvfb: the simulator, its adb connection, the watch app, screenshots.
    It ends 3 when the simulator ended early and 4 when the loader failed, and lists in fresh-files.txt what the
    simulator wrote during the run."""
    q = shlex.quote
    name = Path(prg).stem.upper()
    return f"""#!/bin/bash
export PATH={q(str(platform_tools))}:$PATH ANDROID_SERIAL={q(serial)}
OUT={q(str(out))}
# The watch app starts as on a watch that never ran it.
find {SIM_FILES}/GARMIN/APPS -iname '{name}.*' -delete 2>/dev/null
rm -f {SIM_FILES}/GARMIN/sys.nfm "$OUT/fresh-files.txt"
touch "$OUT/begun"
{q(str(sdk))}/bin/simulator > "$OUT/simulator.log" 2>&1 & sim=$!
sleep 12
shot() {{ import -window root "$OUT/sim-$1.jpg"; }}
xdotool mousemove {MENU_CLICK[0]} {MENU_CLICK[1]} click 1; sleep 2; shot 0-menu
xdotool key Down Return; sleep 6; shot 1-connecting
timeout {int(seconds) + 120} {q(str(sdk))}/bin/monkeydo {q(str(prg))} {q(device)} > "$OUT/monkeydo.log" 2>&1 & loader=$!
sleep 22; shot 2-loaded
# A watch app starts as its glance, which sends nothing: a tap on the glance (a touch screen is assumed) opens the
# app itself, whose start sends the phone a request. No key is pressed: Return would act on the menu still in
# focus and stop the adb connection. A data field has no glance and ignores the tap.
sleep 20; xdotool mousemove {GLANCE_TAP[0]} {GLANCE_TAP[1]} click 1; sleep 6; shot 2b-opened
status=0
for i in $(seq 3 {3 + max(1, int(seconds) // 15)}); do
  sleep 15; shot $i
  kill -0 $sim 2>/dev/null || {{ echo "the simulator ended before picture $i"; status=3; break; }}
done
if ! kill -0 $loader 2>/dev/null; then
  wait $loader; code=$?
  [ $code -ne 0 ] && {{ echo "the loader ended with $code: $(tail -3 "$OUT/monkeydo.log")"; status=4; }}
fi
find {SIM_FILES} -type f -newer "$OUT/begun" > "$OUT/fresh-files.txt" 2>/dev/null
kill $sim $loader 2>/dev/null
tail -5 "$OUT/simulator.log"
exit $status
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
    parser.add_argument('--field', action='store_true', help='load the data field (bin/gluco-field-DEVICE.prg, manifest-field.xml) instead of the watch app')
    parser.add_argument('--app-id', help="the watch app's id; default: read from the checkout's manifest.xml")
    parser.add_argument('--garmin-home', type=Path, default=Path('~/.Garmin'), help="Garmin's folder of device files")
    parser.add_argument('--serial', default=p.PHONE)
    parser.add_argument('--out', type=Path, default=Path('data/output/screenshots/garmin-sim'))
    args = parser.parse_args()
    s = args.serial
    repo, sdk = args.garmin_repo.resolve(), args.sdk.resolve()
    prg = repo / 'bin' / (f'gluco-field-{args.device}.prg' if args.field else f'gluco-{args.device}.prg')
    manifest = repo / ('manifest-field.xml' if args.field else 'manifest.xml')
    absent = [str(path) for path in (args.apk, prg, sdk / 'bin' / 'simulator', sdk / 'bin' / 'monkeydo', args.image) if not path.is_file()]
    if absent:
        sys.exit(f'Not found: {", ".join(absent)}')
    try:
        app = args.app_id or app_id(manifest.read_text())
    except (OSError, ValueError) as error:
        sys.exit(f'The watch app id could not be read from {manifest} ({error}); give --app-id')
    require_emulator(s)
    out = args.out.resolve()
    out.mkdir(parents=True, exist_ok=True)

    p.adb(s, 'uninstall', PKG, check=False)
    say('phone install: ' + p.adb(s, 'install', '-r', '-d', str(args.apk), timeout=600).strip()[-40:])
    p.adb(s, 'shell', f"run-as {PKG} sh -c 'mkdir -p files && touch files/garmin-tethered'")
    p.adb(s, 'forward', f'tcp:{PORT}', f'tcp:{PORT}')
    p.adb(s, 'logcat', '-c')
    since = p.adb(s, 'shell', "date '+%m-%d %H:%M:%S'").strip()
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
    (out / 'fresh-files.txt').unlink(missing_ok=True)
    environment = dict(os.environ, APPTAINER_BIND=binds(repo, sdk, out, platform_tools, args.garmin_home))
    say(f'simulator and {prg.stem} ({app}) for {args.seconds} s')
    try:
        ran = subprocess.run(['apptainer', 'exec', str(args.image), 'xvfb-run', '-a', '-s', '-screen 0 1280x1024x24', 'bash', str(script)],
                             cwd=repo, env=environment, capture_output=True, text=True, timeout=args.seconds + 400)
        code, said = ran.returncode, ran.stdout + ran.stderr
    except (OSError, subprocess.TimeoutExpired) as error:
        code, said = -1, str(error)
    done.set()
    for line in said.splitlines()[-8:]:
        say('simulator: ' + line)
    shot(s, out, 'phone')
    p.adb(s, 'forward', '--remove', f'tcp:{PORT}', check=False)
    log = p.adb(s, 'logcat', '-d', '-v', 'time', '-s', 'GlucoGarmin')
    (out / 'phone-garmin.log').write_text(log)
    # Everything the phone logged, for what the bridge's own lines do not say (the Connect IQ library's, a crash).
    (out / 'phone-all.log').write_text(p.adb(s, 'logcat', '-d', '-v', 'time', check=False))

    got = summary(read_log(log, since))
    say(f'mode {got["mode"]}; connections {[f"{end - start:.0f} s" for start, end in got["connections"]]}; '
        + '; '.join(f'app {name[:8]}: {len(rounds(times))} rounds, at most {busiest_minute(times)} answers a minute' for name, times in got['sent'].items())
        + f'; from the watch app in the judged connection: {heard_in(got, app, *judged(got)) if judged(got) else 0} message(s)')
    problems = []
    if code:
        problems.append(f'the simulator run ended with {code}')
    fresh = out / 'fresh-files.txt'
    if not fresh.is_file() or not loaded(fresh.read_text(), prg):
        problems.append(f'the simulator wrote no file of {prg.stem} during the run: the watch app was not seen to load')
    problems += verdict(got, app, most_per_minute=args.most_per_minute, expect_from_watch=args.expect_from_watch)
    for problem in problems:
        say('FAILED: ' + problem)
    say('PASSED' if not problems else f'{len(problems)} problem(s)')
    sys.exit(1 if problems else 0)


if __name__ == '__main__':
    main()
