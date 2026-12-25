"""The verdict of meal_forecast_check.py: when a pair of readings counts as moved, unchanged or inconclusive.

    uv run --with pytest pytest scripts/test_meal_forecast_check.py
    uv run scripts/test_meal_forecast_check.py
"""
import re
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

from meal_forecast_check import (demo_meal_near, number, age_minutes, album_entry, exit_code, fallback, logged_grams, note_ready, outcome,
                                 pair_verdict, same_reading, settled, horizons, likeness, changes, shown_matches, snapshot_evidence, staged_name,
                                 status_names, note_minutes, shown_point, home_fields, plan, field_for, path_verdict, FAST_TAPS)

T = 1_800_000_000.0   # a read time in seconds
MEAL = {'estimated': True, 'saved': True, 'photo_ok': True}


def at(forecast, age='1m ago', glucose='5.4', epoch=T, model_ok=True, settled=True, signal=True, mgdl=None):
    value = number(forecast)
    return {'forecast': forecast, 'age': age, 'glucose': glucose, 'epoch': epoch, 'model_ok': model_ok, 'settled': settled,
            'signal': signal, 'unit': 'mmol/L',
            'snapshot_mgdl': mgdl if mgdl is not None else (value * 18.016 if value is not None else None)}


def test_ages():
    assert age_minutes('just now') == 0
    assert age_minutes('4m ago') == 4
    assert age_minutes(None) is None
    assert age_minutes('1h ago') is None
    assert age_minutes('4 m') is None


def test_logged_grams():
    assert logged_grams('93 g logged on this phone in the last 6 h') == 93
    assert logged_grams('93 g · bolus 1.5 U logged on this phone in the last 6 h') == 93
    assert logged_grams('Nothing logged on this phone in the last 6 h.') == 0
    assert logged_grams('bolus 1.5 U logged on this phone in the last 6 h') is None
    assert logged_grams(None) is None


def test_moved_and_unchanged():
    assert pair_verdict(at('7.9'), at('7.2', age='2m ago', epoch=T + 60), MEAL) == ('moved', [])
    assert pair_verdict(at('7.9'), at('7.9', age='2m ago', epoch=T + 60), MEAL) == ('unchanged', [])
    # The same number written two ways is no change.


def test_a_new_reading_between_is_inconclusive():
    verdict, reasons = pair_verdict(at('7.9', age='4m ago'), at('7.2', age='just now', glucose='5.8', epoch=T + 90), MEAL)
    assert verdict == 'inconclusive' and 'a new reading came between' in reasons
    # Same age shown, but five minutes later: that is the next reading.
    assert same_reading(at('1', age='1m ago'), at('1', age='1m ago', epoch=T + 300)) is False


def test_missing_ages_are_not_the_same_reading():
    verdict, reasons = pair_verdict(at('7.9', age=None), at('7.2', age=None, epoch=T + 60), MEAL)
    assert verdict == 'inconclusive' and 'the latest reading could not be told' in reasons
    assert same_reading(at('1', age=None), at('1', age=None)) is None
    assert same_reading(at('1', glucose='—'), at('1', glucose='—')) is None


def test_missing_forecast_is_inconclusive():
    for missing in (None, '—'):
        verdict, reasons = pair_verdict(at(missing), at('7.2', age='2m ago', epoch=T + 60), MEAL)
        assert verdict == 'inconclusive' and 'no forecast before Save' in reasons


def test_no_real_estimate_or_no_saved_meal_is_inconclusive():
    for meal, reason in (({'estimated': False, 'saved': True, 'photo_ok': True}, 'no real estimate (no carbohydrates from the model)'),
                         ({'estimated': True, 'saved': False, 'photo_ok': True}, 'the meal was not seen as saved'),
                         ({'estimated': True, 'saved': True, 'photo_ok': False},
                          'the photo in the meal dialog was not shown to be the staged one'),
                         ({}, 'the meal was not seen as saved')):
        verdict, reasons = pair_verdict(at('7.9'), at('7.2', age='2m ago', epoch=T + 60), meal)
        assert verdict == 'inconclusive' and reason in reasons


def test_wrong_model_is_inconclusive():
    verdict, reasons = pair_verdict(at('7.9'), at('7.2', age='2m ago', epoch=T + 60, model_ok=False), MEAL)
    assert verdict == 'inconclusive' and 'the expected model was not in use after Save' in reasons


def test_outcomes():
    assert outcome('moved', 'moves') == 'pass'
    assert outcome('unchanged', 'moves') == 'fail'
    assert outcome('unchanged', 'stays') == 'pass'
    assert outcome('moved', 'stays') == 'fail'
    assert outcome('inconclusive', 'moves') == 'inconclusive'
    assert outcome('moved', 'any') == 'pass'
    assert exit_code(['pass', 'pass']) == 0
    assert exit_code(['pass', 'fail', 'inconclusive']) == 1
    assert exit_code(['pass', 'inconclusive']) == 2
    assert exit_code([]) == 2


def test_fallback_forecast_is_inconclusive():
    assert fallback(['Forecast', '6.1', 'Linear trend while the model loads'])
    assert fallback(['Using glucose trend while it loads'])
    assert not fallback(['Forecast', '7.9', 'Home'])
    shown = at('7.2', age='2m ago', epoch=T + 60)
    shown['fallback'] = True
    verdict, reasons = pair_verdict(at('7.9'), shown, MEAL)
    assert verdict == 'inconclusive' and 'the screen showed a fallback forecast after Save' in reasons


def test_staged_names_are_unique_and_safe():
    # Two fixtures with the same name, from different folders, do not overwrite each other.
    a, b = staged_name('r1', 1, 'cake.jpg'), staged_name('r1', 2, 'other/cake.jpg')
    assert a != b and a.startswith('meal-r1-01-') and b.startswith('meal-r1-02-')
    assert re.fullmatch(r'meal-r1-01-[A-Za-z0-9_-]+\.jpg', staged_name('r1', 1, "x'; rm -rf $HOME.png"))
    assert staged_name('r2', 1, 'cake.jpg') != a


def test_album_is_matched_exactly():
    # A newer, unrelated album, and one whose name starts the same, are not taken for this run's.
    labels = ['Camera', 'meal-check-r10', 'Screenshots', 'meal-check-r1', 'Recent']
    assert album_entry(labels, 'meal-check-r1') == 'meal-check-r1'
    assert album_entry(['meal-check-r10 · 3', 'meal-check-r1 · 1'], 'meal-check-r1') == 'meal-check-r1 · 1'
    assert album_entry(['Camera', 'meal-check-r10'], 'meal-check-r1') is None


def test_slow_switch():
    # The old model's number stays on screen for a while, then the new one comes: only a held value counts.
    assert not settled(['7.9', '7.9'])
    assert not settled(['7.9', '7.9', '6.0'])
    assert settled(['7.9', '7.9', '6.0', '6.0', '6.0'])
    assert not settled(['6.0', '—', '6.0'])
    verdict, reasons = pair_verdict(at('7.9'), at('7.9', age='2m ago', epoch=T + 60, settled=False), MEAL)
    assert verdict == 'inconclusive' and 'the forecast had not settled after Save' in reasons


def test_model_note():
    assert note_ready('KronLSTM R.80 · Supports 600 min · showing 600 min', 'KronLSTM R.80')
    assert not note_ready('KronLSTM R.80 · Supports 600 min', 'CITRAS-FM W38.7')
    # Another revision of the same family, and the list entry with the same name, are not the model in use.
    assert not note_ready('KronLSTM R.79 · Supports 600 min', 'KronLSTM R.80')
    assert not note_ready('KronLSTM R.800 · Supports 600 min', 'KronLSTM R.80')
    assert not note_ready('KronLSTM R.80 · 10 h', 'KronLSTM R.80')
    # CITRAS names only its family in the note; its revision is on the status line.
    assert note_ready('CITRAS-FM · Supports 240 min · showing 240 min', 'CITRAS-FM W38.7')
    status = 'Ready: GlucoseDao/DUAL_MODE-CITRAS-FM-W38.7-120h_past-116h_post · model.onnx · b3a083b3'
    assert status_names(status, 'CITRAS-FM W38.7')
    assert not status_names(status, 'CITRAS-FM W38.2')
    assert not status_names(status.replace('W38.7', 'W38.71'), 'CITRAS-FM W38.7')
    assert not status_names('Imported from GlucoseDao/WHAT_IF_FORECAST-KronLSTM-R.800-10h', 'KronLSTM R.80')
    assert status_names('Imported from GlucoseDao/WHAT_IF_FORECAST-KronLSTM-R.80-10h-planned', 'KronLSTM R.80')
    assert not note_ready('Preparing imported model locally · using glucose trend while it loads', 'CITRAS-FM W38.7')
    assert not note_ready(None, 'KronLSTM R.80')


def test_a_held_old_value_is_not_proof():
    # Four reads of the old model's 7.9 hold before the new 6.0 arrives: stable, but no signal from the app.
    assert settled(['7.9', '7.9', '7.9', '7.9'])
    verdict, reasons = pair_verdict(at('7.9'), at('7.9', age='2m ago', epoch=T + 60, signal=False), MEAL)
    assert verdict == 'inconclusive' and any(r.startswith('no signal from the app') for r in reasons)


SNAP = {'forecast': 'WHAT_IF_FORECAST-KronLSTM-R.80-10h|1000:120.0::;2000:131.5::',
        'readings': '900,110.0;600,100.0'}


def test_snapshot_evidence():
    assert snapshot_evidence(SNAP, written=50, since=40, model='KronLSTM R.80') == (True, 131.5, (900, 110.0))
    assert snapshot_evidence(SNAP, written=30, since=40, model='KronLSTM R.80')[1] == 'no forecast shown since the step'
    # Written in the same second as the Save: not proof that it came after.
    assert snapshot_evidence(SNAP, written=40, since=40, model='KronLSTM R.80')[1] == 'no forecast shown since the step'
    ok, why, _ = snapshot_evidence(SNAP, written=50, since=40, model='CITRAS-FM W38.7')
    assert not ok and why.startswith('the snapshot forecast is from')
    assert not snapshot_evidence({'forecast': ''}, 50, 40, 'KronLSTM R.80')[0]
    assert not snapshot_evidence(None, None, 40, 'KronLSTM R.80')[0]
    # The labels the app writes into snapshots.
    kron = dict(SNAP, forecast='KronLSTM R.80 · 10 h|1000:120.0::;2000:131.5::')
    citras = dict(SNAP, forecast='CITRAS-FM W38.7|1000:120.0::;2000:101.0::')
    assert snapshot_evidence(kron, 50, 40, 'KronLSTM R.80')[0]
    assert snapshot_evidence(citras, 50, 40, 'CITRAS-FM W38.7') == (True, 101.0, (900, 110.0))
    assert not snapshot_evidence(citras, 50, 40, 'CITRAS-FM W38.2')[0]
    assert not snapshot_evidence(dict(SNAP, forecast='KronLSTM R.801 · 10 h|1:2::'), 50, 40, 'KronLSTM R.80')[0]
    assert not snapshot_evidence(dict(SNAP, forecast='CITRAS-FM W38.71|1:2::'), 50, 40, 'CITRAS-FM W38.7')[0]
    # Another revision whose name starts the same is not the model.
    assert not snapshot_evidence(dict(SNAP, forecast=SNAP['forecast'].replace('R.80', 'R.801')), 50, 40, 'KronLSTM R.80')[0]
    # No readings, or a reading without a value: no latest reading to compare.
    assert snapshot_evidence(dict(SNAP, readings=''), 50, 40, 'KronLSTM R.80')[1] == 'the snapshot has no latest reading'
    assert snapshot_evidence(dict(SNAP, readings='900,'), 50, 40, 'KronLSTM R.80')[1] == 'the snapshot has no latest reading'
    # Readings' times from the snapshot decide whether a new reading came, before the screen's age does.
    assert same_reading({'latest_time': (900, 110.0), 'age': '1m ago'}, {'latest_time': (900, 110.0), 'age': 'just now'}) is True
    assert same_reading({'latest_time': (900, 110.0)}, {'latest_time': (1200, 110.0)}) is False
    # The same time with another value is not the same reading either.
    assert same_reading({'latest_time': (900, 110.0)}, {'latest_time': (900, 112.0)}) is False


def test_the_snapshot_decides_not_the_rounded_screen():
    # Home showed 7.9 twice while the snapshots went from 142.2 to 108 mg/dL: the screen was stale.
    verdict, reasons = pair_verdict(at('7.9', mgdl=142.2), at('7.9', age='2m ago', epoch=T + 60, mgdl=108.0), MEAL)
    assert verdict == 'inconclusive' and 'the screen did not show the snapshot forecast after Save' in reasons
    # With the screen agreeing, a change in the snapshot is a move, the same value no move.
    assert pair_verdict(at('7.9', mgdl=142.2), at('6.0', age='2m ago', epoch=T + 60, mgdl=108.0), MEAL)[0] == 'moved'
    assert pair_verdict(at('7.9', mgdl=142.2), at('7.9', age='2m ago', epoch=T + 60, mgdl=142.2), MEAL)[0] == 'unchanged'
    # Two snapshot values that round to the same screen number still count as a move.
    assert pair_verdict(at('7.9', mgdl=142.2), at('7.9', age='2m ago', epoch=T + 60, mgdl=142.9), MEAL)[0] == 'moved'


def test_shown_matches():
    assert shown_matches('7.9', 142.2) and shown_matches('6.0', 108.0) and shown_matches('142', 142.2, 'mg/dL')
    assert not shown_matches('7.9', 108.0) and not shown_matches('—', 108.0) and not shown_matches('7.9', None)
    # 143.2 mg/dL is 7.948… mmol/L: only 7.9, not 8.0.
    assert shown_matches('7.9', 143.2) and not shown_matches('8.0', 143.2)
    # Half up as Kotlin's roundToInt, not Python's ties-to-even.
    assert shown_matches('143', 142.5, 'mg/dL') and not shown_matches('142', 142.5, 'mg/dL')
    assert shown_matches('8.0', 18.016 * 7.95 + 1e-9)
    # The unit set decides: a mg/dL number is not taken for mmol/L.
    assert not shown_matches('142', 142.2, 'mmol/L') and not shown_matches('7.9', 142.2, None)


def test_the_dialog_photo_is_the_fixture():
    from PIL import Image, ImageDraw
    fixture = Image.new('RGB', (400, 300), 'white')
    ImageDraw.Draw(fixture).ellipse((120, 60, 280, 240), fill=(200, 30, 60))   # a red cake in the middle
    other = Image.new('RGB', (400, 300), 'black')
    ImageDraw.Draw(other).rectangle((0, 0, 200, 300), fill=(230, 220, 120))     # pasta on the left
    thumb = fixture.resize((180, 135))
    assert likeness(thumb, fixture) > 0.95
    # The dialog's square view of it: the centre, cropped.
    from PIL import ImageOps
    assert likeness(ImageOps.fit(fixture, (150, 150)), fixture) > 0.95
    # A different, newer photo picked by mistake does not pass for the fixture.
    assert likeness(other.resize((180, 135)), fixture) < 0.5
    assert likeness(Image.new('RGB', (50, 50), 'grey'), fixture) == 0.0


def test_horizons():
    latest = 1_000_000
    points = ';'.join(f'{latest + m * 60_000}:{100 + m}::' for m in range(5, 605, 5))
    snap = {'forecast': f'KronLSTM R.80 · 10 h|{points}'}
    assert horizons(snap, latest) == {30: 130.0, 60: 160.0, 120: 220.0}
    assert horizons({'forecast': ''}, latest) == {}
    assert horizons(snap, None) == {}
    # A short forecast has no +120 min point.
    short = {'forecast': 'x|' + ';'.join(f'{latest + m * 60_000}:{m}::' for m in (30, 60))}
    assert horizons(short, latest) == {30: 30.0, 60: 60.0}


def test_near_term_moves_count():
    # Both endpoints at 5.4 mmol/L, but the next two hours rise: that is a move, and each part is reported.
    before, after = at('5.4', mgdl=97.3), at('5.4', age='2m ago', epoch=T + 60, mgdl=97.3)
    before['horizons_mgdl'] = {30: 111.0, 60: 101.0, 120: 93.0}
    after['horizons_mgdl'] = {30: 130.0, 60: 134.0, 120: 137.0}
    assert pair_verdict(before, after, MEAL) == ('moved', [])
    assert changes(before, after) == {'end': False, '+30 min': True, '+60 min': True, '+120 min': True}
    # Nothing moved anywhere: unchanged.
    after['horizons_mgdl'] = dict(before['horizons_mgdl'])
    assert pair_verdict(before, after, MEAL) == ('unchanged', [])




def test_the_home_note_names_its_horizon():
    assert note_minutes('in 30 min') == 30
    assert note_minutes('in 1 h') == 60
    assert note_minutes('in 1 h 30 min') == 90
    assert note_minutes('in 10 h · end') is None   # the end: the last point
    assert note_minutes('600 min') is None         # before #39: the chart length, and Home showed the last point
    assert note_minutes(None) is None


def test_home_is_matched_with_the_point_its_note_names():
    latest = 1_000_000
    snap = {'forecast': 'KronLSTM R.80 · 10 h|' + ';'.join(f'{latest + m * 60_000}:{100 + m}' for m in range(5, 605, 5))}
    assert shown_point(snap, latest, 'in 30 min') == 130
    assert shown_point(snap, latest, 'in 2 h') == 220
    assert shown_point(snap, latest, 'in 10 h · end') == 700
    assert shown_point(snap, latest, '600 min') == 700          # a build before #39
    assert shown_point(snap, latest, 'in 12 h') == 700          # past the end: the last point, as the app does
    assert shown_point(None, latest, 'in 30 min') is None
    # The verdict's Home check compares with that point, not with the endpoint.
    assert shown_matches('7.2', shown_point(snap, latest, 'in 30 min'), 'mmol/L')
    assert not shown_matches('7.2', shown_point(snap, latest, 'in 10 h · end'), 'mmol/L')


def test_home_fields_are_counted_from_their_labels_even_when_values_repeat():
    for unit, value in (('mg/dL', '120'), ('mmol/L', '6.7')):
        shown = ['Refresh now', value, unit, '1m ago', 'Time in range', '81%', 'Forecast', value, 'in 30 min']
        fields = home_fields(shown)
        assert fields == {'forecast': value, 'forecast_note': 'in 30 min', 'glucose': value, 'unit': unit}
    assert home_fields(['Forecast']) == {'forecast': None, 'forecast_note': None, 'glucose': None, 'unit': None}
    # The page's foot cut the note off: the bottom bar's first word is no note.
    cut = home_fields(['Refresh now', '120', 'mg/dL', 'Forecast', '99', 'Home', 'Connect'])
    assert cut['forecast'] == '99' and cut['forecast_note'] is None
    assert home_fields(['Forecast', '99', 'in 10 h · end'])['forecast_note'] == 'in 10 h · end'


def test_plan_of_paths():
    assert plan(['a', 'b', 'c'], 'fast') == [('a', 'fast'), ('b', 'fast'), ('c', 'fast')]
    assert plan(['a', 'b'], 'full') == [('a', 'full'), ('b', 'full')]
    assert plan(['a', 'b', 'c'], 'both') == [('a', 'fast'), ('b', 'full'), ('c', 'fast')]
    # One photo still covers both ways: it is logged twice.
    assert plan(['a'], 'both') == [('a', 'fast'), ('a', 'full')]


def test_field_for_a_label():
    weight, fat = (600, 1400, 1000, 1500), (600, 1520, 1000, 1620)
    note = (60, 900, 1000, 1000)
    fields = [note, weight, fat]
    assert field_for((60, 1420, 500, 1480), fields) == weight          # on the label's row
    assert field_for((60, 1540, 300, 1600), fields) == fat
    assert field_for((60, 840, 200, 890), fields, below=True) == note  # the first field under the label
    assert field_for((60, 1700, 300, 1760), fields) is None
    assert field_for((60, 1700, 300, 1760), fields, below=True) is None


def test_path_verdict():
    assert FAST_TAPS == 4
    assert path_verdict('fast', 4) == []
    assert path_verdict('fast', 3) == []
    assert 'more than the 4' in path_verdict('fast', 5)[0]
    assert path_verdict('fast', None) == ['the taps of the fast way were not counted']
    kept = {'weight': '137', 'note': 'sweet sauce', 'weight_kept': True, 'note_kept': True}
    # The full way takes more taps by its nature: only what the person typed is judged.
    assert path_verdict('full', 7, kept) == []
    assert len(path_verdict('full', 7, {**kept, 'weight_kept': False})) == 1
    assert len(path_verdict('full', 7, {**kept, 'note_kept': False, 'note': ''})) == 1
    assert len(path_verdict('full', 7, None)) == 2


if __name__ == '__main__':
    for name, test in list(globals().items()):
        if name.startswith('test_'):
            test()
    print('ok')


def test_demo_meal_near_names_a_demo_meal_within_a_quarter_of_an_hour():
    meal = (210 * 8558000 + 157) * 60          # a demo meal, in seconds
    assert demo_meal_near(meal) == 0
    assert demo_meal_near(meal + 10 * 60) == 10
    assert demo_meal_near(meal - 14.5 * 60) == 14.5
    assert demo_meal_near(meal + 16 * 60) is None
    assert demo_meal_near(meal + 105 * 60) is None
    # 2026-12-12 21:17 UTC, ten minutes after the demo meal of 21:07: the run that showed no change.
    assert demo_meal_near(1797110220) == 10


def test_a_logged_meal_beside_the_demo_meal_is_inconclusive():
    reading = {'forecast': '120', 'model_ok': True, 'signal': True, 'shown_mgdl': 120.0, 'unit': 'mg/dL', 'settled': True,
               'fallback': False, 'glucose': '100', 'age': '1m ago', 'latest_time': (1, 100.0)}
    meal = {'estimated': True, 'saved': True, 'photo_ok': True, 'demo_meal': 10}
    verdict, reasons = pair_verdict(reading, dict(reading), meal)
    assert verdict == 'inconclusive' and "demo's own meal" in reasons[0]
    assert pair_verdict(reading, dict(reading), {**meal, 'demo_meal': None})[0] == 'unchanged'

