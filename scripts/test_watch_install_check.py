"""What the Install on watch check reads from screens, and that it changes nothing on a device that is no emulator.

    uv run pytest scripts/test_watch_install_check.py   (with ANDROID_HOME set: the helpers look for adb)
"""
import sys

import pytest

import watch_install_check as check


def node(cls, text='', hint='', bounds='[0,0][10,10]', enabled='true'):
    return f'<node class="{cls}" text="{text}" hint="{hint}" enabled="{enabled}" bounds="{bounds}" />'


EDIT, TEXT = 'android.widget.EditText', 'android.widget.TextView'


def test_fields_come_top_to_bottom_with_the_hint_when_empty():
    xml = (node(EDIT, hint='optional', bounds='[0,900][200,1000]') + node(TEXT, text='Install on watch')
           + node(EDIT, text='123456', hint='123456', bounds='[0,300][200,400]')
           + node(EDIT, text='10.0.2.2:37155', bounds='[0,600][200,700]'))
    assert check.edit_fields(xml) == [('123456', 100, 350), ('10.0.2.2:37155', 100, 650), ('optional', 100, 950)]


def test_pairing_details_take_the_code_and_both_ports():
    main = ['Wireless debugging', 'IP address & Port', '10.0.2.16:41235', 'Pair device with pairing code']
    dialog = ['Pair with device', 'Wi‑Fi pairing code', '482913', 'IP address & Port', '10.0.2.16:37155', 'Cancel']
    assert check.pairing_details(main, dialog) == ('482913', 37155, 41235)


def test_a_six_digit_port_like_run_inside_an_address_is_not_the_code():
    main = ['10.0.2.16:41235']
    dialog = ['IP address & Port 192.168.100.200:37155', 'code', '007311']
    assert check.pairing_details(main, dialog)[0] == '007311'


@pytest.mark.parametrize('main, dialog, missing', [
    ([], ['482913', '10.0.2.16:37155'], 'the connection port'),
    (['10.0.2.16:41235'], ['10.0.2.16:37155'], 'the code'),
    (['10.0.2.16:41235'], ['482913'], 'the pairing port'),
])
def test_pairing_details_say_what_was_not_on_screen(main, dialog, missing):
    with pytest.raises(ValueError, match=missing):
        check.pairing_details(main, dialog)


def test_release_answer_names_both_files_at_the_emulator_host_address():
    answer = check.release_answer('0.1.32', 8765)
    assert answer['tag_name'] == 'v0.1.32' and not answer['draft'] and not answer['prerelease']
    assert [asset['name'] for asset in answer['assets']] == ['glucowatch-full-0.1.32.apk', 'glucowatch-watchface-0.1.32.apk']
    assert answer['assets'][1]['browser_download_url'] == 'http://10.0.2.2:8765/glucowatch-watchface-0.1.32.apk'


def test_locked_fields_are_judged_only_while_a_request_runs():
    three = lambda enabled: ''.join(node(EDIT, enabled=enabled) for _ in range(3))
    running = node(TEXT, text='Pairing…')
    assert check.locked_while_running(three('false') + running) is True
    assert check.locked_while_running(three('true') + running) is False
    assert check.locked_while_running(node(EDIT, enabled='false') * 2 + node(EDIT) + running) is False
    assert check.locked_while_running(node(EDIT, enabled='false') * 2 + running) is False  # a field is missing
    assert check.locked_while_running(three('true') + node(TEXT, text='✓ GlucoWatch 0.1.32')) is None


def test_the_status_is_the_longest_line_with_a_tick_or_a_warning():
    texts = ['Install on watch', '✓ Paired', '✓ GlucoWatch 0.1.32\n⚠ GlucoWatch face: not installed\n\nThe watch has…']
    assert check.status_line(texts) == texts[2]
    assert check.status_line(['Install on watch', 'Pairing…']) == ''


def test_a_removal_question_is_the_button_and_ends_nothing():
    asking = [('⚠ GlucoWatch: not installed', 5, 5), ('REMOVE THE OLD GLUCOWATCH AND INSTALL', 300, 900)]
    assert check.removal_question(asking) == ('REMOVE THE OLD GLUCOWATCH AND INSTALL', 300, 900)
    assert check.removal_question([('Remove the old face and install', 1, 2)]) == ('Remove the old face and install', 1, 2)
    assert check.removal_question([('Install', 1, 2), ('Remove the old phone', 3, 4)]) is None
    assert not check.over(asking)
    assert check.over([('INSTALL AGAIN', 1, 2)]) and check.over([('Try again', 1, 2)])
    assert not check.over([('Install', 1, 2)])


BOTH = {check.APP: '0.1.32', check.FACE: '0.1.32'}


def test_verdict_passes_only_a_whole_install_with_the_expected_questions():
    assert check.verdict('✓ GlucoWatch 0.1.32\n✓ face 0.1.32', BOTH, '0.1.32', 0, 0) == []
    assert check.verdict('✓ both', BOTH, '0.1.32', 2, 2) == []


@pytest.mark.parametrize('result, after, asked, expected, word', [
    (None, BOTH, 0, 0, 'never said'),
    ('✓ GlucoWatch 0.1.32\n⚠ face: not installed', BOTH, 0, 0, 'reported a failure'),
    ('✓ both', {check.APP: '0.1.32', check.FACE: None}, 0, 0, 'watchface is at None'),
    ('✓ both', {check.APP: '0.1.31', check.FACE: '0.1.32'}, 0, 0, 'glucowatch is at 0.1.31'),
    ('✓ both', BOTH, 0, 2, 'asked 0 time'),   # a package under another key was removed without a yes
    ('✓ both', BOTH, 1, 0, 'asked 1 time'),
])
def test_verdict_names_each_problem(result, after, asked, expected, word):
    problems = check.verdict(result, after, '0.1.32', asked, expected)
    assert len(problems) == 1 and word in problems[0]


class FakeAdb:
    def __init__(self, emulator):
        self.emulator, self.calls = emulator, []

    def __call__(self, serial, *args, check=True, timeout=60):
        self.calls.append((serial, *args))
        if args[:2] == ('shell', 'getprop'):
            return ('1' if serial in self.emulator else '') + '\n'
        return ''

    @property
    def changed(self):
        return [call for call in self.calls if call[1:3] != ('shell', 'getprop')]


def run(monkeypatch, tmp_path, adb, *extra):
    release = tmp_path / 'release'
    release.mkdir()
    for name in ('phone.apk', 'release/glucowatch-full-0.1.32.apk', 'release/glucowatch-watchface-0.1.32.apk'):
        (tmp_path / name).write_bytes(b'apk')
    monkeypatch.setattr(check.p, 'adb', adb)
    monkeypatch.setattr(sys, 'argv', ['watch_install_check.py', str(tmp_path / 'phone.apk'), str(release), '0.1.32',
                                      '--out', str(tmp_path / 'out'), *extra])
    with pytest.raises(SystemExit) as stopped:
        check.main()
    return str(stopped.value.code), release


@pytest.mark.parametrize('extra, emulators, word', [
    (('--target', 'R5CW123ABC'), {'emulator-5554'}, 'not an emulator serial'),          # a real watch
    (('--phone', '192.168.1.5:5555'), {'emulator-5558'}, 'not an emulator serial'),      # a real phone
    ((), {'emulator-5554'}, 'does not say it is an emulator'),                           # the target only looks like one
    (('--target', 'emulator-5554'), {'emulator-5554'}, 'two emulators'),
])
def test_nothing_is_changed_unless_both_devices_are_emulators(monkeypatch, tmp_path, extra, emulators, word):
    adb = FakeAdb(emulators)
    said, release = run(monkeypatch, tmp_path, adb, *extra)
    assert word in said
    assert adb.changed == []
    assert not (release / 'release.json').exists() and not (tmp_path / 'out').exists()


def test_a_missing_release_file_stops_before_any_device_is_asked(monkeypatch, tmp_path):
    adb = FakeAdb({'emulator-5554', 'emulator-5558'})
    said, _ = run(monkeypatch, tmp_path, adb, '--other-key', str(tmp_path / 'absent.apk'))
    assert 'Not found' in said and 'absent.apk' in said
    assert adb.calls == []
