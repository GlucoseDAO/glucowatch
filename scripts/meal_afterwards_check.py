#!/usr/bin/env python3
"""Does a logged meal show afterwards what glucose did, the last meals of its name and a private comment (RM28)?
Checked on the emulator.

Installs the debug APK given (the installed app is removed first, with its data), chooses Demo data (or, with
--source nocturne, the public Nocturne record in .env: real glucose, so real rises) and logs
six meals in the past through the debug start `debugMeals`: four cakes (150, 420, 800 and 1100 minutes ago), a
pasta 600 minutes ago and an apple 10 minutes ago. Demo data holds a day of glucose, so each cake but the newest
has its whole rise behind it. Then, by taps only:

1. the chart names the newest cake by its short name and time ("Cake 13:05") with its carbohydrates, and the
   apple likewise: read from the file a debug build writes of what it drew, since a screen reader sees none of
   the chart's drawing;
2. a tap on the cake's name on the chart opens the meal: its label and carbohydrates, one line on its rise (how
   much, when the peak came, and that the apple, the next meal, ended the watch), and one line with the rises of
   the last three meals named Cake;
3. "How did it go?" takes a comment: Save comment appears only once something is typed, and says it was saved;
4. the meal opened again shows the comment;
5. Correct opens the meal dialog, where the comment stands nowhere (the note is what a model reads); Save meal
   there keeps the comment;
6. the apple, ten minutes old, says that its rise shows from 30 minutes on, and names no similar meals;
7. at twice the text size the cake's page, opened from the list of logged meals, still shows its lines and the
   comment, and Correct, Remove and Close can all be reached.
8. two more meals five minutes apart: their pictures stand side by side on the chart, and a tap on each opens
   its own page.

The numbers themselves are not judged here: `MealRiseTest` in core does that on the JVM. A screenshot is kept at
each step. Exit 0 when every check passed, 1 when one failed.

    uv run scripts/meal_afterwards_check.py APK [--serial emulator-5554] [--out DIR]

Emulator only: the check removes the app. `drawn_meals`, `rise_line` and `similar_line` are tested in
scripts/test_meal_afterwards_check.py.
"""
import argparse
import re
import shlex
import sys
import time
from pathlib import Path

import run_paired as p
from default_model_check import require_emulator
from meal_amounts_check import hide_keyboard, tap
from model_import_check import shot

PKG = p.PHONE_PKG
MEALS = 'Chocolate cake slice|150|28;Carrot cake|420|35;Pasta with pesto|600|60;Lemon cake with cream|800|30;Birthday cake|1100|40;Apple|10|15'
CLOSE_PAIR = 'Lentil soup|80|20;Rye bread|75|12'
COMMENT = 'less than usual'
AMOUNT = r'[+-]\d+(?:\.\d)?'
UNIT = r'(?:mg/dL|mmol/L)'
SPAN = r'(?:\d+ h \d+ min|\d+ h|\d+ min)'


def drawn_meals(text):
    """What the chart drew, from `debug-chart-meals.tsv`: ((view x, view y), [(x, y, time, name, carbs)]) with
    x and y on the screen. The first line is where the chart stands, each further one a meal within it."""
    lines = [line for line in text.replace('\r', '').split('\n') if line.strip()]
    if not lines or len(lines[0].split('\t')) != 2:
        return None, []
    left, top = map(int, lines[0].split('\t'))
    meals = []
    for line in lines[1:]:
        parts = line.split('\t')
        # A meal squeezed between two others has no name and no carbs drawn: the empty ends may be cut off.
        parts += [''] * (5 - len(parts)) if len(parts) in (3, 4) else []
        if len(parts) == 5:
            meals.append((left + int(parts[0]), top + int(parts[1]), int(parts[2]), parts[3], parts[4]))
    return (left, top), meals


def rise_line(text):
    """Which of the app's lines on a meal's rise this is: 'rose', 'so far', 'no rise', 'stopped', 'too early',
    'no readings'; None for any other text."""
    forms = {
        'rose': rf'Rose {AMOUNT} {UNIT}, peak {SPAN} after\. (?:Back to start after {SPAN}\.|The next meal came before it was back to start\.|Not back to start in the readings that followed\.)',
        'so far': rf'Up {AMOUNT} {UNIT} so far, peak {SPAN} after\.',
        'stopped': rf'Rose {AMOUNT} {UNIT}, peak {SPAN} after\. The readings stop {SPAN} after the meal\.',
        'no rise': rf'No rise (?:so far, {SPAN} after the meal|in the {SPAN} (?:after the meal|before the next meal)|in the {SPAN} after the meal; the readings stop there)\.',
        'too early': r'The rise after this meal shows here from 30 minutes after it\.',
        'no readings': r'No glucose reading.* its rise cannot be told\.',
    }
    return next((name for name, pattern in forms.items() if re.fullmatch(pattern, SOURCE.sub('', text.strip()))), None)


# A line that tells a rise ends with whose glucose it was read from: the meal log is one for every source.
SOURCE = re.compile(r' Glucose from ([^.]+)\.$')


def glucose_source(text):
    """The source a rise line names ("… Glucose from Demo data (made-up)."), or None when it names none."""
    found = SOURCE.search(text.strip())
    return found.group(1) if found else None


def similar_line(text):
    """(name, [rises]) from "Your last 3 meals named Cake: +55, +61, +49 mg/dL."; None for any other text."""
    found = re.fullmatch(rf'Your last (?:(\d+) meals|meal) named (\S+): ({AMOUNT}(?:, {AMOUNT})*) {UNIT}\.', text.strip())
    if not found:
        return None
    rises = [float(part) for part in found.group(3).split(', ')]
    return (found.group(2), rises) if len(rises) == int(found.group(1) or 1) else None


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument('apk', type=Path)
    parser.add_argument('--serial', default=p.PHONE)
    parser.add_argument('--out', type=Path, default=Path('data/output/screenshots/meal-afterwards'))
    parser.add_argument('--source', choices=('demo', 'nocturne'), default='demo',
                        help="whose glucose the rises are read from: demo data, or the public Nocturne record named by "
                             "NOCTURNE_URL in .env (real readings; the emulator must reach its site)")
    args = parser.parse_args()
    source = ['--es', 'source', 'DEMO']
    if args.source == 'nocturne':
        import phone_screenshots
        link = phone_screenshots.dotenv().get('NOCTURNE_URL', '')
        if not link:
            sys.exit('--source nocturne needs NOCTURNE_URL in .env')
        source = ['--es', 'source', 'NOCTURNE', '--es', 'nocturneUrl', link]
    started = []
    s = args.serial
    require_emulator(s)
    args.out.mkdir(parents=True, exist_ok=True)
    failures = []

    def check(step, ok, said):
        print(f'{"ok  " if ok else "FAIL"} {step}: {said}', flush=True)
        if not ok:
            failures.append(f'{step}: {said}')

    def texts():
        return [label for label, _, _ in p.screen(s)]

    def start(*extra):
        p.adb(s, 'shell', 'am', 'start', '-W', '-S', '-n', f'{PKG}/.MainActivity', *source, *extra)
        if args.source == 'nocturne' and not started:
            time.sleep(45)   # the first fetch of a day of real readings
        started.append(True)

    def chart():
        """The meals the chart drew; it is asked a few times, since the file is written on the first draw."""
        for _ in range(10):
            _, meals = drawn_meals(p.adb(s, 'shell', 'run-as', PKG, 'cat', 'files/debug-chart-meals.tsv', check=False))
            if meals:
                return meals
            time.sleep(2)
        return []

    def open_meal(name):
        """Taps the meal whose drawn name starts with [name] on the chart and waits for its page."""
        meal = next((m for m in chart() if m[3].startswith(name)), None)
        if meal is None:
            raise RuntimeError(f'The chart drew no meal named {name!r}: {chart()}')
        p.adb(s, 'shell', 'input', 'tap', str(meal[0]), str(meal[1]))
        p.wait_for(s, 'Meal, ', timeout=20)
        # The lines on the rise are read off the stored readings just after the page opens.
        deadline = time.monotonic() + 30
        while time.monotonic() < deadline and any(t.startswith('Reading the glucose') for t in texts()):
            time.sleep(1)
        return texts()

    def close():
        tap(s, 'Close')
        time.sleep(1.5)

    p.adb(s, 'shell', 'settings', 'put', 'system', 'font_scale', '1.0')
    p.adb(s, 'uninstall', PKG, check=False)
    print(p.adb(s, 'install', '-r', '-d', str(args.apk), timeout=600).strip()[-10:], flush=True)
    start()
    time.sleep(20)
    start('--es', 'debugMeals', shlex.quote(MEALS))
    time.sleep(10)

    meals = chart()
    shot(s, args.out, '1-chart')
    print(f'drawn: {meals}', flush=True)
    cake = next((m for m in meals if m[3].startswith('Cake ')), None)
    check('1 chart', cake is not None and re.fullmatch(r'Cake \d\d:\d\d', cake[3]) is not None and cake[4] == '28 g',
          f'the newest cake is drawn as its short name and time with its carbohydrates: {cake and cake[3:]}')
    # At the chart's right edge the apple's words stand left of its picture, where the cake's words end: it keeps
    # its name and gives up its time, or whatever else has room.
    apple = next((m for m in meals if m[3].startswith('Apple')), None)
    check('1 chart', apple is not None and apple[4] == '15 g', f'the apple is named too, as far as there is room: {apple and apple[3:]}')
    if cake is None:
        print('FAIL:\n' + '\n'.join(failures), flush=True)
        sys.exit(1)

    said = open_meal('Cake ')
    shot(s, args.out, '2-meal')
    check('2 meal', 'Chocolate cake slice · 28 g carbs' in said, f'the page names the meal and its carbohydrates: {said[:4]}')
    rise = next((t for t in said if rise_line(t)), '')
    # Demo glucose moves with the clock: on some runs the cake is back to its start before the apple, 2 h 20 min
    # after it, and the line then says so instead of naming the next meal. Both are the rule's words.
    check('2 meal', rise_line(rise) in ('rose', 'no rise') and ('next meal' in rise or 'Back to start' in rise),
          f'one line on its rise, to the next meal or back to its start: {rise!r}')
    named = glucose_source(rise)
    check('2 meal', named == 'Demo data (made-up)' if args.source == 'demo' else bool(named) and 'demo' not in named.lower(),
          f'the line names the glucose it was read from: {named!r}')
    similar = next((similar_line(t) for t in said if similar_line(t)), None)
    check('2 meal', similar is not None and similar[0] == 'Cake' and len(similar[1]) == 3, f'the last three meals named Cake, with their rises: {similar}')
    check('3 comment', 'How did it go?' in said and 'A comment for yourself. No model reads it.' in said, 'the comment is asked for, and said to be for the person only')
    check('3 comment', 'Save comment' not in said, 'no Save comment before anything is typed')

    tap(s, 'Your comment on this meal')
    p.adb(s, 'shell', 'input', 'text', COMMENT.replace(' ', '%s'))
    time.sleep(1.5)
    hide_keyboard(s)
    time.sleep(1.5)
    check('3 comment', 'Save comment' in texts(), 'Save comment appears once something is typed')
    shot(s, args.out, '3-typed')
    tap(s, 'Save comment')
    said = texts()
    shot(s, args.out, '3-saved')
    check('3 comment', 'Comment saved.' in said and 'Save comment' not in said, 'the page says the comment was saved, and the button is gone')
    close()

    said = open_meal('Cake ')
    shot(s, args.out, '4-again')
    check('4 again', COMMENT in said, f'the meal opened again shows the comment: {COMMENT!r}')

    tap(s, 'Correct')
    p.wait_for(s, 'Correct this meal', timeout=20)
    time.sleep(2)
    said = texts()
    shot(s, args.out, '5-correct')
    check('5 correct', not any(COMMENT in t for t in said), 'the meal dialog, whose note a model may read, shows the comment nowhere')
    hide_keyboard(s)
    tap(s, 'Save meal')
    time.sleep(3)
    log = p.adb(s, 'shell', 'run-as', PKG, 'cat', 'shared_prefs/food.xml', check=False)
    check('5 correct', COMMENT.replace(' ', '%20') in log, 'the log still holds the comment after the meal was corrected')
    said = open_meal('Cake ')
    check('5 correct', COMMENT in said, 'and the meal\'s page still shows it')
    close()

    said = open_meal('Apple')
    shot(s, args.out, '6-young')
    rise = next((t for t in said if rise_line(t)), '')
    check('6 young', rise_line(rise) == 'too early', f'a meal ten minutes old says when its rise will show: {rise!r}')
    check('6 young', not any(similar_line(t) for t in said), 'and names no similar meals: there are none')
    close()

    p.adb(s, 'shell', 'settings', 'put', 'system', 'font_scale', '2.0')
    time.sleep(2)
    start()
    time.sleep(10)
    try:
        # At this size the chart's foot may stand below the screen's edge: the list of logged meals opens the same page.
        width, height = map(int, re.findall(r'\d+', p.adb(s, 'shell', 'wm', 'size').splitlines()[-1])[-2:])
        for _ in range(8):
            if any('tap to edit' in t for t in texts()):
                break
            p.adb(s, 'shell', 'input', 'swipe', str(width // 2), str(height * 70 // 100), str(width // 2), str(height * 50 // 100), '400')
            time.sleep(1.5)
        tap(s, 'tap to edit')
        p.wait_for(s, 'Logged meals and insulin', timeout=20)
        tap(s, '28 g')
        p.wait_for(s, 'Meal, ', timeout=20)
        time.sleep(3)
        said = texts()
        shot(s, args.out, '7-large-text')
        check('7 large text', any(rise_line(t) for t in said) and any(similar_line(t) for t in said) and COMMENT in said,
              'at twice the text size the page shows the rise, the similar meals and the comment')
        for _ in range(4):
            if 'Correct' in texts():
                break
            p.adb(s, 'shell', 'input', 'swipe', str(width // 2), str(height * 60 // 100), str(width // 2), str(height * 40 // 100), '400')
            time.sleep(1.5)
        said = texts()
        shot(s, args.out, '7-large-text-foot')
        # A dialog's own button is dumped in capitals on some Android versions.
        foot = {t.lower() for t in said}
        check('7 large text', {'correct', 'remove', 'close'} <= foot, 'Correct, Remove and Close can all be reached at that size')
    finally:
        p.adb(s, 'shell', 'settings', 'put', 'system', 'font_scale', '1.0')

    # 8. Two meals five minutes apart: their pictures stand side by side, and each opens its own page.
    start('--es', 'debugMeals', shlex.quote(CLOSE_PAIR))
    time.sleep(10)
    pair = []
    for _ in range(10):
        drawn = sorted(chart(), key=lambda m: m[2])
        pair = next(([a, b] for a, b in zip(drawn, drawn[1:]) if b[2] - a[2] <= 6 * 60_000), [])
        if pair:
            break
        time.sleep(2)
    shot(s, args.out, '8-close-pair')
    check('8 close pair', len(pair) == 2, f'the chart drew two meals five minutes apart: {pair}')
    if pair:
        check('8 close pair', pair[1][0] - pair[0][0] >= 50, f'their pictures stand apart: x {pair[0][0]} and {pair[1][0]}')
        for meal, words in zip(pair, ('Lentil soup · 20 g carbs', 'Rye bread · 12 g carbs')):
            p.adb(s, 'shell', 'input', 'tap', str(meal[0]), str(meal[1]))
            p.wait_for(s, 'Meal, ', timeout=20)
            said = texts()
            check('8 close pair', words in said, f'a tap on it opens its own page ({words}): {said[:3]}')
            close()

    print('FAIL:\n' + '\n'.join(failures) if failures else 'PASS', flush=True)
    sys.exit(1 if failures else 0)


if __name__ == '__main__':
    main()
