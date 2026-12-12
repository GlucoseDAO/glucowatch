#!/usr/bin/env python3
"""Capture the phone's My view tab (issue #26) on the Galaxy S22-sized emulator, demo data only.

    uv run scripts/my_view_captures.py            # boots the phone AVD, installs the built debug APK
    uv run scripts/my_view_captures.py --keep     # leaves the emulator running

Build `:phone:assembleDebug` first. Writes PNGs, an overview and a GIF of the cursor dragged from history into
forecast time to gitignored data/output/screenshots/my-view/. Also captures Home, Connect, Model and Analysis,
to show the other tabs still open.
"""
import argparse
import re
import time
import xml.etree.ElementTree as ET
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont

import phone_screenshots as ps
from emulator_tools import wait_until_closed

# Its own AVD and port: the shared phone AVDs may be in use by another seat's emulator.
ps.AVD = "glucowatch_phone_myview"
ps.PORT = 5560
ps.SERIAL = f"emulator-{ps.PORT}"
OUT = ps.ROOT / 'data/output/screenshots/my-view'
ps.OUT = OUT
adb = ps.adb


def nodes():
    ps.adb('shell', 'uiautomator', 'dump', '/sdcard/window.xml')
    tree = ET.fromstring(ps.adb('shell', 'cat', '/sdcard/window.xml'))
    found = []
    for node in tree.iter('node'):
        b = list(map(int, re.findall(r'\d+', node.attrib.get('bounds', '[0,0][0,0]'))))
        found.append((node.attrib.get('text', ''), node.attrib.get('content-desc', ''), node.attrib.get('class', ''), b))
    return found


def find(text=None, desc=None, cls=None, prefix=False):
    for t, d, c, b in nodes():
        if text is not None and (t.startswith(text) if prefix else t == text) or \
                desc is not None and d == desc or cls is not None and c == cls:
            return b
    raise RuntimeError(f'Not on screen: {text or desc or cls}')


def tap(bounds):
    adb('shell', 'input', 'tap', str((bounds[0] + bounds[2]) // 2), str((bounds[1] + bounds[3]) // 2))
    time.sleep(1.2)


def open_my_view(restart=False):
    if restart:
        adb('shell', 'am', 'force-stop', ps.PKG)
    adb('shell', 'am', 'start', '-W', '-n', f'{ps.PKG}/.MainActivity', '--es', 'phoneDestination', 'MY_VIEW')
    time.sleep(3)


def chart_band():
    """The y of the glucose lane and the x span of the shared time axis, from the texts around the chart."""
    top = find(text='cursor ', prefix=True)[3]
    return top + 260, 60, 1000


def gif(frames, name):
    images = [Image.open(OUT / f'{f}.png').convert('RGB') for f in frames]
    small = [im.resize((432, round(im.height * 432 / im.width)), Image.Resampling.LANCZOS) for im in images]
    small[0].save(OUT / f'{name}.gif', save_all=True, append_images=small[1:], duration=350, loop=0, optimize=True)
    print(f'[my view] {(OUT / name).relative_to(ps.ROOT)}.gif', flush=True)


def overview(names, title):
    width = 300
    height = round(2340 * width / 1080)
    gap = 20
    canvas = Image.new('RGB', (gap + len(names) * (width + gap), height + 90), (0, 0, 0))
    draw = ImageDraw.Draw(canvas)
    font = ImageFont.truetype('/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf', 18) \
        if Path('/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf').exists() else ImageFont.load_default()
    for i, name in enumerate(names):
        image = Image.open(OUT / f'{name}.png').convert('RGB').resize((width, height), Image.Resampling.LANCZOS)
        x = gap + i * (width + gap)
        draw.text((x, 25), name, font=font, fill=(230, 237, 240))
        canvas.paste(image, (x, 65))
    canvas.save(OUT / f'{title}.png', optimize=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--keep', action='store_true')
    args = parser.parse_args()
    OUT.mkdir(parents=True, exist_ok=True)
    ps.boot()
    try:
        adb('shell', 'settings', 'put', 'system', 'font_scale', '1.0', check=False)
        ps.install(False, reset=True)
        ps.start_source('demo')
        ps.shot('home')
        # 1. My view with its defaults: every track but insulin doses ticked; meals drawn, no insulin ticks.
        ps.select_tab('My view')
        time.sleep(2)
        ps.shot('my-view-insulin-off')
        # 2. The cursor dragged across the lanes, from history into forecast time.
        y, left, right = chart_band()
        xs = [left + (right - left) * i // 13 for i in range(14)]
        frames = []
        adb('shell', 'input', 'tap', str(xs[0]), str(y)); time.sleep(0.8)
        ps.shot('drag-00'); frames.append('drag-00')
        for i in range(1, len(xs)):
            adb('shell', 'input', 'swipe', str(xs[i - 1]), str(y), str(xs[i]), str(y), '250')
            time.sleep(0.6)
            ps.shot(f'drag-{i:02d}'); frames.append(f'drag-{i:02d}')
        gif(frames, 'my-view-cursor-drag')
        adb('shell', 'input', 'swipe', str(xs[-1]), str(y), str(left + (right - left) * 35 // 100), str(y), '600'); time.sleep(1)
        ps.shot('my-view-cursor-history')
        adb('shell', 'input', 'swipe', str(left + (right - left) * 35 // 100), str(y), str(right - 25), str(y), '600'); time.sleep(1)
        ps.shot('my-view-cursor-forecast')
        # 3. Settings, and a drag that puts Steps above Heart rate.
        tap(find(text='Edit tracks'))
        ps.shot('my-view-settings')
        steps = find(desc='Drag to reorder Steps')
        heart = find(desc='Drag to reorder Heart rate')
        cx = (steps[0] + steps[2]) // 2
        adb('shell', 'input', 'swipe', str(cx), str((steps[1] + steps[3]) // 2), str(cx), str(heart[1] + 10), '1500')
        time.sleep(1)
        ps.shot('my-view-settings-reordered')
        tap(find(text='Show in My view'))
        time.sleep(1.5)
        ps.shot('my-view-reordered')
        # 4. The order survives closing and reopening the app.
        open_my_view(restart=True)
        ps.shot('my-view-after-restart')
        # 5. Demo off for My view (the app's own source is still demo): no saved steps, so that lane says so.
        #    Insulin doses ticked here, so the doses appear beside the meals.
        tap(find(text='Edit tracks'))
        tap(find(cls='android.widget.Switch'))
        tap(find(desc='Show Insulin doses'))
        ps.shot('my-view-settings-demo-off')
        tap(find(text='Show in My view'))
        time.sleep(2)
        ps.shot('my-view-no-steps-data')
        # 6. Large text.
        adb('shell', 'settings', 'put', 'system', 'font_scale', '1.3')
        open_my_view(restart=True)
        time.sleep(1)
        ps.shot('my-view-font-1.3')
        adb('shell', 'settings', 'put', 'system', 'font_scale', '1.0')
        # 7. The other tabs still open.
        open_my_view(restart=True)
        for tab in ('Home', 'Connect', 'Model', 'Analysis'):
            ps.select_tab(tab)
            time.sleep(1)
            ps.shot(f'tab-{tab.lower()}')
        overview(['my-view-insulin-off', 'my-view-cursor-history', 'my-view-cursor-forecast', 'my-view-settings',
                  'my-view-settings-reordered', 'my-view-after-restart', 'my-view-no-steps-data', 'my-view-font-1.3'], 'overview')
        overview(['home', 'tab-home', 'tab-connect', 'tab-model', 'tab-analysis'], 'overview-other-tabs')
    finally:
        adb('shell', 'settings', 'put', 'system', 'font_scale', '1.0', check=False)
        if not args.keep:
            adb('emu', 'kill', check=False)
            wait_until_closed(ps.PORT)


if __name__ == '__main__':
    main()
