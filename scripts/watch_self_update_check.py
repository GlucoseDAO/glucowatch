#!/usr/bin/env python3
"""The full watch app updating itself from GitHub with no phone (D36), on the watch emulator.

    uv run scripts/watch_self_update_check.py OLD_WATCH_APK --expect VERSION [--face OLD_FACE_APK]
        [--proxy HOST:PORT] [--serial emulator-5580] [--out DIR]

OLD_WATCH_APK is a full watch app older than the latest release on GitHub, signed with the key the release is signed
with (an update under another key is refused, by design); --face an older face under the same key, when the face is
to be updated with it. The script installs them, opens Settings > Watch info and goes the way a wearer goes:

1. the screen says "Full" with the old version and offers **Check for updates**;
2. a tap finds the GitHub release VERSION, with what is in it (App, or App + face) and its size, and offers **Download**;
3. a tap downloads and ends at **Ready to install**;
4. **Install update** without the permission to install opens Android's permission page; back on the screen a line
   says what to allow, and nothing was installed;
5. with the permission, **Install update** brings Android's own confirmation; confirmed, the watch app (and the
   face) are at VERSION;
6. Watch info, opened again, says "Full" with VERSION (not judged with --target-has-no-info: release 0.1.33 was
   made before the screen existed).

It needs the emulator to reach github.com: --proxy gives the watch a web proxy. Emulator only: both packages are
removed first, with their data. Screenshots go to --out. Exit status 0 when every step was seen.
"""
import argparse
import atexit
import re
import sys
import time
from pathlib import Path

import run_paired as p
from default_model_check import require_emulator
from model_import_check import labels, shot

APP, FACE = 'io.github.antonkulaga.glucowatch', 'io.github.antonkulaga.glucowatch.watchface'
CONFIRM = ('update', 'install', 'ok', 'continue')


def say(message):
    print(f'[self-update] {message}', flush=True)


def build_line(texts):
    """(build, version) from the screen's "Full · 0.1.33" line; None when no such line is shown."""
    for text in texts:
        found = re.fullmatch(r'(Full|F-Droid) · (\d+(?:\.\d+)+)', text.strip())
        if found:
            return found.group(1), found.group(2)
    return None


def offered(texts):
    """(version, contents, megabytes) of the release the screen offers; None when it offers none. The size may be
    missing (None) when GitHub stated none."""
    version = next((m.group(1) for t in texts if (m := re.fullmatch(r'GitHub release (\d+(?:\.\d+)+)', t.strip()))), None)
    if version is None:
        return None
    for text in texts:
        found = re.fullmatch(r'(App \+ face|App|Face)(?: · (\d+\.\d) MB)?', text.strip())
        if found:
            return version, found.group(1), float(found.group(2)) if found.group(2) else None
    return version, None, None


def button(found, *names):
    """The first on-screen element whose label is one of [names], whatever its case, as (label, x, y)."""
    wanted = {name.lower() for name in names}
    return next(((label, x, y) for label, x, y in found if label.strip().lower() in wanted), None)


def verdict(steps, after, expect, with_face):
    """What is wrong at the end, as sentences; empty when the run passed. [steps] maps each step's name to whether
    it was seen; [after] the packages' installed version names."""
    problems = [f'not seen: {name}' for name, seen in steps.items() if not seen]
    if after.get(APP) != expect:
        problems.append(f'the watch app is at {after.get(APP)}, expected {expect}')
    if with_face and after.get(FACE) != expect:
        problems.append(f'the face is at {after.get(FACE)}, expected {expect}')
    if not with_face and after.get(FACE) is not None:
        problems.append(f'a face was installed ({after.get(FACE)}) though none was there: choosing a face is the wearer\'s')
    return problems


def free_problems(texts, version):
    """What is wrong with the F-Droid build's Watch info; empty when it is as it should be."""
    problems = []
    if build_line(texts) != ('F-Droid', version):
        problems.append(f'the screen does not say F-Droid with {version}: {texts}')
    if not any('F-Droid' in text and 'pdate' in text for text in texts if build_line([text]) is None):
        problems.append('the screen does not say where this build\'s updates come from')
    if button([(text, 0, 0) for text in texts], 'Check for updates', 'Download', 'Install update'):
        problems.append('the F-Droid build offers an update of its own')
    return problems


def restore_proxy(serial, was):
    """Puts the watch's web proxy back to [was]; none (an empty or null reading) is written as Android's ":0"."""
    p.adb(serial, 'shell', 'settings', 'put', 'global', 'http_proxy', was if was and was != 'null' else ':0', check=False)


def versions(serial):
    got = {}
    for package in (APP, FACE):
        found = re.search(r'versionName=(\S+)', p.adb(serial, 'shell', 'dumpsys', 'package', package, check=False))
        got[package] = found.group(1) if found else None
    return got


def wait_labels(serial, test, timeout):
    """The screen's labels once [test] holds for them; the last labels read when it never did, with False."""
    deadline = time.monotonic() + timeout
    texts = []
    while time.monotonic() < deadline:
        texts = labels(serial)
        if test(texts):
            return texts, True
        time.sleep(2)
    return texts, False


def tap(serial, *names):
    hit = button(p.screen(serial), *names)
    if hit is None:
        return False
    p.adb(serial, 'shell', 'input', 'tap', str(hit[1]), str(hit[2]))
    return True


def open_info(serial):
    """Watch info the way a wearer reaches it: the app, Settings at the foot of its first screen, Watch info at the
    foot of Settings. Returns whether it was reached."""
    for _ in range(10):
        p.adb(serial, 'shell', 'am', 'start', '-S', '-W', '-n', f'{APP}/.ui.MainActivity')
        time.sleep(4)
        if not any('ready to go' in label.lower() for label in labels(serial)):
            break
        # A watch emulator just booted keeps its first-boot screen over the app for a while.
        p.finish_watch_setup()
        time.sleep(10)
    if not reach(serial, 'Settings', swipes=12):
        return False
    time.sleep(3)
    reached = reach(serial, 'Watch info', swipes=60)
    time.sleep(3)
    return reached


def reach(serial, *names, swipes=4):
    """Brings one of [names] on screen by scrolling down, and taps it."""
    for _ in range(swipes):
        if tap(serial, *names):
            return True
        p.adb(serial, 'shell', 'input', 'swipe', '216', '330', '216', '120', '250')
        time.sleep(0.8)
    return False


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument('apk', type=Path, help='an older full watch app, signed with the release key')
    parser.add_argument('--expect', help='the version of the latest release on GitHub (not needed with --case free)')
    parser.add_argument('--case', choices=('update', 'face-removed', 'free'), default='update')
    parser.add_argument('--face', type=Path, help='an older face under the same key')
    parser.add_argument('--proxy', help='HOST:PORT of a web proxy for the watch')
    parser.add_argument('--target-has-no-info', action='store_true',
                        help='the release being updated to was made before Watch info existed (0.1.33): step 6 is not judged')
    parser.add_argument('--serial', default=p.WATCH)
    parser.add_argument('--out', type=Path, default=Path('data/output/screenshots/watch-self-update'))
    args = parser.parse_args()
    s = args.serial
    absent = [str(path) for path in (args.apk, args.face) if path is not None and not path.is_file()]
    if absent:
        sys.exit(f'Not found: {", ".join(absent)}')
    if args.case != 'free' and not args.expect:
        sys.exit('--expect VERSION is needed')
    if args.case == 'face-removed' and args.face is None:
        sys.exit('--case face-removed needs --face')
    require_emulator(s)
    args.out.mkdir(parents=True, exist_ok=True)
    steps = {}

    for package in (FACE, APP):
        p.adb(s, 'uninstall', package, check=False)
    for apk in (args.apk, args.face):
        if apk is not None:
            say(f'install {apk.name}: ' + p.adb(s, 'install', '-r', '-d', str(apk), timeout=600).strip()[-20:])
    before = versions(s)
    say(f'before: {before}')
    if before[APP] is None or (args.face is not None) != (before[FACE] is not None):
        sys.exit(f'The watch is not as the run needs it ({before}); nothing was tried')
    if args.proxy:
        # The watch's proxy is given back as it was however the run ends, so a later check does not depend on it.
        was = p.adb(s, 'shell', 'settings', 'get', 'global', 'http_proxy', check=False).strip()
        atexit.register(restore_proxy, s, was)
        p.adb(s, 'shell', 'settings', 'put', 'global', 'http_proxy', args.proxy)
    if s == p.WATCH:
        p.finish_watch_setup()   # a fresh watch emulator shows "Ready to go!" over everything
    p.adb(s, 'shell', 'appops', 'set', APP, 'REQUEST_INSTALL_PACKAGES', 'default', check=False)
    p.adb(s, 'shell', 'svc', 'power', 'stayon', 'true', check=False)
    p.adb(s, 'shell', 'input', 'keyevent', 'KEYCODE_WAKEUP', check=False)
    p.adb(s, 'shell', 'am', 'force-stop', APP, check=False)
    p.adb(s, 'logcat', '-c', check=False)

    if not open_info(s):
        shot(s, args.out, '1-not-reached')
        sys.exit(f'Watch info was not reached; on screen: {labels(s)}')
    texts = labels(s)
    shot(s, args.out, '1-watch-info')
    line = build_line(texts)
    say(f'1: {texts}')
    if args.case == 'free':
        problems = free_problems(texts, before[APP])
        for problem in problems:
            say('FAILED: ' + problem)
        say('PASSED' if not problems else f'{len(problems)} problem(s)')
        sys.exit(1 if problems else 0)
    steps['1 Watch info says Full with the old version'] = line == ('Full', before[APP])

    reach(s, 'Check for updates')
    texts, _ = wait_labels(s, lambda t: offered(t) is not None or any('reach GitHub' in x or 'not possible' in x or 'Up to date' in x for x in t), 60)
    shot(s, args.out, '2-release')
    offer = offered(texts)
    say(f'2: {texts}')
    steps['2 the release is offered with what is in it'] = bool(offer) and offer[0] == args.expect and offer[1] == ('App + face' if args.face else 'App')

    reach(s, 'Download')
    texts, ready = wait_labels(s, lambda t: 'Ready to install' in t, 240)
    shot(s, args.out, '3-ready')
    say(f'3: {texts}')
    steps['3 the download ends at Ready to install'] = ready

    if args.case == 'face-removed':
        # The wearer removes the face after the download: the update must not put it back.
        p.adb(s, 'uninstall', FACE, check=False)
        p.adb(s, 'shell', 'appops', 'set', APP, 'REQUEST_INSTALL_PACKAGES', 'allow')
        reach(s, 'Install update')
        texts, said = wait_labels(s, lambda t: any('can no longer be installed' in x for x in t), 20)
        shot(s, args.out, '4-face-removed')
        say(f'4, the face removed, after the tap: {texts}')
        steps['4 with the face removed nothing is installed and the screen says so'] = said and versions(s) == {APP: before[APP], FACE: None}
        reach(s, 'Check for updates')
        texts, _ = wait_labels(s, lambda t: offered(t) is not None, 60)
        shot(s, args.out, '5-app-only')
        say(f'5, checked again: {texts}')
        offer = offered(texts)
        steps['5 checked again, the app alone is offered'] = bool(offer) and offer[:2] == (args.expect, 'App')
        problems = [f'not seen: {name}' for name, seen in steps.items() if not seen]
        for problem in problems:
            say('FAILED: ' + problem)
        say('PASSED' if not problems else f'{len(problems)} problem(s)')
        sys.exit(1 if problems else 0)

    reach(s, 'Install update')
    time.sleep(5)
    shot(s, args.out, '4-permission-page')
    away = labels(s)
    say(f'4, after the tap without the permission: {away}')
    p.adb(s, 'shell', 'input', 'keyevent', 'KEYCODE_BACK')
    time.sleep(3)
    # What would be installed stays on screen with the instruction under it.
    texts, told = wait_labels(s, lambda t: any('Allow installs for GlucoWatch' in x and 'GlucoWatch ' + args.expect in x for x in t), 15)
    shot(s, args.out, '4-back')
    say(f'4, back: {texts}')
    steps['4 without the permission the screen says what to allow, and nothing is installed'] = told and 'Ready to install' not in away and versions(s) == before

    p.adb(s, 'shell', 'appops', 'set', APP, 'REQUEST_INSTALL_PACKAGES', 'allow')
    # Back on the screen with the permission given: the instruction is gone, the packages are still named.
    p.adb(s, 'shell', 'input', 'keyevent', 'KEYCODE_HOME')
    time.sleep(2)
    p.adb(s, 'shell', 'am', 'start', '-n', f'{APP}/.ui.MainActivity')
    time.sleep(4)
    texts = labels(s)
    if 'Ready to install' not in texts:   # the task did not come back on Watch info: go there again
        open_info(s)
        texts = labels(s)
    shot(s, args.out, '4-granted')
    say(f'4, granted and back: {texts}')
    steps['4b with the permission given the instruction is gone'] = 'Ready to install' in texts and not any('Allow installs' in x for x in texts)
    reach(s, 'Install update')
    confirmed = asked = False
    deadline = time.monotonic() + 150
    seen = None
    while time.monotonic() < deadline and versions(s)[APP] != args.expect:
        found = p.screen(s)
        if [label for label, _, _ in found] != seen:
            seen = [label for label, _, _ in found]
            say(f'5, on screen: {seen}')
        asking = any('do you want to' in label.lower() for label, _, _ in found)
        asked = asked or asking
        hit = button(found, *CONFIRM)
        if asking and hit:
            shot(s, args.out, '5-android-confirm')
            p.adb(s, 'shell', 'input', 'tap', str(hit[1]), str(hit[2]))
            confirmed = True
        elif asking:
            # On a round watch Android's question fills the screen and its buttons are below it.
            if not confirmed:
                shot(s, args.out, '5-android-asks')
            p.adb(s, 'shell', 'input', 'swipe', '216', '330', '216', '120', '250')
        time.sleep(2)
    steps['5 Android asked for its own confirmation, which was given'] = asked and confirmed
    (args.out / 'watch.log').write_text(p.adb(s, 'logcat', '-d', '-v', 'time', check=False))
    time.sleep(8)
    after = versions(s)
    say(f'after: {after}')

    if args.target_has_no_info:
        say('6: not judged, the release installed has no Watch info screen yet')
    else:
        reached = open_info(s)
        texts = labels(s)
        shot(s, args.out, '6-watch-info-after')
        say(f'6: {texts}')
        steps['6 Watch info says Full with the new version'] = reached and build_line(texts) == ('Full', args.expect)

    problems = verdict(steps, after, args.expect, args.face is not None)
    for problem in problems:
        say('FAILED: ' + problem)
    say('PASSED' if not problems else f'{len(problems)} problem(s)')
    sys.exit(1 if problems else 0)


if __name__ == '__main__':
    main()
