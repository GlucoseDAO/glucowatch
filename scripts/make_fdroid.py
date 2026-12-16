#!/usr/bin/env python3
"""Make the F-Droid commit from a release commit of main (D17): the same tree with the full build taken out.

    uv run scripts/make_fdroid.py SHA                # checks, then commits onto the local fdroid branch
    uv run scripts/make_fdroid.py SHA --dry-run      # only checks, and shows what would change

In a fresh checkout of SHA it deletes every line marked `// full-only`, but only in the files listed below, and
the files that only the full build uses (extra.lock, scripts/fetch_extra.py and the checks of its features). It refuses when a marker sits in
another file, when a listed file has lost its markers, or when anything that names the full build's libraries or
an installer permission is left in a build file. The result is committed onto `fdroid` with two parents, the
previous `fdroid` commit and SHA, so the branch only moves forward. Nothing is pushed or tagged here: build the
result from inside each module with extra/ absent, compare, then tag it (docs/store-publishing.md).
"""
import argparse
import re
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
MARK = '// full-only'
# Where the full build is wired in, and how many marked lines each must have: a change elsewhere is refused.
MARKED = {'settings.gradle.kts': 9, 'phone/settings.gradle.kts': 4, 'phone/build.gradle.kts': 2,
          'app/settings.gradle.kts': 7, 'app/build.gradle.kts': 2}
DELETED = ['extra.lock', 'scripts/fetch_extra.py', 'scripts/check_builds.py',
           'scripts/watch_install_check.py', 'scripts/test_watch_install_check.py',
           'scripts/garmin_sim_check.py', 'scripts/test_garmin_sim_check.py',
           'scripts/watch_self_update_check.py', 'scripts/test_watch_self_update_check.py']
# Build scripts and manifests: code comments may name the extra repository, these may not.
BUILD_FILES = re.compile(r'(\.gradle\.kts|\.gradle|\.xml|\.pro|\.properties|\.toml)$')
FORBIDDEN = ['extra-updater', 'extra-watch-updater', 'watch-updater', 'extra-garmin', 'connectiq', 'com.garmin', 'glucowatch-extra', 'extra/updater', 'REQUEST_INSTALL_PACKAGES', 'INSTALL_PACKAGES',
             'samsung-sensor', 'samsungSensorAar', 'samsung-health-sensor', 'com.samsung.android.service.health', MARK]


def git(*args, cwd=ROOT, check=True):
    return subprocess.run(['git', *args], cwd=cwd, check=check, capture_output=True, text=True).stdout.strip()


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument('sha')
    parser.add_argument('--dry-run', action='store_true')
    args = parser.parse_args()
    sha = git('rev-parse', '--verify', args.sha + '^{commit}')
    work = Path(tempfile.mkdtemp(prefix='fdroid-'))
    problems = []
    try:
        git('worktree', 'add', '--quiet', '--detach', str(work), sha)
        tracked = git('ls-files', cwd=work).splitlines()
        for name in tracked:
            path = work / name
            if not path.is_file() or name in DELETED:
                continue
            try:
                text = path.read_text()
            except UnicodeDecodeError:
                continue
            count = sum(1 for line in text.splitlines() if line.rstrip().endswith(MARK))
            if count and name not in MARKED:
                problems.append(f'{name}: {count} full-only lines in a file not listed in MARKED')
        for name, expected in MARKED.items():
            path = work / name
            lines = path.read_text().splitlines(keepends=True)
            kept = [line for line in lines if not line.rstrip().endswith(MARK)]
            if len(lines) - len(kept) != expected:
                problems.append(f'{name}: {len(lines) - len(kept)} full-only lines, expected {expected}')
            path.write_text(''.join(kept))
        for name in DELETED:
            (work / name).unlink(missing_ok=True)
        if (work / 'extra').exists():
            problems.append('extra/ is in the tree')
        for name in git('ls-files', cwd=work).splitlines():
            path = work / name
            if path.is_file() and BUILD_FILES.search(name):
                text = path.read_text(errors='ignore')
                for word in FORBIDDEN:
                    if word in text:
                        problems.append(f'{name}: still names {word!r}')
        if problems:
            sys.exit('[fdroid] refused:\n  ' + '\n  '.join(problems))
        print('[fdroid] the tree is clean. Changes against', sha[:12] + ':')
        print(git('status', '--short', cwd=work))
        if args.dry_run:
            return
        git('add', '-A', cwd=work)
        tree = git('write-tree', cwd=work)
        previous = git('rev-parse', '--verify', '--quiet', 'refs/heads/fdroid', check=False)
        parents = (['-p', previous] if previous else []) + ['-p', sha]
        commit = git('commit-tree', tree, *parents, '-m', f'F-Droid build of {sha}: the full build taken out (D17)\n\n'
                     f'Generated by scripts/make_fdroid.py from {sha}; never edited or merged by hand.')
        git('update-ref', 'refs/heads/fdroid', commit, *( [previous] if previous else [] ))
        print(f'[fdroid] fdroid is now {commit[:12]}. Build each module from it with extra/ absent, compare, then tag.')
    finally:
        git('worktree', 'remove', '--force', str(work), check=False)
        shutil.rmtree(work, ignore_errors=True)


if __name__ == '__main__':
    main()
