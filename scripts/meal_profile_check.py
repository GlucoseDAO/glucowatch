#!/usr/bin/env python3
"""Is a meal written in two places counted once, and can a person part it in history (D41)? Checked on the emulator.

Installs the debug APK given (the installed app is removed first, with its data) and chooses Demo data, whose meals
stand in as a Nightscout site's, or, with --source nocturne, the public Nocturne record in .env (real entries).
Then, by taps only:

1. Connect > Meal profile: "Automated loop" is chosen, and the main log follows it to Nightscout / Nocturne;
2. step 2 names that main log and offers the other four places; GlucoPhone · Photo is ticked;
3. step 3 counts its own example with the rule chosen, 37 g and 70 g once as 70 g, and the profile is saved;
4. About > Files & storage > Meals as counted > Original entries lists the source's newest carbohydrate entry;
5. a meal of half that amount is logged on the phone four minutes before it, through the debug start `debugMeals`:
   Meals then shows one meal of the source's amount, said to be two entries close in time, a guess;
6. its details say what was counted and why, and "These were separate meals" parts it: two meals, both amounts;
7. the phone's meal says it was kept separate, and "Count them as one meal again" joins the two as before;
8. at 1.3 times the text size the three steps and the meal's details still show their buttons.

The counting itself is judged on the JVM (`MealCountingTest` in core); this run shows the screens and that they
use it. With --source nocturne the run stops after step 4 when the record holds no carbohydrate entry in the
days shown, and says so. A screenshot is kept at each step. Exit 0 when every check passed, 1 when one failed.

    uv run scripts/meal_profile_check.py APK [--serial emulator-5554] [--out DIR] [--source nocturne]

Emulator only: the check removes the app. `entry_rows` and `minutes_before` are tested in
scripts/test_meal_profile_check.py.
"""
import argparse
import re
import shlex
import sys
import time
from datetime import datetime, timedelta
from pathlib import Path

import run_paired as p
from default_model_check import require_emulator
from model_import_check import shot

PKG = p.PHONE_PKG
SITE = 'Nightscout / Nocturne'
PHOTO = 'GlucoPhone · Photo'


def entry_rows(labels):
    """The entries or meals a history list shows, newest first as on screen: [(clock, name, grams)]. A card's
    title ("12:34 · Pump · CareLink") is followed by its amount ("70 g") as the next label."""
    found = []
    for at, label in enumerate(labels[:-1]):
        title = re.fullmatch(r'(\d\d:\d\d) · (.+)', label)
        amount = re.fullmatch(r'(\d+) g', labels[at + 1])
        if title and amount:
            found.append((title.group(1), title.group(2), int(amount.group(1))))
    return found


def minutes_before(clock, now, earlier=4):
    """How many minutes before [now] the moment [earlier] minutes before the last [clock] ("HH:MM") was."""
    hour, minute = map(int, clock.split(':'))
    at = now.replace(hour=hour, minute=minute, second=0, microsecond=0)
    if at > now:
        at -= timedelta(days=1)
    return int((now - at).total_seconds() // 60) + earlier


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument('apk', type=Path)
    parser.add_argument('--serial', default=p.PHONE)
    parser.add_argument('--out', type=Path, default=Path('data/output/screenshots/meal-profile'))
    parser.add_argument('--source', choices=('demo', 'nocturne'), default='demo',
                        help='whose entries stand as the second place: demo data, or the public Nocturne record named '
                             'by NOCTURNE_URL in .env (the emulator must reach its site)')
    args = parser.parse_args()
    source = ['--es', 'source', 'DEMO']
    if args.source == 'nocturne':
        import phone_screenshots
        link = phone_screenshots.dotenv().get('NOCTURNE_URL', '')
        if not link:
            sys.exit('--source nocturne needs NOCTURNE_URL in .env')
        source = ['--es', 'source', 'NOCTURNE', '--es', 'nocturneUrl', link]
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
        a, b = (70, 35) if up else (35, 70)
        p.adb(s, 'shell', 'input', 'swipe', str(width // 2), str(height * a // 100), str(width // 2), str(height * b // 100), '400')
        time.sleep(1.2)

    def find(text, swipes=6):
        """The element whose label holds [text], scrolled to when it is below the screen's edge."""
        for _ in range(swipes + 1):
            for label, x, y in p.screen(s):
                if text.lower() in label.lower() and y < height * 92 // 100:
                    return label, x, y
            swipe()
        raise RuntimeError(f'{text!r} is not on the screen: {texts()}')

    def tap(text):
        label, x, y = find(text)
        p.adb(s, 'shell', 'input', 'tap', str(x), str(y))
        time.sleep(1.5)
        return label

    def page():
        """Every label of a page that may be longer than the screen, top to bottom, each once."""
        seen = []
        for _ in range(8):
            now = texts()
            fresh = [label for label in now if label not in seen]
            seen += fresh
            if not fresh:
                break
            swipe()
        for _ in range(8):
            swipe(up=False)
        return seen

    def start(*extra):
        p.adb(s, 'shell', 'am', 'start', '-W', '-S', '-n', f'{PKG}/.MainActivity', *source, *extra)

    def history(tab):
        start('--es', 'phoneDestination', 'ABOUT')
        time.sleep(5)
        tap('Files & storage')
        tap('Meals as counted')
        p.wait_for(s, 'Original entries', timeout=40)
        tap(tab)
        time.sleep(2)

    p.adb(s, 'shell', 'settings', 'put', 'system', 'font_scale', '1.0')
    p.adb(s, 'uninstall', PKG, check=False)
    print(p.adb(s, 'install', '-r', '-d', str(args.apk), timeout=600).strip()[-10:], flush=True)
    start()
    time.sleep(45 if args.source == 'nocturne' else 20)

    def profile(prefix):
        start('--es', 'phoneDestination', 'CONNECT')
        time.sleep(5)
        tap('Meal profile')
        p.wait_for(s, 'How do you use insulin?', timeout=20)
        shot(s, args.out, f'{prefix}1-insulin')
        tap('Automated loop')
        one = page()
        check(f'{prefix}1 insulin', any(label.startswith(SITE) for label in one) and 'Choose meal sources' in one,
              f'main log after "Automated loop": {[label for label in one if "▾" in label]}')
        shot(s, args.out, f'{prefix}1-loop')
        tap('Choose meal sources')
        p.wait_for(s, 'Meal sources', timeout=10)
        two = page()
        offered = [label.split('\n')[0] for label in two if '\n' in label]
        check(f'{prefix}2 sources', SITE in two and SITE not in offered and len(offered) == 4 and 'See how it works' in two,
              f'main log named, {len(offered)} other places offered: {offered}')
        if prefix == '':
            tap(PHOTO)
        shot(s, args.out, f'{prefix}2-sources')
        tap('See how it works')
        p.wait_for(s, 'Counting carbs', timeout=10)
        three = page()
        at = three.index('Counted once') if 'Counted once' in three else -1
        check(f'{prefix}3 counting', at >= 0 and three[at + 1] == '70 g' and '37 g' in three and 'Save profile' in three,
              f'example: {three[at - 4:at + 2] if at >= 0 else three}')
        shot(s, args.out, f'{prefix}3-counting')
        tap('Save profile')
        time.sleep(2)

    profile('')
    saved = p.adb(s, 'shell', 'run-as', PKG, 'cat', 'shared_prefs/meals.xml', check=False)
    check('3 saved', 'LOOP|NIGHTSCOUT|PHONE_MANUAL,PHONE_PHOTO|LARGER' in saved, f'stored profile: {re.findall(r">([^<]*)</string>", saved)}')

    history('Original entries')
    originals = entry_rows(texts())
    shot(s, args.out, '4-originals')
    newest = next((row for row in originals if row[1] == SITE), None)
    check('4 originals', newest is not None, f'entries shown: {originals[:5]}')
    if newest is None:
        print('The record holds no carbohydrate entry in the days shown: steps 5 to 7 need one.', flush=True)
    else:
        clock, _, grams = newest
        half = max(1, grams // 2)
        # The device's own clock and zone: the screen shows its entries in them.
        ago = minutes_before(clock, datetime.strptime(p.adb(s, 'shell', 'date', '+%Y-%m-%dT%H:%M:%S').strip(), '%Y-%m-%dT%H:%M:%S'))
        start('--es', 'debugMeals', shlex.quote(f'Half of it|{ago}|{half}'))
        time.sleep(6)
        history('Meals')
        meals = texts()
        shot(s, args.out, '5-meals')
        joined = next((label for label in meals if label.startswith('2 entries · close in time, a guess')), '')
        rows = entry_rows(meals)
        check('5 counted once', joined != '' and bool(rows) and rows[0][2] == grams,
              f'first meal {rows[:1]}, said: {joined!r}')
        tap('Why ')
        detail = page()
        shot(s, args.out, '6-details')
        check('6 details', f'{grams} g counted' in detail and '2 entries for one meal' in detail and 'Counted · Larger amount' in detail
              and any('within 15 minutes of each other. That is a guess' in label for label in detail) and 'These were separate meals' in detail,
              f'{[label for label in detail if "counted" in label.lower() or "guess" in label]}')
        tap('These were separate meals')
        time.sleep(2)
        parted = entry_rows(texts())
        kept = [label for label in texts() if 'kept separate by you' in label]
        shot(s, args.out, '6-parted')
        check('6 parted', sorted(row[2] for row in parted[:2]) == sorted([grams, half]) and len(kept) >= 2,
              f'first meals {parted[:2]}, kept separate: {len(kept)}')
        tap('kept separate by you')
        again = page()
        shot(s, args.out, '7-single')
        check('7 single', 'Count them as one meal again' in again and 'One entry' in again, f'{again[:8]}')
        tap('Count them as one meal again')
        time.sleep(2)
        back = entry_rows(texts())
        shot(s, args.out, '7-joined-again')
        check('7 joined again', bool(back) and back[0][2] == grams and any('close in time, a guess' in label for label in texts()), f'first meal {back[:1]}')
        tap('Why ')
        p.adb(s, 'shell', 'settings', 'put', 'system', 'font_scale', '1.3')
        time.sleep(5)   # the screen is rebuilt and reads its meals again; the open meal must still be open
        large = page()
        shot(s, args.out, '8-details-large')
        check('8 large details', 'These were separate meals' in large and 'Back to stored history' in large, f'{large[-4:]}')

    p.adb(s, 'shell', 'settings', 'put', 'system', 'font_scale', '1.3')
    time.sleep(3)
    profile('8-')
    p.adb(s, 'shell', 'settings', 'put', 'system', 'font_scale', '1.0')

    print('PASSED' if not failures else 'FAILED:\n' + '\n'.join(failures), flush=True)
    return 1 if failures else 0


if __name__ == '__main__':
    sys.exit(main())
