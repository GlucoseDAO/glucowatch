#!/usr/bin/env python3
"""Tell a full phone APK from a free one, and refuse either when it is not what it says (D17).

    uv run scripts/check_builds.py --full FULL.apk --free FREE.apk [--watch-full WFULL.apk --watch-free WFREE.apk]

The full phone APK must carry the updater and the Garmin bridge (their classes, or R8's rewrite of them), the
installer permission and the meta-data channel=full; the full watch APK the watch updater, the permission and the
channel. The free APKs must carry none of them. Each pair must be the same package and version.
Needs Android build-tools (aapt2) under ANDROID_HOME.
"""
import argparse
import os
import re
import subprocess
import sys
import zipfile
from pathlib import Path

PHONE = ('io.github.antonkulaga.glucowatch.phone', {
    'updater': b'io/github/antonkulaga/glucowatch/extra/updater/GitHubUpdates',
    'garmin': b'io/github/antonkulaga/glucowatch/extra/garmin/GarminBridge',
})
WATCH = ('io.github.antonkulaga.glucowatch', {
    'watch updater': b'io/github/antonkulaga/glucowatch/extra/watchupdater/WatchUpdates',
})
CHANNEL = 'io.github.antonkulaga.glucowatch.channel'


def aapt2():
    home = Path(os.environ.get('ANDROID_HOME') or os.environ.get('ANDROID_SDK_ROOT') or '')
    tools = sorted((home / 'build-tools').glob('*/aapt2'))
    if not tools:
        sys.exit('No aapt2: set ANDROID_HOME to an SDK with build-tools')
    return str(tools[-1])


def facts(apk, classes):
    tool = aapt2()
    badging = subprocess.run([tool, 'dump', 'badging', str(apk)], capture_output=True, text=True, check=True).stdout
    manifest = subprocess.run([tool, 'dump', 'xmltree', '--file', 'AndroidManifest.xml', str(apk)], capture_output=True, text=True, check=True).stdout
    with zipfile.ZipFile(apk) as z:
        dex = b''.join(z.read(n) for n in z.namelist() if n.endswith('.dex'))
    package = re.search(r"package: name='([^']+)' versionCode='(\d+)' versionName='([^']+)'", badging)
    return {
        'package': package.group(1), 'code': package.group(2), 'name': package.group(3),
        'installer': 'android.permission.REQUEST_INSTALL_PACKAGES' in badging,
        'channel': CHANNEL in manifest and '"full"' in manifest.split(CHANNEL, 1)[1][:300],
        **{key: name in dex or name.replace(b'/', b'.') in dex for key, name in classes.items()},
    }


def compare(label, package, classes, full_apk, free_apk):
    full, free = facts(full_apk, classes), facts(free_apk, classes)
    problems = []
    for name, f in (('full', full), ('free', free)):
        if f['package'] != package:
            problems.append(f'{label} {name}: package {f["package"]}')
    if (full['code'], full['name']) != (free['code'], free['name']):
        problems.append(f'{label} versions differ: full {full["name"]} ({full["code"]}), free {free["name"]} ({free["code"]})')
    for key in ('installer', 'channel', *classes):
        if not full[key]:
            problems.append(f'{label} full: no {key}')
        if free[key]:
            problems.append(f'{label} free: carries the {key}')
    print(f'[builds] {label} full {full}\n[builds] {label} free {free}')
    return problems


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument('--full', type=Path, required=True)
    parser.add_argument('--free', type=Path, required=True)
    parser.add_argument('--watch-full', type=Path)
    parser.add_argument('--watch-free', type=Path)
    args = parser.parse_args()
    problems = compare('phone', *PHONE, args.full, args.free)
    if args.watch_full or args.watch_free:
        if not (args.watch_full and args.watch_free):
            sys.exit('[builds] give both --watch-full and --watch-free')
        problems += compare('watch', *WATCH, args.watch_full, args.watch_free)
    if problems:
        sys.exit('[builds] refused: ' + '; '.join(problems))
    print('[builds] passed: the full APKs carry their extras, the free ones nothing of them')


if __name__ == '__main__':
    main()
