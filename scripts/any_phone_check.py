#!/usr/bin/env python3
"""Check an on-phone ONNX photo model end to end on the emulator, against the model's own reference pair.

The app downloads the model from its Hugging Face repository as a person would (Any model, On this phone),
runs it on the repository's reference photo, and the numbers on the screen are compared with the expected
values and tolerances the model's authors measured. Needs an emulator that reaches huggingface.co.

    uv run scripts/any_phone_check.py OWNER/NAME|https://…/anymodel.json REFERENCE.png REFERENCE.json [--also PHOTO ...] [--no-build] [--keep]

It first picks the repository from the form's list of the organisation's models, and with --also runs the
model and the meal dialog on further photos, for pictures only: those have no reference values.

REFERENCE.json holds `order`, `expected` and `tolerance` lists. Output: any-phone-*.png in the gitignored
data/output/screenshots/phone-galaxy-s22/, and exit 0 only when every value is within its tolerance and the
meal dialog, asked to estimate the same photo, fills its fields from the same model.
"""
import argparse
import io
import json
import shlex
import subprocess
import sys
import time
from pathlib import Path

from PIL import Image

import phone_screenshots as phone
from food_screenshots import tap_text, texts


def wait_for(done, seconds):
    began, seen = time.time(), []
    while time.time() - began < seconds:
        seen = texts()
        if done(seen):
            break
        time.sleep(2)
    return seen


def tap_containing(part, swipes=5):
    """Tap the first text that contains [part], scrolling the page down to find it."""
    for _ in range(swipes + 1):
        for text in texts():
            if part in text:
                return tap_text(text, wait=2)
        phone.adb('shell', 'input', 'swipe', '540', '1700', '540', '700', '400')
        time.sleep(1.5)
    return False


def place(photo, name):
    """A photo as a JPEG of phone-camera shape in the app's private files."""
    image = Image.open(photo).convert('RGB')
    image.thumbnail((1600, 1600))
    data = io.BytesIO()
    image.save(data, 'JPEG', quality=88)
    command = f'run-as {phone.PKG} sh -c ' + shlex.quote(f'umask 077; cat > files/{name}')
    subprocess.run([phone.ADB, '-s', phone.SERIAL, 'shell', command], input=data.getvalue(), capture_output=True, check=True)


def choose_from_list(repo):
    """Add a model, On this phone, the list of the organisation's models: [repo] must be there and fill the field."""
    phone.adb('shell', 'am', 'start', '-S', '-W', '-n', f'{phone.PKG}/.MainActivity', '--es', 'source', 'DEMO',
              '--es', 'phoneDestination', 'ANY_MODEL', '--es', 'anyAuto', 'form')
    time.sleep(3)
    # The exact label: the note above the form also says "choose On this phone below".
    if not tap_text('On this phone', wait=2) or not tap_containing('Choose one of'):
        print('[any phone] the list button was not found: ' + ' | '.join(texts())[:300], flush=True)
        return False
    name = repo.split('/')[1]
    seen = wait_for(lambda found: any(name in t for t in found) or any(t.startswith(('⚠', 'No model')) for t in found), 90)
    phone.shot('any-phone-0-list')
    print('[any phone] the list: ' + ' | '.join(t for t in seen if '·' in t or t.startswith(('⚠', 'No model')))[:300], flush=True)
    entry = next((t for t in seen if t.startswith(name + ' ·')), None)
    if entry is None or not tap_text(entry, wait=2):
        return False
    phone.shot('any-phone-0b-chosen')
    return repo in texts()


def main():
    parser = argparse.ArgumentParser(description=__doc__.split('\n')[0])
    parser.add_argument('repo')
    parser.add_argument('photo', type=Path)
    parser.add_argument('reference', type=Path)
    parser.add_argument('--also', type=Path, nargs='*', default=[])
    parser.add_argument('--no-build', action='store_true')
    parser.add_argument('--keep', action='store_true')
    args = parser.parse_args()
    reference = json.loads(args.reference.read_text())
    names = reference['order']
    phone.OUT.mkdir(parents=True, exist_ok=True)
    phone.boot()
    ok = False
    try:
        phone.install(not args.no_build)
        phone.adb('shell', 'rm', '-rf', '/sdcard/Download/GlucoPhone', check=False)
        phone.start_source('demo')
        # The photo goes in byte for byte: a re-encoded copy would not give the reference numbers.
        command = f'run-as {phone.PKG} sh -c ' + shlex.quote('umask 077; cat > files/debug-reference.png')
        subprocess.run([phone.ADB, '-s', phone.SERIAL, 'shell', command], input=args.photo.read_bytes(), capture_output=True, check=True)

        def start(*extras):
            phone.adb('shell', 'am', 'start', '-S', '-W', '-n', f'{phone.PKG}/.MainActivity', '--es', 'source', 'DEMO',
                      '--es', 'phoneDestination', 'ANY_MODEL', '--es', 'anyAuto', 'phone', '--es', 'anyHub', args.repo, *extras)
            time.sleep(3)

        # A plain link (https://…/anymodel.json) is not on the organisation's list: it goes straight in.
        chosen = True if args.repo.startswith('https://') else choose_from_list(args.repo)
        print(f'[any phone] chosen from the list in the form: {"ok" if chosen else "OFF"}', flush=True)

        start()
        phone.shot('any-phone-1-before')
        if not tap_text('Download', wait=2):
            raise RuntimeError('No Download button: ' + ' | '.join(texts())[:300])
        began = time.time()
        seen = []
        while time.time() - began < 900:
            seen = texts()
            if 'Take a photo' in seen or any(t.startswith('⚠') for t in seen):
                break
            if int(time.time() - began) % 30 < 4:
                print('[any phone] ' + ' | '.join(t for t in seen if '%' in t or 'MB' in t or '…' in t)[:160], flush=True)
            time.sleep(4)
        print(f'[any phone] download took {time.time() - began:.0f}s; screen: ' + ' | '.join(seen)[:300], flush=True)
        phone.shot('any-phone-2-downloaded')
        if 'Take a photo' not in seen:
            raise RuntimeError('The model was not installed')

        start('--es', 'anyPhoto', 'debug-reference.png')
        if not tap_text('Run model', wait=1):
            raise RuntimeError('No Run model button: ' + ' | '.join(texts())[:300])
        began = time.time()
        while time.time() - began < 180:
            seen = texts()
            if any(n in t for t in seen for n in names) or any(t.startswith('⚠') for t in seen):
                break
            time.sleep(2)
        print(f'[any phone] the run took about {time.time() - began:.0f}s', flush=True)
        phone.shot('any-phone-3-result')
        # Each line on the page is "<name> <value> <unit>"; a reference may name values with or without "_g".
        shown = {}
        for block in seen:
            for line in block.splitlines():
                parts = line.split()
                if len(parts) >= 2:
                    try:
                        # A share is shown as a percentage ("99.96 %"): back to 0..1 for the reference.
                        value = float(parts[1]) / (100 if parts[2:3] == ['%'] else 1)
                        shown[parts[0]] = shown[parts[0].removesuffix('_g')] = value
                    except ValueError:
                        pass
        print(f'[any phone] shown: {shown}', flush=True)
        ok = bool(shown)
        for name, expected, tolerance in zip(reference['order'], reference['expected'], reference['tolerance']):
            value = shown.get(name)
            good = value is not None and abs(value - expected) <= tolerance
            ok = ok and good
            print(f'[any phone] {name}: shown {value}, expected {expected} ± {tolerance}: {"ok" if good else "OFF"}', flush=True)

        # Under the result the page says what the run took: the input, the model opened, the run.
        timing = next((t for t in seen + texts() if 'run took' in t), None)
        print(f'[any phone] timing line: {timing or "OFF"}', flush=True)
        ok = ok and timing is not None

        # The same installed model behind "Estimate" in the meal dialog: the fields must carry its numbers.
        # Only a food model fills meals; for any other model this part is skipped.
        food = {'carbs', 'mass'} <= set(reference['order'])
        if not food:
            print('[any phone] not a food model: the meal dialog part is skipped', flush=True)
        if food:
            phone.adb('shell', 'am', 'start', '-S', '-W', '-n', f'{phone.PKG}/.MainActivity', '--es', 'source', 'DEMO',
                      '--es', 'debugMealPhoto', 'debug-reference.png', '--ez', 'debugMealEstimate', 'true')
            began = time.time()
            while time.time() - began < 180:
                seen = texts()
                if any(t.startswith('⚠') for t in seen):
                    break
                time.sleep(2)
            # Fat, protein and weight stand behind one link (RM28): opened, so the fields can be read.
            tap_containing('Add weight, fat', swipes=1)
            seen = texts()
            phone.shot('any-phone-4-meal')
            print('[any phone] the meal dialog says: ' + ' | '.join(seen)[:500].replace('\n', ' / '), flush=True)
            on_phone = any('made on this phone' in t for t in seen)
            print(f'[any phone] meal dialog estimated on this phone: {"ok" if on_phone else "OFF"}', flush=True)
            ok = ok and on_phone
            fields = {t.strip() for t in seen}
            expected = dict(zip(reference['order'], reference['expected']))
            for name in ('carbs', 'fat', 'protein', 'mass'):
                # The dialog shows whole grams, or one decimal under ten (RM28): within a gram of the reference counts.
                def close(field):
                    try:
                        return abs(float(field) - expected[name]) < 1
                    except ValueError:
                        return False
                good = any(close(field) for field in fields)
                ok = ok and good
                print(f'[any phone] meal dialog {name}: wanted a field within 1 g of {expected[name]}: {"ok" if good else "OFF"}', flush=True)
        ok = ok and chosen

        for number, photo in enumerate(args.also, 1):
            name = f'debug-other-{number}.jpg'
            place(photo, name)
            start('--es', 'anyPhoto', name)
            tap_text('Run model', wait=1)
            seen = wait_for(lambda found: any('mass_g' in t for t in found) or any(t.startswith('⚠') for t in found), 180)
            phone.shot(f'any-phone-5-other-{number}')
            print(f'[any phone] {photo.name}: ' + ' | '.join(t for t in seen if '_g' in t or 'kcal' in t)[:300].replace('\n', ' / '), flush=True)
            phone.adb('shell', 'am', 'start', '-S', '-W', '-n', f'{phone.PKG}/.MainActivity', '--es', 'source', 'DEMO',
                      '--es', 'debugMealPhoto', name, '--ez', 'debugMealEstimate', 'true')
            seen = wait_for(lambda found: any(t.startswith('⚠') for t in found), 180)
            phone.shot(f'any-phone-6-meal-{number}')
            print(f'[any phone] {photo.name}, the meal dialog: ' + ' | '.join(seen)[:300].replace('\n', ' / '), flush=True)
    finally:
        if not args.keep:
            phone.adb('emu', 'kill', check=False)
            phone.wait_until_closed(phone.PORT)
    sys.exit(0 if ok else 1)


if __name__ == '__main__':
    main()
