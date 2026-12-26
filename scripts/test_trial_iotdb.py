#!/usr/bin/env python3
"""The parts of the IoTDB tool that need no server: the layout, the insert body, the settings, the made-up people."""
import re
import tempfile
import unittest
from pathlib import Path

from trial_iotdb import COMPLETION, TEMPLATE_FIELDS, TEMPLATE_SQL, Failed, Pretender, Replay, completions, configure, insert_body, person_path, readable, sample_every, standings, track_path, trial_path
from trial_rules import ends, grid, normal_trial, track_rules, trial_id

# The rules these tests were written for, spelled out, so a change of the defaults does not move them.
SPEC = normal_trial({'title': 'Squats and pulse', 'x-prediction': {'track': 'heart_rate', 'start_in_s': 60, 'horizon_s': 180, 'step_s': 15, 'smooth_s': 30}})
RULES = track_rules(SPEC, 'heart_rate')
TID = trial_id(SPEC)


class LayoutTest(unittest.TestCase):
    def test_paths_carry_the_short_id_a_letter_first_and_one_device_per_track(self):
        self.assertEqual(trial_path(TID), 'root.trials.t619bf7c9bde5')
        self.assertEqual(person_path(TID, 'a1b2c3d4'), 'root.trials.t619bf7c9bde5.pa1b2c3d4')
        self.assertEqual(track_path(TID, 'a1b2c3d4', 'heart_rate'), 'root.trials.t619bf7c9bde5.pa1b2c3d4.heart_rate')

    def test_a_person_id_or_a_track_cannot_smuggle_a_path(self):
        for bad in ('a.b', 'a b', "a'", '**', '', 'é'):
            with self.assertRaises(Failed):
                person_path(TID, bad)
            with self.assertRaises(Failed):
                track_path(TID, 'a1', bad)

    def test_the_template_holds_every_series_the_app_writes(self):
        """An invited person may not extend the template: a series missing from it is refused, as `given` was until 2026-12-25."""
        layout = (Path(__file__).resolve().parents[1] / 'core/src/main/kotlin/glucowatch/core/trial/TrialIotdb.kt').read_text(encoding='utf-8')
        layout = layout[layout.index('object TrialLayout'):layout.index('fun shortId')]
        names = dict(re.findall(r'const val (\w+) = "(\w+)"', layout))
        devices = re.search(r'RESERVED = setOf\((.*?)\)', layout).group(1).split(', ')
        whole = re.search(r'WHOLE = setOf\((.*?)\)', layout).group(1).split(', ')
        self.assertEqual(TEMPLATE_FIELDS, {name: 'INT64' if key in whole else 'FLOAT' for key, name in names.items() if key not in devices})
        self.assertIn('given FLOAT', TEMPLATE_SQL)


class ReadableTest(unittest.TestCase):
    def test_with_the_leaderboard_off_an_invitation_reads_only_its_own_branch_and_a_streaming_host(self):
        own, host = person_path(TID, 'a1'), person_path(TID, 'host')
        self.assertEqual(readable(TID, {}, 'a1'), [trial_path(TID)])
        self.assertEqual(readable(TID, {'x-subject': 'host'}, 'a1'), [trial_path(TID)])
        self.assertEqual(readable(TID, {'x-leaderboard': 'off'}, 'a1'), [own])
        self.assertEqual(readable(TID, {'x-leaderboard': 'off', 'x-subject': 'host'}, 'a1'), [own, host])


class BoardTest(unittest.TestCase):
    class Db:
        def __init__(self, *answers): self.answers = list(answers)
        def query(self, sql): return self.answers.pop(0)

    def test_the_streaming_host_is_not_a_player(self):
        root = trial_path(TID)
        db = self.Db({'values': [[f'{root}.pa1.glucose', f'{root}.phost.glucose'], [3, 0], [12.0, None], [15.0, None]]}, {})
        self.assertEqual([row['who'] for row in standings(db, TID, 'glucose')], ['pa1'])

    def test_a_report_cut_short_is_not_mixed_with_an_older_one(self):
        names = [f'{trial_path(TID)}.pa1.{name}.value' for name in COMPLETION]
        whole = {'timestamps': [5, 5, 5], 'values': [names, ['4', '3', '1']]}
        self.assertEqual(completions(self.Db(whole), TID)[0]['answered'], 3)
        self.assertEqual(completions(self.Db({**whole, 'timestamps': [9, 5, 5]}), TID), [])


class InsertBodyTest(unittest.TestCase):
    def test_whole_numbers_become_decimals_and_the_lock_time_stays_whole(self):
        body = insert_body('root.trials.t1.pa', [(1000, {'value': 72}), (61000.0, {'guess': 90, 'guess_made': 1000.0})])
        self.assertEqual(body['devices'], ['root.trials.t1.pa'] * 2)
        self.assertEqual(body['timestamps'], [1000, 61000])
        self.assertEqual(body['data_types_list'], [['FLOAT'], ['FLOAT', 'INT64']])
        self.assertEqual(body['values_list'], [[72.0], [90.0, 1000]])
        self.assertTrue(all(isinstance(v, float) for v in body['values_list'][0]) and isinstance(body['values_list'][1][1], int))

    def test_empty_values_and_empty_rows_are_left_out(self):
        body = insert_body('d', [(1, {'error': 2, 'base_error': None}), (2, {'base_error': None}), (3, {})])
        self.assertEqual((body['timestamps'], body['measurements_list']), ([1], [['error']]))


class ConfigureTest(unittest.TestCase):
    def test_settings_are_added_once_and_existing_lines_are_kept(self):
        with tempfile.TemporaryDirectory() as folder:
            conf = Path(folder) / 'conf'
            conf.mkdir()
            file = conf / 'iotdb-system.properties'
            file.write_text('cluster_name=defaultCluster\n# enable_rest_service=false\nmqtt_host=10.0.0.5\n')
            self.assertEqual(configure(Path(folder)), ['enable_rest_service=true', 'enable_mqtt_service=true'])
            self.assertEqual(configure(Path(folder)), [])
            text = file.read_text()
            self.assertIn('mqtt_host=10.0.0.5', text)
            self.assertEqual(text.count('enable_rest_service=true'), 1)


class PretenderTest(unittest.TestCase):
    def test_a_made_up_person_draws_whole_curves_and_scores_them_when_they_end(self):
        person = Pretender(RULES, seed=3)
        every, start = sample_every(RULES), 1_000_000
        rows = []
        for i, t in enumerate(range(start, start + 1200, every)):
            rows += person.step(t, may_guess=True)
        guesses = [(t, v) for t, v in rows if 'guess' in v]
        scored = [(t, v) for t, v in rows if 'error' in v]
        first_lock = guesses[0][1]['guess_made']
        curve = [t for t, v in guesses if v['guess_made'] == first_lock]
        self.assertEqual(curve, [m * 1000 for m in grid(RULES, first_lock // 1000)])
        self.assertTrue(all(RULES['low'] <= v['guess'] <= RULES['high'] for _, v in guesses))
        self.assertGreaterEqual(len(scored), len(curve))
        self.assertTrue(all(v['error'] >= 0 and 'truth' in v for _, v in scored))
        locks = sorted({v['guess_made'] // 1000 for _, v in guesses})
        self.assertTrue(all(later >= ends(RULES, earlier) for earlier, later in zip(locks, locks[1:])), 'one open curve at a time')

    def test_the_same_seed_plays_the_same_person(self):
        one, two = Pretender(RULES, 5), Pretender(RULES, 5)
        self.assertEqual([one.step(t, True) for t in range(0, 600, 5)], [two.step(t, True) for t in range(0, 600, 5)])
        self.assertNotEqual(Pretender(RULES, 5).who, Pretender(RULES, 6).who)

    def test_one_person_keeps_their_id_on_every_track_and_only_readings_on_a_shared_one(self):
        glucose = track_rules(normal_trial({'title': 'g', 'x-prediction': {'track': 'glucose', 'horizon_s': 1800}}), 'glucose')
        self.assertEqual(Pretender(RULES, 5).who, Pretender(glucose, 5).who)
        quiet = Pretender(RULES, 5)
        rows = [row for t in range(0, 900, 5) for row in quiet.step(t, may_guess=False)]
        self.assertEqual({key for _, values in rows for key in values}, {'value'})

    def test_a_cgm_is_sampled_every_five_minutes_and_a_watch_every_few_seconds(self):
        glucose = track_rules(normal_trial({'title': 'g', 'x-prediction': {'track': 'glucose', 'horizon_s': 1800}}), 'glucose')
        self.assertEqual((sample_every(glucose), sample_every(RULES)), (300, 5))


class ReplayTest(unittest.TestCase):
    def test_a_recording_is_shifted_to_start_where_asked_and_played_as_it_comes_due(self):
        glucose = track_rules(normal_trial({'title': 'g', 'x-prediction': {'track': 'glucose', 'horizon_s': 1800}}), 'glucose')
        with tempfile.TemporaryDirectory() as folder:
            path = Path(folder) / 'day.csv'
            lines = ['time,glucose,heart_rate'] + [f'2026-10-11T22:{m:02d}:00,{100 + m},{"" if m % 10 else 70}' for m in range(0, 60, 5)]
            lines += ['2026-10-11T23:00:00,9999,70', '2026-10-11T23:05:00,,71']
            path.write_text('\n'.join(lines) + '\n')
            person = Replay(glucose, path, start=1_000_000, who='abcd1234')
            self.assertEqual(len(person.rows), 13)
            first = person.step(1_000_000 + 600, may_guess=False)
            self.assertEqual([(t, v['value']) for t, v in first], [(1_000_000_000, 100.0), (1_000_300_000, 105.0), (1_000_600_000, 110.0)])
            self.assertEqual(person.step(1_000_000 + 600, may_guess=False), [])
            guessed = person.step(1_000_000 + 900, may_guess=True)
            curve = [(t, v) for t, v in guessed if 'guess' in v]
            self.assertEqual(len(curve), 7)
            self.assertTrue(all(v['guess_made'] == 1_000_900_000 for _, v in curve))
            self.assertGreater(curve[-1][1]['guess'], curve[0][1]['guess'])  # the recorded line was rising
            later = person.step(1_000_000 + 3900, may_guess=False)
            self.assertNotIn(9999.0, [v.get('value') for _, v in later])  # a value outside the track's range is not a reading
            self.assertTrue(any('error' in v for _, v in later))           # the recording went on, so the curve was scored
            heart = Replay(RULES, path, start=1_000_000, who='abcd1234')
            self.assertEqual(len(heart.rows), 8)


if __name__ == '__main__':
    unittest.main()
