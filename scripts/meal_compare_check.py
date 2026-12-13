#!/usr/bin/env python3
"""Can a meal be shown to several food models, and their average used (RM28)? Checked on the emulator.

Installs the debug APK given (the installed app is removed first, with its data), chooses Demo data, places the
photo given in the app's private files and opens the meal dialog on it (the debug start `debugMealPhoto`).
Then, by taps only:

1. with one food model the dialog offers no comparison: the fast path has no new line;
2. with several (the debug start `debugFoodModels` writes them into the Model setting, as typing them with
   commas does) the dialog shows one link under Save meal;
3. a note is typed; the link opens a screen of its own that says, for each model, what goes where (the
   photo and the note), before anything is sent;
4. Ask: every model's answer stands with a number or with why it has none, all that answered are counted,
   and the average shown is the mean of the counted numbers;
5. one answer is unticked: the average is the mean of the rest;
6. Use average: back in the meal, the carbohydrates are that average and a line says which models made it;
7. Save meal, and the meal opened again through Correct: the same carbohydrates, the line, and the screen
   again with every answer as it was kept and the same average;
8. Ask again does not send at once: it first says what each model gets, and the answers can be kept instead.

A screenshot is kept at each step. Exit 0 when every check passed, 1 when one failed, 2 when fewer than two
models answered (no key in the build, or no network): the steps after it are then not judged.

    uv run scripts/meal_compare_check.py APK PHOTO [--models A,B,C] [--serial emulator-5554] [--out DIR] [--proxy HOST:PORT]

Emulator only: the check removes the app. The estimates are real ones, from the food service whose key the
debug build took from .env: the photo and the note typed here go to each model named. `answers` and `mean` are tested in
scripts/test_meal_compare_check.py.
"""
import argparse
import re
import sys
import time
from pathlib import Path

import run_paired as p
from default_model_check import proxy, require_emulator
from meal_amounts_check import amount, field, hide_keyboard, reopen, tap
from meal_dialog_check import NOTE, open_on_photo, order, place_photo, type_note
from model_import_check import shot

PKG = p.PHONE_PKG
MODELS = 'qwen/qwen4-35b-a3b,moonshotai/kimi-k3.1-pro,google/gemma-4-26b-a4b-it'


def grams(text):
    """The number of a label like "28.5 g" or "27 g\\nscaled"; None for anything else."""
    found = re.fullmatch(r'(\d+(?:\.\d)?) g(?:\nscaled)?', text.strip())
    return float(found.group(1)) if found else None


def answers(labels):
    """The comparison's rows from p.screen's list: [(model, grams or None, x, y)], top to bottom. A row is a
    label ending in "· online" or "· phone" with the value that stands at its height."""
    found = []
    for label, x, y in labels:
        if not label.endswith(('· online', '· phone')):
            continue
        beside = [text for text, _, other in labels if abs(other - y) < 40 and (grams(text) is not None or text == 'no answer')]
        found.append((label, grams(beside[0]) if beside else None, x, y))
    return sorted(found, key=lambda row: row[3])


def average(labels):
    """The average box: (its title, its grams or None). The title is the label starting "Average of" or "Only "."""
    for label, _, y in labels:
        if label.startswith(('Average of ', 'Only ', 'Tick at least')):
            beside = [grams(text) for text, _, other in labels if abs(other - y) < 40 and grams(text) is not None]
            return label, beside[0] if beside else None
    return None, None


def mean(values):
    """The mean as the app shows it, to a tenth."""
    return round(sum(values) / len(values) + 1e-9, 1) if values else None


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument('apk', type=Path)
    parser.add_argument('photo', type=Path)
    parser.add_argument('--models', default=MODELS, help='Online food models to compare, separated by commas')
    parser.add_argument('--serial', default=p.PHONE)
    parser.add_argument('--out', type=Path, default=Path('data/output/screenshots/meal-compare'))
    parser.add_argument('--proxy', help='HOST:PORT of a web proxy for the phone')
    parser.add_argument('--wait', type=int, default=300, help='Seconds to wait for the answers')
    args = parser.parse_args()
    s = args.serial
    require_emulator(s)
    args.out.mkdir(parents=True, exist_ok=True)
    failures = []
    count = len(args.models.split(','))

    def check(step, ok, said):
        print(f'{"ok  " if ok else "FAIL"} {step}: {said}', flush=True)
        if not ok:
            failures.append(f'{step}: {said}')

    def texts():
        return [label for label, _, _ in p.screen(s)]

    def finish(code):
        print('FAIL:\n' + '\n'.join(failures) if failures else 'PASS' if code == 0 else 'INCONCLUSIVE', flush=True)
        sys.exit(1 if failures else code)

    if args.proxy:
        proxy(s, args.proxy)
    p.adb(s, 'shell', 'settings', 'put', 'system', 'font_scale', '1.0')
    p.adb(s, 'uninstall', PKG, check=False)
    print(p.adb(s, 'install', '-r', '-d', str(args.apk), timeout=600).strip()[-10:], flush=True)
    p.adb(s, 'shell', 'am', 'start', '-W', '-S', '-n', f'{PKG}/.MainActivity', '--es', 'source', 'DEMO')
    time.sleep(20)
    place_photo(s, args.photo)
    open_on_photo(s)
    said = texts()
    shot(s, args.out, '1-one-model')
    check('1 one model', not any('Compare' in t or 'models' in t for t in said), 'with one food model the dialog has no line about comparing')
    if not any(t.startswith('read by ') for t in said):
        print('The build has no key for the food service: nothing can be compared.', flush=True)
        finish(2)
    p.adb(s, 'shell', 'input', 'keyevent', '4')

    place_photo(s, args.photo)
    p.adb(s, 'shell', 'am', 'start', '-W', '-S', '-n', f'{PKG}/.MainActivity', '--es', 'source', 'DEMO',
          '--es', 'debugMealPhoto', 'debug-meal.jpg', '--es', 'debugFoodModels', args.models)
    p.wait_for(s, 'Save meal', timeout=60)
    time.sleep(2)
    seen = p.screen(s)
    shot(s, args.out, '2-several')
    link = f'Compare {count} models'
    check('2 several', order(seen, 'Note', 'Estimate carbs', 'Carbohydrates', 'Save meal', link),
          f'Estimate carbs, Carbohydrates and Save meal stand as before, "{link}" under them')

    type_note(s, NOTE)
    hide_keyboard(s)
    tap(s, link)
    p.wait_for(s, f'Ask {count} models', timeout=20)
    said = texts()
    shot(s, args.out, '3-where')
    routes = [t for t in said if ' goes to ' in t or ' go to ' in t or t.endswith('Nothing is sent.')]
    check('3 where', len(routes) == count, f'each model has a line saying what goes where: {routes}')
    check('3 where', all('the photo and your note go to ' in t for t in routes if not t.endswith('Nothing is sent.')),
          'an online model\'s line names the note with the photo')
    check('3 where', any(t.startswith('Nothing is sent before you tap') for t in said), 'the screen says nothing is sent yet')

    tap(s, f'Ask {count} models')
    deadline = time.monotonic() + args.wait
    while time.monotonic() < deadline and 'Which estimates count?' not in texts():
        time.sleep(3)
    seen = p.screen(s)
    shot(s, args.out, '4-answers')
    found = answers(seen)
    print(f'answers: {[(name, value) for name, value, _, _ in found]}', flush=True)
    usable = [row for row in found if row[1] is not None]
    if len(usable) < 2:
        print(f'Fewer than two models answered: {[label for label, _, _ in seen]}', flush=True)
        finish(2)
    check('4 answers', len(found) == count, f'{len(found)} rows for {count} models')
    title, shown = average(seen)
    expected = mean([row[1] for row in usable])
    check('4 answers', title == f'Average of {len(usable)}' and shown is not None and abs(shown - expected) < 0.11,
          f'{title!r} shows {shown}; the mean of the answers is {expected}')

    _, _, x, y = usable[-1]
    p.adb(s, 'shell', 'input', 'tap', str(x), str(y))
    time.sleep(2)
    seen = p.screen(s)
    shot(s, args.out, '5-unticked')
    title, shown = average(seen)
    rest = [row[1] for row in usable[:-1]]
    expected = mean(rest)
    wanted = f'Average of {len(rest)}' if len(rest) > 1 else 'Only '
    check('5 unticked', title is not None and title.startswith(wanted) and shown is not None and abs(shown - expected) < 0.11,
          f'without {usable[-1][0]}: {title!r} shows {shown}; the mean of the rest is {expected}')

    tap(s, 'Use average' if len(rest) > 1 else 'Use this estimate')
    p.wait_for(s, 'Save meal', timeout=20)
    time.sleep(1)
    seen = p.screen(s)
    said = [label for label, _, _ in seen]
    shot(s, args.out, '6-used')
    carbs = amount(field(s, 'Carbohydrates')[0])
    check('6 used', carbs is not None and abs(carbs - expected) <= 0.5, f'the carbohydrates show {carbs}; the average was {expected}')
    line = next((t for t in said if t.startswith(('Average of ', 'Only ')) and ':' in t), '')
    check('6 used', 'Not counted: ' in line, f'the meal says which models made its number: {line!r}')
    check('6 used', order(seen, 'Carbohydrates', 'Save meal', 'Estimate again', f"See the {count} models' answers"),
          'Save meal is the main button, the link to the answers under it')

    tap(s, 'Save meal')
    time.sleep(3)
    check('7 saved', 'Save meal' not in texts(), 'the dialog closed')
    reopen(s)
    said = texts()
    shot(s, args.out, '7-reopened')
    again = amount(field(s, 'Carbohydrates')[0])
    check('7 saved', again is not None and abs(again - carbs) <= 0.5, f'the meal opened again shows {again}, it was saved with {carbs}')
    check('7 saved', line in texts(), 'the line about the average is shown again')
    tap(s, f"See the {count} models' answers")
    p.wait_for(s, 'Which estimates count?', timeout=20)
    seen = p.screen(s)
    shot(s, args.out, '8-kept')
    kept = answers(seen)
    check('7 saved', [(n, v) for n, v, _, _ in kept] == [(n, v) for n, v, _, _ in found], f'every answer was kept: {[(n, v) for n, v, _, _ in kept]}')
    title, shown = average(seen)
    check('7 saved', shown is not None and abs(shown - expected) < 0.11, f'the kept ticks give the same average: {title!r} {shown}')

    tap(s, 'Ask again')
    time.sleep(1)
    said = texts()
    shot(s, args.out, '9-ask-again')
    routes = [t for t in said if ' goes to ' in t or ' go to ' in t or t.endswith('Nothing is sent.')]
    check('8 ask again', len(routes) == count and f'Ask {count} models' in said,
          f'Ask again first says what each model gets, and waits for a second tap: {routes}')
    tap(s, 'Keep the answers as they are')
    p.wait_for(s, 'Which estimates count?', timeout=20)
    check('8 ask again', [(n, v) for n, v, _, _ in answers(p.screen(s))] == [(n, v) for n, v, _, _ in found], 'keeping them leaves every answer as it was')
    finish(0)


if __name__ == '__main__':
    main()
