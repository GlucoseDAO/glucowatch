#!/usr/bin/env python3
"""Does the meal dialog keep its amounts per gram (issue #40)? Checked on the emulator through the app's screens.

Installs the debug APK given (the installed app is removed first, with its data), chooses Demo data and opens
Log a meal without a picture. Then, by taps and typed digits only:

1. carbohydrates, fat and a weight are typed; the weight is halved: both typed amounts must halve;
2. the carbohydrates are typed again, as from a label, and the weight is changed again: they must scale again;
3. the folded "Per 100 g" rows are opened: they must show what the totals and the weight give;
4. carbohydrates per 100 g are typed: the total must follow; a total is typed: the value per 100 g must follow;
5. the meal is saved, and opened again through Correct: the saved numbers must be the ones shown before;
6. a value per 100 g with a decimal (10.8 for 100 g) is saved and corrected: a tenfold weight must give 108, not 110;
7. the weight is deleted one digit at a time and the meal saved: the amounts of the last whole weight must be kept;
8. an amount with more decimals than a field shows is saved twice, the second time without edits: it must not change;
9. a first weight after a value per 100 g is deleted before its field is left: the total it gave must go with it.

A screenshot is kept at each step, and one of the open dialog at 1.3 times the text size. Exit 0 when every
number on screen was the expected one, 1 otherwise.

    uv run scripts/meal_amounts_check.py APK [--serial emulator-5554] [--out DIR]

Emulator only: the check removes the app and changes the text size, so any other device is refused. No photo and
no food model take part: an estimate fills the same fields through the same class (core's MealAmounts, tested in
MealAmountsTest), so what this run shows is the typed path and the screen. `rows` and `amount` are tested in
scripts/test_meal_amounts_check.py.
"""
import argparse
import re
import sys
import time
from pathlib import Path

import run_paired as p
from default_model_check import require_emulator
from model_import_check import shot

PKG = p.PHONE_PKG
HINTS = ('optional', 'needed')
# "100 g" is held together by a no-break space on the screen; the rows are named here with a plain one.
NAMES = ('Carbohydrates', 'Fat', 'Protein', 'Weight of the meal',
         'Carbohydrates per 100 g', 'Fat per 100 g', 'Protein per 100 g')


def amount(text):
    """The number a field shows, with either decimal mark; None for an empty or unreadable field."""
    try:
        return float(text.strip().replace(',', '.'))
    except ValueError:
        return None


def matches(text, value):
    """Whether a field's text is [value] to the tenth a field shows; None asks for an empty field."""
    if value is None:
        return text.strip() == ''
    return amount(text) is not None and abs(amount(text) - value) < 0.051


def rows(xml):
    """The dialog's number fields from a uiautomator dump: {row name: (text, x, y)}. A field belongs to the name
    that stands on its line, so a row that is folded away or scrolled out is simply absent."""
    names, fields = {}, []
    for node in re.findall(r'<node [^>]*>', xml):
        attrs = dict(re.findall(r'([\w-]+)="([^"]*)"', node))
        found = re.findall(r'\d+', attrs.get('bounds', ''))
        if len(found) != 4:
            continue
        x1, y1, x2, y2 = map(int, found)
        if attrs.get('class') == 'android.widget.EditText':
            # An empty field is dumped with its hint as its text ("optional", "needed"): that is no number typed.
            text = attrs.get('text', '')
            fields.append(('' if text in HINTS or text == attrs.get('hint') else text, (x1 + x2) // 2, (y1 + y2) // 2, y1, y2))
        elif attrs.get('text', '').replace('\u00a0', ' ').replace('&#160;', ' ') in NAMES:
            names[attrs['text'].replace('\u00a0', ' ').replace('&#160;', ' ')] = (y1 + y2) // 2
    result = {}
    for name, line in names.items():
        on_line = [f for f in fields if f[3] <= line <= f[4]]
        if len(on_line) == 1:
            result[name] = on_line[0][:3]
    return result


def dump(serial):
    for _ in range(6):
        xml = p.adb(serial, 'exec-out', 'uiautomator', 'dump', '/dev/tty', check=False)
        if '<node' in xml:
            return xml
        time.sleep(1.5)
    raise RuntimeError('uiautomator gave no dump')


def hide_keyboard(serial):
    """Closes the keyboard when it is up. Back is sent only then: with no keyboard it would close the dialog."""
    if 'mInputShown=true' in p.adb(serial, 'shell', 'dumpsys', 'input_method', check=False):
        p.adb(serial, 'shell', 'input', 'keyevent', '4')
        time.sleep(1)


def field(serial, name, swipes=3):
    """The row [name], scrolled to when the keyboard or the dialog's height hides it."""
    width, height = map(int, re.findall(r'\d+', p.adb(serial, 'shell', 'wm', 'size').splitlines()[-1])[-2:])
    for attempt in range(swipes + 1):
        found = rows(dump(serial)).get(name)
        if found:
            return found
        hide_keyboard(serial)
        if attempt:
            p.adb(serial, 'shell', 'input', 'swipe', str(width // 2), str(height * 60 // 100), str(width // 2), str(height * 40 // 100), '400')
            time.sleep(1)
    raise RuntimeError(f'No row "{name}" on screen: {sorted(rows(dump(serial)))}')


def type_into(serial, name, digits):
    """Taps the row's field, deletes what it holds and types [digits] one key at a time, as a person does."""
    text, x, y = field(serial, name)
    p.adb(serial, 'shell', 'input', 'tap', str(x), str(y))
    time.sleep(1)
    p.adb(serial, 'shell', 'input', 'keyevent', '123')
    if text:
        p.adb(serial, 'shell', 'input', 'keyevent', *(['67'] * (len(text) + 1)))
    for digit in digits:
        p.adb(serial, 'shell', 'input', 'text', digit)
    time.sleep(1)
    hide_keyboard(serial)


def tap(serial, text, timeout=20):
    _, x, y = p.wait_for(serial, text, timeout=timeout)
    p.adb(serial, 'shell', 'input', 'tap', str(x), str(y))
    time.sleep(1.5)


def log_rows(serial):
    """The meals in Home's list, newest first, as (grams, x, y): the numbers under its title."""
    screen = p.screen(serial)
    title = next((y for label, _, y in screen if label == 'Meals and insulin'), None)
    return [] if title is None else [(label, x, y) for label, x, y in screen if y > title and re.fullmatch(r'[\d.,]+ g( · [\d.,]+ U)?', label)]


def reopen(serial):
    """The newest logged meal, opened for correction: its row in Home's list, the meal, Correct."""
    # The list of logged meals stands under the Log buttons, and may be below the screen's edge after a Save.
    width, height = map(int, re.findall(r'\d+', p.adb(serial, 'shell', 'wm', 'size').splitlines()[-1])[-2:])
    for _ in range(6):
        if log_rows(serial):
            break
        p.adb(serial, 'shell', 'input', 'swipe', str(width // 2), str(height * 70 // 100), str(width // 2), str(height * 50 // 100), '400')
        time.sleep(1.5)
    entries = log_rows(serial)
    if not entries:
        raise RuntimeError(f'No meal in the list: {[label for label, _, _ in p.screen(serial)]}')
    p.adb(serial, 'shell', 'input', 'tap', str(entries[0][1]), str(entries[0][2]))
    time.sleep(1.5)
    # Correct stands at the foot of the meal's page, which scrolls when the meal has a photo.
    for _ in range(4):
        if any(label == 'Correct' for label, _, _ in p.screen(serial)):
            break
        p.adb(serial, 'shell', 'input', 'swipe', str(width // 2), str(height * 60 // 100), str(width // 2), str(height * 40 // 100), '400')
        time.sleep(1.5)
    tap(serial, 'Correct')
    p.wait_for(serial, 'Weight of the meal', timeout=20)


def open_dialog(serial):
    p.adb(serial, 'shell', 'am', 'start', '-W', '-S', '-n', f'{PKG}/.MainActivity', '--es', 'source', 'DEMO')
    time.sleep(20)
    width, height = map(int, re.findall(r'\d+', p.adb(serial, 'shell', 'wm', 'size').splitlines()[-1])[-2:])
    for _ in range(8):
        if any(label.startswith('Log a meal') for label, _, _ in p.screen(serial)):
            break
        p.adb(serial, 'shell', 'input', 'swipe', str(width // 2), str(height * 75 // 100), str(width // 2), str(height * 45 // 100), '400')
        time.sleep(1)
    tap(serial, 'Log a meal')
    # With no key and no food model the app first says that a photo gets no estimate.
    if any('without estimates' in label.lower() for label, _, _ in p.screen(serial)):
        tap(serial, 'without estimates')
    tap(serial, 'Without a picture')
    # Weight, fat and protein stand behind one link (RM28).
    tap(serial, 'Add weight, fat')
    p.wait_for(serial, 'Weight of the meal', timeout=20)


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument('apk', type=Path)
    parser.add_argument('--serial', default=p.PHONE)
    parser.add_argument('--out', type=Path, default=Path('data/output/screenshots/meal-amounts'))
    args = parser.parse_args()
    s = args.serial
    require_emulator(s)
    args.out.mkdir(parents=True, exist_ok=True)
    failures = []

    def expect(step, wanted):
        """Compares the rows named in [wanted] with the screen, to the tenth a field shows."""
        hide_keyboard(s)
        for name, value in wanted.items():
            text = field(s, name)[0]
            ok = matches(text, value)
            said = 'an empty field' if value is None else f'{value:g}'
            print(f'{"ok  " if ok else "FAIL"} {step}: {name} shows {text!r}, expected {said}', flush=True)
            if not ok:
                failures.append(f'{step}: {name} shows {text!r}, expected {said}')
        shot(s, args.out, step)

    p.adb(s, 'shell', 'settings', 'put', 'system', 'font_scale', '1.0')
    p.adb(s, 'uninstall', PKG, check=False)
    print(p.adb(s, 'install', '-r', '-d', str(args.apk), timeout=600).strip()[-10:], flush=True)
    try:
        open_dialog(s)
        shot(s, args.out, '0-dialog')
        # The fat comes after the weight: a total typed before any weight is tied to it once the weight field is left.
        type_into(s, 'Carbohydrates', '220')
        type_into(s, 'Weight of the meal', '1000')
        type_into(s, 'Fat', '4')
        expect('1-typed', {'Carbohydrates': 220, 'Fat': 4, 'Weight of the meal': 1000})
        type_into(s, 'Weight of the meal', '500')
        expect('2-weight-halved', {'Carbohydrates': 110, 'Fat': 2})
        type_into(s, 'Carbohydrates', '55')
        type_into(s, 'Weight of the meal', '167')
        expect('3-typed-then-weight', {'Carbohydrates': 18, 'Fat': 0.7})
        tap(s, 'Per 100 g, from a label')
        expect('4-per-100-opened', {'Carbohydrates per 100 g': 11, 'Fat per 100 g': 0.4})
        type_into(s, 'Carbohydrates per 100 g', '12')
        expect('5-per-100-typed', {'Carbohydrates': 20, 'Fat': 0.7})
        type_into(s, 'Carbohydrates', '25')
        expect('6-total-typed', {'Carbohydrates per 100 g': 15, 'Carbohydrates': 25})
        type_into(s, 'Weight of the meal', '334')
        expect('7-weight-doubled', {'Carbohydrates': 50, 'Carbohydrates per 100 g': 15, 'Fat': 1.3})
        tap(s, 'Save meal')
        time.sleep(3)
        shot(s, args.out, '8-saved')
        # What was saved is read back from the meal itself, opened for correction.
        reopen(s)
        tap(s, 'Per 100 g, from a label')
        expect('8-saved-reopened', {'Carbohydrates': 50, 'Fat': 1.3, 'Weight of the meal': 334, 'Carbohydrates per 100 g': 15})
        # A label's decimal: 10.8 per 100 g shows as 11 g for 100 g and must be saved as 10.8.
        type_into(s, 'Weight of the meal', '100')
        type_into(s, 'Carbohydrates per 100 g', '10.8')
        expect('10-decimal-label', {'Carbohydrates': 11, 'Weight of the meal': 100})
        tap(s, 'Save meal')
        time.sleep(3)
        reopen(s)
        expect('11-decimal-reopened', {'Carbohydrates': 10.8, 'Weight of the meal': 100})
        type_into(s, 'Weight of the meal', '1000')
        expect('12-decimal-tenfold', {'Carbohydrates': 108})
        # The weight deleted one digit at a time ("100", "10", "1", ""): no total of a keystroke on the way is kept.
        # The field was not left since 100 g, so the amounts go back to those of 100 g: 10.8 g, shown as 11.
        type_into(s, 'Weight of the meal', '')
        type_into(s, 'Fat', '3')
        expect('13-weight-deleted', {'Carbohydrates': 11, 'Weight of the meal': None})
        tap(s, 'Save meal')
        time.sleep(3)
        reopen(s)
        expect('14-deleted-reopened', {'Carbohydrates': 10.8, 'Fat': 3, 'Weight of the meal': None})
        # A saved amount with more decimals than a field shows (25 g at 41.3 per 100 g is 10.325 g): a Save
        # without edits must keep it, so a weight of 1000 g gives 413 and not 412.
        type_into(s, 'Weight of the meal', '25')
        tap(s, 'Per 100 g, from a label')
        type_into(s, 'Carbohydrates per 100 g', '41.3')
        expect('15-fine-decimal', {'Carbohydrates': 10})
        tap(s, 'Save meal')
        time.sleep(3)
        reopen(s)
        tap(s, 'Save meal')
        time.sleep(3)
        reopen(s)
        type_into(s, 'Weight of the meal', '1000')
        expect('16-saved-twice-tenfold', {'Carbohydrates': 413})
        p.adb(s, 'shell', 'input', 'keyevent', '4')

        # A value per 100 g, then a first weight deleted one digit at a time without leaving its field: the
        # total that only the label and the weight gave must be gone, not that of the last keystroke (0.36).
        open_dialog(s)
        tap(s, 'Per 100 g, from a label')
        type_into(s, 'Carbohydrates per 100 g', '12')
        type_into(s, 'Weight of the meal', '300')
        expect('17-label-first-weight', {'Carbohydrates': 36})
        text, x, y = field(s, 'Weight of the meal')
        p.adb(s, 'shell', 'input', 'tap', str(x), str(y))
        p.adb(s, 'shell', 'input', 'keyevent', '123')
        p.adb(s, 'shell', 'input', 'keyevent', '67', '67', '67')
        expect('18-first-weight-deleted', {'Carbohydrates': None, 'Carbohydrates per 100 g': 12, 'Weight of the meal': None})
        p.adb(s, 'shell', 'input', 'keyevent', '4')

        p.adb(s, 'shell', 'settings', 'put', 'system', 'font_scale', '1.3')
        open_dialog(s)
        tap(s, 'Per 100 g, from a label')
        type_into(s, 'Weight of the meal', '250')
        type_into(s, 'Carbohydrates per 100 g', '10.8')
        expect('9-large-text', {'Carbohydrates': 27})
    finally:
        p.adb(s, 'shell', 'settings', 'put', 'system', 'font_scale', '1.0', check=False)
    print('PASS' if not failures else 'FAIL:\n' + '\n'.join(failures), flush=True)
    sys.exit(1 if failures else 0)


if __name__ == '__main__':
    main()
