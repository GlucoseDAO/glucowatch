#!/usr/bin/env python3
"""Does a logged meal move the phone's glucose forecast? Checked on the emulator through the app's own screens.

Installs the APK given (a release or a debug build; the installed app is removed first, since the two are signed
differently), chooses Demo data, imports the first GlucoseDao forecast model named with --model, adds an on-phone
food model under Any model, and logs each photo as a meal (Log a meal, Choose an image, Estimate carbs, Save meal). For each
meal it reads the home screen's Forecast number under every model before Save, then under every model again after
Save (the first reading about --wait seconds after it), with a screenshot at each step. Nothing goes through debug
hooks, so a release APK runs the same path a person's taps do. Needs an emulator that reaches huggingface.co.

    uv run scripts/meal_forecast_check.py APK PHOTO [PHOTO ...] [--model "KronLSTM R.80" --model "CITRAS-FM W38.7"]
        [--food DINOv3 --food DINOv2] [--expect moves|stays|any] [--path fast|full|both] [--label NAME]
        [--wait 10] [--keep]

Two ways through the meal dialog (RM28), chosen with --path. `fast` is the quick way a person takes: Log a meal,
Choose an image, Estimate carbs, Save meal. `full` also opens the link under Save meal, types a weight and a note
before the estimate, and checks that both still stand in the dialog after it. `both` logs the photos by turns, the
first the fast way (one photo is logged twice). The taps that land on the app's own windows are counted for every
meal, from Log a meal to Save meal (the system's photo picker is not the app's, and the one-time question before a
photo goes to an online service is counted apart): a fast meal that took more than four, the count before RM28,
fails the run, whatever the forecast did (`path_verdict`).

APK may also be a release version (0.1.31): its phone APK is then downloaded from the GitHub release with gh.
The Hugging Face token comes from HUGGINGFACE_TOKEN in .env or the environment; it is typed into the masked token
field and never printed.

Shared devices: by default the script boots its own disposable AVD (--avd, meal_check_phone) and refuses an
emulator it did not start (--allow-existing overrides). Each photo is staged under a safe, run-unique name in this
run's own album (Pictures/meal-check-<run>/), alone; the picker's Albums tab opens exactly that album, which must
show one photo. Where the picker lists no albums (Android 16's limited view) the newest photo is taken. Either way
the meal dialog's picture is compared with the fixture (`likeness`); a pair whose photo is not shown to be the
fixture is inconclusive. Only those files and their media rows are deleted afterwards. A marker file outside the album is
pushed first and must still be there at the end. Nothing else on the device is removed.

A model switch counts only when the Model tab names the new model with no "Preparing … loading" line, and a reading
counts only when the Home forecast has settled: the app keeps the previous forecast on screen while a new one is
computed, so the number is read again every few seconds after a minimum wait until it stays the same.

Each meal and model gives a pair (before Save, after Save) judged by `pair_verdict`: moved, unchanged, or
inconclusive when a value is missing, a new demo reading came between the two, the estimate was not a real one,
the meal was not saved, or the expected model was not the one in use. `--expect` turns that into pass or fail.
The verdict functions are tested in scripts/test_meal_forecast_check.py (`uv run --with pytest pytest ...`).

What counts as evidence: only a debug build gives it. Started with exportDebugSnapshot, its MainActivity.showForecast
writes debug-phone-snapshot.json each time a forecast is shown, with the prediction's model id and the readings.
The claim is only that the forecast was observed to move after Save with the latest reading unchanged; not that
the model's inference used the meal. A pair is judged on those snapshot values: the snapshot must name the model, be written strictly after the switch
or the Save, show the same latest reading (time and value) before and after, and match the number on Home. Since
#39 Home shows the point at the horizon its note names ("in 30 min" by default, "in 10 h · end" for the last
point); before #39 it showed the last point, and the match follows the note either way. Then a changed forecast is
"moved" (a pass for --expect moves) and an unchanged one "unchanged" (a fail). The endpoint and the snapshot's
forecast at +30, +60 and +120 min after the latest reading are judged and reported separately. The snapshot's
treatments cannot show the meal: they are the source's, and meals logged on the phone reach only the model
(PhoneRepository.forecastTreatments); the meal is checked on Home's "N g logged" line instead. A release build
writes no snapshot, so all its pairs are observations, labelled inconclusive.

Output goes to a new folder, data/output/screenshots/meal-forecast/<label>-<time>/ (gitignored): NN-*.png,
summary.json (every reading with its model, forecast, latest glucose and its age) and overview.png. Exit 0 when
every pair passes, 1 when one fails or a meal was logged the wrong way (the fast way over four taps, the full
way losing the weight or the note), 2 when none failed but some were inconclusive.
"""
import argparse
import json
import os
import re
import subprocess
import sys
import tempfile
import time
import xml.etree.ElementTree as ET
from datetime import datetime
from pathlib import Path

REPO = 'GlucoseDAO/glucowatch'
# A debug build writes debug-phone-snapshot.json (the forecast with its model id) whenever a forecast is shown;
# a release build ignores the extra.
SNAPSHOT = ('--ez', 'exportDebugSnapshot', 'true')
RUN = f'{datetime.now():%Y%m%d%H%M%S}-{os.getpid()}'
ALBUM = f'meal-check-{RUN}'
FOLDER = f'/sdcard/Pictures/{ALBUM}'
PICKED = {'how': None}


# ---- the verdict: pure functions ----

def age_minutes(age):
    """'just now' is 0, '4m ago' is 4; anything else (missing, hours) is None."""
    if age == 'just now':
        return 0
    match = re.fullmatch(r'(\d+)m ago', age or '')
    return int(match.group(1)) if match else None


def logged_grams(summary):
    """The grams in the home screen's 'N g logged on this phone in the last 6 h' line; 0 for 'Nothing logged'; None if absent."""
    if summary is None:
        return None
    if summary.startswith('Nothing logged'):
        return 0.0
    match = re.match(r'([\d.,]+) g\b', summary)
    return float(match.group(1).replace(',', '.')) if match else None


def number(text):
    try:
        return float(str(text).replace(',', '.'))
    except (TypeError, ValueError):
        return None


def same_reading(before, after):
    """True when both readings show the same latest glucose reading: the app's snapshot gives its time, or else
    the screen's age (read time minus age) agrees within 1.5 min and the value is the same. False when a new one
    came; None when it cannot be told."""
    if before.get('latest_time') and after.get('latest_time'):
        return tuple(before['latest_time']) == tuple(after['latest_time'])
    a, b = age_minutes(before.get('age')), age_minutes(after.get('age'))
    if a is None or b is None or number(before.get('glucose')) is None or number(after.get('glucose')) is None:
        return None
    taken_before = before['epoch'] / 60 - a
    taken_after = after['epoch'] / 60 - b
    return abs(taken_after - taken_before) <= 1.5 and before['glucose'] == after['glucose']


FALLBACK = ('linear trend', 'loading', 'trend while')


def fallback(shown):
    """True when the home screen says its forecast is not the imported model's (a trend, a model still loading)."""
    return any(word in text.lower() for text in shown for word in FALLBACK)


def settled(values, times=3):
    """True when the last [times] forecast values read are numbers and all the same."""
    tail = [number(v) for v in values[-times:]]
    return len(tail) == times and None not in tail and len(set(tail)) == 1


def note_ready(note, label):
    """The Model tab's predictor note names the model asked for ("KronLSTM R.80 · Supports 600 min …"). Some models
    name only their family there ("CITRAS-FM · Supports 240 min"); the revision is then checked on the import status
    line (`status_names`). Another revision ("KronLSTM R.79"), a list entry ("KronLSTM R.80 · 10 h") or a loading
    line is not that."""
    if not note or 'loading' in note.lower() or ' · Supports ' not in note:
        return False
    return note.split(' · ')[0] in (label, label.split()[0])


def status_names(status, label):
    """The import status line ("Ready: GlucoseDao/…-CITRAS-FM-W38.7-120h…") names exactly this model and revision."""
    return bool(re.search(r'(?<![0-9A-Za-z.])' + re.escape(slug(label)) + r'(?![0-9A-Za-z]|\.[0-9])', status or ''))


def compact(text):
    return re.sub(r'[^a-z0-9]', '', (text or '').lower())


def snapshot_evidence(snapshot, written, since, model):
    """The app's own word (debug builds) that a forecast finished for [model] after [since]: the snapshot that
    MainActivity.showForecast writes when a forecast is shown, written after [since], whose prediction's model id
    names [model]. Returns (True, forecast mg/dL, latest reading time) or (False, reason, None)."""
    if not snapshot or written is None:
        return False, 'no snapshot from the app', None
    if written <= since:   # strictly after: a snapshot of the same second may predate the step
        return False, 'no forecast shown since the step', None
    prediction = snapshot.get('forecast') or ''
    if '|' not in prediction:
        return False, 'the snapshot has no forecast', None
    model_id, points = prediction.split('|', 1)
    # The snapshot names the model by its shown label (HuggingFaceModel.present: "KronLSTM R.80 · 10 h",
    # "CITRAS-FM W38.7"): the part before " · " must be the label exactly; a repository slug is accepted too.
    if model_id.split(' · ')[0].strip() != model and not status_names(model_id, model):
        return False, f'the snapshot forecast is from {model_id}', None
    last = points.split(';')[-1].split(':') if points else []
    readings = [r for r in (snapshot.get('readings') or '').split(';') if r]
    parsed = [r.split(',') for r in readings]
    # The latest reading as (time, mg/dL): the same pair before and after means no new reading came between.
    latest = max(((int(r[0]), number(r[1]) if len(r) > 1 else None) for r in parsed if r[0].isdigit()), default=None)
    if latest is None or latest[1] is None:
        return False, 'the snapshot has no latest reading', None
    value = number(last[1]) if len(last) > 1 else None
    if value is None:
        return False, 'the snapshot forecast has no value', None
    return True, value, latest


MGDL_PER_MMOL = 18.016   # core's GlucoseUnit.MGDL_PER_MMOL


def displayed(mgdl, unit):
    """What the app shows for [mgdl] (core's GlucoseUnit.format): mmol/L as Java's "%.1f" (half up on the
    double's exact value), mg/dL as roundToInt (half up)."""
    from decimal import ROUND_HALF_UP, Decimal
    if unit == 'mg/dL':
        return str(int(Decimal(mgdl).quantize(Decimal('1'), rounding=ROUND_HALF_UP)))
    return str(Decimal(mgdl / MGDL_PER_MMOL).quantize(Decimal('0.1'), rounding=ROUND_HALF_UP))


def horizons(snapshot, latest_time, minutes=(30, 60, 120)):
    """The snapshot's forecast (mg/dL) at +30, +60 and +120 min after the latest reading: the point nearest each
    time, within 3 min. Before #39 Home showed only the endpoint (up to +600 min), which hid the near-term effect."""
    prediction = (snapshot or {}).get('forecast') or ''
    if '|' not in prediction or latest_time is None:
        return {}
    points = []
    for item in prediction.split('|', 1)[1].split(';'):
        parts = item.split(':')
        if len(parts) > 1 and parts[0].isdigit() and number(parts[1]) is not None:
            points.append((int(parts[0]), number(parts[1])))
    found = {}
    for m in minutes:
        target = latest_time + m * 60_000
        best = min(points, key=lambda p: abs(p[0] - target), default=None)
        if best and abs(best[0] - target) <= 3 * 60_000:
            found[m] = best[1]
    return found


def note_minutes(note):
    """The horizon the Home number is labelled with (core's ForecastReadout, from #39): "in 30 min", "in 1 h",
    "in 1 h 30 min", "in 10 h · end". None for the end, or for a build before #39, whose note was the chart length
    ("600 min") and whose number was the forecast's last point."""
    note = (note or '').strip()
    if not note.startswith('in ') or note.endswith('end'):
        return None
    hours = re.search(r'(\d+) h', note)
    mins = re.search(r'(\d+) min', note)
    if not hours and not mins:
        return None
    return (int(hours.group(1)) * 60 if hours else 0) + (int(mins.group(1)) if mins else 0)


def shown_point(snapshot, latest_time, note):
    """The snapshot forecast (mg/dL) the Home number shows: the point nearest the labelled horizon, or the last point
    for the end and for builds before #39. None when the snapshot or the label gives no point."""
    prediction = (snapshot or {}).get('forecast') or ''
    if '|' not in prediction:
        return None
    points = []
    for item in prediction.split('|', 1)[1].split(';'):
        parts = item.split(':')
        if len(parts) > 1 and parts[0].isdigit() and number(parts[1]) is not None:
            points.append((int(parts[0]), number(parts[1])))
    if not points:
        return None
    points.sort()
    minutes = note_minutes(note)
    if minutes is None or latest_time is None:
        return points[-1][1]
    target = latest_time + minutes * 60_000
    if target >= points[-1][0]:
        return points[-1][1]
    return min(points, key=lambda p: abs(p[0] - target))[1]


def likeness(shown, fixture, grid=12):
    """How alike two pictures are, from -1 to 1: the fixture centre-cropped to the shown picture's shape, both made
    small and grey, and their brightness patterns correlated. A thumbnail of the same photo scores high."""
    from PIL import Image, ImageOps
    a = ImageOps.grayscale(shown.convert('RGB')).resize((grid, grid), Image.Resampling.BOX)
    b = ImageOps.grayscale(ImageOps.fit(fixture.convert('RGB'), shown.size)).resize((grid, grid), Image.Resampling.BOX)
    x, y = list(a.getdata()), list(b.getdata())
    mx, my = sum(x) / len(x), sum(y) / len(y)
    sx = sum((v - mx) ** 2 for v in x) ** 0.5
    sy = sum((v - my) ** 2 for v in y) ** 0.5
    if not sx or not sy:
        return 0.0
    return sum((u - mx) * (v - my) for u, v in zip(x, y)) / (sx * sy)


SAME_PHOTO = 0.8


def shown_matches(display, mgdl, unit='mmol/L'):
    """The Home number is exactly the snapshot's forecast in the unit set and the app's rounding."""
    if display is None or mgdl is None or unit not in ('mmol/L', 'mg/dL'):
        return False
    return display.strip() == displayed(mgdl, unit)


def staged_name(run, index, name):
    """A safe, unique file name for a fixture: the run id and its place, then the original stem's safe part."""
    stem = re.sub(r'[^A-Za-z0-9_-]+', '-', Path(name).stem).strip('-')[:40] or 'photo'
    return f'meal-{run}-{index:02d}-{stem}.jpg'


def album_entry(labels, album):
    """The picker's entry for exactly [album] (an album's tile reads its name, sometimes with a count after it)."""
    return next((label for label in labels if label == album or re.fullmatch(re.escape(album) + r'\W+\d+.*', label)), None)


FAST_TAPS = 4   # Log a meal, Choose an image, Estimate carbs, Save meal: the quick way before RM28, and its limit since
WEIGHT, NOTE = '137', 'sweet sauce'


def plan(photos, path):
    """Which photo is logged which way: every one the same way, or by turns for 'both', the fast way first. One
    photo is then logged twice, so a run with a single photo still covers both ways."""
    if path != 'both':
        return [(photo, path) for photo in photos]
    photos = list(photos) * 2 if len(photos) == 1 else list(photos)
    return [(photo, ('fast', 'full')[index % 2]) for index, photo in enumerate(photos)]


def field_for(label, fields, below=False):
    """The bounds of the field that belongs to a label, both as (left, top, right, bottom): the field on the
    label's row, or with [below] the nearest field that starts under the label's top. None when there is none."""
    middle = (label[1] + label[3]) / 2
    if below:
        under = [f for f in fields if f[1] >= label[1]]
        return min(under, key=lambda f: f[1]) if under else None
    return next((f for f in fields if f[1] <= middle <= f[3]), None)


def path_verdict(path, taps, full=None):
    """What is wrong with the way a meal was logged; an empty list when nothing is. The fast way may take no more
    taps in the app than it did before RM28. The full way must keep the weight and the note the person typed."""
    wrong = []
    if path == 'fast' and (taps is None or taps > FAST_TAPS):
        wrong.append(f'{taps} taps in the app for the fast way: more than the {FAST_TAPS} before RM28' if taps is not None
                     else 'the taps of the fast way were not counted')
    if path == 'full':
        full = full or {}
        if not full.get('weight_kept'):
            wrong.append(f'the weight typed was not in its field after the estimate ({full.get("weight")!r})')
        if not full.get('note_kept'):
            wrong.append(f'the note typed was not in its field after the estimate ({full.get("note")!r})')
    return wrong


def demo_meal_near(epoch, within=15):
    """Minutes from [epoch] (seconds) to the demo source's own meal when it is at most [within] away, else None.

    The demo has a 45 g meal every 210 minutes (DemoData: 157 minutes past a multiple of 210 since 1970). A meal
    logged that close to it is taken by the app as the same meal and left out of the forecast
    (LoggedTreatments.SAME_MS), so an unchanged forecast then says nothing about the logged meal."""
    minutes = (epoch / 60 - 157) % 210
    away = min(minutes, 210 - minutes)
    return round(away, 1) if away <= within else None


def pair_verdict(before, after, meal):
    """'moved', 'unchanged' or 'inconclusive', with the reasons for an inconclusive one.

    [before] and [after] are home-screen readings: forecast, glucose, age, epoch (seconds) and model_ok (the
    expected model was the one in use). [meal] says whether the estimate was real and the meal was saved."""
    reasons = []
    for name, reading in (('before', before), ('after', after)):
        if number(reading.get('forecast')) is None:
            reasons.append(f'no forecast {name} Save')
        if not reading.get('model_ok'):
            reasons.append(f'the expected model was not in use {name} Save')
        if not reading.get('signal'):
            reasons.append(f'no signal from the app that the forecast finished {name} Save'
                           + (f" ({reading['signal_note']})" if reading.get('signal_note') else ''))
        home_mgdl = reading.get('shown_mgdl', reading.get('snapshot_mgdl'))
        if reading.get('signal') and not shown_matches(reading.get('forecast'), home_mgdl, reading.get('unit')):
            reasons.append(f'the screen did not show the snapshot forecast {name} Save')
        if not reading.get('settled'):
            reasons.append(f'the forecast had not settled {name} Save')
        if reading.get('fallback'):
            reasons.append(f'the screen showed a fallback forecast {name} Save')
    stable = same_reading(before, after)
    if stable is None:
        reasons.append('the latest reading could not be told')
    elif not stable:
        reasons.append('a new reading came between')
    if not meal.get('estimated'):
        reasons.append('no real estimate (no carbohydrates from the model)')
    if not meal.get('saved'):
        reasons.append('the meal was not seen as saved')
    if not meal.get('photo_ok'):
        reasons.append('the photo in the meal dialog was not shown to be the staged one')
    if meal.get('demo_meal') is not None:
        reasons.append(f"the demo's own meal is {meal['demo_meal']} min away: the app counts the logged one as the same meal")
    if reasons:
        return 'inconclusive', reasons
    # The app's snapshot values decide, not the rounded screen: the endpoint and the near-term points alike.
    return ('moved' if any(changes(before, after).values()) else 'unchanged'), []


def changes(before, after):
    """Which parts of the forecast moved between two snapshot readings: 'end' (the endpoint Home shows) and each
    near-term point both have (+30, +60, +120 min)."""
    found = {'end': before.get('snapshot_mgdl') != after.get('snapshot_mgdl')}
    near_before, near_after = before.get('horizons_mgdl') or {}, after.get('horizons_mgdl') or {}
    for minutes in sorted(set(near_before) & set(near_after), key=int):
        found[f'+{minutes} min'] = near_before[minutes] != near_after[minutes]
    return found


def outcome(verdict, expect):
    """pass, fail or inconclusive for one pair, given what was expected (moves, stays or any)."""
    if verdict == 'inconclusive':
        return 'inconclusive'
    if expect == 'any':
        return 'pass'
    return 'pass' if (verdict == 'moved') == (expect == 'moves') else 'fail'


def exit_code(outcomes):
    if 'fail' in outcomes:
        return 1
    return 0 if outcomes and all(o == 'pass' for o in outcomes) else 2


# ---- driving the app ----

def log(text):
    print(f'[meal forecast] {text}', flush=True)


def token():
    from screenshots import dotenv
    value = os.environ.get('HUGGINGFACE_TOKEN') or dotenv().get('HUGGINGFACE_TOKEN', '')
    return value.strip().strip('"\'')


def nodes():
    """The window's nodes from a fresh dump. uiautomator refuses a dump while the screen still moves (a fling, a
    ticking progress line) and leaves the last file in place: an old file read then shows the page as it was."""
    said, began = '', time.time()
    # Up to about a minute: after a tap on a forecast choice the page moves for ten seconds and more (seen on
    # 0.1.32's debug build, where six tries were not enough).
    for attempt in range(24):
        phone.adb('shell', 'rm', '-f', '/sdcard/window.xml', check=False)
        said = phone.adb('shell', 'uiautomator', 'dump', '/sdcard/window.xml', check=False)
        if 'dumped to' in said:
            if attempt >= 6:
                log(f'the screen gave a dump only after {time.time() - began:.0f} s')
            return list(ET.fromstring(phone.adb('shell', 'cat', '/sdcard/window.xml')).iter('node'))
        time.sleep(1.5)
    raise RuntimeError('uiautomator gave no dump: ' + said.strip()[:200])


def bounds(node):
    return tuple(map(int, re.findall(r'\d+', node.attrib['bounds'])))


def texts():
    # Password fields are left out, so a token never reaches a log line.
    return [n.attrib['text'] for n in nodes() if n.attrib.get('text') and n.attrib.get('password') != 'true']


TAPS = {'on': False, 'app': 0, 'agreement': 0}


def tap_node(node, wait=1.5, count='app'):
    left, top, right, bottom = bounds(node)
    # A meal's taps are counted where they land on the app's own windows; the photo picker is the system's.
    if TAPS['on'] and node.attrib.get('package') == phone.PKG:
        TAPS[count] += 1
    phone.adb('shell', 'input', 'tap', str((left + right) // 2), str((top + bottom) // 2))
    time.sleep(wait)


def find(match, swipes=0, attr='text'):
    """The first node whose [attr] satisfies [match], scrolling the page down up to [swipes] times to find it."""
    for attempt in range(swipes + 1):
        for node in nodes():
            if node.attrib.get('password') != 'true' and match(node.attrib.get(attr, '')):
                return node
        if attempt < swipes:
            phone.adb('shell', 'input', 'swipe', '540', '1600', '540', '900', '600')
            time.sleep(1.5)
    return None


def tap(text, swipes=3, wait=1.5):
    node = find(lambda t: t.lower() == text.lower(), swipes)
    if node is None:
        raise RuntimeError(f'No "{text}" on screen: ' + ' | '.join(texts())[:400])
    tap_node(node, wait)


def wait_for(done, seconds, every=3, look=None):
    """Polls the screen's texts until [done]; [look] first brings the part to watch into view."""
    began, seen = time.time(), []
    while time.time() - began < seconds:
        try:
            if look:
                look()
            seen = texts()
        except RuntimeError:   # no dump while a progress line ticks: ask again
            seen = []
        if done(seen):
            return seen
        time.sleep(every)
    return seen


def scroll_top():
    for _ in range(4):
        phone.adb('shell', 'input', 'swipe', '540', '700', '540', '1900', '250')
    time.sleep(1.5)


def to_bottom():
    # The model's status sits under the list of models, below the fold.
    for _ in range(3):
        phone.adb('shell', 'input', 'swipe', '540', '1800', '540', '500', '600')
    time.sleep(1.5)


def tab(name):
    node = find(lambda d: d == name, attr='content-desc')
    if node is None:
        raise RuntimeError(f'No {name} tab')
    tap_node(node, 2)
    scroll_top()


def type_token():
    """Types the token into the visible password field from a variable, and closes the keyboard."""
    fields = [n for n in nodes() if n.attrib.get('password') == 'true']
    if not fields:
        raise RuntimeError('No token field on screen')
    secret = token()
    if not secret:
        raise RuntimeError('HUGGINGFACE_TOKEN is not set in .env or the environment')
    tap_node(fields[0], 1)
    # The token goes in on stdin, so it is in no command line on this machine; a timeout's message would carry
    # the command, so it is raised again without it.
    try:
        result = subprocess.run([phone.ADB, '-s', phone.SERIAL, 'shell', 'read -r t; input text "$t"'],
                                input=(secret + '\n').encode(), capture_output=True, timeout=60)
    except subprocess.TimeoutExpired:
        raise RuntimeError('Typing the token timed out') from None
    if result.returncode:
        raise RuntimeError('Typing the token failed') from None   # adb's message could echo the token: left out
    phone.adb('shell', 'input', 'keyevent', '111')   # Escape: close the keyboard
    time.sleep(1)


def home_fields(shown):
    """The Home texts beside their labels, each counted from the label itself: the Forecast number and its note
    (\"in 30 min\"), the latest glucose and its unit. A value's own text may repeat elsewhere on the screen (the
    glucose and the forecast can both read 120), so nothing is looked up by its value."""
    def after(label, step=1):
        if label not in shown:
            return None
        at = shown.index(label) + step
        return shown[at] if at < len(shown) else None
    # The note is the app's own words ("in 30 min", "in 10 h · end"). When the page's foot cuts it off, the next
    # text is the bottom bar's ("Home"): that is no note, and the caller scrolls to read it.
    note = after('Forecast', 2)
    return {'forecast': after('Forecast'), 'forecast_note': note if note_minutes(note) is not None or 'end' in (note or '') else None,
            'glucose': after('Refresh now'), 'unit': after('Refresh now', 2)}


def reading():
    """What the home screen shows: the Forecast number, the latest glucose and its age, the logged-meals line."""
    shown = texts()
    found = {**home_fields(shown),
             'age': next((t for t in shown if age_minutes(t) is not None), None), 'fallback': fallback(shown),
             'epoch': time.time()}
    # The line of meals logged on this phone sits below the fold, and on a long page (a temporary basal's bar, a
    # meal's picture under the chart, My view's lanes when it is Home) so does the note under the Forecast number.
    for _ in range(6):
        found['logged'] = next((t for t in shown if 'logged on this phone in the last' in t or t.startswith('Nothing logged')), None)
        below = home_fields(shown)
        if found['forecast_note'] is None and below['forecast_note'] is not None:
            found.update(forecast=below['forecast'], forecast_note=below['forecast_note'])
        if found['logged'] and found['forecast_note'] is not None:
            break
        phone.adb('shell', 'input', 'swipe', '540', '1700', '540', '900', '600')
        time.sleep(1.5)
        shown = texts()
    scroll_top()
    return found


def fresh_reading(seconds=330):
    """Waits for a new demo reading (one comes every 5 min), so a meal's readings fit inside one interval."""
    began = time.time()
    while time.time() - began < seconds:
        if age_minutes(reading()['age']) == 0:
            return True
        time.sleep(10)
    return False


def model_busy(seen):
    return any(t.startswith(('Checking the model', 'Downloading', 'Looking up')) or 'so far' in t for t in seen)


def model_status(seen):
    return next((t for t in seen if t.startswith(('Ready:', 'Imported from', 'Could not use this model'))), None)


def slug(label):
    return label.replace(' ', '-')


def use_forecast_model(label, first=False):
    """Model tab, Imported ONNX, GlucoseDao organization: imports [label] (the start of its shown name).
    Returns the status line, which names the repository in use."""
    tab('Model')
    tap('Imported ONNX', swipes=0)
    if find(lambda t: t == 'Refresh models', swipes=2) is None:
        tap('GlucoseDao organization', swipes=3)
    if first:
        type_token()
        tap('Refresh models', swipes=2)
        # With a token KronLSTM R.80 is imported on its own (the app's default); let that finish first.
        seen = wait_for(lambda s: (model_status(s) and not model_busy(s)) or any(t.startswith('No ONNX') for t in s),
                        900, every=5, look=to_bottom)
        status = model_status(seen) or ''
        log(f'after the token: {status}')
        if status_names(status, label):
            return status
    scroll_top()
    entry = find(lambda t: t.startswith(label), swipes=4)
    if entry is None:
        raise RuntimeError(f'No forecast model "{label}" in the list: ' + ' | '.join(texts())[:500])
    tap_node(entry, 3)
    seen = wait_for(lambda s: any(t.startswith('Download & import') for t in s) or any('Could not' in t for t in s), 120)
    files = [t for t in seen if t.startswith('Download & import')]
    if not files:
        raise RuntimeError(f'No ONNX file for {label}: ' + ' | '.join(seen)[:400])
    tap(files[0], swipes=2, wait=3)
    seen = wait_for(lambda s: model_status(s) and not model_busy(s), 1200, every=5, look=to_bottom)
    status = model_status(seen) or 'no status'
    log(f'{label}: {status}')
    if status.startswith('Could not'):
        raise RuntimeError(status)
    return status


def add_food_model(names):
    """Any model, Add a model, On this phone, GlucoseDao's list: the first food model naming one of [names]."""
    # A fresh start (-S): a running dashboard ignores a new destination.
    phone.adb('shell', 'am', 'start', '-S', '-W', '-n', f'{phone.PKG}/.MainActivity', '--es', 'phoneDestination', 'ANY_MODEL')
    time.sleep(3)
    tap('Add a model', swipes=4)
    tap('On this phone', swipes=2)
    tap("Choose one of GlucoseDao's models ▾", swipes=3, wait=2)

    # The list names repositories in lower case (food-photo-nutrition-dinov2-small · 88 MB).
    def offered(found):
        return next((t for n in names for t in found if n.lower() in t.lower() and 'food' in t.lower() and '·' in t), None)
    seen = wait_for(lambda s: offered(s) or any(t.startswith(('⚠', 'No model')) for t in s), 180)
    choice = offered(seen)
    if choice is None:
        raise RuntimeError('No food model offered: ' + ' | '.join(seen)[:400])
    log(f'food model: {choice}')
    tap(choice, swipes=0, wait=2)
    tap('Add this model', swipes=6, wait=3)
    tap('Download', swipes=3, wait=3)
    seen = wait_for(lambda s: 'Take a photo' in s or any(t.startswith('⚠') for t in s), 1200, every=5)
    if 'Take a photo' not in seen:
        raise RuntimeError('The food model was not installed: ' + ' | '.join(seen)[:400])
    # Back to the dashboard: Any model is a screen of its own, its bar scrolled to its own entry.
    phone.adb('shell', 'am', 'start', '-S', '-W', '-n', f'{phone.PKG}/.MainActivity', '--es', 'phoneDestination', 'HOME', *SNAPSHOT)
    time.sleep(4)
    return choice


def stage(photo, index):
    """The photo alone in this run's own album (the album is emptied of the previous meal's photo first)."""
    target = f'{FOLDER}/{staged_name(RUN, index, photo.name)}'
    phone.adb('shell', 'mkdir', '-p', FOLDER)
    phone.adb('push', str(photo), target)
    phone.adb('shell', 'touch', target)
    phone.adb('shell', 'am', 'broadcast', '-a', 'android.intent.action.MEDIA_SCANNER_SCAN_FILE', '-d', f'file://{target}')
    time.sleep(3)
    return target


def unstage(targets):
    """Removes only the files this run staged, and their media rows."""
    for target in targets:
        phone.adb('shell', 'rm', '-f', target, check=False)
        phone.adb('shell', 'content', 'delete', '--uri', 'content://media/external/images/media', '--where',
                  f"_data='{target.replace('/sdcard/', '/storage/emulated/0/')}'", check=False)
    phone.adb('shell', 'rmdir', FOLDER, check=False)


def dialog_photo(fixture):
    """The likeness of the meal dialog's photo to [fixture]: the dialog's largest picture, cut from a screenshot."""
    import io
    from PIL import Image
    pictures = [bounds(n) for n in nodes() if n.attrib.get('class') == 'android.widget.ImageView']
    pictures = [b for b in pictures if (b[2] - b[0]) > 100 and (b[3] - b[1]) > 100]
    if not pictures:
        return None
    left, top, right, bottom = max(pictures, key=lambda b: (b[2] - b[0]) * (b[3] - b[1]))
    screen = Image.open(io.BytesIO(phone.adb('exec-out', 'screencap', '-p', binary=True)))
    return likeness(screen.crop((left, top, right, bottom)), Image.open(fixture))


def keyboard_down():
    """Closes the keyboard when it is up. Back is sent only then: with no keyboard it would close the dialog."""
    if 'mInputShown=true' in phone.adb('shell', 'dumpsys', 'input_method', check=False):
        phone.adb('shell', 'input', 'keyevent', '4')
        time.sleep(1)


def in_dialog(match):
    """A node of the meal dialog by its text, looked for where the dialog stands, then further down, then back up."""
    for swipe in (None, ('1500', '1000'), ('1500', '1000'), ('1000', '1500'), ('1000', '1500'), ('1000', '1500'), ('1000', '1500')):
        if swipe:
            keyboard_down()
            phone.adb('shell', 'input', 'swipe', '540', swipe[0], '540', swipe[1], '500')
            time.sleep(1.5)
        node = find(match)
        if node is not None:
            return node
    raise RuntimeError('Not in the meal dialog: ' + ' | '.join(texts())[:400])


def dialog_field(name, below=False):
    """The field of the meal dialog's row [name] (with [below], the field under that label), as a node."""
    label = in_dialog(lambda t: t == name)
    fields = {bounds(n): n for n in nodes() if n.attrib.get('class') == 'android.widget.EditText'}
    found = field_for(bounds(label), list(fields), below)
    if found is None:
        raise RuntimeError(f'No field for "{name}": ' + ' | '.join(texts())[:400])
    return fields[found]


def type_in(name, words, below=False):
    tap_node(dialog_field(name, below), 1)
    phone.adb('shell', 'input', 'text', words.replace(' ', '%s'))
    time.sleep(1)
    keyboard_down()


def log_meal(fixture, path='fast'):
    """Home, Log a meal, Choose an image, this run's album, its one photo, Estimate carbs; the full way opens the
    link and types a weight and a note before the estimate. Returns the estimate line, the carbs, how alike the
    dialog's photo is to the fixture (None when no photo was found there), and what the full way saw (else None).
    The taps on the app are counted from here on: the caller taps Save meal and stops the count."""
    tab('Home')
    TAPS.update(on=True, app=0, agreement=0)
    # Home's row says Food since 0.1.37; an older build had a row that said Log a meal: photo or image. One pass
    # down the page for either, so the older row is not scrolled past while looking for the newer one.
    row = find(lambda t: t in ('Food', 'Log a meal: photo or image'), 4)
    if row is None:
        raise RuntimeError('No Food or Log a meal on Home: ' + ' | '.join(texts())[:400])
    tap_node(row, 2)
    tap('Choose an image', swipes=0, wait=4)
    tap('Albums', swipes=0, wait=2)
    entry = None
    for _ in range(6):
        labels = [n.attrib.get('text') or n.attrib.get('content-desc', '') for n in nodes()]
        entry = album_entry(labels, ALBUM)
        if entry or 'No albums' in labels:
            break
        phone.adb('shell', 'input', 'swipe', '540', '1600', '540', '900', '600')
        time.sleep(1.5)
    if entry:
        tap_node(find(lambda t: t == entry) or find(lambda d: d == entry, attr='content-desc'), 3)
        tiles = [n for n in nodes() if n.attrib.get('content-desc', '').startswith('Photo')]
        if len(tiles) != 1:
            raise RuntimeError(f'The album {ALBUM} shows {len(tiles)} photos, not the one staged')
        PICKED['how'] = f'the only photo in album {ALBUM}'
    else:
        # Some pickers (Android 16's "only the photos you select" view) list no albums: the newest photo, which the
        # staged one is (stamped at staging), is the first tile. Recorded, since it is not checked by name.
        log(f'the picker lists no albums: taking the newest photo, the one staged ({ALBUM})')
        tap('Photos', swipes=0, wait=2)
        tiles = [n for n in nodes() if n.attrib.get('content-desc', '').startswith('Photo')]
        PICKED['how'] = 'the newest photo (the picker listed no albums)'
    if not tiles:
        raise RuntimeError('The picker shows no photo: ' + ' | '.join(texts())[:300])
    tile = tiles[0]
    if tile is None:
        raise RuntimeError('The picker shows no photo: ' + ' | '.join(texts())[:300])
    tap_node(tile, 4)
    alike = dialog_photo(fixture)
    full = None
    if path == 'full':
        tap_node(in_dialog(lambda t: t.startswith('Add weight, fat')), 2)
        type_in('Weight of the meal', WEIGHT)
        type_in('Note', NOTE, below=True)
        # Under the note the dialog says who reads it: an online model by its name, or nobody but the person.
        full = {'reader': next((t for t in texts() if t.startswith('read by ') or t == 'for you only'), None)}
        tap_node(in_dialog(lambda t: t == 'Estimate carbs'), 2)
    else:
        tap('Estimate carbs', swipes=0, wait=2)
    # An online service is asked about once, before the first photo goes to it: that answer is not a tap of the meal.
    send = find(lambda t: t == 'Send')
    if send is not None:
        tap_node(send, 2, count='agreement')
    seen = wait_for(lambda s: any(t.startswith(('⚠', 'The model saw')) for t in s), 240)
    line = next((t for t in seen if t.startswith(('⚠', 'The model saw'))), 'no estimate line')
    if full is not None:
        full['weight'] = dialog_field('Weight of the meal').attrib.get('text', '')
        full['note'] = dialog_field('Note', below=True).attrib.get('text', '')
        full['weight_kept'], full['note_kept'] = number(full['weight']) == number(WEIGHT), full['note'] == NOTE
        full['scaled'] = next((t for t in texts() if 'Scaled to your' in t), None)
        in_dialog(lambda t: t == 'Save meal')
    # The carbohydrates field is the dialog's first field after an estimate (RM28): the note comes under it.
    fields = sorted((bounds(n)[1], n.attrib.get('text', '')) for n in nodes() if n.attrib.get('class') == 'android.widget.EditText')
    carbs = number(fields[0][1]) if fields else None
    return line, carbs, alike, full


def overview(out, steps, title):
    from PIL import Image, ImageDraw, ImageFont
    width, gap, head = 300, 18, 120
    height = round(2340 * width / 1080)
    canvas = Image.new('RGB', (gap + len(steps) * (width + gap), height + head + gap), (0, 0, 0))
    draw = ImageDraw.Draw(canvas)
    try:
        font = ImageFont.truetype('DejaVuSans.ttf', 17)
        big = ImageFont.truetype('DejaVuSans-Bold.ttf', 22)
    except OSError:
        font = big = ImageFont.load_default()
    draw.text((gap, 6), title, font=big, fill=(255, 255, 255))
    for i, step in enumerate(steps):
        x = gap + i * (width + gap)
        lines = [step['step'], step['model'] or '',
                 f"forecast {step['forecast']} · now {step['glucose']}, {step['age']}" if 'forecast' in step else step.get('note', '')]
        for k, line in enumerate(lines):
            draw.text((x, 40 + k * 24), line[:34], font=font, fill=(230, 237, 240) if k < 2 else (154, 163, 168))
        canvas.paste(Image.open(out / step['file']).convert('RGB').resize((width, height), Image.Resampling.LANCZOS), (x, head))
    canvas.save(out / 'overview.png', optimize=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__.split('\n')[0])
    parser.add_argument('apk', help='An APK file, or a release version such as 0.1.31')
    parser.add_argument('photos', type=Path, nargs='+')
    parser.add_argument('--model', action='append', help='Forecast models by their label in the GlucoseDao list')
    parser.add_argument('--food', action='append', help='Food models by a part of their name; the first offered is used')
    parser.add_argument('--expect', choices=('moves', 'stays', 'any'), default='any')
    parser.add_argument('--path', choices=('fast', 'full', 'both'), default='fast',
                        help='The way through the meal dialog: the four taps, the link with a weight and a note, or by turns')
    parser.add_argument('--label', help='Output folder name before the time; the version or the APK name by default')
    parser.add_argument('--wait', type=float, default=10, help='Seconds between Save and the first reading after it')
    parser.add_argument('--keep', action='store_true', help='Leave the emulator running at the end')
    parser.add_argument('--avd', default='meal_check_phone', help='A disposable AVD of its own, created when missing')
    parser.add_argument('--allow-existing', action='store_true',
                        help='Drive an emulator that is already running on the port (its app is removed!)')
    args = parser.parse_args()
    models = args.model or ['KronLSTM R.80', 'CITRAS-FM W38.7']
    foods = args.food or ['DINOv3', 'DINOv2']
    for photo in args.photos:
        if not photo.is_file():
            sys.exit(f'No photo at {photo}')
    apk = Path(args.apk)
    if not apk.is_file():
        folder = Path(tempfile.mkdtemp(prefix='meal-forecast-'))
        subprocess.run(['gh', 'release', 'download', f'v{args.apk}', '-R', REPO, '-p', f'glucowatch-phone-{args.apk}.apk', '-D', str(folder)], check=True)
        apk = folder / f'glucowatch-phone-{args.apk}.apk'
    label = re.sub(r'[^A-Za-z0-9._-]+', '-', args.label or (args.apk if not Path(args.apk).is_file() else apk.stem))
    out = phone.ROOT / 'data/output/screenshots/meal-forecast' / f'{label}-{datetime.now():%Y%m%d-%H%M%S}'
    out.mkdir(parents=True)   # a new folder: nothing of an earlier run is touched

    steps, pairs, staged, ways = [], [], [], []
    current = {'model': None, 'status': '', 'note_ok': False, 'since': 0}
    statuses = {}
    marker = f'/sdcard/Pictures/meal-check-marker-{os.getpid()}-{int(time.time())}.txt'
    kept = False

    def record(step, home=True, note=''):
        shown = {}
        if home:
            tab('Home')
            # The previous forecast stays on screen while the new one is computed: wait, then read until it holds.
            time.sleep(6)
            values, began = [], time.time()
            while time.time() - began < 75:
                values.append(reading()['forecast'])
                if settled(values):
                    break
                time.sleep(3)
            shown = reading()
            values.append(shown['forecast'])
            shown['settled'] = settled(values) and current['note_ok']
            shown['reads'] = values
            # A debug build writes a snapshot each time a forecast is shown; wait for one after the last step.
            ok, detail, latest = False, 'release build: no snapshot', None
            deadline = time.time() + 90
            near, taken = {}, (None, None)
            while debug and time.time() < deadline:
                taken = snapshot()
                ok, detail, latest = snapshot_evidence(*taken, current['since'], current['model'])
                if ok:
                    near = horizons(taken[0], latest[0])
                    break
                time.sleep(3)
            if ok:
                # Home again, after the signal: the number shown now must be the snapshot's, at the horizon its
                # note names (+30 min by default since #39; the last point before it).
                shown.update({k: v for k, v in reading().items()
                              if k in ('forecast', 'forecast_note', 'glucose', 'unit', 'age', 'fallback', 'epoch')})
            shown.update({'signal': ok, 'signal_note': '' if ok else detail, 'snapshot_mgdl': detail if ok else None,
                          'shown_mgdl': shown_point(taken[0], latest[0], shown.get('forecast_note')) if ok else None,
                          'latest_time': latest, 'horizons_mgdl': near})
            # The import status names the model; the home screen must not show a fallback forecast either.
            shown['model_ok'] = status_names(current['status'], current['model']) and not shown['fallback']
        name = f'{len(steps) + 1:02d}-{re.sub(r"[^a-z0-9]+", "-", step.lower()).strip("-")}.png'
        (out / name).write_bytes(phone.adb('exec-out', 'screencap', '-p', binary=True))
        steps.append({'step': step, 'model': current['model'], **shown, 'note': note,
                      'time': datetime.now().astimezone().isoformat(timespec='seconds'), 'file': name})
        log(f'{name}: {current["model"]}: ' + ', '.join(f'{k} {v}' for k, v in shown.items() if k != 'epoch') + note)
        return steps[-1]

    def snapshot():
        """The debug snapshot and the device time it was written (seconds), or (None, None)."""
        run_as = ['shell', 'run-as', phone.PKG]
        written = phone.adb(*run_as, 'stat', '-c', '%Y', 'files/debug-phone-snapshot.json', check=False).strip()
        if not written.isdigit():
            return None, None
        try:
            return json.loads(phone.adb(*run_as, 'cat', 'files/debug-phone-snapshot.json')), int(written)
        except (RuntimeError, ValueError):
            return None, None

    def device_now():
        said = phone.adb('shell', 'date', '+%s').strip()
        return int(said) if said.isdigit() else int(time.time())

    def model_note_ok(model):
        # The Model tab's note under the predictor names the model in use once it is loaded.
        seen = wait_for(lambda found: any(note_ready(t, model) for t in found), 180, every=4, look=scroll_top)
        return any(note_ready(t, model) for t in seen)

    def switch(model):
        if current['model'] != model:
            current['since'] = device_now()
            current['model'] = model
            current['status'] = statuses[model] = use_forecast_model(model)
            current['note_ok'] = model_note_ok(model)

    if phone.running() and not args.allow_existing:
        sys.exit(f'An emulator already runs on {phone.SERIAL}; this script removes the app and may close it. '
                 'Close it, or pass --allow-existing for one that is yours.')
    phone.AVD = args.avd   # boot() creates it from the same image when missing; glucowatch_phone is not touched
    started_here = not phone.running()
    phone.boot()
    try:
        phone.adb('shell', 'mkdir', '-p', '/sdcard/Pictures')
        phone.adb('shell', f'echo meal-forecast-check marker > {marker}')
        phone.adb('uninstall', phone.PKG, check=False)
        phone.adb('install', str(apk))
        version = re.search(r'versionName=(\S+)', phone.adb('shell', 'dumpsys', 'package', phone.PKG))
        version = version.group(1) if version else '?'
        debug = 'DEBUGGABLE' in phone.adb('shell', 'dumpsys', 'package', phone.PKG)
        log(f'installed {apk.name}, version {version}' + (', debuggable: the app\'s snapshots are the evidence' if debug else
            ', release: no snapshot, so every pair is an observation only (inconclusive)'))
        phone.adb('shell', 'am', 'start', '-W', '-n', f'{phone.PKG}/.MainActivity', *SNAPSHOT)
        time.sleep(4)
        tab('Connect')
        tap('Sensor  ›', swipes=0)
        tap('Demo data (made-up)', swipes=0, wait=3)
        current['model'] = models[0]
        current['status'] = statuses[models[0]] = use_forecast_model(models[0], first=True)
        current['note_ok'] = model_note_ok(models[0])
        current['since'] = 0
        food = add_food_model(foods)

        for index, (photo, way) in enumerate(plan(args.photos, args.path), 1):
            meal = photo.stem if args.path != 'both' else f'{photo.stem}, {way}'
            unstage(staged)   # the album holds only this meal's photo
            staged.append(stage(photo, index))
            tab('Home')
            if not fresh_reading():
                log('no new demo reading within 5.5 min: the pairs will tell')
            # Every model before Save, the one in use first; then the meal; then every model after Save.
            order = [current['model']] + [m for m in models if m != current['model']]
            before = {}
            for model in order:
                switch(model)
                before[model] = record(f'{meal}: before Save, {model}')
            estimate, carbs, alike, full = log_meal(photo, way)
            record(f'{meal}: estimate', home=False,
                   note=f'{estimate}; carbs {carbs}; picked {PICKED["how"]}; likeness to the fixture {alike}'
                        + (f'; the full way: {full}' if full else ''))
            current['since'] = device_now()
            saved_at = time.time()
            tap('Save meal', swipes=0, wait=1.5)   # at least a second: the after snapshot must be strictly later
            TAPS['on'] = False
            wrong = path_verdict(way, TAPS['app'], full)
            ways.append({'meal': meal, 'path': way, 'taps': TAPS['app'], 'agreement_taps': TAPS['agreement'], 'full': full,
                         'wrong': wrong, 'outcome': 'fail' if wrong else 'pass'})
            log(f'{meal}: the {way} way took {TAPS["app"]} taps in the app'
                + (f' and {TAPS["agreement"]} for the question before a photo is sent' if TAPS['agreement'] else '')
                + (': ' + '; '.join(wrong) if wrong else ': as it should'))
            time.sleep(args.wait)
            after = {}
            for model in reversed(order):
                switch(model)
                after[model] = record(f'{meal}: after Save, {model}')
            grams_before = logged_grams(before[order[0]].get('logged'))
            grams_after = logged_grams(after[order[0]].get('logged'))
            # The field and the Home line each show whole grams of a finer kept amount: they may differ by one.
            meal_state = {'estimated': estimate.startswith('⚠ Photo estimate') and (carbs or 0) > 0, 'carbs': carbs,
                          'photo_ok': alike is not None and alike >= SAME_PHOTO, 'likeness': alike,
                          'saved': None not in (grams_before, grams_after, carbs) and abs(grams_after - grams_before - carbs) <= 1,
                          'demo_meal': demo_meal_near(saved_at)}
            for model in order:
                verdict, reasons = pair_verdict(before[model], after[model], meal_state)
                pairs.append({'meal': meal, 'model': model, 'before': before[model]['forecast'], 'after': after[model]['forecast'],
                              'before_mgdl': before[model].get('snapshot_mgdl'), 'after_mgdl': after[model].get('snapshot_mgdl'),
                              'before_horizons_mgdl': before[model].get('horizons_mgdl'),
                              'after_horizons_mgdl': after[model].get('horizons_mgdl'),
                              'moved_parts': changes(before[model], after[model]) if verdict != 'inconclusive' else None,
                              'verdict': verdict, 'outcome': outcome(verdict, args.expect), 'reasons': reasons,
                              'path': way, 'taps': ways[-1]['taps'], **meal_state})
                near = ', '.join(f'+{m} min {before[model].get("horizons_mgdl", {}).get(m)} → {after[model].get("horizons_mgdl", {}).get(m)}'
                                 for m in (30, 60, 120))
                log(f'{meal}, {model}: {before[model]["forecast"]} → {after[model]["forecast"]} (mg/dL: {near}): {verdict}'
                    + (f' ({"; ".join(reasons)})' if reasons else '') + f', {pairs[-1]["outcome"]} for --expect {args.expect}')

        summary = {'apk': apk.name, 'version': version, 'expect': args.expect, 'models': statuses, 'food_model': food,
                   'photos': [str(p) for p in args.photos], 'path': args.path, 'ways': ways, 'pairs': pairs, 'steps': steps}
        (out / 'summary.json').write_text(json.dumps(summary, indent=2, ensure_ascii=False))
        overview(out, steps, f'GlucoPhone {version}: does a logged meal move the forecast?')
        log(f'{out.relative_to(phone.ROOT)}/summary.json')
    except Exception:
        try:
            (out / 'failed.png').write_bytes(phone.adb('exec-out', 'screencap', '-p', binary=True))
            log('on screen: ' + ' | '.join(texts())[:600])
            (out / 'summary.json').write_text(json.dumps({'apk': apk.name, 'ways': ways, 'pairs': pairs, 'steps': steps, 'failed': True}, indent=2, ensure_ascii=False))
        except Exception as inner:
            log(f'no failure details: {inner}')
        raise
    finally:
        unstage(staged)
        kept = phone.adb('shell', f'test -f {marker} && echo kept', check=False).strip() == 'kept'
        phone.adb('shell', 'rm', '-f', marker, check=False)
        if not kept:
            log('the marker file outside the staging folder is gone: something removed media it should not have')
        if not args.keep and started_here:
            phone.adb('emu', 'kill', check=False)
            phone.wait_until_closed(phone.PORT)
    if not kept:
        sys.exit(1)
    # A meal logged the wrong way (too many taps, a typed weight or note lost) fails the run whatever the forecast did.
    sys.exit(1 if any(w['outcome'] == 'fail' for w in ways) else exit_code([p['outcome'] for p in pairs]))


if __name__ == '__main__':
    import phone_screenshots as phone
    main()
