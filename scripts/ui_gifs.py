#!/usr/bin/env python3
"""Animated GIFs of GlucoPhone scenarios for the README, recorded on the emulator with demo data.

Every tap the scenario makes is recorded: a frame just before it with a ring where the finger lands, then the
screen it leads to. Frames are joined into one GIF per scenario, small enough for a README (GitHub plays a GIF
from the repository; it does not play a video file there).

    uv run scripts/ui_gifs.py PHOTO [--scenario model meal trial custom forecast solo] [--trial-login USER PASSWORD] [--no-build] [--keep]

PHOTO is the meal photo the scenarios use; it shows in the GIFs, so use one that may be published. The trial
scenario needs a trial server the emulator reaches (scripts/trial_iotdb.py start and setup) and its host login.

Needs an emulator that reaches huggingface.co (the scenarios download GlucoseDao's food model, 88 MB).
Output: docs/images/gifs/<scenario>.gif, and the frames in the gitignored data/output/gifs/<scenario>/.
"""
import argparse
import io
import os
import shlex
import subprocess
import sys
import time
from pathlib import Path

from PIL import Image, ImageDraw

import phone_screenshots as phone
from food_screenshots import find_meal_on_chart, nodes, bounds, tap_text, texts

ROOT = phone.ROOT
GIFS = ROOT / 'docs/images/gifs'
FRAMES = ROOT / 'data/output/gifs'
WIDTH = 360
MODEL = 'GlucoseDao/food-photo-nutrition-dinov2-small'
PHOTO = None
RING = (242, 201, 76)  # the palette's yellow: a tap is not a glucose value, but it must stand out on black


class Recorder:
    """Wraps phone.adb so each `input tap` and `input swipe` leaves a frame marked with where it lands."""

    def __init__(self, name):
        self.name = name
        self.frames = []   # (image, milliseconds)
        self.folder = FRAMES / name
        self.folder.mkdir(parents=True, exist_ok=True)
        for old in self.folder.glob('*.png'):
            old.unlink()
        self._adb = phone.adb

    def __enter__(self):
        def adb(*args, **kwargs):
            if args[:3] == ('shell', 'input', 'tap'):
                self.mark(int(args[3]), int(args[4]))
            elif args[:3] == ('shell', 'input', 'swipe'):
                self.mark(int(args[3]), int(args[4]), to=(int(args[5]), int(args[6])))
            return self._adb(*args, **kwargs)
        phone.adb = adb
        return self

    def __exit__(self, *exc):
        phone.adb = self._adb

    def screen(self):
        return Image.open(io.BytesIO(self._adb('exec-out', 'screencap', '-p', binary=True))).convert('RGB')

    def keep(self, image, ms):
        image.save(self.folder / f'{len(self.frames):02d}.png')
        self.frames.append((image, ms))

    def frame(self, ms=1200):
        """The screen as it is now, held for [ms]."""
        self.keep(self.screen(), ms)

    def mark(self, x, y, to=None):
        image = self.screen()
        draw = ImageDraw.Draw(image)
        if to:
            draw.line([(x, y), to], fill=RING, width=10)
        for r, w in ((46, 10), (20, 0)):
            box = (x - r, y - r, x + r, y + r)
            draw.ellipse(box, outline=RING, width=w) if w else draw.ellipse(box, fill=RING)
        self.keep(image, 700)

    def save(self):
        """One GIF, every frame scaled to [WIDTH] and on one shared palette, so it stays small and does not flicker."""
        height = round(WIDTH * self.frames[0][0].height / self.frames[0][0].width)
        small = [image.resize((WIDTH, height), Image.Resampling.LANCZOS) for image, _ in self.frames]
        sheet = Image.new('RGB', (WIDTH, height * len(small)))
        for i, image in enumerate(small):
            sheet.paste(image, (0, i * height))
        palette = sheet.quantize(colors=128, method=Image.Quantize.MEDIANCUT)
        frames = [image.quantize(palette=palette, dither=Image.Dither.NONE) for image in small]
        durations = [ms for _, ms in self.frames]
        durations[-1] = 3000
        GIFS.mkdir(parents=True, exist_ok=True)
        target = GIFS / f'{self.name}.gif'
        frames[0].save(target, save_all=True, append_images=frames[1:], duration=durations, loop=0, optimize=True, disposal=1)
        print(f'[ui gifs] {target.relative_to(ROOT)}: {len(frames)} frames, {target.stat().st_size // 1024} KB', flush=True)


def wait_for(done, seconds):
    began, seen = time.time(), []
    while time.time() - began < seconds:
        seen = texts()
        if done(seen):
            break
        time.sleep(2)
    return seen


def tap_meal_row(swipes=5):
    """Home's way into a meal: the Food button of the row under the chart, or an older build's Log a meal row."""
    for _ in range(swipes + 1):
        seen = texts()
        if 'Food' in seen:
            return tap_text('Food', wait=2)
        old = next((text for text in seen if 'Log a meal' in text), None)
        if old:
            return tap_text(old, wait=2)
        phone.adb('shell', 'input', 'swipe', '540', '1700', '540', '800', '400')
        time.sleep(1.5)
    return False


def tap_containing(part, swipes=5):
    for _ in range(swipes + 1):
        for text in texts():
            if part in text:
                return tap_text(text, wait=2)
        phone.adb('shell', 'input', 'swipe', '540', '1700', '540', '800', '400')
        time.sleep(1.5)
    return False


def place(photo, name):
    image = Image.open(photo).convert('RGB')
    image.thumbnail((1600, 1600))
    data = io.BytesIO()
    image.save(data, 'JPEG', quality=88)
    command = f'run-as {phone.PKG} sh -c ' + shlex.quote(f'umask 077; cat > files/{name}')
    subprocess.run([phone.ADB, '-s', phone.SERIAL, 'shell', command], input=data.getvalue(), capture_output=True, check=True)


def start(*extras):
    phone.adb('shell', 'am', 'start', '-S', '-W', '-n', f'{phone.PKG}/.MainActivity', '--es', 'source', 'DEMO', *extras)
    time.sleep(3)


def model(rec):
    """Add a model from GlucoseDao's list, download it, and run it on a meal photo."""
    start('--es', 'phoneDestination', 'ANY_MODEL', '--es', 'anyAuto', 'wipe')
    rec.frame(1500)
    if not tap_text('Add a model', wait=2):
        raise RuntimeError('No Add a model: ' + ' | '.join(texts())[:300])
    rec.frame()
    if not tap_containing('On this phone') or not tap_containing('Choose one of'):
        raise RuntimeError('No list button: ' + ' | '.join(texts())[:300])
    name = MODEL.split('/')[1]
    seen = wait_for(lambda found: any(t.startswith(name + ' ·') for t in found), 90)
    rec.frame(1500)
    if not tap_text(next(t for t in seen if t.startswith(name + ' ·')), wait=2):
        raise RuntimeError('The model was not in the list')
    rec.frame()
    if not tap_containing('Add this model'):
        raise RuntimeError('No Save: ' + ' | '.join(texts())[:300])
    rec.frame()
    if not tap_text('Download', wait=2):
        raise RuntimeError('No Download: ' + ' | '.join(texts())[:300])
    rec.frame(900)
    wait_for(lambda found: 'Take a photo' in found or any(t.startswith('⚠') for t in found), 600)
    rec.frame(1500)
    # The system's photo picker is not part of the app: the photo is handed over as a person's pick would be.
    place(PHOTO, 'gif-meal.jpg')
    start('--es', 'phoneDestination', 'ANY_MODEL', '--es', 'anyAuto', 'open', '--es', 'anyHub', MODEL, '--es', 'anyPhoto', 'gif-meal.jpg')
    rec.frame()
    if not tap_text('Run model', wait=1):
        raise RuntimeError('No Run model: ' + ' | '.join(texts())[:300])
    wait_for(lambda found: any('carbs_g' in t for t in found), 120)
    rec.frame(3000)


def tap_description(prefix, wait=2):
    """Tap the first element whose content description starts with [prefix] (the photo picker's thumbnails)."""
    for node in nodes():
        if node.attrib.get('content-desc', '').startswith(prefix):
            left, top, right, bottom = bounds(node)
            phone.adb('shell', 'input', 'tap', str((left + right) // 2), str((top + bottom) // 2))
            time.sleep(wait)
            return True
    return False


def field_after(label):
    """The centre of the input that follows the text [label] in the meal dialog."""
    found = False
    for node in nodes():
        if node.attrib.get('text') == label:
            found = True
        elif found and node.attrib.get('class') == 'android.widget.EditText':
            left, top, right, bottom = bounds(node)
            return (left + right) // 2, (top + bottom) // 2
    return None


def meal(rec):
    """Log a meal from an image on the phone: the model fills the numbers, the person corrects one and saves."""
    # The photo goes into the phone's pictures, as one taken earlier would be; the picker then offers it.
    image = Image.open(PHOTO).convert('RGB')
    image.thumbnail((1600, 1600))
    local = FRAMES / 'meal.jpg'
    image.save(local, 'JPEG', quality=90)
    rec._adb('push', str(local), '/sdcard/Pictures/meal.jpg')
    rec._adb('shell', 'content', 'call', '--method', 'scan_volume', '--uri', 'content://media', '--arg', 'external_primary', check=False)
    rec._adb('shell', 'am', 'broadcast', '-a', 'android.intent.action.MEDIA_SCANNER_SCAN_FILE', '-d', 'file:///sdcard/Pictures/meal.jpg', check=False)
    time.sleep(3)
    start()
    rec.frame(1500)
    # Home's row says Food since 0.1.37; an older build had a row that said Log a meal.
    if not tap_meal_row():
        raise RuntimeError('No Log a meal: ' + ' | '.join(texts())[:300])
    rec.frame()
    if not tap_text('Choose an image', wait=4):
        raise RuntimeError('No Choose an image: ' + ' | '.join(texts())[:300])
    rec.frame(1500)
    if not tap_description('Photo', wait=4):
        raise RuntimeError('No photo in the picker: ' + ' | '.join(n.attrib.get('content-desc', '') for n in nodes())[:400])
    wait_for(lambda found: 'Estimate carbs' in found, 30)
    rec.frame(1500)
    if not tap_text('Estimate carbs', wait=1):
        raise RuntimeError('No Estimate: ' + ' | '.join(texts())[:300])
    wait_for(lambda found: any(t.startswith('⚠') for t in found), 120)
    rec.frame(2500)
    # The person knows better: the carbohydrates are corrected before saving.
    at = field_after('Carbohydrates')
    if at:
        phone.adb('shell', 'input', 'tap', str(at[0]), str(at[1]))
        time.sleep(1)
        rec._adb('shell', 'input', 'keyevent', 'KEYCODE_MOVE_END')
        for _ in range(4):
            rec._adb('shell', 'input', 'keyevent', 'KEYCODE_DEL')
        rec._adb('shell', 'input', 'text', '12')
        time.sleep(1)
        rec.frame(2000)
        rec._adb('shell', 'input', 'keyevent', 'KEYCODE_BACK')   # closes the keyboard, not the dialog
        time.sleep(1)
    if not tap_text('Save meal', wait=3):
        raise RuntimeError('No Save meal in the meal dialog')
    rec.frame(1500)
    shot = FRAMES / 'chart.png'
    shot.write_bytes(rec._adb('exec-out', 'screencap', '-p', binary=True))
    at = find_meal_on_chart(shot)
    if at:
        phone.adb('shell', 'input', 'tap', str(at[0]), str(at[1]))
        time.sleep(2)
        rec.frame(3000)


def type_into(hint, text, secret=False):
    """Tap the empty field showing [hint] and type [text], as a person would."""
    if not tap_containing(hint):
        raise RuntimeError(f'No field "{hint}": ' + ' | '.join(texts())[:300])
    phone.adb('shell', 'input', 'text', text.replace(' ', '%s'))
    time.sleep(1)


def trial(rec):
    """A host makes a trial and shares an invitation; a participant opens it, joins and starts sharing.

    One emulator plays both: the host's phone and, after Copy, the participant's, which pastes the link."""
    server, user, password = TRIAL_SERVER
    def trials(*extras, fresh=True):
        phone.adb('shell', 'am', 'start', '-W', *(['-S'] if fresh else []), '-n', f'{phone.PKG}/.TrialsActivity', *extras)
        time.sleep(3)
    trials('--es', 'trialAuto', 'leave')
    rec.frame(1500)
    if not tap_text('Host a trial', wait=2):
        raise RuntimeError('No Host a trial: ' + ' | '.join(texts())[:300])
    rec.frame()
    type_into('Title, for example', 'Lunch and pulse')
    rec.frame()
    type_into('Server address', server)
    type_into('Host login', user)
    type_into('Password', password)
    rec._adb('shell', 'input', 'keyevent', 'KEYCODE_BACK')   # the keyboard, not the screen
    time.sleep(1)
    rec.frame(1500)
    if not tap_containing('Create'):
        raise RuntimeError('No Create: ' + ' | '.join(texts())[:300])
    seen = wait_for(lambda found: 'Make invitations' in found or any(t.startswith('⚠') for t in found), 60)
    if 'Make invitations' not in seen:
        raise RuntimeError('The trial was not made: ' + ' | '.join(seen)[:300])
    rec.frame(1500)
    tap_text('Make invitations', wait=2)
    wait_for(lambda found: 'Share' in found, 60)
    rec.frame(1500)
    # The host sends the invitation the way they like: the phone's own share sheet.
    tap_text('Share', wait=3)
    rec.frame(2000)
    rec._adb('shell', 'input', 'keyevent', 'KEYCODE_BACK')
    time.sleep(1.5)
    tap_containing('Copy')
    rec.frame(1200)

    # The participant: the invitation is all they get, and all they need.
    trials(fresh=True)
    rec.frame(1500)
    if not tap_text('Join a trial', wait=2):
        raise RuntimeError('No Join a trial: ' + ' | '.join(texts())[:300])
    rec.frame()
    tap_containing('Paste the invitation link')
    rec._adb('shell', 'input', 'keyevent', '279')   # paste
    time.sleep(1)
    rec.frame()
    tap_text('Open the invitation', wait=2)
    wait_for(lambda found: 'Join' in found or any(t.startswith('⚠') for t in found), 60)
    rec.frame(2500)
    # The button reads exactly "Join"; the page's title "Join a trial" must not be the one tapped.
    for _ in range(4):
        if tap_text('Join', wait=2):
            break
        phone.adb('shell', 'input', 'swipe', '90', '1700', '90', '800', '400')
        time.sleep(1.5)
    else:
        raise RuntimeError('No Join: ' + ' | '.join(texts())[:300])
    seen = wait_for(lambda found: 'Start sharing' in found or 'Stop sharing' in found or any(t.startswith('⚠') for t in found), 60)
    rec.frame(1500)
    if 'Start sharing' not in seen:
        raise RuntimeError('The participant did not get to Start sharing: ' + ' | '.join(seen)[:300])
    tap_text('Start sharing', wait=2)
    time.sleep(12)
    rec.frame(3500)


def custom(rec):
    """Your own on-phone model: type its Hugging Face name (or a link to its anymodel.json), save, download, run."""
    start('--es', 'phoneDestination', 'ANY_MODEL', '--es', 'anyAuto', 'wipe')
    rec.frame(1200)
    if not tap_text('Add a model', wait=2):
        raise RuntimeError('No Add a model: ' + ' | '.join(texts())[:300])
    type_into('For example: Recipe from a photo', 'My food model')
    tap_containing('On this phone')
    rec.frame()
    type_into('owner/name, or https://', MODEL)
    rec._adb('shell', 'input', 'keyevent', 'KEYCODE_BACK')
    time.sleep(1)
    rec.frame(1800)
    if not tap_containing('Add this model'):
        raise RuntimeError('No Save: ' + ' | '.join(texts())[:300])
    rec.frame()
    if not tap_text('Download', wait=2):
        raise RuntimeError('No Download: ' + ' | '.join(texts())[:300])
    wait_for(lambda found: 'Take a photo' in found or any(t.startswith('⚠') for t in found), 600)
    rec.frame(1500)
    place(PHOTO, 'gif-meal.jpg')
    start('--es', 'phoneDestination', 'ANY_MODEL', '--es', 'anyAuto', 'open', '--es', 'anyHub', MODEL, '--es', 'anyPhoto', 'gif-meal.jpg')
    if not tap_text('Run model', wait=1):
        raise RuntimeError('No Run model: ' + ' | '.join(texts())[:300])
    wait_for(lambda found: any('carbs_g' in t for t in found), 120)
    rec.frame(3000)


FORECAST = 'GlucoseDao/WHAT_IF_FORECAST-Timestral_28M-R.81-2h-announced_meals-physio_consistency'


def forecast(rec):
    """A forecast model of your own: Model tab, Imported ONNX, Import another model, its name, Find, pick the file."""
    start()
    rec.frame(1200)
    phone.select_tab('Model')
    rec.frame()
    if not tap_containing('Imported ONNX'):
        raise RuntimeError('No Imported ONNX: ' + ' | '.join(texts())[:300])
    rec.frame()
    if not tap_containing('Import another model'):
        raise RuntimeError('No Import another model: ' + ' | '.join(texts())[:300])
    type_into('owner/model or Hugging Face link', FORECAST)
    rec._adb('shell', 'input', 'keyevent', 'KEYCODE_BACK')
    time.sleep(1)
    rec.frame(1800)
    # The button sits below the field once the keyboard is gone: scroll it into view, along the left edge.
    for _ in range(2):
        phone.adb('shell', 'input', 'swipe', '90', '1800', '90', '1000', '400')
        time.sleep(1.2)
    rec.frame(900)
    if not tap_text('Find ONNX model', wait=2):
        raise RuntimeError('No Find ONNX model: ' + ' | '.join(texts())[:300])
    seen = wait_for(lambda found: any(t.endswith('.onnx') for t in found) or any(t.startswith(('⚠', 'No matching', 'Could not')) for t in found), 90)
    rec.frame(1500)
    graph = next((t for t in seen if t.endswith('.onnx')), None)
    if graph is None:
        raise RuntimeError('No model file listed: ' + ' | '.join(seen)[:300])
    tap_text(graph, wait=2)
    if CHECK_TABS:
        # While the model is checked: the estimated bar shows, and another tab opens at once.
        wait_for(lambda found: any('Checking the model on this phone:' in t for t in found), 900)
        time.sleep(4)
        rec.frame(2200)
        began = time.time()
        phone.select_tab('Home')
        wait_for(lambda found: 'Refresh now' in found, 60)
        print(f'[ui gifs] Home opened {time.time() - began:.1f}s after the tap, during the check', flush=True)
        rec.frame(2200)
        phone.select_tab('Model')
        time.sleep(2)
        rec.frame(2200)
    wait_for(lambda found: any('is ready' in t or t.startswith('Current model') or t.startswith('Ready:') for t in found) or any(t.startswith('⚠') for t in found), 1800)
    rec.frame(2000)
    start()
    time.sleep(8)
    rec.frame(3500)


def chart_bounds(track='glucose'):
    for node in nodes():
        if node.attrib.get('content-desc', '').startswith(f'Chart of {track}'):
            return bounds(node)
    return None


def solo(rec):
    """Play on my own: choose the length (1 h by default), create, start, see the last three hours, scroll back, guess."""
    phone.adb('shell', 'am', 'start', '-S', '-W', '-n', f'{phone.PKG}/.TrialsActivity', '--es', 'trialAuto', 'leave')
    time.sleep(3)
    rec.frame(1200)
    if not tap_text('Play on my own', wait=2):
        raise RuntimeError('No Play on my own: ' + ' | '.join(texts())[:300])
    rec.frame(2200)
    if not tap_containing('Create solo trial'):
        raise RuntimeError('No Create solo trial: ' + ' | '.join(texts())[:300])
    rec.frame()
    if not tap_containing('Start trial'):
        raise RuntimeError('No Start trial: ' + ' | '.join(texts())[:300])
    time.sleep(1)
    rec.frame(1800)
    wait_for(lambda found: any(t.startswith('Drag across') for t in found) or any(t.startswith('⚠ No') for t in found), 120)
    rec.frame(2000)
    box = chart_bounds()
    if box is None:
        raise RuntimeError('No glucose chart: ' + ' | '.join(texts())[:300])
    left, top, right, bottom = box
    middle = (top + bottom) // 2
    # Back in time: drag the past to the right, then return.
    phone.adb('shell', 'input', 'swipe', str(left + 120), str(middle), str(left + 520), str(middle), '600')
    time.sleep(1)
    rec.frame(1800)
    phone.adb('shell', 'input', 'swipe', str(left + 520), str(middle), str(left + 60), str(middle), '600')
    time.sleep(1)
    box = chart_bounds() or box
    left, top, right, bottom = box
    # A guess across the right part, rising a little, then locked.
    start_x = left + (right - left) * 3 // 4
    phone.adb('shell', 'input', 'swipe', str(start_x), str(middle), str(right - 20), str(middle - 120), '900')
    time.sleep(1)
    rec.frame(1500)
    if not tap_containing('Lock in my guess', swipes=2):
        raise RuntimeError('No Lock in my guess: ' + ' | '.join(texts())[:300])
    time.sleep(2)
    rec.frame(3500)


INSTALL_PAGE = 'https://github.com/GlucoseDAO/glucowatch/releases/latest'
# The buttons a person presses, in the order the screens come; each screen's frame is kept as a still too.
INSTALL_STEPS = ['Download anyway', 'Download', 'Keep', 'Open', 'Settings', 'Install', 'Update']


def centre_of(text):
    for node in nodes():
        if node.attrib.get('text') == text:
            left, top, right, bottom = bounds(node)
            return (left + right) // 2, (top + bottom) // 2
    return 0, 0


def install(rec):
    """Installing the phone APK from the release page as a person does: each warning and screen on the way."""
    from install_phone_browser import ensure_chrome
    ensure_chrome(phone.ADB, phone.SERIAL)
    rec._adb('uninstall', phone.PKG, check=False)
    rec._adb('shell', 'pm', 'clear', 'com.android.chrome', check=False)
    rec._adb('shell', 'rm', '-f', '/sdcard/Download/glucowatch-phone-*.apk', check=False)
    tag = INSTALL_ASSET
    # The release page first, so the picture shows where the file comes from.
    rec._adb('shell', 'am', 'start', '-a', 'android.intent.action.VIEW', '-d', INSTALL_PAGE, 'com.android.chrome')
    time.sleep(12)
    # Chrome's first-run screens and its notification prompt are not part of installing the app: passed unrecorded.
    for skip in ('Use without an account', 'Accept & continue', 'Continue', 'No thanks', 'No, thanks', 'Got it', 'No thanks'):
        if skip in texts():
            rec._adb('shell', 'input', 'tap', *map(str, centre_of(skip)))
            time.sleep(3)
    rec.frame(2000)
    # Down to the release's files, as a person scrolls, and the phone APK tapped there.
    found = False
    for _ in range(20):
        # A web page lists text far below the screen too: tap the link only once it is in view.
        x, y = centre_of(tag)
        if 350 < y < 2000:
            time.sleep(1)
            rec.frame(1800)
            phone.adb('shell', 'input', 'tap', str(x), str(y))
            found = True
            break
        rec._adb('shell', 'input', 'swipe', '540', '1700', '540', '900', '500')
        time.sleep(1.5)
    if found:
        rec.frame(2000)
    else:
        print('[install] the file link was not found on the page; opening it by address', flush=True)
        rec._adb('shell', 'am', 'start', '-a', 'android.intent.action.VIEW', '-d', f'https://github.com/GlucoseDAO/glucowatch/releases/latest/download/{tag}', 'com.android.chrome')
    time.sleep(8)
    log = []
    done = False
    for step in range(18):
        seen = texts()
        log.append(' | '.join(seen)[:300])
        print(f'[install] screen {step}: ' + log[-1], flush=True)
        rec.frame(2200)
        if any(t.strip().rstrip('.').lower() == 'app installed' for t in seen):
            done = True
            tap_text('Open', wait=4)
            rec.frame(2500)
            break
        pressed = False
        if 'Allow from this source' in seen:
            # The setting's switch, not its words, takes the tap.
            switch = next((n for n in nodes() if n.attrib.get('checkable') == 'true'), None)
            if switch is not None and switch.attrib.get('checked') != 'true':
                left, top, right, bottom = bounds(switch)
                phone.adb('shell', 'input', 'tap', str((left + right) // 2), str((top + bottom) // 2))
                time.sleep(2)
                rec.frame(2200)
            rec._adb('shell', 'input', 'keyevent', 'KEYCODE_BACK')
            time.sleep(4)
            continue
        # Chrome's Downloads list: the file is opened by tapping its name.
        if 'Downloads' in seen and tag in seen and tap_text(tag, wait=3):
            time.sleep(4)
            continue
        for label in INSTALL_STEPS:
            # Dialog buttons may be in capitals ("SETTINGS"): matched without regard to case.
            shown = next((t for t in seen if t.strip().lower() == label.lower()), None)
            if shown is not None and tap_text(shown, wait=4):
                pressed = True
                if label == 'Allow from this source':
                    rec.frame(1800)
                    rec._adb('shell', 'input', 'keyevent', 'KEYCODE_BACK')
                    time.sleep(3)
                break
        if not pressed:
            time.sleep(6)
    (FRAMES / 'install' / 'screens.txt').write_text('\n'.join(log))
    # The release-signed app would block the next debug install: it goes again.
    rec._adb('uninstall', phone.PKG, check=False)
    if not done:
        raise RuntimeError('The install did not finish; screens are in data/output/gifs/install/screens.txt')


def foodkey(rec):
    """Connect → Food photos: the key tested and the lamp green; then no key, and Log a meal asks before the camera."""
    start()
    phone.select_tab('Connect')
    time.sleep(1)
    rec.frame(1800)
    if not tap_containing('Food photos'):
        raise RuntimeError('No Food photos card: ' + ' | '.join(texts())[:300])
    rec.frame(1500)
    if not tap_containing('Test again'):
        raise RuntimeError('No Test again: ' + ' | '.join(texts())[:300])
    seen = wait_for(lambda found: any('takes the key' in t or t.startswith('Saved, but') or 'No key' in t for t in found), 90)
    print('[ui gifs] food key test: ' + ' | '.join(t for t in seen if 'key' in t)[:300], flush=True)
    rec.frame(2200)
    rec._adb('shell', 'input', 'keyevent', 'KEYCODE_BACK')
    time.sleep(1.5)
    rec.frame(2500)
    # No key: the field emptied and saved, as a person without an account has it.
    tap_containing('Food photos')
    time.sleep(1)
    for node in nodes():
        if node.attrib.get('password') == 'true':
            left, top, right, bottom = bounds(node)
            phone.adb('shell', 'input', 'tap', str((left + right) // 2), str((top + bottom) // 2))
            break
    time.sleep(0.5)
    # Select all (Ctrl+A) and delete; then a run of deletes in case the field ignored the selection.
    rec._adb('shell', 'input', 'keycombination', 'KEYCODE_CTRL_LEFT', 'KEYCODE_A', check=False)
    rec._adb('shell', 'input', 'keyevent', 'KEYCODE_DEL')
    rec._adb('shell', 'input', 'keyevent', 'KEYCODE_MOVE_END')
    rec._adb('shell', 'input', 'keyevent', *(['KEYCODE_DEL'] * 120))
    rec._adb('shell', 'input', 'keyevent', 'KEYCODE_BACK')
    time.sleep(3)  # saved on its own after the typing stops
    rec._adb('shell', 'input', 'keyevent', 'KEYCODE_BACK')
    time.sleep(1.5)
    rec.frame(2500)
    phone.select_tab('Home')
    time.sleep(1)
    # Home's row says Food since 0.1.37; an older build had a row that said Log a meal.
    if not tap_meal_row():
        raise RuntimeError('No Log a meal: ' + ' | '.join(texts())[:300])
    time.sleep(1.5)
    rec.frame(3000)
    print('[ui gifs] meal start says: ' + ' | '.join(texts())[:300], flush=True)
    if not tap_text('Set up the key', wait=2):
        raise RuntimeError('No Set up the key: ' + ' | '.join(texts())[:300])
    time.sleep(1.5)
    rec.frame(3000)


CHECK_TABS = os.environ.get('CHECK_TABS') == '1'
SCENARIOS = {'foodkey': foodkey, 'model': model, 'meal': meal, 'trial': trial, 'custom': custom, 'forecast': forecast, 'solo': solo, 'install': install}
INSTALL_ASSET = None
TRIAL_SERVER = None


def main():
    parser = argparse.ArgumentParser(description=__doc__.split('\n')[0])
    parser.add_argument('photo', type=Path)
    parser.add_argument('--scenario', nargs='*', choices=list(SCENARIOS), default=list(SCENARIOS))
    parser.add_argument('--trial-server', default='http://10.0.2.2:18080', help='the trial IoTDB as the emulator reaches it')
    parser.add_argument('--trial-login', nargs=2, metavar=('USER', 'PASSWORD'), help='a host login on that server; needed for the trial scenario')
    parser.add_argument('--install-asset', default='glucowatch-phone-0.1.22.apk', help='the phone APK on the latest release, for the install scenario')
    parser.add_argument('--no-build', action='store_true')
    parser.add_argument('--keep', action='store_true')
    args = parser.parse_args()
    global PHOTO, TRIAL_SERVER, INSTALL_ASSET
    INSTALL_ASSET = args.install_asset
    if 'trial' in args.scenario:
        if not args.trial_login:
            sys.exit('The trial scenario needs --trial-login USER PASSWORD (scripts/trial_iotdb.py setup makes one)')
        TRIAL_SERVER = (args.trial_server, *args.trial_login)
        # The emulator takes http_proxy from the environment and would send the connection to this machine's
        # server through it too (scripts/trial_screenshots.py): a trial-only run starts it without.
        if set(args.scenario) == {'trial'}:
            for key in ('https_proxy', 'HTTPS_PROXY', 'http_proxy', 'HTTP_PROXY'):
                os.environ.pop(key, None)
    PHOTO = args.photo
    if not PHOTO.is_file():
        sys.exit(f'Missing {PHOTO}')
    phone.boot()
    try:
        phone.install(not args.no_build)
        phone.start_source('demo')
        # The model scenario installs the food model the meal scenario then uses, so it goes first.
        for name in [s for s in SCENARIOS if s in args.scenario]:
            with Recorder(name) as rec:
                SCENARIOS[name](rec)
            rec.save()
    finally:
        if not args.keep:
            phone.adb('emu', 'kill', check=False)
            phone.wait_until_closed(phone.PORT)


if __name__ == '__main__':
    main()
