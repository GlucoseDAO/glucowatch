#!/usr/bin/env python3
"""Does the meal dialog show its two states (RM28)? Checked on the emulator through the app's screens.

Installs the debug APK given (the installed app is removed first, with its data), chooses Demo data, places the
photo given in the app's private files and opens the meal dialog on it (the debug start `debugMealPhoto`, which
stands for the camera or the picker). Then, by taps and typed text only:

1. before the estimate: the photo, "+ photo", the note with who reads it, Estimate carbs above the
   carbohydrates and Save meal; weight, fat and protein are not on screen until their link is tapped;
2. a note is typed and Estimate carbs tapped: the question that names what is sent must name the note;
3. after the estimate: the carbohydrates stand above the note with a number, Save meal stands above Estimate
   again, and the model's name for the meal is on screen;
4. the note is changed: the estimate must be marked as from before the change, with its number kept;
5. the link is tapped: weight, fat and protein show;
6. Save meal: the meal is opened again through Correct and must show the same carbohydrates and the note;
7. at twice the text size with the keyboard open, Save meal and the link must be reachable by scrolling.

A screenshot is kept at each step. Exit 0 when every check passed, 1 when one failed, 2 when the estimate did
not come (no key in the build, or no network): the steps after it are then not judged.

    uv run scripts/meal_dialog_check.py APK PHOTO [--serial emulator-5554] [--out DIR] [--proxy HOST:PORT]

Emulator only: the check removes the app and changes the text size, so any other device is refused. The
estimate is a real one, from the food service whose key the debug build took from .env: the photo and the note
typed here go to that service, so the emulator must reach it: --proxy gives the phone a web proxy. `order` and `stale` are tested in scripts/test_meal_dialog_check.py.
"""
import argparse
import io
import shlex
import subprocess
import sys
import time
from pathlib import Path

import run_paired as p
from default_model_check import proxy, require_emulator
from meal_amounts_check import amount, dump, field, hide_keyboard, reopen, rows, tap
from model_import_check import shot

PKG = p.PHONE_PKG
NOTE = 'only half the slice'


def order(labels, *names):
    """Whether [names] stand on screen from top to bottom in this order. [labels] is p.screen's list; a name
    matches the first label that starts with it. A missing name is no order."""
    heights = []
    for name in names:
        found = [y for label, _, y in labels if label.startswith(name)]
        if not found:
            return False
        heights.append(min(found))
    return all(a < b for a, b in zip(heights, heights[1:]))


def stale(labels):
    """Whether the screen marks the estimate as made before a change: the range and the line under the note."""
    texts = [label for label, _, _ in labels]
    return 'from before' in texts and any(t.startswith('This estimate is from before you changed') for t in texts)


def place_photo(serial, path):
    """The photo as a JPEG of phone-camera shape in the app's private files, where the debug start looks for it."""
    from PIL import Image
    image = Image.open(path).convert('RGB')
    image.thumbnail((1600, 1600))
    data = io.BytesIO()
    image.save(data, 'JPEG', quality=88)
    command = f'run-as {PKG} sh -c ' + shlex.quote('umask 077; cat > files/debug-meal.jpg')
    subprocess.run([p.ADB, '-s', serial, 'shell', command], input=data.getvalue(), capture_output=True, check=True, timeout=60)


def open_on_photo(serial):
    p.adb(serial, 'shell', 'am', 'start', '-W', '-S', '-n', f'{PKG}/.MainActivity', '--es', 'source', 'DEMO',
          '--es', 'debugMealPhoto', 'debug-meal.jpg')
    p.wait_for(serial, 'Save meal', timeout=60)
    time.sleep(2)


def note_field(serial):
    """The note's field: the one field that stands on no number row."""
    import re
    numbers = {(x, y) for _, x, y in rows(dump(serial)).values()}
    for node in re.findall(r'<node [^>]*>', dump(serial)):
        attrs = dict(re.findall(r'([\w-]+)="([^"]*)"', node))
        if attrs.get('class') != 'android.widget.EditText':
            continue
        x1, y1, x2, y2 = map(int, re.findall(r'\d+', attrs['bounds']))
        if ((x1 + x2) // 2, (y1 + y2) // 2) not in numbers:
            return attrs.get('text', ''), (x1 + x2) // 2, (y1 + y2) // 2
    raise RuntimeError('No note field on screen')


def type_note(serial, words):
    _, x, y = note_field(serial)
    p.adb(serial, 'shell', 'input', 'tap', str(x), str(y))
    time.sleep(1)
    p.adb(serial, 'shell', 'input', 'keyevent', '123')
    p.adb(serial, 'shell', 'input', 'text', words.replace(' ', '%s'))
    time.sleep(1)


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument('apk', type=Path)
    parser.add_argument('photo', type=Path)
    parser.add_argument('--serial', default=p.PHONE)
    parser.add_argument('--out', type=Path, default=Path('data/output/screenshots/meal-dialog'))
    parser.add_argument('--proxy', help='HOST:PORT of a web proxy for the phone')
    parser.add_argument('--wait', type=int, default=240, help='Seconds to wait for the estimate')
    args = parser.parse_args()
    s = args.serial
    require_emulator(s)
    args.out.mkdir(parents=True, exist_ok=True)
    failures = []

    def check(step, ok, said):
        print(f'{"ok  " if ok else "FAIL"} {step}: {said}', flush=True)
        if not ok:
            failures.append(f'{step}: {said}')

    def labels():
        return p.screen(s)

    def texts():
        return [label for label, _, _ in labels()]

    def finish(code):
        print('FAIL:\n' + '\n'.join(failures) if failures else 'PASS' if code == 0 else 'INCONCLUSIVE', flush=True)
        sys.exit(1 if failures else code)

    if args.proxy:
        proxy(s, args.proxy)
    p.adb(s, 'shell', 'settings', 'put', 'system', 'font_scale', '1.0')
    p.adb(s, 'uninstall', PKG, check=False)
    print(p.adb(s, 'install', '-r', '-d', str(args.apk), timeout=600).strip()[-10:], flush=True)
    try:
        p.adb(s, 'shell', 'am', 'start', '-W', '-S', '-n', f'{PKG}/.MainActivity', '--es', 'source', 'DEMO')
        time.sleep(20)
        place_photo(s, args.photo)
        open_on_photo(s)
        seen = labels()
        said = [label for label, _, _ in seen]
        shot(s, args.out, '1-before')
        online = any(t.startswith('read by ') for t in said)
        check('1 before', 'Log a meal' in said and 'Estimate carbs' in said, 'the title and Estimate carbs are on screen')
        check('1 before', order(seen, 'Note', 'Estimate carbs', 'Carbohydrates', 'Save meal', 'Add weight, fat'),
              'Note, Estimate carbs, Carbohydrates, Save meal and the link stand in this order')
        check('1 before', online, 'the note says which online model reads it' if online else f'no "read by": {said}')
        check('1 before', '+ photo' in said, '"+ photo" is offered for the online model')
        check('1 before', 'Weight of the meal' not in said and 'Fat' not in said, 'weight and fat are not shown before their link is tapped')
        if not online:
            print('The build has no key for the food service: the estimate cannot be made.', flush=True)
            finish(2)

        type_note(s, NOTE)
        hide_keyboard(s)
        shot(s, args.out, '2-note')
        tap(s, 'Estimate carbs')
        asked = texts()
        shot(s, args.out, '3-asked')
        question = next((t for t in asked if t.startswith('Send ')), '')
        check('2 asked', 'and your note' in question, f'the question names the note: {question!r}')
        _, x, y = p.wait_for(s, 'Send', timeout=20, exact=True)   # the button, not the question that begins with the word
        p.adb(s, 'shell', 'input', 'tap', str(x), str(y))
        deadline = time.monotonic() + args.wait
        line = ''
        while time.monotonic() < deadline and not line:
            time.sleep(3)
            line = next((t for t in texts() if t.startswith(('⚠', 'The model saw'))), '')
        print(f'the dialog says: {line!r}', flush=True)
        if not line.startswith('⚠ Photo estimate'):
            shot(s, args.out, '4-no-estimate')
            print('No estimate came: the steps after it are not judged.', flush=True)
            finish(2)

        seen = labels()
        said = [label for label, _, _ in seen]
        shot(s, args.out, '4-after')
        carbs = amount(field(s, 'Carbohydrates')[0])
        check('3 after', carbs is not None and carbs > 0, f'the carbohydrates show a number: {carbs}')
        check('3 after', order(seen, 'Carbohydrates', 'Note', 'Save meal', 'Estimate again', 'Add weight, fat'),
              'Carbohydrates, Note, Save meal, Estimate again and the link stand in this order')
        check('3 after', 'Estimate carbs' not in said, 'Estimate carbs gave way to Estimate again')
        check('3 after', note_field(s)[0] == NOTE, f'the note is still the person\'s: {note_field(s)[0]!r}')

        type_note(s, ' no cream')
        hide_keyboard(s)
        seen = labels()
        shot(s, args.out, '5-stale')
        check('4 stale', stale(seen), 'the estimate is marked as from before the note changed')
        check('4 stale', amount(field(s, 'Carbohydrates')[0]) == carbs, 'the carbohydrates were kept')

        tap(s, 'Add weight, fat')
        hide_keyboard(s)
        found = rows(dump(s))
        shot(s, args.out, '6-more')
        check('5 more', all(name in found for name in ('Weight of the meal', 'Fat', 'Protein')), f'weight, fat and protein show: {sorted(found)}')

        tap(s, 'Save meal')
        time.sleep(3)
        shot(s, args.out, '7-saved')
        check('6 saved', 'Save meal' not in texts(), 'the dialog closed')
        reopen(s)
        shot(s, args.out, '8-reopened')
        again = amount(field(s, 'Carbohydrates')[0])
        # After an estimate the field shows whole grams (30 for 29.5) and the kept amount is saved (#40).
        check('6 saved', again is not None and abs(again - carbs) <= 0.5, f'the meal opened again shows {again}, the field showed {carbs} at Save')
        check('6 saved', note_field(s)[0] == NOTE + ' no cream', f'the note opened again: {note_field(s)[0]!r}')
        p.adb(s, 'shell', 'input', 'keyevent', '4')

        p.adb(s, 'shell', 'settings', 'put', 'system', 'font_scale', '2.0')
        place_photo(s, args.photo)
        open_on_photo(s)
        _, x, y = note_field(s)
        p.adb(s, 'shell', 'input', 'tap', str(x), str(y))
        time.sleep(2)
        shot(s, args.out, '9-large-keyboard')
        import re
        width, height = map(int, re.findall(r'\d+', p.adb(s, 'shell', 'wm', 'size').splitlines()[-1])[-2:])
        reached = set()
        for _ in range(8):
            up = 'mInputShown=true' in p.adb(s, 'shell', 'dumpsys', 'input_method', check=False)
            now = texts()
            if up:
                reached |= {name for name in ('Save meal', 'Add weight, fat') if any(t.startswith(name) for t in now)}
            if len(reached) == 2:
                break
            p.adb(s, 'shell', 'input', 'swipe', str(width // 2), str(height * 40 // 100), str(width // 2), str(height * 25 // 100), '400')
            time.sleep(1)
        shot(s, args.out, '10-large-scrolled')
        check('7 large text', len(reached) == 2, f'with the keyboard open at twice the text size, reached by scrolling: {sorted(reached)}')
    finally:
        p.adb(s, 'shell', 'settings', 'put', 'system', 'font_scale', '1.0', check=False)
    finish(0)


if __name__ == '__main__':
    main()
