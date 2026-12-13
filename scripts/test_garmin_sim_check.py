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


def got(text, since=None):
    return check.summary(check.read_log(text, since))


def without(text, part):
    return '\n'.join(l for l in text.splitlines() if part not in l)


def test_log_lines_are_timed_from_the_first_and_other_tags_left_out():
    lines = check.read_log(good_log())
    assert len(lines) == 12
    assert lines[0] == (0.0, 'I', 'Connect IQ ready (TETHERED)')
    assert lines[3][0] == pytest.approx(31.887) and lines[3][2] == 'Simulator: CONNECTED'


def test_a_log_over_new_year_keeps_counting_up():
    text = ('12-31 23:59:50.000 I/GlucoGarmin(1): Connect IQ ready (TETHERED)\n'
            '01-01 00:00:10.000 I/GlucoGarmin(1): Simulator: CONNECTED')
    assert [seconds for seconds, _, _ in check.read_log(text)] == [0.0, 20.0]
    assert [seconds for seconds, _, _ in check.read_log(text, '12-31 23:59:55')] == [0.0]


def test_lines_from_before_the_run_are_dropped():
    # The log could not be cleared: yesterday's good run is still in it, and today's run connected to nothing.
    assert check.read_log(good_log(), '12-12 11:40:00') == []
    problems = check.verdict(got(good_log(), '12-12 11:40:00'), A)
    assert any('did not come up tethered' in problem for problem in problems) and any('never connected' in problem for problem in problems)


def test_the_app_id_is_read_from_the_manifest():
    manifest = '<iq:manifest><iq:application id="677e1631-f1ad-41d0-87d6-edd9d44ac1dd" type="watch-app" name="@Strings.AppName">'
    assert check.app_id(manifest) == A
    with pytest.raises(ValueError):
        check.app_id('<iq:manifest></iq:manifest>')


def test_the_run_of_the_working_bridge_passes():
    seen = got(good_log())
    assert seen['mode'] == 'TETHERED' and seen['connections'] == [[pytest.approx(31.887), pytest.approx(163.795)]]
    assert {app: len(times) for app, times in seen['sent'].items()} == {A: 3, B: 3}
    assert seen['received'] == {} and seen['failed'] == [] and seen['stray'] == [] and seen['warnings'] == []
    assert check.verdict(seen, A) == []


def test_the_data_field_answering_alone_is_no_pass():
    problems = check.verdict(got(without(good_log(), A)), A)
    assert len(problems) == 1 and 'answered no snapshot' in problems[0] and B in problems[0]


def test_two_callbacks_a_millisecond_apart_and_a_dropped_link_are_no_pass():
    text = '\n'.join([
        line('33:38.069', 'Connect IQ ready (TETHERED)'),
        line('34:09.956', 'Simulator: CONNECTED'),
        line('34:09.996', f'Sent to Simulator {A}: SUCCESS'),
        line('34:09.997', f'Sent to Simulator {A}: SUCCESS'),
        line('34:09.999', 'Simulator: NOT_CONNECTED'),
    ])
    problems = check.verdict(got(text), A)
    assert any('lasted 0 s' in problem for problem in problems)
    assert any('no further snapshot' in problem for problem in problems)


def test_a_second_answer_soon_after_the_first_is_not_the_later_round():
    text = '\n'.join(good_log().splitlines()[:8]) + '\n' + line('34:20.000', f'Sent to Simulator {A}: SUCCESS') \
        + '\n' + line('36:21.864', 'Simulator: NOT_CONNECTED')
    problems = check.verdict(got(text), A)
    assert problems == ['the watch app answered no further snapshot 25 s or more after the first']


def test_an_answer_outside_a_connection_or_from_another_watch_is_named():
    late = good_log() + '\n' + line('36:30.000', f'Sent to Simulator {A}: SUCCESS')
    assert any('outside a connection' in problem for problem in check.verdict(got(late), A))
    other = good_log().replace(f'35:40.159 I/GlucoGarmin(18220): Sent to Simulator {A}', f'35:40.159 I/GlucoGarmin(18220): Sent to Forerunner {A}')
    assert any('outside a connection' in problem for problem in check.verdict(got(other), A))


def during(text, extra):
    """[extra] put inside the connection, just before it ends."""
    end = line('36:21.864', 'Simulator: NOT_CONNECTED')
    return text.replace(end, extra + '\n' + end)


def test_messages_from_the_watch_app_are_counted_and_may_be_required():
    quiet = got(good_log())
    assert any('no message from the watch app' in problem for problem in check.verdict(quiet, A, expect_from_watch=True))
    heard = got(during(good_log(), line('35:00.000', f'From Simulator, app {A}: 2 message(s)')
                       + '\n' + line('35:00.010', 'From Simulator (88 chars, message 1): hello, answered')))
    assert len(heard['received'][A]) == 2
    assert check.verdict(heard, A, expect_from_watch=True) == []


def test_the_simulator_link_names_no_app_and_still_counts():
    heard = got(during(good_log(), line('35:00.000', 'From Simulator, app SIMULATOR: 1 message(s)')))
    assert check.verdict(heard, A, expect_from_watch=True) == []
    late = got(good_log() + '\n' + line('36:30.000', 'From Simulator, app SIMULATOR: 1 message(s)'))
    assert any('no message from the watch app' in problem for problem in check.verdict(late, A, expect_from_watch=True))


@pytest.mark.parametrize('text', [
    during(good_log(), line('35:00.000', f'From Other, app {A}: 1 message(s)')),        # another device
    during(good_log(), line('35:00.000', f'From Simulator, app {B}: 1 message(s)')),    # the data field only
    good_log() + '\n' + line('36:30.000', f'From Simulator, app {A}: 1 message(s)'),    # after the link dropped
    # a second, short connection of another device, or of the same one, carries the only message
    good_log() + '\n' + line('36:40.000', 'Other: CONNECTED') + '\n' + line('36:41.000', f'From Other, app {A}: 1 message(s)')
    + '\n' + line('36:43.000', 'Other: NOT_CONNECTED'),
    good_log() + '\n' + line('36:40.000', 'Simulator: CONNECTED') + '\n' + line('36:41.000', f'From Simulator, app {A}: 1 message(s)')
    + '\n' + line('36:43.000', 'Simulator: NOT_CONNECTED'),
])
def test_a_message_from_elsewhere_is_no_message_from_the_watch_app(text):
    assert any('no message from the watch app' in problem for problem in check.verdict(got(text), A, expect_from_watch=True))


def test_busiest_minute_counts_a_sliding_window():
    assert check.busiest_minute([]) == 0
    assert check.busiest_minute([0, 30, 59.9, 60, 61, 200]) == 4   # 30 to 61; the one at 0 is a full minute before 60
    assert check.busiest_minute([0, 60, 120]) == 1


def test_rounds_count_close_answers_once():
    assert check.rounds([10.0, 10.001, 40.1, 40.9, 100.0]) == [10.0, 40.1, 100.0]


def test_a_flood_is_a_failure():
    flood = good_log().replace(line('36:21.864', 'Simulator: NOT_CONNECTED'),
                               '\n'.join(line(f'35:41.{i:03d}', f'Sent to Simulator {A}: SUCCESS') for i in range(115))
                               + '\n' + line('36:21.864', 'Simulator: NOT_CONNECTED'))
    problems = check.verdict(got(flood), A)
    assert len(problems) == 1 and A in problems[0] and 'within a minute' in problems[0]


@pytest.mark.parametrize('change, word', [
    (lambda t: t.replace('(TETHERED)', '(WIRELESS)'), 'did not come up tethered'),
    (lambda t: t.replace('Simulator: CONNECTED', 'Simulator: NOT_PAIRED'), 'never connected'),
    (lambda t: t.replace(f'34:09.996 I/GlucoGarmin(18220): Sent to Simulator {A}: SUCCESS', '34:09.996 I/GlucoGarmin(18220): nothing'),
     'within 5 s of connecting'),
    (lambda t: t.replace(f'35:40.159 I/GlucoGarmin(18220): Sent to Simulator {B}: SUCCESS',
                         f'35:40.159 I/GlucoGarmin(18220): Sent to Simulator {B}: FAILURE_DURING_TRANSFER'), 'not delivered'),
    (lambda t: t + '\n' + line('35:50.000', 'Sending failed (fresh data)', 'W'), 'warning in the log'),
])
def test_each_fault_is_named(change, word):
    problems = check.verdict(got(change(good_log())), A)
    assert any(word in problem for problem in problems), problems


def test_the_watch_app_is_seen_loaded_only_by_a_file_of_its_own():
    fresh = '/tmp/com.garmin.connectiq/GARMIN/APPS/DATA/GLUCO-FR265.IDX\n/tmp/com.garmin.connectiq/GARMIN/sys.nfm\n'
    assert check.loaded(fresh, '/work/bin/gluco-fr265.prg')
    assert not check.loaded('/tmp/com.garmin.connectiq/GARMIN/sys.nfm\n', '/work/bin/gluco-fr265.prg')
    assert not check.loaded(fresh, '/work/bin/gluco-venu3.prg')
    assert not check.loaded('', '/work/bin/gluco-fr265.prg')
    assert not check.loaded('/tmp/com.garmin.connectiq/GARMIN/APPS/MEDIA/GLUCO-FR265S.PRG\n', '/work/bin/gluco-fr265.prg')


def test_the_driver_quotes_its_paths_names_the_watch_app_and_reports_failures():
    text = check.driver('/opt/connect iq', 'fr265', '/work/gluco-garmin/bin/gluco-fr265.prg', '/out dir', 120, 'emulator-5554', '/sdk/platform-tools')
    assert "'/opt/connect iq'/bin/simulator" in text and "OUT='/out dir'" in text
    assert "-iname 'GLUCO-FR265.*' -delete" in text
    assert "monkeydo /work/gluco-garmin/bin/gluco-fr265.prg fr265" in text and 'timeout 240 ' in text
    assert 'ANDROID_SERIAL=emulator-5554' in text and 'seq 3 11' in text
    assert 'status=3' in text and 'status=4' in text and text.rstrip().endswith('exit $status')
    assert 'fresh-files.txt' in text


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
    for name in ('phone.apk', 'image.sif', 'repo/manifest.xml', 'repo/bin/gluco-fr265.prg', 'sdk/bin/simulator', 'sdk/bin/monkeydo'):
        (tmp_path / name).parent.mkdir(parents=True, exist_ok=True)
        (tmp_path / name).write_bytes(b'<iq:application id="677e1631-f1ad-41d0-87d6-edd9d44ac1dd" type="watch-app">')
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
