"""Checks that GlucoPhone shows a paired watch's app and face versions (Connect > Watch).

Two ways, on the emulators `run_paired.py` uses (debug builds, which `run-as` can read):

  uv run scripts/watch_versions_check.py --real OUT
      After `run_paired.py` paired the two: syncs the watch once more, waits until the phone holds the list the
      watch sent over the link, and reads the line the phone shows.

  uv run scripts/watch_versions_check.py --seeded OUT
      Needs the phone only. Writes a watch and the versions it "reported" into the phone app's own files (an older
      watch, one without a face, one that never reported) and reads the line for each. This checks the screen, not
      the link.

A screenshot of each case is written into OUT. The phone's files hold pairing keys and are never printed.
"""
import argparse
import base64
import os
import re
import subprocess
import sys
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import run_paired as rp  # noqa: E402

APP = 'io.github.antonkulaga.glucowatch'
FACE = APP + '.watchface'
EMPTY = "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n</map>\n"


def read_pref(name):
    result = subprocess.run([rp.ADB, '-s', rp.PHONE, 'shell', 'run-as', rp.PHONE_PKG, 'cat', f'shared_prefs/{name}.xml'],
                            capture_output=True, text=True, timeout=60)
    return result.stdout if result.returncode == 0 and '<map' in result.stdout else EMPTY


def write_pref(name, text):
    subprocess.run([rp.ADB, '-s', rp.PHONE, 'shell', 'run-as', rp.PHONE_PKG, 'sh', '-c', f"'mkdir -p shared_prefs && cat > shared_prefs/{name}.xml'"],
                   input=text, text=True, check=True, timeout=60)


def with_string(xml, key, value):
    """[xml] with the string preference [key] set to [value], or removed when it is None."""
    xml = re.sub(r'\s*<string name="%s">[^<]*</string>' % re.escape(key), '', xml)
    if value is None:
        return xml
    return xml.replace('</map>', f'    <string name="{key}">{value}</string>\n</map>')


def own_version():
    text = rp.adb(rp.PHONE, 'shell', 'dumpsys', 'package', rp.PHONE_PKG)
    return int(re.search(r'versionCode=(\d+)', text).group(1)), re.search(r'versionName=(\S+)', text).group(1)


def watch_lines(out, picture):
    """Opens Connect > Watch on the phone and returns the lines under the paired watch."""
    rp.adb(rp.PHONE, 'shell', 'am', 'force-stop', rp.PHONE_PKG)
    rp.adb(rp.PHONE, 'shell', 'am', 'start', '-W', '-n', f'{rp.PHONE_PKG}/.MainActivity')
    rp.tap(rp.PHONE, 'Connect', exact=True)
    rp.tap(rp.PHONE, 'Watch', exact=True)
    rp.wait_for(rp.PHONE, 'Forget')
    time.sleep(1)
    labels = [label for label, _, _ in rp.screen(rp.PHONE)]
    with open(out / picture, 'wb') as file:
        file.write(subprocess.run([rp.ADB, '-s', rp.PHONE, 'exec-out', 'screencap', '-p'], capture_output=True, timeout=60).stdout)
    return [label for label in labels if label.startswith(('Watch app', 'Version not reported', 'Older than', 'Newer than'))]


def expect(name, lines, wanted):
    ok = lines == wanted
    print(f'{"PASS" if ok else "FAIL"} {name}: {lines}' + ('' if ok else f', wanted {wanted}'))
    return ok


def real(out):
    watches = re.findall(r'<string name="([0-9a-f]+)">', read_pref('watches'))
    if not watches:
        sys.exit('[versions] no watch is paired with the phone: run scripts/run_paired.py first')
    # The watch reports a list it already sent only after a day, so this run's report is forced by forgetting the
    # phone's copy and the watch's note of having sent it.
    write_pref('link', with_string(read_pref('link'), f'versions.{watches[0]}', None))
    rp.adb(rp.PHONE, 'shell', 'am', 'force-stop', rp.PHONE_PKG)
    rp.adb(rp.PHONE, 'shell', 'am', 'start', '-W', '-n', f'{rp.PHONE_PKG}/.MainActivity')
    rp.adb(rp.WATCH, 'shell', 'run-as', rp.WATCH_PKG, 'rm', '-f', 'shared_prefs/versions_report.xml', check=False)
    time.sleep(5)
    if not rp.synced():
        sys.exit('[versions] the watch did not sync from the phone')
    deadline = time.monotonic() + 60
    while f'versions.{watches[0]}' not in read_pref('link'):
        if time.monotonic() > deadline:
            sys.exit('[versions] FAIL: the phone holds no version list from the watch 60 s after a sync')
        time.sleep(2)
    code, name = own_version()
    installed = {}
    for package in (APP, FACE):
        match = re.search(r'versionCode=(\d+)', rp.adb(rp.WATCH, 'shell', 'dumpsys', 'package', package, check=False))
        if match:
            installed[package] = int(match.group(1))
    print(f'the watch runs {installed}; the phone app is {name} ({code})')
    face = name if installed.get(FACE) == code else 'not installed' if FACE not in installed else None
    wanted = [f'Watch app {name} · face {face}'] if installed.get(APP) == code and face else None
    lines = watch_lines(out, 'phone-watch-versions-real.png')
    return expect('real, over the link', lines, wanted) if wanted else bool(print(f'seen (versions differ, nothing to compare): {lines}')) or bool(lines)


def seeded(out):
    code, name = own_version()
    watch = os.urandom(8).hex()
    key = base64.b64encode(os.urandom(32)).decode()
    saved = {pref: read_pref(pref) for pref in ('watches', 'link')}
    cases = [
        ('same', f'{APP}={code};{FACE}={code}', [f'Watch app {name} · face {name}']),
        ('older', f'{APP}={code - 1};{FACE}={code - 2}', None),
        ('no-face', f'{APP}={code}', [f'Watch app {name} · face not installed']),
        ('newer', f'{APP}={code + 17};{FACE}={code + 17}',
         [f'Watch app build {code + 17} · face build {code + 17}', f'Newer than this phone app ({name}). Update the phone app.']),
        ('never', None, ['Version not reported yet. The watch reports it at a sync.']),
    ]
    ok = True
    try:
        for permission in ('BLUETOOTH_CONNECT', 'POST_NOTIFICATIONS'):
            rp.adb(rp.PHONE, 'shell', 'pm', 'grant', rp.PHONE_PKG, f'android.permission.{permission}', check=False)
        for case, versions, wanted in cases:
            rp.adb(rp.PHONE, 'shell', 'am', 'force-stop', rp.PHONE_PKG)
            write_pref('watches', with_string(EMPTY, watch, f'{key}|Test watch'))
            write_pref('link', with_string(saved['link'], f'versions.{watch}', versions))
            lines = watch_lines(out, f'phone-watch-versions-{case}.png')
            if wanted is None:  # the older case: the names come from the app's list of releases
                good = len(lines) == 2 and lines[1] == f'Older than this phone app ({name}). Update the watch.' and 'build' not in lines[0]
                print(f'{"PASS" if good else "FAIL"} {case}: {lines}')
                ok &= good
            else:
                ok &= expect(case, lines, wanted)
    finally:
        rp.adb(rp.PHONE, 'shell', 'am', 'force-stop', rp.PHONE_PKG)
        for pref, text in saved.items():
            write_pref(pref, text)
    return ok


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    mode = parser.add_mutually_exclusive_group(required=True)
    mode.add_argument('--real', action='store_true', help='a paired watch reports over the link')
    mode.add_argument('--seeded', action='store_true', help='the phone alone, with reports written into its files')
    parser.add_argument('out', type=Path, help='folder for the screenshots')
    args = parser.parse_args()
    args.out.mkdir(parents=True, exist_ok=True)
    sys.exit(0 if (real(args.out) if args.real else seeded(args.out)) else 1)


if __name__ == '__main__':
    try:
        main()
    except (RuntimeError, subprocess.CalledProcessError) as error:
        sys.exit(f'[versions] {error}')
