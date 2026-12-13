#!/usr/bin/env python3
"""Install on watch (full build) between two emulators: the phone app puts the watch app and its face on a device
over wireless ADB, the way a person does it from the watch's pairing screen.

    uv run scripts/watch_install_check.py PHONE_APK RELEASE_DIR VERSION [--case clean|port-asked]
        [--other-key APK ...] [--keep-target] [--phone emulator-5554] [--target emulator-5558] [--out DIR]

PHONE_APK is a debug build of the full phone app (scripts/fetch_extra.py first). RELEASE_DIR holds the two signed
files of release VERSION, glucowatch-full-VERSION.apk and glucowatch-watchface-VERSION.apk; the script serves them
from this machine as GitHub would answer, and a debug build reads that address from files/install-api.txt.

The target stands in for the watch. A Wear OS emulator has no Wi-Fi and so no Wireless debugging; a second phone
emulator has both and installs the same packages. The script opens Wireless debugging > Pair device with pairing
code on the target, reads the code and the two ports from its screen, forwards both ports through this machine
(the phone emulator reaches them at 10.0.2.2), and types them into the phone app.

1. `--case clean` (default): the code, the address and the port are typed; both packages must end installed at
   VERSION, with no question asked.
2. `--case port-asked`: the port is left out, as on a network where the search finds nothing. The phone must say
   it is paired, ask for the one more number and empty the used code; then the port is typed and Install tapped.
3. `--other-key APK ...`: each APK (a build under another key, as a development watch app or face) is installed on
   the target first. The phone must ask before removing each, once per package, and install after each yes.

In every case the three fields must be seen locked while the request runs, each package must be absent (or under
the other key) before the phone is touched, and the phone must say of each that it was installed in this run, not
that it was already there. The pairing code is not printed. Both devices must be emulators: the phone
app is removed with its data and the target's two packages are uninstalled, so anything else is refused before a
change. Screenshots go to --out. Exit status 0 when the case was seen whole.
"""
import argparse
import functools
import http.server
import json
import re
import sys
import threading
import time
from pathlib import Path

import run_paired as p
from default_model_check import require_emulator
from model_import_check import labels, shot

PKG = p.PHONE_PKG
APP, FACE = 'io.github.antonkulaga.glucowatch', 'io.github.antonkulaga.glucowatch.watchface'
PROXY_KEYS = ('global_http_proxy_host', 'global_http_proxy_port', 'global_http_proxy_exclusion_list')
ADDRESS = r'(\d+\.\d+\.\d+\.\d+):(\d+)'


class QuietFiles(http.server.SimpleHTTPRequestHandler):
    """Serves the release folder without a line per request."""

    def log_message(self, *_):
        pass


def say(message):
    print(f'[watch-install] {message}', flush=True)


def nodes(xml):
    """Every element of a uiautomator dump as its attributes."""
    return [dict(re.findall(r'([\w-]+)="([^"]*)"', node)) for node in re.findall(r'<node [^>]*>', xml)]


def edit_fields(xml):
    """The editable fields as (typed text, x, y), top to bottom. A dump gives an empty field its hint as its text,
    so a text equal to the hint is nothing typed; what the field holds is never taken from the hint."""
    found = []
    for node in nodes(xml):
        if node.get('class') == 'android.widget.EditText':
            x1, y1, x2, y2 = map(int, re.findall(r'\d+', node.get('bounds', '[0,0][0,0]')))
            text = node.get('text') or ''
            found.append(('' if text == (node.get('hint') or None) else text, (x1 + x2) // 2, (y1 + y2) // 2))
    return sorted(found, key=lambda field: field[2])


def pairing_details(main_labels, dialog_labels):
    """(code, pairing port, connection port) from the Wireless debugging screen and its pairing dialog.

    The main screen shows the address the device is reached at afterwards; the dialog shows the six-digit code and
    another address, the pairing one. Raises ValueError saying which of the three was not on screen."""
    main = re.search(ADDRESS, ' '.join(main_labels))
    text = ' '.join(dialog_labels)
    code = re.search(r'(?<!\d)(\d{6})(?!\d)', re.sub(ADDRESS, ' ', text))
    pair = re.search(ADDRESS, text)
    missing = [name for name, hit in (('the connection port', main), ('the code', code), ('the pairing port', pair)) if not hit]
    if missing:
        raise ValueError(f'not on the Wireless debugging screens: {", ".join(missing)}')
    return code.group(1), int(pair.group(2)), int(main.group(2))


def release_answer(version, port):
    """What GitHub's latest-release address answers, pointing at this machine as the phone emulator sees it."""
    names = [f'glucowatch-full-{version}.apk', f'glucowatch-watchface-{version}.apk']
    return {'tag_name': f'v{version}', 'draft': False, 'prerelease': False,
            'assets': [{'name': name, 'browser_download_url': f'http://10.0.2.2:{port}/{name}'} for name in names]}


def locked_while_running(xml):
    """Whether the three fields were locked in a dump taken while the request ran: True or False, or None when the
    dump shows no running request (no line ending in an ellipsis), which proves nothing either way."""
    found = nodes(xml)
    if not any('…' in (node.get('text') or '') for node in found):
        return None
    edits = [node for node in found if node.get('class') == 'android.widget.EditText']
    return len(edits) == 3 and all(node.get('enabled') == 'false' for node in edits)


def status_line(texts):
    """The screen's result text: the longest label carrying a tick or a warning sign."""
    return max((text for text in texts if '✓' in text or '⚠' in text), key=len, default='')


def removal_question(found):
    """The button that asks leave to remove a package under another key, as (label, x, y); None when there is none."""
    for label, x, y in found:
        low = label.lower()
        if low.startswith('remove the old') and low.endswith('and install'):
            return label, x, y
    return None


def over(found):
    """Whether the button says the request ended (Install again after a success, Try again after a failure)."""
    return any(label.lower() in ('install again', 'try again') for label, _, _ in found)


LABELS = {APP: 'GlucoWatch', FACE: 'Face'}


def installed_lines(statuses):
    """The packages some status line said were installed in this run, not merely found on the watch already."""
    done = set()
    for status in statuses:
        for line in status.splitlines():
            for package, label in LABELS.items():
                if re.match(rf'✓ {label} \S+: installed\b', line):
                    done.add(package)
    return done


def asked_about(button):
    """Which package a removal question's button is about."""
    return FACE if 'face' in button.lower() else APP


def setup_problems(before, other_files, keep_target):
    """What is wrong with the target before the phone is touched; empty when the case can be judged. With
    [other_files] packages under another key each must be there; without, and unless the target is kept as it is,
    neither package may be."""
    there = [package for package in (APP, FACE) if before.get(package) is not None]
    if other_files:
        return [] if len(there) == other_files else [f'{other_files} other-key file(s) put {len(there)} of our packages on the target']
    if keep_target:
        return []
    return [f'{package} is still on the target at {before[package]}: a clean run needs it gone' for package in there]


def verdict(result, after, version, asked, others, statuses, locked):
    """What is wrong with a finished run, as sentences; empty when the case passed. [asked] lists the packages a
    removal was asked about, in order; [others] the packages that were there under another key; [statuses] every
    result text the screen showed; [locked] whether the fields were seen locked while the request ran."""
    problems = []
    if not result:
        problems.append('the phone never said the request was over')
    elif '⚠' in result:
        problems.append(f'the phone reported a failure: {result}')
    for package in (APP, FACE):
        if after.get(package) != version:
            problems.append(f'{package} is at {after.get(package)} on the target, expected {version}')
    if sorted(asked) != sorted(others):
        problems.append(f'the phone asked before removing {asked or "nothing"}, expected exactly {sorted(others) or "nothing"}')
    for package in sorted({APP, FACE} - installed_lines(statuses)):
        problems.append(f'the phone never said {LABELS[package]} was installed in this run')
    if locked is None:
        problems.append('the fields were never seen while the request ran, so their lock is unproven')
    elif not locked:
        problems.append('a field could be edited during the request')
    return problems


def versions(serial):
    got = {}
    for package in (APP, FACE):
        found = re.search(r'versionName=(\S+)', p.adb(serial, 'shell', 'dumpsys', 'package', package, check=False))
        got[package] = found.group(1) if found else None
    return got


def without_proxy(serial):
    """Takes a web proxy off the phone: an earlier check may have left one, and the release is served from this
    machine. Android reads the setting at start-up, so the phone restarts when one was set."""
    if p.adb(serial, 'shell', 'settings', 'get', 'global', PROXY_KEYS[0], check=False).strip() in ('', 'null'):
        p.adb(serial, 'shell', 'settings', 'put', 'global', 'http_proxy', ':0', check=False)
        return
    for key in PROXY_KEYS:
        p.adb(serial, 'shell', 'settings', 'delete', 'global', key, check=False)
    p.adb(serial, 'shell', 'settings', 'put', 'global', 'http_proxy', ':0', check=False)
    say('the phone had a web proxy: removed, restarting it')
    p.adb(serial, 'reboot')
    time.sleep(10)
    deadline = time.monotonic() + 300
    while time.monotonic() < deadline:
        if p.adb(serial, 'shell', 'getprop', 'sys.boot_completed', check=False).strip() == '1':
            time.sleep(8)
            return
        time.sleep(3)
    sys.exit('The phone did not come back after the restart that removes the proxy')


def open_pairing(target):
    """Opens Wireless debugging > Pair device with pairing code on [target]; returns (code, pairing port,
    connection port) as its screen shows them."""
    p.adb(target, 'shell', 'input', 'keyevent', 'KEYCODE_HOME')
    p.adb(target, 'shell', 'am', 'force-stop', 'com.android.settings')
    p.adb(target, 'shell', 'settings', 'put', 'global', 'development_settings_enabled', '1')
    p.adb(target, 'shell', 'svc', 'wifi', 'enable', check=False)
    p.adb(target, 'shell', 'am', 'start', '-a', 'android.settings.APPLICATION_DEVELOPMENT_SETTINGS')
    time.sleep(4)
    p.scroll_to(target, ['Wireless debugging'])
    time.sleep(3)
    for _ in range(6):
        found = p.screen(target)
        if any('Pair device with pairing code' in label for label, _, _ in found):
            break
        # The switch, and the question whether this network may be used, in the order a person meets them.
        for want in ('ALLOW', 'Allow', 'Use wireless debugging', 'Wireless debugging'):
            hit = [(x, y) for label, x, y in found if label == want]
            if hit:
                p.adb(target, 'shell', 'input', 'tap', str(hit[0][0]), str(hit[0][1]))
                time.sleep(4)
                break
    main = labels(target)
    p.tap(target, 'Pair device with pairing code', 20)
    time.sleep(3)
    try:
        return pairing_details(main, labels(target))
    except ValueError as error:
        sys.exit(f'{target}: {error}; main screen {main}')


def fill(phone, index, value):
    if not value:
        return
    field = edit_fields(p.adb(phone, 'exec-out', 'uiautomator', 'dump', '/dev/tty', check=False))[index]
    p.adb(phone, 'shell', 'input', 'tap', str(field[1]), str(field[2]))
    time.sleep(1)
    p.adb(phone, 'shell', 'input', 'text', value)
    time.sleep(1)
    p.adb(phone, 'shell', 'input', 'keyevent', 'KEYCODE_BACK')  # hides the keyboard
    time.sleep(1)


def open_install_page(phone):
    p.adb(phone, 'shell', 'am', 'start', '-W', '-S', '-n', f'{PKG}/.MainActivity', '--es', 'phoneDestination', 'ABOUT')
    time.sleep(6)
    for _ in range(4):  # a slow emulator may show "isn't responding" over a first start
        if not any("isn't responding" in label for label in labels(phone)):
            break
        p.adb(phone, 'shell', 'am', 'broadcast', '-a', 'android.intent.action.CLOSE_SYSTEM_DIALOGS', check=False)
        p.adb(phone, 'shell', 'am', 'start', '-W', '-n', f'{PKG}/.MainActivity', '--es', 'phoneDestination', 'ABOUT')
        time.sleep(10)


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument('apk', type=Path, help='debug build of the full phone app')
    parser.add_argument('release', type=Path, help='folder with the two signed files of the release')
    parser.add_argument('version')
    parser.add_argument('--case', choices=('clean', 'port-asked'), default='clean')
    parser.add_argument('--other-key', type=Path, nargs='*', default=[], metavar='APK',
                        help='packages under another key, installed on the target first')
    parser.add_argument('--keep-target', action='store_true', help='leave what the target has installed')
    parser.add_argument('--phone', default=p.PHONE)
    parser.add_argument('--target', default='emulator-5558')
    parser.add_argument('--serve-port', type=int, default=8765)
    parser.add_argument('--out', type=Path, default=Path('data/output/screenshots/watch-install'))
    args = parser.parse_args()
    phone, target, version = args.phone, args.target, args.version
    wanted = [args.release / asset['name'] for asset in release_answer(version, args.serve_port)['assets']]
    absent = [str(path) for path in [args.apk, *wanted, *args.other_key] if not path.is_file()]
    if absent:
        sys.exit(f'Not found: {", ".join(absent)}')
    if phone == target:
        sys.exit('The phone and the target must be two emulators')
    require_emulator(phone)
    require_emulator(target)
    args.out.mkdir(parents=True, exist_ok=True)

    (args.release / 'release.json').write_text(json.dumps(release_answer(version, args.serve_port)))
    server = http.server.ThreadingHTTPServer(('127.0.0.1', args.serve_port),
                                             functools.partial(QuietFiles, directory=str(args.release)))
    threading.Thread(target=server.serve_forever, daemon=True).start()

    if not args.keep_target:
        for package in (APP, FACE):
            p.adb(target, 'uninstall', package, check=False)
    for other in args.other_key:
        say(f'another key on the target, {other.name}: ' + p.adb(target, 'install', '-r', '-d', str(other), check=False, timeout=600).strip()[-30:])
    before = versions(target)
    others = [package for package in (APP, FACE) if before.get(package) is not None] if args.other_key else []
    say(f'target before: {before}')
    wrong = setup_problems(before, len(args.other_key), args.keep_target)
    if wrong:
        sys.exit('Not started, the phone untouched: ' + '; '.join(wrong))

    code, pair_port, connect_port = open_pairing(target)
    say(f'target shows a code, pairing port {pair_port}, connection port {connect_port}')
    p.adb(target, 'forward', '--remove-all', check=False)
    for port in (pair_port, connect_port):
        p.adb(target, 'forward', f'tcp:{port}', f'tcp:{port}')

    without_proxy(phone)
    p.adb(phone, 'uninstall', PKG, check=False)
    say('phone install: ' + p.adb(phone, 'install', '-r', '-d', str(args.apk), timeout=600).strip()[-40:])
    p.adb(phone, 'shell', f"run-as {PKG} sh -c 'mkdir -p files && echo http://10.0.2.2:{args.serve_port}/release.json > files/install-api.txt'")
    p.adb(phone, 'logcat', '-c')
    open_install_page(phone)
    shot(phone, args.out, '1-about')
    p.scroll_to(phone, ['Install on watch', 'Install on watch  ›'])
    p.wait_for(phone, 'Pairing code', 20)
    shot(phone, args.out, '2-install-on-watch')

    failures = []
    # The fields as the watch shows them (extra's InstallForm): code and pairing port from Pair new device, then the
    # address and the debugging port from the main Wireless debugging screen.
    fill(phone, 0, code)
    fill(phone, 1, str(pair_port))
    fill(phone, 2, '10.0.2.2')
    if args.case == 'clean':
        fill(phone, 3, str(connect_port))
    shot(phone, args.out, '3-filled')
    p.scroll_to(phone, ['Pair and install', 'PAIR AND INSTALL'])
    if args.case == 'port-asked':
        asked_for = p.wait_for(phone, 'One more number', 90)[0]
        say('phone asks: ' + asked_for.replace('\n', ' / '))
        shot(phone, args.out, '3b-port-asked')
        first = edit_fields(p.adb(phone, 'exec-out', 'uiautomator', 'dump', '/dev/tty', check=False))[0][0]
        if first:
            failures.append(f'the used code is still in its field ({len(first)} characters)')
        if not asked_for.startswith('✓ Paired'):
            failures.append(f'the phone asked for the port without saying it is paired: {asked_for!r}')
        p.adb(phone, 'shell', 'input', 'text', str(connect_port))  # the cursor is already in the port field
        time.sleep(1)
        p.adb(phone, 'shell', 'input', 'keyevent', 'KEYCODE_BACK')
        time.sleep(1)
        shot(phone, args.out, '3c-port-typed')
        p.scroll_to(phone, ['Install', 'INSTALL'])

    # A late answer is about the values the request was started with, so the fields must not change under it.
    # The request is short, so the screen is read at once and again until a running request was seen or it is over.
    locked = None
    for _ in range(6):
        xml = p.adb(phone, 'exec-out', 'uiautomator', 'dump', '/dev/tty', check=False)
        locked = locked_while_running(xml)
        if locked is not None or over([(node.get('text') or '', 0, 0) for node in nodes(xml)]):
            break
    say('fields locked while running: ' + ('never seen running' if locked is None else str(locked)))

    deadline, result, seen, asked, statuses = time.monotonic() + 420, None, [], [], []
    p.adb(target, 'shell', 'svc', 'power', 'stayon', 'true', check=False)
    while time.monotonic() < deadline and result is None:
        found = p.screen(phone)
        texts = [label for label, _, _ in found]
        status = status_line(texts)
        if status and status not in statuses:
            statuses.append(status)
        question = removal_question(found)
        if question:
            if '⚠' in status and asked_about(question[0]) not in asked:
                asked.append(asked_about(question[0]))
                shot(phone, args.out, f'3d-asked-{len(asked)}')
                say(f'phone asks: {question[0]} | ' + status.replace('\n', ' / '))
                p.adb(phone, 'shell', 'input', 'tap', str(question[1]), str(question[2]))
                time.sleep(3)
        elif over(found):
            result = status
        for text in texts:
            if '…' in text and text not in seen:
                seen.append(text)
                say('phone: ' + text.replace('\n', ' / '))
        time.sleep(2)
    shot(phone, args.out, '4-result')
    shot(target, args.out, '5-target')
    after = versions(target)
    log = p.adb(phone, 'logcat', '-d', '-s', 'GlucoWatchInstall:V', 'AndroidRuntime:E', check=False).replace(code, '······')
    say('phone says: ' + (result or '').replace('\n', ' / '))
    say(f'target after: {after}')
    say('log: ' + ' | '.join(line[33:] for line in log.splitlines()[-12:]))
    failures += verdict(result, after, version, asked, others, statuses, locked)
    p.adb(target, 'forward', '--remove-all', check=False)
    for failure in failures:
        say('FAILED: ' + failure)
    say('PASSED' if not failures else f'{len(failures)} problem(s)')
    sys.exit(1 if failures else 0)


if __name__ == '__main__':
    main()
