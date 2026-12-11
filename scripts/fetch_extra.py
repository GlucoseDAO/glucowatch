#!/usr/bin/env python3
"""Fetch the full build's libraries (GlucoseDAO/glucowatch-extra) at the commit extra.lock pins, into extra/.

    uv run scripts/fetch_extra.py            # the pinned commit, into extra/ (gitignored)
    uv run scripts/fetch_extra.py --remove   # back to the free build: extra/ deleted

With extra/ present, Gradle includes its libraries through the lines marked `// full-only` and builds the full app;
without it, the same tree builds the free app F-Droid builds (D17). The F-Droid commit itself is made by
scripts/make_fdroid.py, which removes the marked lines, this script and extra.lock.
GLUCOWATCH_EXTRA_REPO may point at another clone (a local path) for development.
"""
import argparse
import os
import shutil
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
TARGET = ROOT / 'extra'


def pinned():
    values = {}
    for line in (ROOT / 'extra.lock').read_text().splitlines():
        line = line.strip()
        if line and not line.startswith('#') and '=' in line:
            key, value = line.split('=', 1)
            values[key.strip()] = value.strip()
    if len(values.get('commit', '')) != 40:
        sys.exit('extra.lock must pin a full 40-character commit')
    return values.get('repo', ''), values['commit']


def git(*args, cwd=TARGET):
    return subprocess.run(['git', *args], cwd=cwd, check=True, capture_output=True, text=True).stdout.strip()


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument('--remove', action='store_true')
    args = parser.parse_args()
    if args.remove:
        shutil.rmtree(TARGET, ignore_errors=True)
        print('[extra] removed: the next build is the free build')
        return
    repo, commit = pinned()
    repo = os.environ.get('GLUCOWATCH_EXTRA_REPO', repo)
    if not (TARGET / '.git').exists():
        subprocess.run(['git', 'clone', '--quiet', '--no-checkout', repo, str(TARGET)], check=True)
    git('fetch', '--quiet', repo, commit)
    git('checkout', '--quiet', '--detach', commit)
    if git('rev-parse', 'HEAD') != commit:
        sys.exit('[extra] the checkout is not the pinned commit')
    if git('status', '--porcelain'):
        sys.exit('[extra] extra/ has local changes: commit them in glucowatch-extra, or run with --remove first')
    print(f'[extra] glucowatch-extra {commit[:12]} in extra/: the next build is the full build')


if __name__ == '__main__':
    main()
