"""Walk the watch app's three pages on an emulated watch: bezel, swipe, every button, and the hard cases.

The app's first screen is three pages (glucose; Refresh, Alarms and Settings; version, graphs and forecasts),
moved by a swipe or by the bezel. This script checks that on one simulated watch (screenshots.py's list):

- the bezel moves one page per detent, down and back, and a swipe does the same;
- every button on pages 2 and 3 opens what it names (its screen is captured, then Back);
- the pages with the forecast on and off, with large text (font scale 1.3), and with a long source line (demo).

It writes PNGs, `pages.png` (the three pages side by side, per case), `bezel.gif` and `report.txt` into
data/output/watch-pages/<watch>/ (ignored by git). Real data comes the way screenshots.py takes it: the
nightscout-replay scenario from NIGHTSCOUT_URL in .env or the environment. Install a debug build first, or
let screenshots.py do it; this script installs the APKs already built in this checkout.

    uv run scripts/watch_pages_check.py                       # the 432 px Watch6 Classic 43 mm
    uv run scripts/watch_pages_check.py --watch watch6-classic-47
"""
import argparse
import hashlib
import re
import sys
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import screenshots as S  # noqa: E402

BUTTONS = {
    2: [('Refresh', None), ('Alarms', '.ui.AlarmsActivity'), ('Settings', '.ui.SettingsActivity')],
    3: [('Version and update', '.ui.WatchInfoActivity'), ('Check graphs', '.ui.HistoryActivity'),
        ('Prediction history', '.ui.PredictionHistoryActivity'), ('Check prediction', None)],
}
# The forms `input rotaryencoder scroll` takes differ between Android releases; the first that moves the page wins.
ROTARY_FORMS = [
    ['input', 'rotaryencoder', 'scroll', '--axis', 'SCROLL,{v}'],
    ['input', 'rotaryencoder', 'scroll', '0', '0', '{v}'],
]
report = []


def note(line):
    S.log(line)
    report.append(line)


def shot(path):
    S.screencap(path)
    return hashlib.md5(path.read_bytes()).hexdigest()


def resumed():
    out = S.adb('shell', 'dumpsys', 'activity', 'activities', check=False)
    match = re.search(r'(?:mResumedActivity|topResumedActivity)[^\n]*?(\S+/\S+)', out)
    return match.group(1) if match else '?'


class Rotary:
    form = None

    @classmethod
    def turn(cls, value, out, name):
        """One detent; value -1 goes to the next page (AXIS_SCROLL is the reverse of a list's way down)."""
        before = shot(out / f'_before.png')
        forms = [cls.form] if cls.form else ROTARY_FORMS
        for form in forms:
            S.adb('shell', *[part.format(v=value) for part in form], check=False)
            S.nap(1.2)
            after = shot(out / f'{name}.png')
            if after != before:
                cls.form = form
                return True
        return False


def tap(desc):
    xml = dump()
    match = re.search(r'content-desc="' + re.escape(desc) + r'"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml)
    if not match:
        return False
    x1, y1, x2, y2 = map(int, match.groups())
    S.adb('shell', 'input', 'tap', str((x1 + x2) // 2), str((y1 + y2) // 2))
    return True


def open_app():
    S.adb('shell', 'am', 'start', '-S', '-W', '-n', f'{S.PKG}/.ui.MainActivity')
    S.nap(6)


def dump():
    return S.adb('shell', 'uiautomator dump /sdcard/ui.xml >/dev/null && cat /sdcard/ui.xml', check=False)


def current_page():
    """The page the app says it shows ("Page 2 of 3" on the page dots), not any movement on screen."""
    match = re.search(r'content-desc="Page (\d+) of \d+"', dump())
    return int(match.group(1)) if match else 0


def turn_to(page, out, name, limit=5):
    """Bezel detents until the app reports [page]; returns how many it took, or 0 if it never got there."""
    for turns in range(1, limit + 1):
        now = current_page()
        if now == page:
            return turns - 1
        Rotary.turn(-1 if page > now else 1, out, name)
    return limit if current_page() == page else 0


def pages(case, out):
    """Each page by bezel, the last one turned to its end; back to page 1; a swipe; the bezel after Settings."""
    from PIL import Image
    open_app()
    files = [out / f'{case}-page1.png']
    shot(files[0])
    note(f'{case}: page 1 reported: {current_page() == 1}')
    for page in (2, 3):
        turns = turn_to(page, out, f'{case}-page{page}')
        shot(out / f'{case}-page{page}.png')
        files.append(out / f'{case}-page{page}.png')
        note(f'{case}: bezel to page {page}: ' + (f'{turns} detent(s)' if turns else 'NOT REACHED'))
    # The rest of the last page: turn until the picture stops changing.
    extra = 0
    while extra < 4 and Rotary.turn(-1, out, f'{case}-page3-end'):
        extra += 1
    if extra:
        files.append(out / f'{case}-page3-end.png')
    xml = dump()
    whole = re.search(r'content-desc="Check prediction"[^>]*?bounds="\[\d+,\d+\]\[\d+,(\d+)\]"', xml)
    note(f'{case}: end of page 3 after {extra} more detent(s); Check prediction bottom edge at '
         f'{whole.group(1) if whole else "?"} of {2 * S.MIDDLE} px')
    back = turn_to(1, out, f'{case}-back')
    note(f'{case}: bezel back to page 1: ' + (f'{back} detent(s)' if back else 'NOT REACHED'))
    m = S.MIDDLE
    S.adb('shell', 'input', 'swipe', str(m), str(m * 16 // 10), str(m), str(m * 6 // 10), '300')
    S.nap(1.5)
    note(f'{case}: one swipe up shows page {current_page()}')
    shot(out / f'{case}-swipe2.png')
    # The wheel after a round trip to Settings: the pager must take the bezel again.
    if tap('Settings'):
        S.nap(3)
        S.adb('shell', 'input', 'keyevent', 'KEYCODE_BACK')
        S.nap(2)
        before = current_page()
        Rotary.turn(-1, out, f'{case}-after-settings')
        note(f'{case}: bezel after Settings and Back: page {before} -> {current_page()}')
    else:
        note(f'{case}: Settings not found on the swiped page')
    S.side_by_side([S.round_frame(Image.open(f)) for f in files]).save(out / f'{case}-pages.png')
    return files


def gif(out):
    """The bezel turned through the pages and back, a frame mid-move and one at rest each time."""
    from PIL import Image
    open_app()
    frames, durations = [], []

    def grab(name, ms):
        path = out / f'gif-{len(frames):02d}.png'
        S.screencap(path)
        frames.append(S.round_frame(Image.open(path)).convert('RGBA'))
        durations.append(ms)

    grab('start', 1400)
    for value in (-1, -1, 1, 1):
        S.adb('shell', *[part.format(v=value) for part in Rotary.form], check=False)
        grab('moving', 120)
        S.nap(1.0)
        grab('rest', 1400)
    background = Image.new('RGBA', frames[0].size, (255, 255, 255, 255))
    flat = [Image.alpha_composite(background, f).convert('P', palette=Image.ADAPTIVE) for f in frames]
    flat[0].save(out / 'bezel.gif', save_all=True, append_images=flat[1:], duration=durations, loop=0, disposal=2)
    for path in out.glob('gif-*.png'):
        path.unlink()
    note(f'bezel.gif: {len(frames)} frames')


def buttons(out):
    """Every button on pages 2 and 3: tap, capture what it opened, Back."""
    for page, items in BUTTONS.items():
        for name, activity in items:
            open_app()
            if not turn_to(page, out, '_nav') and page != 1:
                note(f'page {page} not reached for "{name}"')
            if not tap(name):
                note(f'button "{name}" on page {page}: NOT FOUND')
                continue
            S.nap(0.6 if activity is None else 3)
            file = out / f'button-{name.lower().replace(" ", "-")}.png'
            S.screencap(file)
            top = resumed()
            ok = (activity is None and top.endswith('.ui.MainActivity')) or (activity is not None and top.endswith(activity))
            note(f'button "{name}" on page {page}: {top} {"ok" if ok else "UNEXPECTED"} ({file.name})')
            if activity is None:
                S.nap(4)
                S.screencap(out / f'button-{name.lower().replace(" ", "-")}-after.png')
            S.adb('shell', 'input', 'keyevent', 'KEYCODE_BACK')
            S.nap(1.5)


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument('--watch', choices=list(S.WATCHES), default=S.DEFAULT_WATCH)
    parser.add_argument('--out', default=str(S.ROOT / 'data' / 'output' / 'watch-pages'))
    parser.add_argument('--keep', action='store_true', help='leave the emulator running')
    args = parser.parse_args()
    env = S.dotenv()
    if not env.get('NIGHTSCOUT_URL'):
        sys.exit('NIGHTSCOUT_URL is not set (.env or the environment)')
    out = Path(args.out) / args.watch
    out.mkdir(parents=True, exist_ok=True)
    for old in out.glob('*.png'):
        old.unlink()
    import nightscout_replay
    nightscout_replay.serve(env['NIGHTSCOUT_URL'], S.REPLAY_PORT, env.get('NIGHTSCOUT_TOKEN', ''))
    S.use_watch(args.watch)
    note(f'{args.watch}: {S.WATCHES[args.watch]["label"]}')
    started = S.boot()
    try:
        S.prepare_device()
        S.build_and_install(False)
        S.adb('logcat', '-c', check=False)
        S.adb('shell', 'settings', 'put', 'system', 'font_scale', '1.0')
        replay = {'prediction': True, 'source': 'NIGHTSCOUT', 'nightscoutUrl': f'http://10.0.2.2:{S.REPLAY_PORT}',
                  'predictor': 'loop', 'nightscoutToken': '', 'nightscoutApi': 'v1'}
        S.configure(replay)
        pages('forecast-on', out)
        if Rotary.form is None:
            note('the bezel could not be simulated here: no rotary form moved the page')
        else:
            note(f'rotary form: adb shell {" ".join(Rotary.form)}')
            gif(out)
        buttons(out)
        S.configure({**replay, 'prediction': False})
        pages('forecast-off', out)
        S.configure(replay)
        S.adb('shell', 'settings', 'put', 'system', 'font_scale', '1.3')
        pages('large-text', out)
        S.adb('shell', 'settings', 'put', 'system', 'font_scale', '1.0')
        S.configure({'prediction': True, 'source': 'DEMO', 'predictor': 'linear'})
        pages('demo-long-source', out)
        fatal = S.adb('shell', 'logcat', '-d', check=False).count('FATAL EXCEPTION')
        note(f'crashes in the log: {fatal}')
    finally:
        (out / 'report.txt').write_text('\n'.join(report) + '\n')
        if started and not args.keep:
            S.adb('emu', 'kill', check=False)
            S.wait_until_closed(S.PORT)


if __name__ == '__main__':
    main()
