"""Checks that GlucoPhone shows a paired watch's app and face versions (Connect > Watch).

Two ways, on the emulators `run_paired.py` uses (debug builds, which `run-as` can read):

  uv run scripts/watch_versions_check.py --real OUT
      After `run_paired.py` paired the two: the phone forgets what the watch said and its list is left open; the
      watch syncs, and the lines for exactly what both emulators run must appear on that open screen.

  uv run scripts/watch_versions_check.py --seeded OUT
      Needs the phone only. Writes a watch and the versions it "reported" into the phone app's own files (an older
      watch, an older face, no face, a newer watch, one that never reported) and reads the line for each. This checks the screen, not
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
    """The phone app's preference file, or None when there is none or it could not be read."""
    result = subprocess.run([rp.ADB, '-s', rp.PHONE, 'shell', 'run-as', rp.PHONE_PKG, 'cat', f'shared_prefs/{name}.xml'],
                            capture_output=True, text=True, timeout=60)
    return result.stdout if result.returncode == 0 and '</map>' in result.stdout else None


def write_pref(name, text):
    subprocess.run([rp.ADB, '-s', rp.PHONE, 'shell', 'run-as', rp.PHONE_PKG, 'sh', '-c', f"'mkdir -p shared_prefs && cat > shared_prefs/{name}.xml'"],
                   input=text, text=True, check=True, timeout=60)


def with_string(xml, key, value):
    """[xml] with the string preference [key] set to [value], or removed when it is None."""
    xml = re.sub(r'\s*<string name="%s">[^<]*</string>' % re.escape(key), '', xml)
    if value is None:
        return xml
    return xml.replace('</map>', f'    <string name="{key}">{value}</string>\n</map>')


PREFIXES = ('Watch app', 'Version not reported', 'Reported ', 'The watch app', 'The face is', 'Newer than')


def shot(out, picture):
    with open(out / picture, 'wb') as file:
        file.write(subprocess.run([rp.ADB, '-s', rp.PHONE, 'exec-out', 'screencap', '-p'], capture_output=True, timeout=60).stdout)


def lines_now():
    """The lines under the paired watch on the screen as it is, without the time the report arrived."""
    return [label for label, _, _ in rp.screen(rp.PHONE) if label.startswith(PREFIXES) and not label.startswith('Reported ')]


def open_watch_list():
    rp.adb(rp.PHONE, 'shell', 'am', 'force-stop', rp.PHONE_PKG)
    rp.adb(rp.PHONE, 'shell', 'am', 'start', '-W', '-n', f'{rp.PHONE_PKG}/.MainActivity')
    rp.tap(rp.PHONE, 'Connect', exact=True)
    rp.tap(rp.PHONE, 'Watch', exact=True)
    rp.wait_for(rp.PHONE, 'Forget')
    time.sleep(1)


def expect(name, lines, wanted):
    ok = lines == wanted
    print(f'{"PASS" if ok else "FAIL"} {name}: {lines}' + ('' if ok else f', wanted {wanted}'))
    return ok


def package(serial, name):
    text = rp.adb(serial, 'shell', 'dumpsys', 'package', name, check=False)
    code, version = re.search(r'versionCode=(\d+)', text), re.search(r'versionName=(\S+)', text)
    return (int(code.group(1)), version.group(1)) if code and version else None


def wanted_for(app, face, code, name):
    """The lines the phone must show for a watch running [app] and [face] ((code, name) or None), as WatchVersions.describe writes them."""
    lines = [f'Watch app {app[1]} · face {face[1] if face else "not installed"}']
    older = [what for what, it in (('watch app', app), ('face', face)) if it and it[0] < code]
    if len(older) == 2:
        lines.append(f'The watch app and the face are older than this phone app ({name}). Update the watch.')
    elif older:
        lines.append(f'The {older[0]} is older than this phone app ({name}). Update the {older[0]}.')
    elif any(it and it[0] > code for it in (app, face)):
        lines.append(f'Newer than this phone app ({name}). Update the phone app.')
    return lines


def real(out):
    link = read_pref('link')
    watches = re.findall(r'<string name="([0-9a-f]+)">', read_pref('watches') or '')
    if not watches or link is None:
        sys.exit('[versions] no watch is paired with the phone: run scripts/run_paired.py first')
    code, name = package(rp.PHONE, rp.PHONE_PKG)
    app, face = package(rp.WATCH, APP), package(rp.WATCH, FACE)
    print(f'the watch runs app {app}, face {face}; the phone app is {name} ({code})')
    wanted = wanted_for(app, face, code, name)
    # The phone forgets what the watch said; its list is opened and left open, showing nothing reported.
    # The watch app is stopped first: a report still on its way from the last sync must not arrive in between.
    rp.adb(rp.WATCH, 'shell', 'am', 'force-stop', rp.WATCH_PKG)
    rp.adb(rp.WATCH, 'shell', 'run-as', rp.WATCH_PKG, 'rm', '-f', 'shared_prefs/versions_report.xml', check=False)
    rp.adb(rp.PHONE, 'shell', 'am', 'force-stop', rp.PHONE_PKG)
    write_pref('link', with_string(link, f'versions.{watches[0]}', None))
    open_watch_list()
    ok = expect('before the report', lines_now(), ['Version not reported yet. The watch reports it when it next reaches this phone.'])
    # The watch, which no longer knows that it reported, syncs: the report must arrive and show on the open screen.
    if not rp.synced():
        sys.exit('[versions] the watch did not sync from the phone')
    deadline = time.monotonic() + 60
    while lines_now() != wanted and time.monotonic() < deadline:
        time.sleep(2)
    ok &= expect('the report arrives with the list open', lines_now(), wanted)
    ok &= any(label.startswith('Reported ') for label, _, _ in rp.screen(rp.PHONE))
    shot(out, 'phone-watch-versions-real.png')
    # The app is in front again for the watch's source: the phone app was never restarted.
    open_watch_list()
    ok &= expect('after reopening the phone app', lines_now(), wanted)
    return ok


def seeded(out):
    code, name = package(rp.PHONE, rp.PHONE_PKG)
    watch = os.urandom(8).hex()
    key = base64.b64encode(os.urandom(32)).decode()
    saved = {pref: read_pref(pref) for pref in ('watches', 'link')}
    listed = rp.adb(rp.PHONE, 'shell', 'run-as', rp.PHONE_PKG, 'ls', 'shared_prefs', check=False)
    if any(f'{pref}.xml' in listed and text is None for pref, text in saved.items()):
        sys.exit('[versions] a file of the phone app could not be read; nothing was changed')
    stamp = int(time.time() * 1000)
    cases = [
        ('same', f'{APP}={code}={name};{FACE}={code}={name}|{stamp}', wanted_for((code, name), (code, name), code, name)),
        ('older', f'{APP}={code - 1};{FACE}={code - 2}|{stamp}', None),
        ('face-older', f'{APP}={code}={name};{FACE}={code - 1}|{stamp}', None),
        ('no-face', f'{APP}={code}={name}|{stamp}', wanted_for((code, name), None, code, name)),
        ('newer', f'{APP}={code + 17};{FACE}={code + 17}|{stamp}', wanted_for((code + 17, f'build {code + 17}'), (code + 17, f'build {code + 17}'), code, name)),
        ('never', None, ['Version not reported yet. The watch reports it when it next reaches this phone.']),
    ]
    ok = True
    try:
        for permission in ('BLUETOOTH_CONNECT', 'POST_NOTIFICATIONS'):
            rp.adb(rp.PHONE, 'shell', 'pm', 'grant', rp.PHONE_PKG, f'android.permission.{permission}', check=False)
        for case, versions, wanted in cases:
            rp.adb(rp.PHONE, 'shell', 'am', 'force-stop', rp.PHONE_PKG)
            write_pref('watches', with_string(EMPTY, watch, f'{key}|Test watch'))
            write_pref('link', with_string(saved['link'] or EMPTY, f'versions.{watch}', versions))
            open_watch_list()
            lines = lines_now()
            shot(out, f'phone-watch-versions-{case}.png')
            if wanted is None:  # the names of older builds come from the app's list of releases
                advice = {'older': f'The watch app and the face are older than this phone app ({name}). Update the watch.',
                          'face-older': f'The face is older than this phone app ({name}). Update the face.'}[case]
                good = len(lines) == 2 and lines[1] == advice and lines[0].startswith('Watch app ') and 'build' not in lines[0]
                print(f'{"PASS" if good else "FAIL"} {case}: {lines}')
                ok &= good
            else:
                ok &= expect(case, lines, wanted)
    finally:
        rp.adb(rp.PHONE, 'shell', 'am', 'force-stop', rp.PHONE_PKG)
        for pref, text in saved.items():
            if text is None:
                rp.adb(rp.PHONE, 'shell', 'run-as', rp.PHONE_PKG, 'rm', '-f', f'shared_prefs/{pref}.xml', check=False)
            else:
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
