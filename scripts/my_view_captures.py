#!/usr/bin/env python3
"""Capture Home (D37: the glucose screen with its summary, lanes, side menu and Customize Home) on the Galaxy
S22-sized emulator, on its own AVD and port so the shared phone AVDs stay free. Also the helpers other capture
scripts import (find a text, tap, scroll, install, launch, give Android the cluster's proxy).

    uv run scripts/my_view_captures.py            # Livia's public Nocturne record, then demo with heart and steps
    uv run scripts/my_view_captures.py --keep     # leave the emulator running

Needs NOCTURNE_URL in .env for the real-data screens (the owner's default for pictures shown to people).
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






def home():
    """The new Home: real data first, then demo with the lanes, the side menu by swipe and Customize Home."""
    android_proxy()
    install(APK)
    if ps.dotenv().get('NOCTURNE_URL'):
        ps.start_source('nocturne'); time.sleep(5); top()
        ps.shot('home-real')
    launch('--es', 'source', 'DEMO'); time.sleep(4)
    ps.shot('home-demo-heart-off')
    tap(bring_up('Add heart rate track', y=900), wait=2)
    top(); time.sleep(1)
    ps.shot('home-demo')
    log = find(text='▴ Log', required=False)
    if log:
        cx, cy = (log[0] + log[2]) // 2, (log[1] + log[3]) // 2
        adb('shell', 'input', 'swipe', str(cx), str(cy), str(cx), str(cy - 500), '400'); time.sleep(1.5)
        ps.shot('home-side-menu-swiped-up')
        down = find(text='▾ Log', required=False)
        if down:
            cx, cy = (down[0] + down[2]) // 2, (down[1] + down[3]) // 2
            adb('shell', 'input', 'swipe', str(cx), str(cy), str(cx), str(cy + 150), '400'); time.sleep(1.5)
            ps.shot('home-side-menu-swiped-down')
    tap(find(text='Customize'), wait=1.5)
    ps.shot('home-customize')
    adb('shell', 'input', 'keyevent', 'KEYCODE_BACK'); time.sleep(1)
    adb('shell', 'settings', 'put', 'system', 'font_scale', '1.3'); time.sleep(2)
    launch(); time.sleep(6); top()
    ps.shot('home-demo-1.3')
    frames = ['home-real', 'home-demo', 'home-side-menu-swiped-up', 'home-customize', 'home-demo-1.3']
    overview([name for name in frames if (OUT / f'{name}.png').is_file()], 'overview-home')


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument('--keep', action='store_true')
    args = parser.parse_args()
    OUT.mkdir(parents=True, exist_ok=True)
    for old in OUT.glob('*'):
        old.unlink()
    ps.boot()
    try:
        adb('shell', 'settings', 'put', 'system', 'font_scale', '1.0', check=False)
        home()
    finally:
        adb('shell', 'settings', 'put', 'system', 'font_scale', '1.0', check=False)
        if not args.keep:
            adb('emu', 'kill', check=False)
            wait_until_closed(ps.PORT)


if __name__ == '__main__':
    main()
