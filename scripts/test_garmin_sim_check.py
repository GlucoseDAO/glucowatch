"""What the Garmin simulator check reads from the phone's log, and that it touches nothing that is no emulator.

    uv run pytest scripts/test_garmin_sim_check.py   (with ANDROID_HOME set: the helpers look for adb)
"""
import sys

import pytest

import garmin_sim_check as check

A, B = '677E1631F1AD41D087D6EDD9D44AC1DD', '477E5C9DD74240D7BADDD3082B587505'


def line(at, message, level='I'):
    return f'12-12 11:{at} {level}/GlucoGarmin(18220): {message}'


def good_log():
    return '\n'.join([
        '--------- beginning of main',
        line('33:38.069', 'Connect IQ ready (TETHERED)'),
        line('33:38.069', 'Known watches: [Simulator]'),
        line('33:40.028', 'Send #1 (fresh data, force=false): 0 devices, from garmin-bridge'),
        line('34:09.956', 'Simulator: CONNECTED'),
        line('34:09.956', 'Send #2 (connected, force=true): 1 devices, from garmin-bridge'),
        line('34:09.996', f'Sent to Simulator {A}: SUCCESS'),
        line('34:09.996', f'Sent to Simulator {B}: SUCCESS'),
        line('34:40.128', f'Sent to Simulator {A}: SUCCESS'),
        line('34:40.128', f'Sent to Simulator {B}: SUCCESS'),
        line('35:40.159', f'Sent to Simulator {A}: SUCCESS'),
        line('35:40.159', f'Sent to Simulator {B}: SUCCESS'),
        line('36:21.864', 'Simulator: NOT_CONNECTED'),
        '12-12 11:36:22.000 I/OtherTag( 1234): Sent to Simulator ' + A + ': FAILURE',
    ])


def got(text):
    return check.summary(check.read_log(text))


def test_log_lines_are_timed_from_the_first_and_other_tags_left_out():
    lines = check.read_log(good_log())
    assert len(lines) == 12
    assert lines[0] == (0.0, 'I', 'Connect IQ ready (TETHERED)')
    assert lines[3][0] == pytest.approx(31.887) and lines[3][2] == 'Simulator: CONNECTED'


def test_a_log_over_new_year_keeps_counting_up():
    text = ('12-31 23:59:50.000 I/GlucoGarmin(1): Connect IQ ready (TETHERED)\n'
            '01-01 00:00:10.000 I/GlucoGarmin(1): Simulator: CONNECTED')
    assert [seconds for seconds, _, _ in check.read_log(text)] == [0.0, 20.0]


def test_the_run_of_the_working_bridge_passes():
    seen = got(good_log())
    assert seen['mode'] == 'TETHERED' and seen['connected'] == pytest.approx(31.887)
    assert {app: len(times) for app, times in seen['sent'].items()} == {A: 3, B: 3}
    assert seen['received'] == 0 and seen['failed'] == [] and seen['warnings'] == []
    assert check.verdict(seen) == []


def test_messages_from_the_watch_are_counted_and_may_be_required():
    quiet = got(good_log())
    assert any('no message from the watch' in problem for problem in check.verdict(quiet, expect_from_watch=True))
    heard = got(good_log() + '\n' + line('35:00.000', f'From Simulator, app {A}: 2 message(s)')
                + '\n' + line('35:00.010', 'From Simulator (88 chars, message 1): hello, answered'))
    assert heard['received'] == 2
    assert check.verdict(heard, expect_from_watch=True) == []


def test_busiest_minute_counts_a_sliding_window():
    assert check.busiest_minute([]) == 0
    assert check.busiest_minute([0, 30, 59.9, 60, 61, 200]) == 4   # 30 to 61; the one at 0 is a full minute before 60
    assert check.busiest_minute([0, 60, 120]) == 1


def test_a_flood_is_a_failure():
    flood = good_log() + '\n' + '\n'.join(line(f'35:41.{i:03d}', f'Sent to Simulator {A}: SUCCESS') for i in range(115))
    problems = check.verdict(got(flood))
    assert len(problems) == 1 and A in problems[0] and 'within a minute' in problems[0]


@pytest.mark.parametrize('change, word', [
    (lambda t: t.replace('(TETHERED)', '(WIRELESS)'), 'did not come up tethered'),
    (lambda t: t.replace('Simulator: CONNECTED', 'Simulator: NOT_PAIRED'), 'never connected'),
    (lambda t: t.replace(f'34:09.996 I/GlucoGarmin(18220): Sent to Simulator {A}: SUCCESS', '34:09.996 I/GlucoGarmin(18220): nothing')
               .replace(f'34:09.996 I/GlucoGarmin(18220): Sent to Simulator {B}: SUCCESS', '34:09.996 I/GlucoGarmin(18220): nothing'),
     'within 5 s of connecting'),
    (lambda t: t.replace(f'35:40.159 I/GlucoGarmin(18220): Sent to Simulator {B}: SUCCESS',
                         f'35:40.159 I/GlucoGarmin(18220): Sent to Simulator {B}: FAILURE_DURING_TRANSFER'), 'not delivered'),
    (lambda t: t + '\n' + line('35:50.000', 'Sending failed (fresh data)', 'W'), 'warning in the log'),
])
def test_each_fault_is_named(change, word):
    problems = check.verdict(got(change(good_log())))
    assert any(word in problem for problem in problems), problems


def test_too_few_rounds_is_a_failure():
    short = '\n'.join(good_log().splitlines()[:8])
    problems = check.verdict(got(short))
    assert len(problems) == 2 and all('1 snapshot(s), expected at least 2' in problem for problem in problems)


def test_the_driver_quotes_its_paths_and_names_the_watch_app():
    text = check.driver('/opt/connect iq', 'fr265', '/work/gluco-garmin/bin/gluco-fr265.prg', '/out dir', 120, 'emulator-5554', '/sdk/platform-tools')
    assert "'/opt/connect iq'/bin/simulator" in text and "OUT='/out dir'" in text
    assert 'APPS/DATA/GLUCO-FR265.*' in text
    assert "monkeydo /work/gluco-garmin/bin/gluco-fr265.prg fr265" in text and 'timeout 240 ' in text
    assert 'ANDROID_SERIAL=emulator-5554' in text and 'seq 3 11' in text


def test_binds_list_each_existing_folder_once(tmp_path):
    (tmp_path / 'a').mkdir()
    assert check.binds(tmp_path / 'a', tmp_path / 'a', tmp_path / 'absent') == str((tmp_path / 'a').resolve())


class FakeAdb:
    def __init__(self):
        self.calls = []

    def __call__(self, serial, *args, check=True, timeout=60):
        self.calls.append((serial, *args))
        return '\n'


def test_a_real_phone_is_refused_before_anything_is_changed(monkeypatch, tmp_path):
    for name in ('phone.apk', 'image.sif', 'repo/bin/gluco-fr265.prg', 'sdk/bin/simulator', 'sdk/bin/monkeydo'):
        (tmp_path / name).parent.mkdir(parents=True, exist_ok=True)
        (tmp_path / name).write_bytes(b'x')
    adb = FakeAdb()
    monkeypatch.setattr(check.p, 'adb', adb)
    base = ['garmin_sim_check.py', str(tmp_path / 'phone.apk'), '--garmin-repo', str(tmp_path / 'repo'), '--sdk', str(tmp_path / 'sdk'),
            '--image', str(tmp_path / 'image.sif'), '--out', str(tmp_path / 'out')]
    for extra, word in ((['--serial', 'R5CW123ABC'], 'not an emulator serial'), ([], 'does not say it is an emulator'),
                        (['--device', 'venu3'], 'Not found')):
        adb.calls.clear()
        monkeypatch.setattr(sys, 'argv', base + extra)
        with pytest.raises(SystemExit) as stopped:
            check.main()
        assert word in str(stopped.value.code)
        assert [call for call in adb.calls if call[1:3] != ('shell', 'getprop')] == []
        assert not (tmp_path / 'out').exists()
