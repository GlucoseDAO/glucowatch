#!/usr/bin/env python3
"""Capture Home with My view (issue #26) and the Glucose tab on the Galaxy S22-sized emulator.

    uv run scripts/my_view_captures.py                         # after: this tree's debug APK
    uv run scripts/my_view_captures.py --before OLD.apk        # also the old Home, from another build's APK
    uv run scripts/my_view_captures.py --keep                  # leaves the emulator running

Build `:phone:assembleDebug` first. Demo data only, except the "fresh install" and "real source after demo"
cases, which show no data. Writes PNGs, overviews and a GIF of the cursor dragged from history into forecast
time to gitignored data/output/screenshots/my-view/.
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
ps.AVD = 'glucowatch_phone_myview'
ps.PORT = 5560
ps.SERIAL = f'emulator-{ps.PORT}'
OUT = ps.ROOT / 'data/output/screenshots/my-view'
ps.OUT = OUT
adb = ps.adb
APK = ps.ROOT / 'phone/build/outputs/apk/debug'


def nodes():
    adb('shell', 'uiautomator', 'dump', '/sdcard/window.xml')
    tree = ET.fromstring(adb('shell', 'cat', '/sdcard/window.xml'))
    found = []
    for node in tree.iter('node'):
        b = list(map(int, re.findall(r'\d+', node.attrib.get('bounds', '[0,0][0,0]'))))
        found.append((node.attrib.get('text', ''), node.attrib.get('content-desc', ''), node.attrib.get('class', ''), b))
    return found


def find(text=None, desc=None, prefix=False, required=True):
    for t, d, _, b in nodes():
        if text is not None and (t.startswith(text) if prefix else t == text) or desc is not None and d == desc:
            return b
    if required:
        raise RuntimeError(f'Not on screen: {text or desc}')
    return None


def tap(bounds, wait=1.2):
    adb('shell', 'input', 'tap', str((bounds[0] + bounds[2]) // 2), str((bounds[1] + bounds[3]) // 2))
    time.sleep(wait)


def swipe_up(pixels=900):
    adb('shell', 'input', 'swipe', '1040', '1700', '1040', str(1700 - pixels), '700')
    time.sleep(1.2)


def top():
    for _ in range(5):
        adb('shell', 'input', 'swipe', '1040', '500', '1040', '2000', '200')
    time.sleep(1.2)


def bring_up(text, y=330, prefix=False):
    """Scrolls the page until [text] sits near the top of the screen."""
    for _ in range(8):
        b = find(text=text, prefix=prefix, required=False)
        if b and b[1] < y + 120:
            return b
        if b:
            adb('shell', 'input', 'swipe', '1040', str(b[1]), '1040', str(y), '900')
            time.sleep(1.2)
        else:
            swipe_up()
    return find(text=text, prefix=prefix)


def install(apk_dir_or_file, reset=True):
    apk = Path(apk_dir_or_file)
    if apk.is_dir():
        apk = next(p for p in (apk / 'phone-debug.apk', apk / 'glucowatch-phone-debug.apk') if p.is_file())
    adb('uninstall', ps.PKG, check=False)
    adb('install', '-r', str(apk))
    if reset:
        adb('shell', 'pm', 'clear', ps.PKG)


def launch(*extra, stop=True):
    adb('shell', 'am', 'start', *(['-S'] if stop else []), '-W', '-n', f'{ps.PKG}/.MainActivity', *extra)
    time.sleep(4)


def chart_y():
    """The middle of the glucose lane: under the cursor readout ("Now ·", "Earlier, at" ...)."""
    for t, _, _, b in nodes():
        if t.startswith(('Now ·', 'Earlier, at', 'Later, at')):
            return b[3] + 260
    raise RuntimeError('No cursor readout on screen')


def drag(x0, x1, y, ms='300'):
    adb('shell', 'input', 'swipe', str(x0), str(y), str(x1), str(y), ms)
    time.sleep(0.8)


def gif(frames, name):
    images = [Image.open(OUT / f'{f}.png').convert('RGB') for f in frames]
    small = [im.resize((432, round(im.height * 432 / im.width)), Image.Resampling.LANCZOS) for im in images]
    small[0].save(OUT / f'{name}.gif', save_all=True, append_images=small[1:], duration=350, loop=0, optimize=True)
    print(f'[my view] {name}.gif', flush=True)


def overview(names, title):
    width = 300
    height = round(2340 * width / 1080)
    gap = 20
    canvas = Image.new('RGB', (gap + len(names) * (width + gap), height + 90), (0, 0, 0))
    draw = ImageDraw.Draw(canvas)
    path = Path('/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf')
    font = ImageFont.truetype(str(path), 16) if path.exists() else ImageFont.load_default()
    for i, name in enumerate(names):
        image = Image.open(OUT / f'{name}.png').convert('RGB').resize((width, height), Image.Resampling.LANCZOS)
        x = gap + i * (width + gap)
        draw.text((x, 25), name, font=font, fill=(230, 237, 240))
        canvas.paste(image, (x, 65))
    canvas.save(OUT / f'{title}.png', optimize=True)


def before(apk):
    """The old Home, from a build of the main branch: the tap paths' starting screens."""
    install(apk)
    launch()
    ps.shot('before-fresh-install')
    launch('--es', 'source', 'DEMO')
    time.sleep(3)
    ps.shot('before-launch')
    swipe_up(); ps.shot('before-scroll-1')
    swipe_up(); ps.shot('before-scroll-2')
    swipe_up(); ps.shot('before-scroll-3')
    adb('shell', 'settings', 'put', 'system', 'font_scale', '1.3')
    launch('--es', 'source', 'DEMO')
    ps.shot('before-launch-font-1.3')
    adb('shell', 'settings', 'put', 'system', 'font_scale', '1.0')
    adb('shell', 'am', 'force-stop', ps.PKG)
    overview(['before-fresh-install', 'before-launch', 'before-scroll-1', 'before-scroll-2', 'before-scroll-3',
              'before-launch-font-1.3'], 'overview-before')


def after():
    # A font scale left from the before captures would stick to the next process: reset it and wait.
    adb('shell', 'settings', 'put', 'system', 'font_scale', '1.0')
    time.sleep(3)
    install(APK)
    # A1, case 1: a fresh offline install. No source, no demo: nothing made up, nothing labelled.
    launch()
    ps.shot('after-fresh-install')
    bring_up('My view')
    ps.shot('after-fresh-install-lanes')
    # A1, case 2: demo chosen (as from Connect): every value labelled DEMO.
    launch('--es', 'source', 'DEMO')
    time.sleep(3)
    # The rest shows My view as Home, as chosen in its settings (the default Home is the glucose dashboard).
    choose_home('My view')
    launch()
    ps.shot('after-launch')
    swipe_up(); ps.shot('after-scroll-1')
    swipe_up(); ps.shot('after-scroll-2')
    swipe_up(); ps.shot('after-scroll-3')
    top()
    bring_up('My view')
    ps.shot('after-lanes-insulin-off')
    # The cursor from history into forecast time.
    y = chart_y()
    left, right = 60, 1015
    xs = [left + (right - left) * i // 13 for i in range(14)]
    frames = []
    tap([xs[0], y, xs[0], y], wait=0.8)
    ps.shot('drag-00'); frames.append('drag-00')
    for i in range(1, len(xs)):
        drag(xs[i - 1], xs[i], y)
        ps.shot(f'drag-{i:02d}'); frames.append(f'drag-{i:02d}')
    gif(frames, 'cursor-drag')
    # Review addition 1: a history cursor, then Glucose, then Home: back on now.
    drag(xs[-1], left + (right - left) * 35 // 100, y, '600')
    ps.shot('after-cursor-history')
    ps.select_tab('Glucose'); time.sleep(1)
    ps.shot('after-glucose-tab')
    ps.select_tab('Home'); time.sleep(1.5)
    bring_up('My view')
    ps.shot('after-history-glucose-home')
    # ...and a forecast cursor, then Trials (a screen of its own), then Home.
    y = chart_y()
    drag(left + (right - left) // 2, right - 20, y, '600')
    ps.shot('after-cursor-forecast')
    ps.select_tab('Trials'); time.sleep(2)
    ps.shot('after-trials')
    ps.select_tab('Home'); time.sleep(2)
    bring_up('My view')
    ps.shot('after-forecast-trials-home')
    # Settings, a reorder, and one Back to Home.
    tap(find(text='Edit tracks'))
    ps.shot('after-settings')
    steps = find(desc='Drag to reorder Steps')
    heart = find(desc='Drag to reorder Heart rate')
    cx = (steps[0] + steps[2]) // 2
    adb('shell', 'input', 'swipe', str(cx), str((steps[1] + steps[3]) // 2), str(cx), str(heart[1] + 10), '1500')
    time.sleep(1)
    ps.shot('after-settings-reordered')
    adb('shell', 'input', 'keyevent', 'KEYCODE_BACK'); time.sleep(1.5)
    ps.shot('after-settings-one-back')
    # Review round 3: heart rate first with glucose ticked, at rest: "Now" is the clock's now for every lane.
    bring_up('My view')
    tap(find(text='Edit tracks'))
    heart = find(desc='Drag to reorder Heart rate')
    glucose = find(desc='Drag to reorder Glucose')
    cx = (heart[0] + heart[2]) // 2
    adb('shell', 'input', 'swipe', str(cx), str((heart[1] + heart[3]) // 2), str(cx), str(glucose[1] - 20), '1800')
    time.sleep(1)
    ps.shot('after-settings-heart-first')
    tap(bring_up('Show in My view', y=1200))
    bring_up('My view')
    ps.shot('after-heart-first-rest')
    # ...and the same with glucose unticked.
    tap(find(text='Edit tracks'))
    tap(find(desc='Show Glucose'), wait=0.5)
    tap(bring_up('Show in My view', y=1200))
    bring_up('My view')
    ps.shot('after-heart-first-no-glucose')
    tap(find(text='Edit tracks'))
    tap(find(desc='Show Glucose'), wait=0.5)
    adb('shell', 'input', 'keyevent', 'KEYCODE_BACK'); time.sleep(1)
    # Heart rate only.
    bring_up('My view')
    tap(find(text='Edit tracks'))
    for name in ('Glucose', 'Steps', 'Meals', 'Model forecast'):
        tap(find(desc=f'Show {name}'), wait=0.5)
    ps.shot('after-settings-heart-only')
    tap(bring_up('Show in My view', y=1200))
    bring_up('My view')
    ps.shot('after-heart-only')
    # Back to the defaults, with the reorder kept: the order survives a restart.
    tap(find(text='Edit tracks'))
    for name in ('Glucose', 'Steps', 'Meals', 'Model forecast'):
        tap(find(desc=f'Show {name}'), wait=0.5)
    adb('shell', 'input', 'keyevent', 'KEYCODE_BACK'); time.sleep(1)
    launch()
    bring_up('My view')
    ps.shot('after-restart-order-kept')
    # Large text: the DEMO label at the top, the time axis pinned at the bottom of the screen.
    adb('shell', 'settings', 'put', 'system', 'font_scale', '1.3')
    launch()
    ps.shot('after-launch-font-1.3')
    bring_up('My view')
    ps.shot('after-lanes-font-1.3')
    adb('shell', 'settings', 'put', 'system', 'font_scale', '1.0')
    # A1, case 3: a real source after the demo (Nightscout, no address yet): no demo values, no DEMO label.
    launch('--es', 'source', 'NIGHTSCOUT')
    time.sleep(3)
    ps.shot('after-real-source-after-demo')
    bring_up('My view')
    ps.shot('after-real-source-after-demo-lanes')
    # The other tabs still open.
    launch('--es', 'source', 'DEMO')
    for tab in ('Glucose', 'Connect', 'Model', 'Analysis', 'Alarms'):
        ps.select_tab(tab)
        time.sleep(1)
        ps.shot(f'tab-{tab.lower()}')
    overview(['after-fresh-install', 'after-launch', 'after-scroll-1', 'after-scroll-2', 'after-scroll-3',
              'after-launch-font-1.3'], 'overview-after')
    overview(['after-lanes-insulin-off', 'after-cursor-history', 'after-history-glucose-home', 'after-cursor-forecast',
              'after-forecast-trials-home', 'after-heart-first-rest', 'after-heart-first-no-glucose', 'after-heart-only',
              'after-lanes-font-1.3'], 'overview-lanes')
    overview(['after-settings', 'after-settings-reordered', 'after-settings-one-back', 'after-settings-heart-only',
              'after-restart-order-kept'], 'overview-settings')
    overview(['after-fresh-install', 'after-fresh-install-lanes', 'after-launch', 'after-real-source-after-demo',
              'after-real-source-after-demo-lanes'], 'overview-demo-states')
    overview(['after-glucose-tab', 'tab-glucose', 'tab-connect', 'tab-model', 'tab-analysis', 'tab-alarms'], 'overview-tabs')


def radio(label):
    for t, _, cls, b in nodes():
        if t == label and cls.endswith('RadioButton'):
            return b
    raise RuntimeError(f'No option on screen: {label}')


def radio_checked(label):
    adb('shell', 'uiautomator', 'dump', '/sdcard/window.xml')
    tree = ET.fromstring(adb('shell', 'cat', '/sdcard/window.xml'))
    return any(n.attrib.get('text') == label and n.attrib.get('class', '').endswith('RadioButton')
               and n.attrib.get('checked') == 'true' for n in tree.iter('node'))


def open_my_view():
    """My view is Home when chosen, else the second tab under its own name."""
    if find(text='My view', required=False) and not find(text='Edit tracks', required=False):
        ps.select_tab('My view'); time.sleep(1.5)
    bring_up('Edit tracks', y=500)


def choose_home(label):
    open_my_view()
    tap(find(text='Edit tracks'))
    bring_up('Home screen', y=900)
    tap(radio(label), wait=0.8)
    adb('shell', 'input', 'keyevent', 'KEYCODE_BACK'); time.sleep(1)


def start_tab():
    """Anton's ask: a Home screen choice, Glucose by default, or My view."""
    install(APK)
    launch('--es', 'source', 'DEMO')
    time.sleep(3)
    ps.shot('home-default-glucose')
    ps.select_tab('My view'); time.sleep(1.5)
    ps.shot('home-default-second-tab')
    bring_up('Edit tracks', y=500)
    tap(find(text='Edit tracks'))
    bring_up('Home screen', y=900)
    time.sleep(1.5)  # let the scroll settle before reading where the option is
    ps.shot('home-settings')
    tap(radio('My view'), wait=1.5)
    if not radio_checked('My view'):
        raise RuntimeError('The My view option did not take the tap')
    ps.shot('home-settings-my-view')
    adb('shell', 'input', 'keyevent', 'KEYCODE_BACK'); time.sleep(1)
    launch()
    ps.shot('home-my-view')
    ps.select_tab('Glucose'); time.sleep(1.5)
    ps.shot('home-my-view-second-tab')
    overview(['home-default-glucose', 'home-default-second-tab', 'home-settings', 'home-settings-my-view',
              'home-my-view', 'home-my-view-second-tab'], 'overview-home-choice')


def android_proxy():
    """Where the network reaches the web only through a proxy (the cluster's nodes), Android gets it as its own
    setting, which it reads at start-up: set, then the device restarts. The emulator's own proxy is not enough."""
    import os, urllib.parse
    through = urllib.parse.urlsplit(next((os.environ[k] for k in ('https_proxy', 'HTTPS_PROXY', 'http_proxy', 'HTTP_PROXY')
                                          if os.environ.get(k)), '')).netloc
    if not through:
        return
    host, _, port = through.rpartition(':')
    keys = ('global_http_proxy_host', 'global_http_proxy_port', 'global_http_proxy_exclusion_list')
    if adb('shell', 'settings', 'get', 'global', keys[0], check=False).strip() == host:
        return
    for key, value in zip(keys, (host, port, 'localhost,127.0.0.1')):
        adb('shell', 'settings', 'put', 'global', key, value)
    adb('reboot')
    time.sleep(10)
    for _ in range(100):
        if adb('shell', 'getprop', 'sys.boot_completed', check=False).strip() == '1':
            time.sleep(8)
            return
        time.sleep(3)
    raise RuntimeError('The phone did not come back after the restart that applies the proxy')


def real():
    """Livia's published Nocturne record (the owner's default for pictures shown to people): no DEMO anywhere."""
    android_proxy()
    install(APK)
    ps.start_source('nocturne')
    time.sleep(4)
    ps.shot('real-home-glucose')
    ps.select_tab('My view'); time.sleep(2)
    bring_up('Edit tracks', y=500)
    ps.shot('real-my-view')
    y = chart_y()
    tap([380, y, 380, y], wait=1)
    ps.shot('real-cursor-history')
    tap([1000, y, 1000, y], wait=1)
    ps.shot('real-cursor-forecast')
    choose_home('My view')
    launch()
    ps.shot('real-home-my-view')
    overview(['real-home-glucose', 'real-my-view', 'real-cursor-history', 'real-cursor-forecast', 'real-home-my-view'],
             'overview-real')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--keep', action='store_true')
    parser.add_argument('--real', action='store_true', help="Livia's public Nocturne record instead of demo data")
    parser.add_argument('--start-tab', action='store_true', help='Only the start-tab choice (Home or Glucose)')
    parser.add_argument('--before', type=Path, help='The old Home: a debug APK built from the main branch')
    args = parser.parse_args()
    OUT.mkdir(parents=True, exist_ok=True)
    for old in OUT.glob('*'):
        if not (args.start_tab or args.real):
            old.unlink()
    ps.boot()
    try:
        adb('shell', 'settings', 'put', 'system', 'font_scale', '1.0', check=False)
        if args.real:
            real()
        elif args.start_tab:
            start_tab()
        else:
            if args.before:
                before(args.before)
            after()
    finally:
        adb('shell', 'settings', 'put', 'system', 'font_scale', '1.0', check=False)
        if not args.keep:
            adb('emu', 'kill', check=False)
            wait_until_closed(ps.PORT)


if __name__ == '__main__':
    main()
