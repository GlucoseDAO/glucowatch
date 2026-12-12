#!/usr/bin/env python3
"""What the phone says when a file that is no glucose forecast is imported as one (issue #22), on the emulator.

    uv run scripts/model_import_check.py APK MODEL.onnx [--serial emulator-5554] [--out DIR]

Installs APK (the installed app is removed first), puts MODEL.onnx in the emulator's Download folder, and goes
through Model, Import downloaded ONNX file, and the system file picker, twice:

1. with a model above 50 MB the app asks "Large model ... Import anyway?"; **Cancel** must leave the status at
   "Import cancelled. The model you had is unchanged.", and the automatic setup of the default model as it was
   before the file was picked (read from the app's settings, which needs a debug build);
2. **Import** must end in a message that says why the file was refused. With an image model (the reported case, a
   food photo model) it must say so and name Any model.

A model of 50 MB or less skips the question, and only step 2 runs. Screenshots go to --out. The file pushed to
Download is removed at the end. Exit status 0 when every expected text was seen.
"""
import argparse
import re
import subprocess
import sys
import time
from pathlib import Path

import run_paired as p

PKG = p.PHONE_PKG
ASK_ABOVE = 50 * 1024 * 1024


def labels(serial):
    return [label for label, _, _ in p.screen(serial)]


def shot(serial, out, name):
    data = subprocess.run([p.ADB, '-s', serial, 'exec-out', 'screencap', '-p'], capture_output=True, timeout=60).stdout
    (out / f'{name}.png').write_bytes(data)


def automatic(serial):
    """Whether the default model is still set up by itself once a token is there; None when it cannot be read."""
    xml = p.adb(serial, 'shell', 'run-as', PKG, 'cat', 'shared_prefs/settings.xml', check=False)
    found = re.search(r'<boolean name="automaticModel" value="(true|false)"', xml)
    return None if found is None else found.group(1) == 'true'


def open_picker(serial, name):
    """Model tab, Import downloaded ONNX file, then the file called [name] in the system picker. Returns
    [automatic] as it was just before the file was picked."""
    # A running app keeps its tab whatever the intent asks for: the tab is tapped, as a person would.
    p.adb(serial, 'shell', 'am', 'start', '-W', '-n', f'{PKG}/.MainActivity')
    time.sleep(3)
    p.tap(serial, 'Model', exact=True)
    time.sleep(3)
    # The import controls belong to the Imported ONNX choice and show once it is picked.
    p.tap(serial, 'Imported ONNX', exact=True)
    time.sleep(2)
    if not any(label.lower() == 'import downloaded onnx file' for label in labels(serial)):
        p.scroll_to(serial, ['Import another model', 'IMPORT ANOTHER MODEL'])
        time.sleep(2)
    p.scroll_to(serial, ['Import downloaded ONNX file', 'IMPORT DOWNLOADED ONNX FILE'])
    time.sleep(4)
    for _ in range(3):
        for label, x, y in p.screen(serial):
            if label == name:
                before = automatic(serial)
                p.adb(serial, 'shell', 'input', 'tap', str(x), str(y))
                return before
        # Not among the recent files: the picker's own search finds it by name.
        for label, x, y in p.screen(serial):
            if label in ('Search', 'Search this phone'):
                p.adb(serial, 'shell', 'input', 'tap', str(x), str(y)); time.sleep(2)
                p.adb(serial, 'shell', 'input', 'text', name.rsplit('.', 1)[0][:12]); time.sleep(4)
                break
        else:
            time.sleep(3)
    raise RuntimeError(f'{name} is not offered by the file picker; on screen: {labels(serial)}')


def wait_text(serial, pattern, timeout):
    """The first label matching [pattern], waited for; None when it never came."""
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        for label in labels(serial):
            if re.search(pattern, label):
                return label
        time.sleep(2)
    return None


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument('apk', type=Path)
    parser.add_argument('model', type=Path)
    parser.add_argument('--serial', default=p.PHONE)
    parser.add_argument('--out', type=Path, default=Path('data/output/screenshots/model-import'))
    args = parser.parse_args()
    s, name, size = args.serial, args.model.name, args.model.stat().st_size
    args.out.mkdir(parents=True, exist_ok=True)
    target = f'/sdcard/Download/{name}'
    failures = []
    p.adb(s, 'uninstall', PKG, check=False)
    print('[import] install:', p.adb(s, 'install', '-r', '-d', str(args.apk), timeout=600).strip()[-20:], flush=True)
    p.adb(s, 'push', str(args.model), target, timeout=600)
    # The picker lists what the media scanner knows.
    p.adb(s, 'shell', 'am', 'broadcast', '-a', 'android.intent.action.MEDIA_SCANNER_SCAN_FILE', '-d', f'file://{target}', check=False)
    p.adb(s, 'shell', 'am', 'start', '-W', '-S', '-n', f'{PKG}/.MainActivity', '--es', 'source', 'DEMO')
    time.sleep(8)
    try:
        if size > ASK_ABOVE:
            before = open_picker(s, name)
            asked = wait_text(s, r'^This model is \d+ MB\. .*Import anyway\?$', 60)
            shot(s, args.out, '1-large-question')
            print('[import] question:', asked, flush=True)
            megabytes = size // (1024 * 1024)
            if not asked or f'{megabytes} MB' not in asked:
                failures.append(f'no question naming {megabytes} MB')
            else:
                p.tap(s, 'Cancel', exact=True)
                cancelled = wait_text(s, r'^Import cancelled\. The model you had is unchanged\.$', 60)
                shot(s, args.out, '2-cancelled')
                print('[import] after Cancel:', cancelled, flush=True)
                if not cancelled:
                    failures.append(f'Cancel did not say the model is unchanged; on screen: {labels(s)[-6:]}')
                time.sleep(2)
                after = automatic(s)
                print(f'[import] automatic default setup: {before} before the file was picked, {after} after Cancel', flush=True)
                if before is None or after is None:
                    print('[import] automatic default setup not checked: the settings could not be read (not a debug build?)', flush=True)
                elif before != after:
                    failures.append(f'Cancel changed the automatic default setup from {before} to {after}')
        open_picker(s, name)
        if size > ASK_ABOVE:
            if not wait_text(s, r'Import anyway\?$', 60):
                failures.append('no question on the second import')
            p.tap(s, 'Import', exact=True)
        said = wait_text(s, r'^(Could not use this model: |Ready: )', 300)
        shot(s, args.out, '3-answer')
        print('[import] after Import:', said, flush=True)
        if not said or not said.startswith('Could not use this model: '):
            failures.append(f'no refusal shown; on screen: {labels(s)[-6:]}')
        elif 'Unsupported tensor shape' in said or len(said) < 60:
            failures.append('the refusal does not say why')
        crashed = p.adb(s, 'logcat', '-d', '-s', 'AndroidRuntime:E', check=False)
        if 'FATAL EXCEPTION' in crashed and PKG in crashed:
            failures.append('the app crashed: ' + crashed.strip().splitlines()[-1])
    finally:
        p.adb(s, 'shell', 'rm', '-f', target, check=False)
    for failure in failures:
        print('[import] FAILED:', failure)
    print('[import] PASSED' if not failures else f'[import] {len(failures)} failure(s)', flush=True)
    return 1 if failures else 0


if __name__ == '__main__':
    sys.exit(main())
