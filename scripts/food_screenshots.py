#!/usr/bin/env python3
"""Capture the meal screens on the Galaxy S22-sized emulator: an estimate from a photo, the meal on the chart, the meal opened.

The estimate is a real one: the debug APK takes the food service's key from OPENROUTER_API_KEY in .env, the
photo given here is placed in the app's private files, and the app sends it to the service as a person's tap
would. So this needs the emulator to reach the internet. The photo is shown in the captures: give one that
may be shown where the captures go.

    uv run scripts/food_screenshots.py PHOTO.jpg [--no-build] [--keep]

Output goes to the gitignored data/output/screenshots/phone-galaxy-s22/, as food-*.png and food-overview.png.
"""
import argparse
import io
import re
import shlex
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
from pathlib import Path

from PIL import Image

import phone_screenshots as phone


def nodes():
    phone.adb('shell', 'uiautomator', 'dump', '/sdcard/window.xml')
    return list(ET.fromstring(phone.adb('shell', 'cat', '/sdcard/window.xml')).iter('node'))


def bounds(node):
    left, top, right, bottom = map(int, re.findall(r'\d+', node.attrib['bounds']))
    return left, top, right, bottom


def tap_text(text, wait=1.5):
    for node in nodes():
        if node.attrib.get('text', '').lower() == text.lower():   # a dialog's buttons come in capitals
            left, top, right, bottom = bounds(node)
            phone.adb('shell', 'input', 'tap', str((left + right) // 2), str((top + bottom) // 2))
            time.sleep(wait)
            return True
    return False


def texts():
    return [n.attrib.get('text', '') for n in nodes() if n.attrib.get('text')]


def place_photo(path):
    """The photo as a JPEG of phone-camera shape in the app's private files, where the debug hook looks for it."""
    image = Image.open(path).convert('RGB')
    image.thumbnail((1600, 1600))
    data = io.BytesIO()
    image.save(data, 'JPEG', quality=88)
    command = f'run-as {phone.PKG} sh -c ' + shlex.quote('umask 077; cat > files/debug-meal.jpg')
    subprocess.run([phone.ADB, '-s', phone.SERIAL, 'shell', command], input=data.getvalue(), capture_output=True, check=True)


def find_meal_on_chart(path):
    """Where the just-logged meal's picture sits on the home screen's chart: the brightest 40 dp square in the
    row at the chart's foot. Returns its centre in pixels, or None."""
    chart = max((bounds(n) for n in nodes() if n.attrib.get('class') == 'android.view.View'),
                key=lambda b: (b[2] - b[0]) * (b[3] - b[1]), default=None)
    if chart is None:
        return None
    left, top, right, bottom = chart
    side = round(26 * 425 / 160)
    image = Image.open(path).convert('L')
    best = None
    for y0 in range(max(top, bottom - 5 * side), bottom - side + 1, 6):
        for x0 in range(left, right - side + 1, 6):
            box = image.crop((x0, y0, x0 + side, y0 + side))
            low, high = box.getextrema()
            mean = sum(box.resize((8, 8)).getdata()) / 64
            # A photo is bright and varied; the chart around it is black with thin lines.
            score = mean * (high - low)
            if best is None or score > best[0]:
                best = (score, x0 + side // 2, y0 + side // 2)
    return (best[1], best[2]) if best and best[0] > 1500 else None


def main():
    parser = argparse.ArgumentParser(description=__doc__.split('\n')[0])
    parser.add_argument('photo', type=Path)
    parser.add_argument('--no-build', action='store_true')
    parser.add_argument('--keep', action='store_true')
    args = parser.parse_args()
    if not args.photo.is_file():
        sys.exit(f'No photo at {args.photo}')
    phone.OUT.mkdir(parents=True, exist_ok=True)
    phone.boot()
    captured = []

    def shot(name):
        phone.shot(name)
        captured.append(name)

    try:
        phone.install(not args.no_build)
        # An emulator used for many runs keeps the app's export folder across "pm clear"; after some thirty
        # copies of its README the media store refuses another, and the app's error dialog covers the screen.
        phone.adb('shell', 'rm', '-rf', '/sdcard/Download/GlucoPhone', check=False)
        phone.adb('shell', 'content', 'delete', '--uri', 'content://media/external/file', '--where', "relative_path LIKE 'Download/GlucoPhone/%'", check=False)
        phone.start_source('demo')
        phone.select_tab('Model')
        phone.adb('shell', 'input', 'swipe', '540', '1900', '540', '500', '500')
        time.sleep(1.5)
        shot('food-1-settings')

        place_photo(args.photo)
        phone.adb('shell', 'am', 'start', '-S', '-W', '-n', f'{phone.PKG}/.MainActivity', '--es', 'source', 'DEMO',
                  '--es', 'debugMealPhoto', 'debug-meal.jpg', '--ez', 'debugMealEstimate', 'true')
        deadline = time.time() + 120
        seen = []
        while time.time() < deadline:
            seen = texts()
            if any(t.startswith('⚠ Photo estimate') or t.startswith('⚠') or t.startswith('The model saw') for t in seen):
                break
            time.sleep(3)
        print('[food screenshots] the dialog says: ' + ' | '.join(t for t in seen if len(t) > 12)[:900].replace('\n', ' / '), flush=True)
        shot('food-2-estimate')
        if not tap_text('Save meal', wait=3):
            print('[food screenshots] no Save meal button was found', flush=True)
        shot('food-3-chart')
        at = find_meal_on_chart(phone.OUT / 'food-3-chart.png')
        print(f'[food screenshots] the meal on the chart: {at}', flush=True)
        if at:
            phone.adb('shell', 'input', 'tap', str(at[0]), str(at[1]))
            time.sleep(2)
            shot('food-4-meal')
            if tap_text('Correct', wait=2):
                shot('food-5-correct')

        food_shots = list(captured)
        captured.clear()

        # The Any model screen: the list, the form, and one real run of "Recipe from a photo" on the same photo.
        def any_model(*extras):
            phone.adb('shell', 'am', 'start', '-S', '-W', '-n', f'{phone.PKG}/.MainActivity', '--es', 'source', 'DEMO',
                      '--es', 'phoneDestination', 'ANY_MODEL', *extras)
            time.sleep(3)
        any_model('--es', 'anyAuto', 'wipe')
        shot('any-1-list')
        any_model('--es', 'anyAuto', 'form')
        shot('any-2-form')
        if tap_text('Recipe from a photo', wait=2):
            shot('any-2b-form-from-example')
        phone.adb('shell', 'input', 'swipe', '540', '1900', '540', '500', '500')
        time.sleep(1.5)
        shot('any-3-form-service')
        phone.adb('shell', 'input', 'swipe', '540', '1900', '540', '500', '500')
        time.sleep(1.5)
        shot('any-3b-form-end')
        any_model('--es', 'anyAuto', 'wipe,example-recipe')
        shot('any-4-model')
        any_model('--es', 'anyAuto', 'example-recipe,send', '--es', 'anyPhoto', 'debug-meal.jpg')
        deadline = time.time() + 120
        while time.time() < deadline and not any(t == 'The model' for t in texts()):
            time.sleep(3)
        print('[food screenshots] the recipe: ' + ' | '.join(t for t in texts() if len(t) > 40)[:500].replace('\n', ' / '), flush=True)
        phone.adb('shell', 'input', 'swipe', '540', '700', '540', '1700', '400')
        time.sleep(1.5)
        shot('any-5-answer')
        any_shots = list(captured)

        width, gap = 330, 24
        height = round(2340 * width / 1080)
        for names, target in ((food_shots, 'food-overview.png'), (any_shots, 'any-overview.png')):
            sheet = Image.new('RGB', (gap + len(names) * (width + gap), height + 2 * gap), (0, 0, 0))
            for i, name in enumerate(names):
                image = Image.open(phone.OUT / f'{name}.png').convert('RGB').resize((width, height), Image.Resampling.LANCZOS)
                sheet.paste(image, (gap + i * (width + gap), gap))
            sheet.save(phone.OUT / target, optimize=True)
        print(f'[food screenshots] {(phone.OUT / "food-overview.png").relative_to(phone.ROOT)}', flush=True)
    except Exception:
        # What the screen showed and why the app stopped, before the emulator is closed.
        try:
            phone.shot('food-failed')
            print('[food screenshots] crash log: ' + phone.adb('logcat', '-d', '-b', 'crash', '-t', '60')[-3000:], flush=True)
            print('[food screenshots] on screen: ' + ' | '.join(texts())[:600], flush=True)
        except Exception as inner:
            print(f'[food screenshots] no failure details: {inner}', flush=True)
        raise
    finally:
        if not args.keep:
            phone.adb('emu', 'kill', check=False)
            phone.wait_until_closed(phone.PORT)


if __name__ == '__main__':
    main()
