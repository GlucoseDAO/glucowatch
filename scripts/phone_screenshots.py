#!/usr/bin/env python3
"""Capture the phone companion on a Galaxy S22-sized Android emulator.

    uv run scripts/phone_screenshots.py
    uv run scripts/phone_screenshots.py demo --keep
    uv run scripts/phone_screenshots.py --no-build

The debug APK takes source defaults from .env. No credential is sent through adb arguments.
Real-data captures stay under gitignored data/output/screenshots/phone-galaxy-s22/.
"""
import argparse
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont

from screenshots import dotenv, sdk_dir, install_model_bundle
from emulator_tools import sdk_tool, start_emulator, wait_until_closed

ROOT = Path(__file__).resolve().parent.parent
SDK = sdk_dir()
ADB = sdk_tool(SDK, 'platform-tools/adb')
EMULATOR = sdk_tool(SDK, 'emulator/emulator')
AVDMANAGER = sdk_tool(SDK, 'cmdline-tools/latest/bin/avdmanager')
IMAGE = 'system-images;android-36;default;x86_64'
AVD = 'glucowatch_phone'
# Console 5554 puts adb on 5555, inside the emulator's supported range [5555, 5586].
# 5590 put adb on 5591, outside that range, and logcat stopped answering. The watch
# emulators in screenshots.py use 5580, 5582 and 5584, so this stays clear of them.
PORT = 5554
SERIAL = f'emulator-{PORT}'
PKG = 'io.github.antonkulaga.glucowatch.phone'
OUT = ROOT / 'data/output/screenshots/phone-galaxy-s22'
# nocturne: the public Nocturne share link in .env NOCTURNE_URL (the owner's default for screenshots, 2026-12-12).
SCENARIOS = ('demo', 'dexcom', 'nightscout', 'nocturne')


def adb(*args, check=True, binary=False):
    result = subprocess.run([ADB, '-s', SERIAL, *args], capture_output=True, timeout=90)
    if check and result.returncode:
        raise RuntimeError(result.stderr.decode(errors='replace').strip())
    return result.stdout if binary else result.stdout.decode(errors='replace')


def running():
    return f'{SERIAL}\tdevice' in subprocess.run([ADB, 'devices'], capture_output=True, text=True, timeout=15).stdout


def ensure_avd():
    avd_dir = Path.home() / '.android/avd' / f'{AVD}.avd'
    if not avd_dir.is_dir():
        if not (SDK / Path(*IMAGE.split(';'))).is_dir():
            sys.exit(f'Install the Android image: sdkmanager "{IMAGE}"')
        subprocess.run([AVDMANAGER, 'create', 'avd', '-n', AVD, '-k', IMAGE,
                        '-d', 'pixel_7', '--force'], input=b'no\n', check=True, capture_output=True)
    # Galaxy S22: 1080 × 2340. Logical density approximates the phone's 425 ppi panel.
    config = avd_dir / 'config.ini'
    desired = {'hw.lcd.width': '1080', 'hw.lcd.height': '2340', 'hw.lcd.density': '425'}
    lines = [line for line in config.read_text().splitlines()
             if line.split('=')[0].strip() not in desired]
    config.write_text('\n'.join(lines + [f'{k} = {v}' for k, v in desired.items()]) + '\n')


def boot():
    process = None
    if not running():
        ensure_avd()
        print(f'[phone screenshots] booting {AVD} on {SERIAL}', flush=True)
        process, log_path = start_emulator(SDK, AVD, PORT, disable_guest_angle=True)
    deadline = time.time() + 240
    while time.time() < deadline:
        if process is not None and process.poll() is not None:
            sys.exit(f'Phone emulator exited with code {process.returncode}; see {log_path}')
        if running() and adb('shell', 'getprop', 'sys.boot_completed', check=False).strip() == '1':
            break
        time.sleep(2)
    else:
        if process is not None:
            process.terminate()
        sys.exit('Phone emulator did not boot within 4 minutes; see data/output/emulator/')
    adb('shell', 'wm', 'size', '1080x2340')
    adb('shell', 'wm', 'density', '425')
    # Wait for Android's window manager to finish applying the override before capturing.
    deadline = time.time() + 20
    while time.time() < deadline:
        frame = adb('exec-out', 'screencap', '-p', binary=True)
        from io import BytesIO
        if Image.open(BytesIO(frame)).size == (1080, 2340):
            break
        time.sleep(1)
    else:
        raise RuntimeError('Phone emulator did not apply the Galaxy S22 display size')
    adb('shell', 'settings', 'put', 'system', 'time_12_24', '24', check=False)
    adb('shell', 'dumpsys', 'battery', 'unplug', check=False)
    adb('shell', 'dumpsys', 'battery', 'set', 'level', '80', check=False)


def install(build, reset=True):
    if build:
        subprocess.run([str(ROOT / ('gradlew.bat' if sys.platform == 'win32' else 'gradlew')), '-q', '--console=plain', ':phone:assembleDebug'],
                       cwd=ROOT, check=True)
    debug_dir = ROOT / 'phone/build/outputs/apk/debug'
    apk = next((debug_dir / name for name in ('phone-debug.apk', 'glucowatch-phone-debug.apk')
                if (debug_dir / name).is_file()), debug_dir / 'phone-debug.apk')
    if not apk.is_file():
        sys.exit(f'Missing {apk}; build the debug APK first')
    try:
        adb('install', '-r', str(apk))
    except RuntimeError as e:
        # A release-signed copy (the install pictures put one there) cannot be updated by a debug build.
        if 'INSTALL_FAILED_UPDATE_INCOMPATIBLE' not in str(e):
            raise
        adb('uninstall', PKG, check=False)
        adb('install', '-r', str(apk))
    if reset: adb('shell', 'pm', 'clear', PKG)


def fetched_at():
    xml = adb('shell', 'run-as', PKG, 'cat', 'shared_prefs/cache.xml', check=False)
    match = re.search(r'name="fetchedAt" value="(\d+)"', xml)
    return int(match.group(1)) if match else 0


def start_source(scenario, model_bundle=None, also=None):
    source = {'demo': 'DEMO', 'dexcom': 'SHARE', 'nightscout': 'NIGHTSCOUT', 'nocturne': 'NOCTURNE'}[scenario]
    before = fetched_at()
    args=['shell', 'am', 'start', '-S', '-W', '-n', f'{PKG}/.MainActivity', '--es', 'source', source]
    if scenario == 'nocturne':
        link = dotenv().get('NOCTURNE_URL', '')
        if not link:
            raise RuntimeError('The nocturne scenario needs NOCTURNE_URL in .env')
        args += ['--es', 'nocturneUrl', link]
    if scenario == 'dexcom': args+=['--ez','dexcomNotifications','false']
    if model_bundle and scenario != 'demo': args+=['--ez','importDebugModel','true','--ez','exportDebugSnapshot','true']
    if also: args+=['--es','also',also]
    adb(*args)
    if scenario != 'demo' and not model_bundle:
        deadline = time.time() + 150
        while time.time() < deadline and fetched_at() <= before:
            time.sleep(1)
    time.sleep(3)
    if model_bundle and scenario != 'demo':
        deadline=time.time()+120
        while time.time()<deadline:
            adb('shell','uiautomator','dump','/sdcard/window.xml')
            tree=ET.fromstring(adb('shell','cat','/sdcard/window.xml'))
            labels=[n.attrib.get('text','') for n in tree.iter('node') if n.attrib.get('text') and n.attrib.get('password')!='true']
            if 'Forecast' in labels:
                i=labels.index('Forecast')
                if any(re.fullmatch(r'\d+(?:[.,]\d+)?',x) for x in labels[i+1:i+4]): return
            time.sleep(2)
        raise RuntimeError('No live forecast appeared: check glucose freshness and model compatibility. No prediction screenshot was accepted.')


BAR_LABELS = {'Home', 'Glucose', 'My view', 'Connect', 'Model', 'Analysis', 'Alarms', 'Workouts', 'Trials', 'Any model', 'Export', 'About'}


def select_tab(name):
    # The bottom bar scrolls sideways; an entry off screen is reached by swiping the bar, toward its start, then its end.
    bar_y = None
    for attempt in range(8):
        adb('shell', 'uiautomator', 'dump', '/sdcard/window.xml')
        tree = ET.fromstring(adb('shell', 'cat', '/sdcard/window.xml'))
        for node in tree.iter('node'):
            nums = list(map(int, re.findall(r'\d+', node.attrib.get('bounds', '[0,0][0,0]'))))
            if node.attrib.get('text') == name and nums[1] > 1800 and 40 < (nums[0] + nums[2]) // 2 < 1040:
                adb('shell', 'input', 'tap', str((nums[0] + nums[2]) // 2), str((nums[1] + nums[3]) // 2))
                time.sleep(1)
                return
            if node.attrib.get('text') in BAR_LABELS and bar_y is None:
                nums = list(map(int, re.findall(r'\d+', node.attrib['bounds'])))
                if nums[1] > 1800:   # the bar, not a page's own text of the same name
                    bar_y = (nums[1] + nums[3]) // 2
        if bar_y is None:
            break
        start, end = ('150', '900') if attempt < 3 else ('900', '150')   # toward the start first, then the end
        adb('shell', 'input', 'swipe', start, str(bar_y), end, str(bar_y), '300')
        time.sleep(1)
    raise RuntimeError(f'Could not find {name} tab')


def shot(name):
    path = OUT / f'{name}.png'
    path.write_bytes(adb('exec-out', 'screencap', '-p', binary=True))
    size = Image.open(path).size
    if size != (1080, 2340):
        raise RuntimeError(f'Expected Galaxy S22-size 1080x2340 capture, got {size}')
    print(f'[phone screenshots] {path.relative_to(ROOT)}', flush=True)


def overview(names):
    width = 330
    height = round(2340 * width / 1080)
    gap = 24
    canvas = Image.new('RGB', (gap + len(names) * (width + gap), height + 100), (0, 0, 0))
    draw = ImageDraw.Draw(canvas)
    font_path = '/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf'
    font = ImageFont.truetype(font_path, 22)
    for i, name in enumerate(names):
        image = Image.open(OUT / f'{name}.png').convert('RGB').resize((width, height), Image.Resampling.LANCZOS)
        x = gap + i * (width + gap)
        draw.text((x, 25), name.replace('-', ' ').title(), font=font, fill=(230, 237, 240))
        canvas.paste(image, (x, 75))
    canvas.save(OUT / 'overview.png', optimize=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('scenarios', nargs='*', choices=SCENARIOS)
    parser.add_argument('--no-build', action='store_true')
    parser.add_argument('--keep', action='store_true')
    parser.add_argument('--model-bundle',type=Path,help='Private debug ONNX bundle for real local inference')
    parser.add_argument('--also',choices=['CARELINK','NIGHTSCOUT'],help='The same person’s pump')
    parser.add_argument('--snapshot-out',type=Path,help='Save the actual phone forecast for Wear screenshot transport')
    parser.add_argument('--preserve-settings',action='store_true',help='Keep existing CareLink login and cached history')
    args = parser.parse_args()
    env = dotenv()
    scenarios = args.scenarios or ['demo', 'dexcom', 'nightscout']
    available = []
    for scenario in scenarios:
        if scenario == 'dexcom' and not all(env.get(key) for key in ('DEXCOM_USERNAME', 'DEXCOM_PASSWORD')):
            print('[phone screenshots] skipping Dexcom: username or password is missing')
        elif scenario == 'nightscout' and not env.get('NIGHTSCOUT_URL'):
            print('[phone screenshots] skipping Nightscout: URL is missing')
        else:
            available.append(scenario)
    OUT.mkdir(parents=True, exist_ok=True)
    boot()
    try:
        install(not args.no_build, reset=not args.preserve_settings)
        if args.model_bundle: install_model_bundle(args.model_bundle, PKG, SERIAL)
        captured = []
        for scenario in available:
            start_source(scenario, args.model_bundle, args.also)
            shot(f'{scenario}-today')
            captured.append(f'{scenario}-today')
            if args.model_bundle:
                select_tab('Model'); shot(f'{scenario}-model'); captured.append(f'{scenario}-model'); select_tab('Home')
            if scenario == 'demo':
                adb('shell', 'input', 'swipe', '540', '1910', '540', '900', '450')
                time.sleep(1)
                shot('demo-today-bottom')
                adb('shell', 'input', 'swipe', '540', '600', '540', '2030', '350')
                adb('shell', 'input', 'swipe', '540', '600', '540', '2030', '350')
                time.sleep(1)
                # The bottom bar: Home (My view under the readout), Glucose (the old Home), Connect, Model, Analysis, Alarms.
                for tab in ('Glucose', 'Connect', 'Model', 'Analysis', 'Alarms'):
                    select_tab(tab)
                    shot(f'demo-{tab.lower()}')
        overview(captured)
        if args.snapshot_out:
            payload=adb('exec-out','run-as',PKG,'cat','files/debug-phone-snapshot.json',binary=True)
            import json
            content=json.loads(payload)
            if not content.get('forecast'): raise RuntimeError('No real phone forecast to export')
            args.snapshot_out.parent.mkdir(parents=True,exist_ok=True)
            args.snapshot_out.write_bytes(payload);args.snapshot_out.chmod(0o600)
    finally:
        if not args.keep:
            adb('emu', 'kill', check=False)
            wait_until_closed(PORT)


if __name__ == '__main__':
    main()
