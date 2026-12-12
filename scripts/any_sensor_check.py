#!/usr/bin/env python3
"""Check an on-phone ONNX sensor model end to end on the emulator, against the model's own reference walk.

The app downloads the model from its Hugging Face repository as a person would (Any model, On this phone). It is
handed the author's reference recording (raw sensor events, as the phone records them) through the debug hook,
resamples it, runs the graph and finds the events. The count and mean interval on the screen are compared with
the author's. The emulator's own sensors are not moved, so this checks everything but the recording itself.

    uv run scripts/any_sensor_check.py OWNER/NAME EVENTS.csv REFERENCE.json [--camera] [--no-build] [--keep]

With --camera the model takes the camera (a fingertip over the lens): EVENTS.csv is then `t_ns,red_mean,green_mean,
blue_mean`, and REFERENCE.json gives `beats`, `bpm` and, when the model scores its recordings, `quality`. The heart
rate on the screen must be the reference's, rounded, and the quality within 0.01.

EVENTS.csv has `timestamp_ns,sensor,x,y,z`; REFERENCE.json has `steps` and `mean_interval_s` (or `step_samples` and
`rate_hz`). Output: any-sensor-*.png in the gitignored data/output/screenshots/phone-galaxy-s22/, exit 0 when both
match (the count exactly, the mean interval within 5 ms).
"""
import argparse
import json
import re
import shlex
import subprocess
import sys
import time
from pathlib import Path

import phone_screenshots as phone
from any_phone_check import wait_for
from food_screenshots import tap_text, texts


def main():
    parser = argparse.ArgumentParser(description=__doc__.split('\n')[0])
    parser.add_argument('repo')
    parser.add_argument('events', type=Path)
    parser.add_argument('reference', type=Path)
    parser.add_argument('--camera', action='store_true', help='a camera model fed a fingertip recording')
    parser.add_argument('--video', action='store_true', help='with --camera: EVENTS is a video file, read as the Use a video button reads it')
    parser.add_argument('--lifecycle', action='store_true',
                        help='with --camera: after the result, record and go Home mid-recording, then start and cancel at once; '
                             'the app must come back with no Stop button left and keep running')
    parser.add_argument('--no-build', action='store_true')
    parser.add_argument('--keep', action='store_true')
    args = parser.parse_args()
    reference = json.loads(args.reference.read_text())
    steps = int(reference['beats'] if args.camera else reference['steps'])
    mean = 60.0 / reference['bpm'] if args.camera and 'bpm' in reference else reference.get('mean_interval_s')
    if mean is None:
        samples = reference['step_samples']
        mean = (samples[-1] - samples[0]) / (len(samples) - 1) / reference['rate_hz']
    phone.OUT.mkdir(parents=True, exist_ok=True)
    phone.boot()
    ok = False
    try:
        phone.install(not args.no_build)
        phone.start_source('demo')
        target = 'files/debug-video.mp4' if args.video else 'files/debug-walk.csv'
        command = f'run-as {phone.PKG} sh -c ' + shlex.quote(f'umask 077; cat > {target}')
        subprocess.run([phone.ADB, '-s', phone.SERIAL, 'shell', command], input=args.events.read_bytes(), capture_output=True, check=True)

        def start(*extras):
            phone.adb('shell', 'am', 'start', '-S', '-W', '-n', f'{phone.PKG}/.MainActivity', '--es', 'source', 'DEMO',
                      '--es', 'phoneDestination', 'ANY_MODEL', '--es', 'anyAuto', 'phone', '--es', 'anyHub', args.repo, *extras)
            time.sleep(3)

        start()
        if not tap_text('Download', wait=2):
            raise RuntimeError('No Download button: ' + ' | '.join(texts())[:300])
        ready = ('Start recording', 'Record with the camera')
        seen = wait_for(lambda found: any(r in found for r in ready) or any(t.startswith('⚠') for t in found), 600)
        phone.shot('any-sensor-1-downloaded')
        print('[any sensor] after download: ' + ' | '.join(seen)[:300], flush=True)
        if not any(r in seen for r in ready):
            raise RuntimeError('The model was not installed as a sensor model')

        if args.video:
            start('--es', 'anyVideo', 'debug-video.mp4')
            time.sleep(8)
        else:
            start('--es', 'anyCamera' if args.camera else 'anySensors', 'debug-walk.csv')
        if not tap_text('Run model', wait=1):
            raise RuntimeError('No Run model button: ' + ' | '.join(texts())[:300])
        seen = wait_for(lambda found: any(re.match(r'\d+ \w+s?\b', t) for t in found) or any(t.startswith('⚠') for t in found), 180)
        phone.shot('any-sensor-2-result')
        page = '\n'.join(seen)
        print('[any sensor] result: ' + page[:400].replace('\n', ' / '), flush=True)
        count = re.search(r'^(\d+) \w+', page, re.M)
        shown_mean = re.search(r'Mean \w+ time: ([\d.]+) s', page)
        count_ok = count is not None and int(count.group(1)) == steps
        # The screen rounds the mean interval to 0.01 s; the reference may be a heart rate, so allow that rounding too.
        mean_ok = shown_mean is not None and abs(float(shown_mean.group(1)) - mean) <= 0.006
        if args.camera:
            rate = re.search(r'Heart rate: (\d+) bpm', page)
            rate_ok = rate is not None and int(rate.group(1)) == round(reference['bpm'])
            print(f'[any sensor] heart rate: shown {rate and rate.group(1)} bpm, expected {round(reference["bpm"])}: {"ok" if rate_ok else "OFF"}', flush=True)
            mean_ok = mean_ok and rate_ok
            if 'quality' in reference:
                quality = re.search(r'Quality: ([\d.]+)', page)
                quality_ok = quality is not None and abs(float(quality.group(1)) - reference['quality']) <= 0.01
                print(f'[any sensor] quality: shown {quality and quality.group(1)}, expected {reference["quality"]:.3f}: {"ok" if quality_ok else "OFF"}', flush=True)
                mean_ok = mean_ok and quality_ok
        print(f'[any sensor] count: shown {count and count.group(1)}, expected {steps}: {"ok" if count_ok else "OFF"}', flush=True)
        print(f'[any sensor] mean interval: shown {shown_mean and shown_mean.group(1)} s, expected {mean:.3f} s ± 0.005: '
              f'{"ok" if mean_ok else "OFF"}', flush=True)
        ok = count_ok and mean_ok
        if args.lifecycle and args.camera:
            phone.adb('shell', 'pm', 'grant', phone.PKG, 'android.permission.CAMERA', check=False)
            start()
            # Recording, then Home while it records, then back: the page must offer a new recording, not a stale Stop.
            tap_text('Record with the camera', wait=1)
            time.sleep(3)
            phone.shot('any-sensor-3-recording')
            phone.adb('shell', 'input', 'keyevent', 'KEYCODE_HOME')
            time.sleep(3)
            phone.adb('shell', 'am', 'start', '-W', '-n', f'{phone.PKG}/.MainActivity')
            time.sleep(4)
            back = texts()
            phone.shot('any-sensor-4-after-home')
            # Start and cancel at once, three times: the camera must be released each time and the app keep running.
            for _ in range(3):
                tap_text('Record with the camera', wait=0)
                tap_text('Cancel', wait=0)
            time.sleep(3)
            alive = bool(phone.adb('shell', 'pidof', phone.PKG, check=False).strip())
            phone.shot('any-sensor-5-after-cancels')
            stale = 'Stop and run' in back
            print(f'[any sensor] after Home: {"stale Stop button" if stale else "no stale Stop"}; '
                  f'after rapid cancels: {"running" if alive else "THE APP STOPPED"}', flush=True)
            ok = ok and not stale and alive
    finally:
        if not args.keep:
            phone.adb('shell', 'run-as', phone.PKG, 'rm', '-f', 'files/debug-walk.csv', 'files/debug-video.mp4', check=False)
    sys.exit(0 if ok else 1)


if __name__ == '__main__':
    main()
