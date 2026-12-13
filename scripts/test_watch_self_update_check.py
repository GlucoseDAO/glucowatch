"""What the watch self-update check reads from the screen, and that it touches nothing that is no emulator.

    uv run pytest scripts/test_watch_self_update_check.py   (with ANDROID_HOME set: the helpers look for adb)
"""
import sys

import pytest

import watch_self_update_check as check

A, F = check.APP, check.FACE


def test_the_build_line_is_read_as_build_and_version():
    assert check.build_line(['GlucoWatch', 'Full · 0.1.32.9', 'Check for updates']) == ('Full', '0.1.32.9')
    assert check.build_line(['GlucoWatch', 'F-Droid · 0.1.33', 'Update through F-Droid']) == ('F-Droid', '0.1.33')
    assert check.build_line(['GlucoWatch', 'Full build', '0.1.33']) is None


def test_an_offer_is_the_release_with_its_contents_and_size():
    assert check.offered(['Full · 0.1.32', 'GitHub release 0.1.33', 'App + face · 2.9 MB', 'Download']) == ('0.1.33', 'App + face', 2.9)
    assert check.offered(['GitHub release 0.1.33', 'App', 'Download']) == ('0.1.33', 'App', None)
    assert check.offered(['Up to date', 'No newer release on GitHub.']) is None
    assert check.offered(["Can't reach GitHub", 'Check your internet connection.', 'Try again']) is None
    assert check.offered(['GitHub release 0.1.33', 'Download']) == ('0.1.33', None, None)


def test_a_button_is_found_by_its_label_whatever_the_case():
    found = [('GitHub release 0.1.33', 200, 100), ('DOWNLOAD', 216, 300)]
    assert check.button(found, 'Download') == ('DOWNLOAD', 216, 300)
    assert check.button(found, 'Install update') is None
    assert check.button([('Update available', 1, 1)], *check.CONFIRM) is None   # a title is no button


def test_the_free_build_says_f_droid_and_offers_no_update():
    assert check.free_problems(['GlucoWatch', 'F-Droid · 0.1.33', 'Update through F-Droid'], '0.1.33') == []
    assert len(check.free_problems(['GlucoWatch', 'Full · 0.1.33', 'Check for updates'], '0.1.33')) == 3
    assert any('offers an update' in p for p in check.free_problems(['F-Droid · 0.1.33', 'Update through F-Droid', 'CHECK FOR UPDATES'], '0.1.33'))
    assert any('where this build' in p for p in check.free_problems(['GlucoWatch', 'F-Droid · 0.1.33'], '0.1.33'))


STEPS = {'1': True, '2': True}


def test_the_verdict_wants_every_step_and_the_versions():
    assert check.verdict(STEPS, {A: '0.1.33', F: '0.1.33'}, '0.1.33', True) == []
    assert check.verdict(STEPS, {A: '0.1.33', F: None}, '0.1.33', False) == []


@pytest.mark.parametrize('steps, after, face, word', [
    ({'1': True, '4 said what to allow': False}, {A: '0.1.33', F: '0.1.33'}, True, 'not seen: 4 said what to allow'),
    (STEPS, {A: '0.1.32.9', F: '0.1.33'}, True, 'the watch app is at 0.1.32.9'),
    (STEPS, {A: '0.1.33', F: '0.1.32'}, True, 'the face is at 0.1.32'),
    (STEPS, {A: '0.1.33', F: '0.1.33'}, False, 'a face was installed'),   # none was there before
])
def test_the_verdict_names_each_problem(steps, after, face, word):
    problems = check.verdict(steps, after, '0.1.33', face)
    assert len(problems) == 1 and word in problems[0]


class FakeAdb:
    def __init__(self):
        self.calls = []

    def __call__(self, serial, *args, check=True, timeout=60):
        self.calls.append((serial, *args))
        return '\n'


def test_a_real_watch_is_refused_before_anything_is_changed(monkeypatch, tmp_path):
    (tmp_path / 'old.apk').write_bytes(b'x')
    adb = FakeAdb()
    monkeypatch.setattr(check.p, 'adb', adb)
    base = ['watch_self_update_check.py', str(tmp_path / 'old.apk'), '--expect', '0.1.33', '--out', str(tmp_path / 'out')]
    for extra, word in ((['--serial', 'R5CW123ABC'], 'not an emulator serial'), ([], 'does not say it is an emulator'),
                        (['--face', str(tmp_path / 'absent.apk')], 'Not found')):
        adb.calls.clear()
        monkeypatch.setattr(sys, 'argv', base + extra)
        with pytest.raises(SystemExit) as stopped:
            check.main()
        assert word in str(stopped.value.code)
        assert [call for call in adb.calls if call[1:3] != ('shell', 'getprop')] == []
        assert not (tmp_path / 'out').exists()


@pytest.mark.parametrize('was, written', [('proxy.example:8080', 'proxy.example:8080'), ('null', ':0'), ('', ':0'), (':0', ':0')])
def test_the_proxy_is_given_back_as_it_was(monkeypatch, was, written):
    adb = FakeAdb()
    monkeypatch.setattr(check.p, 'adb', adb)
    check.restore_proxy('emulator-5580', was)
    assert adb.calls == [('emulator-5580', 'shell', 'settings', 'put', 'global', 'http_proxy', written)]
