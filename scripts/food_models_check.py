#!/usr/bin/env python3
"""Can GlucoseDao's food models be downloaded from the meal dialog and used at once (RM28)? Checked on the emulator.

Installs the debug APK given (the installed app is removed first, with its data), chooses Demo data and starts
with no key for the online food service (the debug start `debugNoFoodKey`), so the phone has nothing to estimate
a meal with. The photo given is placed in the app's private files and the meal dialog opened on it (the debug
start `debugMealPhoto`). Then, by taps only:

1. with no key and no model the dialog offers no estimate, and the app has not asked huggingface.co for the list
   (it keeps none); behind its one link, "Estimates from" lists
   GlucoseDao's food models from Hugging Face, each with its size, and marks one above the app's limit as too large;
2. a tap on a model downloads it: its line says how many MB of how many have come, twice with a larger number;
3. once it is checked the model stands in the list as on this phone and ticked, and the dialog now offers
   Estimate carbs, with the note marked as for the person only: no other screen was visited;
4. Estimate carbs fills the carbohydrates on the phone, and the line under the note says it was made on this phone;
5. Connect → Food photos lists the same model as on this phone and the others still to download;
6. the dialog opened again on a photo has Estimate carbs at once: with no key, the downloaded model is the default.

A screenshot is kept at each step. Exit 0 when every check passed, 1 when one failed, 2 when the list did not
come (no network from the emulator): the steps after it are then not judged.

    uv run scripts/food_models_check.py APK PHOTO [--model NAME] [--serial emulator-5554] [--out DIR] [--proxy HOST:PORT]

Emulator only: the check removes the app. It downloads the model named (about 85 MB) from huggingface.co.
`megabytes_of` and `model_rows` are tested in scripts/test_food_models_check.py.
"""
import argparse
import re
import sys
import time
from pathlib import Path

import run_paired as p
from default_model_check import proxy, require_emulator, slow
from meal_amounts_check import amount, field, tap
from meal_dialog_check import open_on_photo, place_photo
from model_import_check import shot

PKG = p.PHONE_PKG
MODEL = 'food-photo-nutrition-finetuned'
LINK = 'Add weight, fat, protein or another model'


def megabytes_of(text):
    """(come, whole) from a line like "Downloading: 12.3 of 84.4 MB"; None for any other line."""
    found = re.fullmatch(r'Downloading: (\d+(?:\.\d)?) of (\d+(?:\.\d)?) MB', text.strip())
    return (float(found.group(1)), float(found.group(2))) if found else None


def model_rows(labels):
    """The models still to download, from p.screen's list: {name: the line under it}. A row is a label
    starting with the arrow, or a plain name whose line says it is too large, with the next label below it."""
    below = sorted(labels, key=lambda item: item[2])
    found = {}
    for index, (label, _, y) in enumerate(below):
        # The row itself is also labelled, for a screen reader, with the name and the line together: not the line.
        name = label[2:] if label.startswith('↓ ') else label
        under = next((text for text, _, other in below[index + 1:] if other > y and not text.startswith(name)), '')
        if label.startswith('↓ '):
            found[label[2:]] = under
        elif 'too large for this app' in under and '·' not in label:
            found[label] = under
    return found


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument('apk', type=Path)
    parser.add_argument('photo', type=Path)
    parser.add_argument('--model', default=MODEL, help='The repository name of the food model to download')
    parser.add_argument('--serial', default=p.PHONE)
    parser.add_argument('--out', type=Path, default=Path('data/output/screenshots/food-models'))
    parser.add_argument('--proxy', help='HOST:PORT of a web proxy for the phone')
    parser.add_argument('--wait', type=int, default=900, help='Seconds to wait for the download and its check')
    args = parser.parse_args()
    s = args.serial
    require_emulator(s)
    args.out.mkdir(parents=True, exist_ok=True)
    failures = []
    width, height = map(int, re.findall(r'\d+', p.adb(s, 'shell', 'wm', 'size').splitlines()[-1])[-2:])

    def check(step, ok, said):
        print(f'{"ok  " if ok else "FAIL"} {step}: {said}', flush=True)
        if not ok:
            failures.append(f'{step}: {said}')

    def texts():
        return [label for label, _, _ in p.screen(s)]

    def swipe(up=True):
        a, b = (75, 40) if up else (40, 75)
        p.adb(s, 'shell', 'input', 'swipe', str(width // 2), str(height * a // 100), str(width // 2), str(height * b // 100), '400')
        time.sleep(1.5)

    def find(text, swipes=6):
        for _ in range(swipes):
            if any(text in label for label in texts()):
                return True
            swipe()
        return False

    def finish(code):
        print('FAIL:\n' + '\n'.join(failures) if failures else 'PASS' if code == 0 else 'INCONCLUSIVE', flush=True)
        sys.exit(1 if failures else code)

    def start(*extra):
        p.adb(s, 'shell', 'am', 'start', '-W', '-S', '-n', f'{PKG}/.MainActivity', '--es', 'source', 'DEMO', '--ez', 'debugNoFoodKey', 'true', *extra)

    if args.proxy:
        proxy(s, args.proxy)
    p.adb(s, 'shell', 'settings', 'put', 'system', 'font_scale', '1.0')
    p.adb(s, 'uninstall', PKG, check=False)
    print(p.adb(s, 'install', '-r', '-d', str(args.apk), timeout=600).strip()[-10:], flush=True)
    start()
    time.sleep(20)
    slow(s, True)
    place_photo(s, args.photo)
    start('--es', 'debugMealPhoto', 'debug-meal.jpg')
    p.wait_for(s, 'Save meal', timeout=60)
    time.sleep(2)
    said = texts()
    shot(s, args.out, '1-nothing-yet')
    # The app keeps the Hub's list once it has asked for it: nothing kept means huggingface.co was not asked.
    kept = p.adb(s, 'shell', 'run-as', PKG, 'cat', 'shared_prefs/anymodels.xml', check=False)
    check('1 nothing yet', 'hubFood' not in kept, 'Home and the meal dialog have asked huggingface.co for no list before the link is opened')
    check('1 nothing yet', not any(t.startswith('Estimate') for t in said), 'with no key and no model the dialog offers no estimate')
    check('1 nothing yet', any(t.startswith(LINK) for t in said), f'one link: {LINK!r}')
    tap(s, LINK)
    deadline = time.monotonic() + 90
    while time.monotonic() < deadline and not find('↓ ' + args.model, swipes=3):
        time.sleep(3)
    seen = p.screen(s)
    shot(s, args.out, '1-listed')
    rows = model_rows(seen)
    print(f'listed: {rows}', flush=True)
    if args.model not in rows:
        print(f'GlucoseDao\'s food models were not listed: {[label for label, _, _ in seen]}', flush=True)
        finish(2)
    check('1 listed', any(t == 'Estimates from' for t, _, _ in seen) or find('Estimates from', 1), 'the list stands under "Estimates from"')
    check('1 listed', re.fullmatch(r'\d+ MB · .*tap to download', rows[args.model]) is not None, f'{args.model} states its size: {rows[args.model]!r}')
    large = {name: line for name, line in rows.items() if 'too large' in line}
    if large:
        check('1 listed', all(re.match(r'\d+ MB', line) for line in large.values()), f'a model above the limit is said so, with its size: {large}')
    else:
        print('not judged, 1 listed: the Hub lists no model above the limit today', flush=True)

    find('↓ ' + args.model, 2)
    tap(s, '↓ ' + args.model)
    progress = []
    offered_stop = False
    deadline = time.monotonic() + 120
    while time.monotonic() < deadline and len(progress) < 2:
        said = texts()
        offered_stop = offered_stop or 'Tap to stop' in said
        for text in said:
            now = megabytes_of(text)
            if now and (not progress or now[0] > progress[-1][0]):
                progress.append(now)
                shot(s, args.out, f'2-downloading-{len(progress)}')
        time.sleep(2)
    check('2 downloading', len(progress) == 2 and progress[0][1] == progress[1][1] and progress[1][0] <= progress[1][1],
          f'the line counts up toward the whole: {progress}')
    check('2 downloading', offered_stop, 'while it came, the line offered to stop')
    slow(s, False)

    ready = f'{args.model} · on this phone'
    deadline = time.monotonic() + args.wait
    while time.monotonic() < deadline and ready not in texts():
        time.sleep(5)
    seen = p.screen(s)
    shot(s, args.out, '3-on-this-phone')
    check('3 on this phone', ready in [label for label, _, _ in seen], f'{ready!r} stands in the list')
    for _ in range(6):
        if any(t == 'Estimate carbs' for t in texts()):
            break
        swipe(up=False)
    said = texts()
    shot(s, args.out, '3-can-estimate')
    check('3 on this phone', 'Estimate carbs' in said, 'the dialog now offers Estimate carbs, with no other screen visited')
    check('3 on this phone', 'for you only' in said, 'the note is marked as for the person only: a phone model does not read it')

    tap(s, 'Estimate carbs')
    deadline = time.monotonic() + 240
    line = ''
    while time.monotonic() < deadline and not line:
        line = next((t for t in texts() if 'made on this phone' in t or t.startswith('⚠')), '')
        time.sleep(3)
    shot(s, args.out, '4-estimated')
    carbs = amount(field(s, 'Carbohydrates')[0])
    check('4 estimated', 'made on this phone' in line, f'the line under the note: {line!r}')
    check('4 estimated', carbs is not None and carbs > 0, f'the carbohydrates show {carbs}')

    p.adb(s, 'shell', 'input', 'keyevent', '4')
    time.sleep(2)
    start()
    time.sleep(8)
    p.tap(s, 'Connect', exact=True)
    time.sleep(2)
    find('Food photos')
    tap(s, 'Food photos')
    find(ready)
    seen = p.screen(s)
    shot(s, args.out, '5-connect')
    check('5 connect', ready in [label for label, _, _ in seen], f'Connect → Food photos lists {ready!r}')
    find('From GlucoseDao', 3)
    others = model_rows(p.screen(s))
    shot(s, args.out, '5-connect-others')
    check('5 connect', others and args.model not in others, f'the others are still to download, the downloaded one is not among them: {list(others)}')

    place_photo(s, args.photo)
    start('--es', 'debugMealPhoto', 'debug-meal.jpg')
    p.wait_for(s, 'Save meal', timeout=60)
    time.sleep(2)
    said = texts()
    shot(s, args.out, '6-default')
    check('6 default', 'Estimate carbs' in said and 'for you only' in said, 'a new meal has Estimate carbs at once: with no key, the downloaded model is the default')
    finish(0)


if __name__ == '__main__':
    main()
