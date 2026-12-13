#!/usr/bin/env python3
"""The one-tap setup of our forecast model (roadmap RM29) on the phone emulator, with demo data.

    uv run scripts/default_model_check.py APK [--serial emulator-5554] [--out DIR] [--proxy HOST:PORT]

Installs APK, a debug build, on an emulator only (the installed app is removed first, with its data, so any
other device is refused before anything is changed), starts it on demo data and goes through the
card "Use our forecast model" on Today:

1. the card is there with **Download and use**, and the forecast is Linear trend;
2. a tap shows a progress line that counts megabytes; **Cancel** stops it and the card says where it stopped;
3. **Resume download** goes on from the bytes that were there, not from zero;
4. a stop during the check on the phone (by the debug build's intent, since the screen cannot be read while the
   bar moves) leaves Linear trend selected and no model installed, a minute later too;
5. **Check and use** ends with the card gone, Imported ONNX selected, the model installed, and a forecast by KronLSTM.

The download is slowed while it is being stopped (a marker file a debug build reads), so Cancel comes in time; the
slowed download is stopped a second time once Resume was seen, and the next one runs at full speed. It needs the emulator to reach huggingface.co: --proxy gives the phone a web proxy
(it restarts once). Screenshots go to --out. Exit status 0 when every step was seen.
"""
import argparse
import re
import sys
import time
from pathlib import Path

import run_paired as p
from model_import_check import labels, shot, wait_text

PKG = p.PHONE_PKG
PROXY_KEYS = ('global_http_proxy_host', 'global_http_proxy_port', 'global_http_proxy_exclusion_list')
DOWNLOADING = r'^Downloading KronLSTM R\.80: ([\d.]+) of ([\d.]+) MB'
STOPPED = r'^Stopped at ([\d.]+) of ([\d.]+) MB'


def proxy(serial, through):
    """Gives the phone a web proxy. Android reads it at start-up, so the phone restarts when it changes."""
    host, _, port = through.rpartition(':')
    if p.adb(serial, 'shell', 'settings', 'get', 'global', PROXY_KEYS[0], check=False).strip() == host:
        return
    for key, value in zip(PROXY_KEYS, (host, port, 'localhost,127.0.0.1')):
        p.adb(serial, 'shell', 'settings', 'put', 'global', key, value)
    p.adb(serial, 'reboot')
    time.sleep(10)
    deadline = time.monotonic() + 300
    while time.monotonic() < deadline:
        if p.adb(serial, 'shell', 'getprop', 'sys.boot_completed', check=False).strip() == '1':
            time.sleep(8)
            return
        time.sleep(3)
    sys.exit('The phone did not come back after the restart that applies the proxy')


def require_emulator(serial):
    """Stops unless [serial] is an emulator: the check removes the installed app with its data and may change the
    device's proxy, which a person's phone must never get. An unknown or unreadable device is refused."""
    if not re.fullmatch(r'emulator-\d+', serial):
        sys.exit(f'{serial} is not an emulator serial (emulator-PORT); this check removes the app and its data')
    try:
        qemu = p.adb(serial, 'shell', 'getprop', 'ro.kernel.qemu', check=False).strip()
        boot = p.adb(serial, 'shell', 'getprop', 'ro.boot.qemu', check=False).strip()
    except Exception as error:  # no answer is no proof
        sys.exit(f'{serial} did not say what it is ({error}); nothing was changed')
    if '1' not in (qemu, boot):
        sys.exit(f'{serial} does not say it is an emulator (ro.kernel.qemu={qemu!r}, ro.boot.qemu={boot!r}); nothing was changed')


def slow(serial, on):
    """A debug build downloads slowly while this marker file is in its folder."""
    p.adb(serial, 'shell', 'run-as', PKG, 'touch' if on else 'rm', *([] if on else ['-f']), 'files/debug-slow-download', check=False)


def setting(serial, name):
    xml = p.adb(serial, 'shell', 'run-as', PKG, 'cat', 'shared_prefs/settings.xml', check=False)
    found = re.search(rf'<string name="{name}">([^<]*)</string>', xml)
    return found.group(1) if found else None


def installed(serial):
    return 'model.onnx' in p.adb(serial, 'shell', 'run-as', PKG, 'ls', 'files/forecast-model', check=False)


def forecast_model(serial):
    """The name of the model behind the forecast on Today, from the debug snapshot the app writes; '' with none."""
    text = p.adb(serial, 'shell', 'run-as', PKG, 'cat', 'files/debug-phone-snapshot.json', check=False)
    found = re.search(r'"forecast":"([^"|]*)\|', text)
    return found.group(1).replace('\\u00b7', '·') if found else ''


def megabytes(pattern, label):
    return float(re.search(pattern, label).group(1))


def find(serial, text, swipes=8):
    """Scrolls down until [text] is on screen, without tapping it."""
    width, height = map(int, re.findall(r'\d+', p.adb(serial, 'shell', 'wm', 'size').splitlines()[-1])[-2:])
    for _ in range(swipes):
        if text in labels(serial):
            return True
        p.adb(serial, 'shell', 'input', 'swipe', str(width // 2), str(height * 75 // 100), str(width // 2), str(height * 45 // 100), '400')
        time.sleep(1)
    return False


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument('apk', type=Path)
    parser.add_argument('--serial', default=p.PHONE)
    parser.add_argument('--out', type=Path, default=Path('data/output/screenshots/default-model'))
    parser.add_argument('--proxy', help='HOST:PORT of a web proxy for the phone')
    args = parser.parse_args()
    s = args.serial
    args.out.mkdir(parents=True, exist_ok=True)
    failures = []

    def step(name, ok, detail=''):
        print(f'[default] {"ok " if ok else "FAILED"} {name}{": " + str(detail) if detail else ""}', flush=True)
        if not ok:
            failures.append(name)
        return ok

    require_emulator(s)
    if args.proxy:
        proxy(s, args.proxy)
    p.adb(s, 'uninstall', PKG, check=False)
    print('[default] install:', p.adb(s, 'install', '-r', '-d', str(args.apk), timeout=600).strip()[-20:], flush=True)
    p.adb(s, 'logcat', '-c', check=False)
    p.adb(s, 'shell', 'am', 'start', '-W', '-S', '-n', f'{PKG}/.MainActivity', '--es', 'source', 'DEMO', '--ez', 'exportDebugSnapshot', 'true')
    time.sleep(10)
    try:
        # 1. the offer, and the simple line meanwhile
        step('the card is on Today', find(s, 'Use our forecast model'), labels(s)[-8:])
        find(s, 'Download and use')
        shot(s, args.out, '1-offer')
        step('the forecast is Linear trend before the tap', forecast_model(s) == 'Linear trend', forecast_model(s))

        # 2. download, with megabytes counted; Cancel stops it
        slow(s, True)
        p.tap(s, 'Download and use', exact=True)
        line = wait_text(s, DOWNLOADING, 120)
        shot(s, args.out, '2-downloading')
        if not step('a progress line counts megabytes', bool(line), line or labels(s)[-8:]):
            return 1
        time.sleep(6)
        p.tap(s, 'Cancel', exact=True)
        stopped = wait_text(s, STOPPED, 30)
        shot(s, args.out, '3-stopped')
        if not step('Cancel says where it stopped', bool(stopped), stopped or labels(s)[-8:]):
            return 1
        had = megabytes(STOPPED, stopped)
        time.sleep(8)
        again = wait_text(s, STOPPED, 10)
        step('a stopped download stays stopped', bool(again) and megabytes(STOPPED, again) == had, again)

        # 3. Resume goes on from there
        p.tap(s, 'Resume download', exact=True)
        line = wait_text(s, DOWNLOADING, 120)
        shot(s, args.out, '4-resumed')
        step('Resume goes on from the bytes that were there', bool(line) and megabytes(DOWNLOADING, line) >= had and had > 0,
             f'stopped at {had} MB, then: {line}')
        slow(s, False)
        p.tap(s, 'Cancel', exact=True)
        wait_text(s, STOPPED, 30)
        p.tap(s, 'Resume download', exact=True)

        # 4. Cancel during the check changes nothing. The screen cannot be read while the check's bar moves, so the
        # check is found by its working folder and stopped by the debug build's own intent, as Cancel does.
        deadline = time.monotonic() + 600
        checking = False
        while time.monotonic() < deadline and not checking and not installed(s):
            checking = 'history.onnx' in p.adb(s, 'shell', 'run-as', PKG, 'sh', '-c', "'ls files/forecast-*/'", check=False)
            time.sleep(1)
        if step('the model is checked on the phone', checking, 'the model was installed before its check was seen' if not checking else ''):
            time.sleep(3)
            shot(s, args.out, '5-checking')
            p.adb(s, 'shell', 'am', 'start', '--activity-single-top', '-n', f'{PKG}/.MainActivity', '--ez', 'debugStopDefault', 'true',
                  '--ez', 'exportDebugSnapshot', 'true')  # the new intent replaces the first: the snapshot stays asked for
            waiting = wait_text(s, r'^Downloaded\. Its check on this phone was stopped\.$', 60)
            step('a stopped check says so', bool(waiting), waiting or labels(s)[-8:])
            time.sleep(150)  # the check that was running ends meanwhile, and must change nothing
            shot(s, args.out, '6-check-stopped')
            step('a stopped check leaves Linear trend selected', setting(s, 'predictor') in (None, 'linear'), setting(s, 'predictor'))
            step('a stopped check installs no model', not installed(s))
            step('the card still offers the model', 'Check and use' in labels(s), labels(s)[-8:])
            p.tap(s, 'Check and use', exact=True)

        # 5. the end: our model is the forecast
        # The screen cannot be read while the check runs: its end is read from the app's own files.
        deadline = time.monotonic() + 900
        while time.monotonic() < deadline and not (installed(s) and setting(s, 'predictor') == 'onnx'):
            time.sleep(5)
        step('the model is installed', installed(s))
        step('Imported ONNX is selected', setting(s, 'predictor') == 'onnx', setting(s, 'predictor'))
        time.sleep(5)
        seen = labels(s)
        step('the card is gone once the model is in use', bool(seen) and 'Use our forecast model' not in seen, seen[-8:])
        deadline = time.monotonic() + 180
        while time.monotonic() < deadline and not forecast_model(s).startswith('KronLSTM'):
            time.sleep(5)
        step('the forecast on Today is by KronLSTM', forecast_model(s).startswith('KronLSTM'), forecast_model(s))
        p.adb(s, 'shell', 'input', 'swipe', '500', '600', '500', '1800', '300')
        time.sleep(3)
        shot(s, args.out, '7-forecast')
        p.tap(s, 'Model', exact=True)
        time.sleep(3)
        shot(s, args.out, '8-model-tab')
        seen = labels(s)
        step('the Model tab no longer offers it', 'Glucose prediction' in seen and 'Use our forecast model' not in seen, seen[:10])
        crashed = p.adb(s, 'logcat', '-d', '-s', 'AndroidRuntime:E', check=False)
        step('the app did not crash', not ('FATAL EXCEPTION' in crashed and PKG in crashed), crashed.strip().splitlines()[-1:] )
    finally:
        slow(s, False)
    print('[default] PASSED' if not failures else f'[default] {len(failures)} failure(s): {failures}', flush=True)
    return 1 if failures else 0


if __name__ == '__main__':
    sys.exit(main())
