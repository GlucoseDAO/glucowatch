#!/usr/bin/env python3
"""The parts of the IoTDB tool that need no server: the layout, the insert body, the settings, the made-up people."""
import tempfile
import unittest
from pathlib import Path

from trial_iotdb import TEMPLATE_SQL, Failed, Pretender, configure, insert_body, person_path, sample_every, track_path, trial_path
from trial_rules import ends, grid, normal_trial, track_rules, trial_id

SPEC = normal_trial({'title': 'Squats and pulse', 'x-prediction': {'track': 'heart_rate'}})
RULES = track_rules(SPEC, 'heart_rate')
TID = trial_id(SPEC)


class LayoutTest(unittest.TestCase):
    def test_paths_carry_the_short_id_a_letter_first_and_one_device_per_track(self):
        self.assertEqual(trial_path(TID), 'root.trials.te1fec5b02b6c')
        self.assertEqual(person_path(TID, 'a1b2c3d4'), 'root.trials.te1fec5b02b6c.pa1b2c3d4')
        self.assertEqual(track_path(TID, 'a1b2c3d4', 'heart_rate'), 'root.trials.te1fec5b02b6c.pa1b2c3d4.heart_rate')

    def test_a_person_id_or_a_track_cannot_smuggle_a_path(self):
        for bad in ('a.b', 'a b', "a'", '**', '', 'é'):
            with self.assertRaises(Failed):
                person_path(TID, bad)
            with self.assertRaises(Failed):
                track_path(TID, 'a1', bad)

    def test_one_template_types_every_series_of_every_track(self):
        self.assertEqual(TEMPLATE_SQL, 'create device template trial_track '
                         '(value FLOAT, guess FLOAT, guess_made INT64, truth FLOAT, error FLOAT, base_error FLOAT)')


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
        glucose = track_rules(normal_trial({'title': 'g', 'x-prediction': {'track': 'glucose'}}), 'glucose')
        self.assertEqual(Pretender(RULES, 5).who, Pretender(glucose, 5).who)
        quiet = Pretender(RULES, 5)
        rows = [row for t in range(0, 900, 5) for row in quiet.step(t, may_guess=False)]
        self.assertEqual({key for _, values in rows for key in values}, {'value'})

    def test_a_cgm_is_sampled_every_five_minutes_and_a_watch_every_few_seconds(self):
        glucose = track_rules(normal_trial({'title': 'g', 'x-prediction': {'track': 'glucose'}}), 'glucose')
        self.assertEqual((sample_every(glucose), sample_every(RULES)), (300, 5))


if __name__ == '__main__':
    unittest.main()
