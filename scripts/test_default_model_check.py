"""The one-tap model check touches nothing on a device that is not an emulator.

    uv run pytest scripts/test_default_model_check.py   (with ANDROID_HOME set: the helpers look for adb)
"""
import sys

import pytest

import default_model_check as check


class FakeAdb:
    def __init__(self, props, fail=False):
        self.props, self.fail, self.calls = props, fail, []

    def __call__(self, serial, *args, check=True, timeout=60):
        self.calls.append(args)
        if self.fail:
            raise RuntimeError('device offline')
        if args[:2] == ('shell', 'getprop'):
            return self.props.get(args[2], '') + '\n'
        return ''

    @property
    def changed(self):
        return [call for call in self.calls if call[:2] != ('shell', 'getprop')]


def run(monkeypatch, tmp_path, serial, adb, proxy=True):
    monkeypatch.setattr(check.p, 'adb', adb)
    monkeypatch.setattr(sys, 'argv', ['default_model_check.py', str(tmp_path / 'phone.apk'), '--serial', serial,
                                      '--out', str(tmp_path / 'out')] + (['--proxy', 'proxy.example:8080'] if proxy else []))
    with pytest.raises(SystemExit) as stopped:
        check.main()
    return str(stopped.value)


@pytest.mark.parametrize('proxy', [True, False])
def test_a_serial_that_is_no_emulator_is_refused_before_any_call(monkeypatch, tmp_path, proxy):
    adb = FakeAdb({'ro.kernel.qemu': '1'})
    assert 'not an emulator serial' in run(monkeypatch, tmp_path, 'R58M123ABC', adb, proxy)
    assert adb.calls == []


@pytest.mark.parametrize('proxy', [True, False])
def test_an_emulator_serial_on_a_device_that_does_not_say_so_is_refused(monkeypatch, tmp_path, proxy):
    adb = FakeAdb({})
    assert 'does not say it is an emulator' in run(monkeypatch, tmp_path, 'emulator-5554', adb, proxy)
    assert adb.changed == []


def test_a_device_that_does_not_answer_is_refused(monkeypatch, tmp_path):
    adb = FakeAdb({}, fail=True)
    assert 'nothing was changed' in run(monkeypatch, tmp_path, 'emulator-5554', adb)
    assert adb.changed == []


@pytest.mark.parametrize('prop', ['ro.kernel.qemu', 'ro.boot.qemu'])
def test_an_emulator_passes(monkeypatch, prop):
    adb = FakeAdb({prop: '1'})
    monkeypatch.setattr(check.p, 'adb', adb)
    check.require_emulator('emulator-5554')
    assert adb.changed == []
