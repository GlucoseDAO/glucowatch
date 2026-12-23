#!/usr/bin/env python3
# /// script
# requires-python = ">=3.10"
# ///
"""Collect what a real watch knows about GlucoWatch missing its fetches, into one zip on this computer.

For a watch that "loses signal" (old glucose, or the phone not answering) or uses too much battery.
Nothing is sent anywhere: the zip stays where you run this, and you decide whom to give it to.

On the watch: Settings > Developer options > Wireless debugging (or ADB debugging over USB), then:

    uv run scripts/watch_diagnose.py 192.168.1.23:41234       # the address and port the watch shows
    uv run scripts/watch_diagnose.py                          # the one device adb already sees

Run it soon after a gap, within an hour or so: the watch's log keeps only the last hours.
Needs `adb` on the PATH, or ANDROID_HOME pointing at the Android SDK.

What it saves, each as its own text file in the zip:
    device.txt        watch model, Wear OS build, battery level and charging state, app and face versions
    standby.txt       whether Wear OS holds the app back: battery optimization, standby bucket, Doze state
    jobs.txt          the app's scheduled work and alarms, and when each last ran
    battery.txt       the app's battery use since the last full charge
    network.txt       Wi-Fi, mobile and Bluetooth state, and which networks were up
    bluetooth.txt     paired devices and the link to the phone
    log-app.txt       the system log lines from the app's process and its tags
    log-full.txt      the whole system log buffer, for what the app's own lines do not show
    fetch-log.csv     the watch's own log of every refresh in the last week (from 0.1.45 on)
    errors.txt        any command here that failed, with its message
"""
from __future__ import annotations

import argparse
import datetime as dt
import os
import shutil
import subprocess
import sys
import zipfile
from pathlib import Path

APP = 'io.github.antonkulaga.glucowatch'
FACE = 'io.github.antonkulaga.glucowatch.watchface'
TAGS = ('GlucoWatch', 'Glucose', 'Refresh', 'PhoneLink', 'SourceSync', 'Nightscout', 'Dexcom', 'CareLink', 'Alarm')


def adb_path() -> str:
    found = shutil.which('adb')
    if found:
        return found
    # ANDROID_HOME, else Android Studio's default SDK folder on Windows and macOS.
    homes = [os.environ.get('ANDROID_HOME'), os.environ.get('ANDROID_SDK_ROOT'),
             os.environ.get('LOCALAPPDATA') and str(Path(os.environ['LOCALAPPDATA']) / 'Android' / 'Sdk'),
             str(Path.home() / 'Library' / 'Android' / 'sdk')]
    for home in filter(None, homes):
        for name in ('adb.exe', 'adb'):
            if (Path(home) / 'platform-tools' / name).exists():
                return str(Path(home) / 'platform-tools' / name)
    sys.exit('adb not found: install the Android platform tools (Windows: winget install Google.PlatformTools), or set ANDROID_HOME')


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument('address', nargs='?', help='the watch as host:port for wireless debugging; omit for the device adb sees')
    parser.add_argument('--out', default='.', help='folder for the zip (default: here)')
    args = parser.parse_args()

    adb = adb_path()
    errors: list[str] = []
    serial: list[str] = []
    if args.address:
        connected = subprocess.run([adb, 'connect', args.address], capture_output=True, text=True, timeout=30)
        print(connected.stdout.strip() or connected.stderr.strip())
        serial = ['-s', args.address]

    def shell(*cmd: str, timeout: int = 120) -> str:
        line = ' '.join(cmd)
        try:
            done = subprocess.run([adb, *serial, 'shell', *cmd], capture_output=True, text=True, timeout=timeout)
        except subprocess.TimeoutExpired:
            errors.append(f'{line}: timed out after {timeout} s')
            return ''
        if done.returncode != 0:
            errors.append(f'{line}: exit {done.returncode}: {done.stderr.strip()}')
        return f'$ {line}\n{done.stdout}'

    state = subprocess.run([adb, *serial, 'get-state'], capture_output=True, text=True, timeout=30)
    if state.stdout.strip() != 'device':
        sys.exit(f'no watch to read: {state.stderr.strip() or state.stdout.strip()}. Is wireless debugging on, and the address right?')

    pid = shell('pidof', APP).split('\n', 1)[-1].strip()
    files = {
        'device.txt': '\n'.join([
            shell('getprop', 'ro.product.model'), shell('getprop', 'ro.build.fingerprint'),
            shell('date'), shell('dumpsys', 'battery'),
            shell('dumpsys', 'package', APP, '|', 'grep', '-E', "'versionName|versionCode|firstInstallTime|lastUpdateTime'"),
            shell('dumpsys', 'package', FACE, '|', 'grep', '-E', "'versionName|versionCode'"),
        ]),
        'standby.txt': '\n'.join([
            shell('dumpsys', 'deviceidle'), shell('dumpsys', 'deviceidle', 'whitelist'),
            shell('am', 'get-standby-bucket', APP), shell('cmd', 'appops', 'get', APP),
            shell('dumpsys', 'power', '|', 'grep', '-i', '-E', "'mWakefulness|mDeviceIdleMode|mLightDeviceIdleMode|mBatterySaver'"),
        ]),
        'jobs.txt': '\n'.join([
            shell('dumpsys', 'jobscheduler', APP),
            shell('dumpsys', 'alarm', '|', 'grep', '-B2', '-A6', APP),
        ]),
        'battery.txt': shell('dumpsys', 'batterystats', '--charged', APP, timeout=240),
        'network.txt': '\n'.join([
            shell('dumpsys', 'connectivity', '|', 'head', '-n', '200'),
            shell('dumpsys', 'wifi', '|', 'head', '-n', '120'),
        ]),
        'bluetooth.txt': shell('dumpsys', 'bluetooth_manager', '|', 'head', '-n', '300'),
        'log-app.txt': (shell('logcat', '-d', '-v', 'threadtime', '--pid', pid) if pid else '$ pidof: the app is not running now\n')
        + '\n' + shell('logcat', '-d', '-v', 'threadtime', '-s', *[f'{t}:V' for t in TAGS]),
        'log-full.txt': shell('logcat', '-d', '-v', 'threadtime', '-b', 'main,system,crash,events', timeout=240),
    }
    log_path = f'/sdcard/Android/data/{APP}/files/fetch-log.csv'
    files['fetch-log.csv'] = shell('cat', log_path).split('\n', 1)[-1]
    files['errors.txt'] = '\n'.join(errors) or 'none\n'

    stamp = dt.datetime.now().strftime('%Y%m%d-%H%M%S')
    out = Path(args.out) / f'glucowatch-watch-{stamp}.zip'
    with zipfile.ZipFile(out, 'w', zipfile.ZIP_DEFLATED) as z:
        for name, text in files.items():
            z.writestr(name, text)
    print(f'saved {out} ({out.stat().st_size // 1024} KB). It stays on this computer; send it only to whom you choose.')
    if errors:
        print(f'{len(errors)} command(s) failed; see errors.txt in the zip')


if __name__ == '__main__':
    main()
