#!/usr/bin/env python3
"""Do Home's chart and its list of meals and insulin move each other, both ways (D46; Livia, 2026-12-25: "if i
scroll the list the graph moves as well")? Checked on the emulator.

Installs the debug APK given (the installed app is removed first, with its data), chooses Demo data and logs six
meals in the past through the debug start `debugMeals`, the same as meal_afterwards_check.py. Then:

1. following now, the list shows the newest meal first and the chart has no "Now" button;
2. the list scrolled by hand to older meals moves the chart back: "Now" appears, and the chart draws an older meal
   it did not draw before (read from the file a debug build writes of what it drew);
3. the list scrolled back to its top brings the chart back to now: "Now" goes away;
4. the chart dragged back by hand still moves the list, as before: the list's top row changes.

A screenshot is kept at each step. Exit 0 when every check passed, 1 when one failed.

    uv run scripts/log_scroll_check.py APK [--serial emulator-5554] [--out DIR]

Emulator only: the check removes the app.
"""
import argparse
import shlex
import sys
import time
from pathlib import Path

import run_paired as p
from default_model_check import require_emulator
from meal_afterwards_check import MEALS, drawn_meals
from model_import_check import shot

PKG = p.PHONE_PKG
NAMES = ('Apple', 'Chocolate cake slice', 'Carrot cake', 'Pasta with pesto', 'Lemon cake with cream', 'Birthday cake')


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument('apk', type=Path)
    parser.add_argument('--serial', default=p.PHONE)
    parser.add_argument('--out', type=Path, default=Path('data/output/screenshots/log-scroll'))
    args = parser.parse_args()
    s = args.serial
    require_emulator(s)
    args.out.mkdir(parents=True, exist_ok=True)
    failures = []

    def check(step, ok, said):
        print(f'{"ok  " if ok else "FAIL"} {step}: {said}', flush=True)
        if not ok:
            failures.append(f'{step}: {said}')

    def start(*extra):
        p.adb(s, 'shell', 'am', 'start', '-W', '-S', '-n', f'{PKG}/.MainActivity', '--es', 'source', 'DEMO', *extra)

    def labels():
        return p.screen(s)

    def rows():
        """The meals the list shows, top to bottom, with their places."""
        found = [(label, x, y) for label, x, y in labels() if any(label.startswith(n) for n in NAMES)]
        return sorted(found, key=lambda r: r[2])

    def drawn():
        _, meals = drawn_meals(p.adb(s, 'shell', 'run-as', PKG, 'cat', 'files/debug-chart-meals.tsv', check=False))
        return {m[3].split(' ')[0] for m in meals}

    def now_shown():
        return any(label.startswith('Now ›') for label, _, _ in labels())

    def swipe(x1, y1, x2, y2, ms=900):
        p.adb(s, 'shell', 'input', 'swipe', str(x1), str(y1), str(x2), str(y2), str(ms))
        time.sleep(2.5)

    p.adb(s, 'shell', 'settings', 'put', 'system', 'font_scale', '1.0')
    p.adb(s, 'shell', 'svc', 'power', 'stayon', 'true')
    p.adb(s, 'uninstall', PKG, check=False)
    print(p.adb(s, 'install', '-r', '-d', str(args.apk), timeout=600).strip()[-10:], flush=True)
    start()
    time.sleep(20)
    start('--es', 'debugMeals', shlex.quote(MEALS))
    time.sleep(10)

    # Bring the list on the screen under the chart: the page scrolls on a drag outside the chart and the list.
    # A drag on the list scrolls the list, so the page is moved by small drags until the title shows, then by a drag
    # on the title itself, which belongs to the page, until the list stands under the chart's lower half.
    title = None
    for _ in range(8):
        title = next(((t, x, y) for t, x, y in labels() if t == 'Meals and insulin'), None)
        if title:
            break
        swipe(540, 1850, 540, 1450, 700)
    if title is None:
        print('FAIL: the list "Meals and insulin" never came on the screen', flush=True)
        sys.exit(1)
    if title[2] > 1300:
        swipe(title[1], title[2], title[1], 1300, 1200)
        title = p.wait_for(s, 'Meals and insulin', timeout=10)
    first = rows()
    shot(s, args.out, '1-live')
    check('1 live', bool(first) and first[0][0].startswith('Apple') and not now_shown(),
          f'the newest meal is on top and the chart follows now: {[r[0] for r in first]}, Now shown: {now_shown()}')
    if len(first) < 2:
        print('FAIL:\n' + '\n'.join(failures + ['the list showed fewer than two meals']), flush=True)
        sys.exit(1)
    before = drawn()

    # Scroll the list by hand to older meals: a drag upwards inside it, from its bottom row to above its top row.
    x = first[0][1]
    top_y, bottom_y = first[0][2], first[-1][2]
    swipe(x, bottom_y, x, top_y - (bottom_y - top_y) // 2, 1500)
    swipe(x, bottom_y, x, top_y - (bottom_y - top_y) // 2, 1500)
    moved = rows()
    after = drawn()
    shot(s, args.out, '2-list-scrolled')
    check('2 list moves the chart', now_shown() and bool(after - before),
          f'Now shown: {now_shown()}; the chart drew {sorted(before)} before and {sorted(after)} after; list: {[r[0] for r in moved]}')

    # Back to the list's top: the chart follows now again.
    for _ in range(3):
        swipe(x, top_y, x, bottom_y + (bottom_y - top_y), 600)
    shot(s, args.out, '3-list-top')
    check('3 list top is now', not now_shown(), f'Now shown: {now_shown()}; list: {[r[0] for r in rows()]}')

    # The chart dragged back by hand (sideways) moves the list, as it did before this change.
    # Where the chart stands, from the debug file it writes; a little below its top edge, and not off the screen.
    at, _ = drawn_meals(p.adb(s, 'shell', 'run-as', PKG, 'cat', 'files/debug-chart-meals.tsv', check=False))
    chart_y = max(250, (at[1] if at else title[2] - 700) + 200)
    top_before = (rows() or [('', 0, 0)])[0][0]
    swipe(200, chart_y, 950, chart_y, 700)
    swipe(200, chart_y, 950, chart_y, 700)
    top_after = (rows() or [('', 0, 0)])[0][0]
    shot(s, args.out, '4-chart-dragged')
    check('4 chart moves the list', now_shown() and top_after != top_before,
          f'Now shown: {now_shown()}; the list top was {top_before!r}, now {top_after!r}')

    if failures:
        print('FAIL:\n' + '\n'.join(failures), flush=True)
        sys.exit(1)
    print('all checks passed', flush=True)


if __name__ == '__main__':
    main()
