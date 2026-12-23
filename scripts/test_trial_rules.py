#!/usr/bin/env python3
"""The trial rules: the file and its id, the grid, the truth a curve is judged by, and the score."""
import json
import unittest

from trial_rules import BadTrial, canonical, ends, grid, last_value, normal_trial, predicted, score, track_rules, trial_id, truth_at

# The grid and score tests below were written for these rules, spelled out so a change of the defaults does not move them.
PULSE = track_rules(normal_trial({'title': 'Squats and pulse', 'x-prediction': {'track': 'heart_rate', 'start_in_s': 60, 'horizon_s': 180,
                                                                              'step_s': 15, 'smooth_s': 30}}), 'heart_rate')
SUGAR = track_rules(normal_trial({'title': 'Lunch', 'x-prediction': {'track': 'glucose', 'horizon_s': 1800}}), 'glucose')
DEFAULT_PULSE = track_rules(normal_trial({'title': 'Squats and pulse', 'x-prediction': {'track': 'heart_rate'}}), 'heart_rate')
DEFAULT_SUGAR = track_rules(normal_trial({'title': 'Lunch', 'x-prediction': {'track': 'glucose'}}), 'glucose')

# The same file and id are asserted in core's TrialProtocolTest, so the two languages cannot drift apart.
SHARED = {'title': 'Squats and pulse', 'x-prediction': {'track': 'heart_rate'}}
SHARED_CANONICAL = ('{"dot":"0.1","organizer":"","summary":"","title":"Squats and pulse","type":"Protocol",'
                    '"x-nonce":"","x-tracks":[{"high":230,"horizon_s":3600,"low":30,"predict":true,"smooth_s":300,"start_in_s":0,'
                    '"step_s":300,"track":"heart_rate","unit":"beats/min"}]}')
MIXED_ID = 'be195deb7aa1cd5afcaf24937ac462a90152578520db3412d1b6163618e2c0b6'
CONSENT_ID = '6225cd96dcac4d75ad82767b093758925d6646f6f8fe60b27028a606e8a26a7d'
STREAMED_ID = 'e41a89be311d800d9097bf231593f826b4c23e3b4b80f9036fe41b74c885c756'
SHARED_ID = 'bc32a188f5633c98f6b1dcacb07def1b8c427077c81ef22ad685cd14e730dac5'


class FileTest(unittest.TestCase):
    def test_the_shared_vectors_are_what_the_reference_gives(self):
        # docs/trial-protocol-vectors, which core's TrialVectorsTest also reads.
        import trial_vectors
        on_disk = {str(p.relative_to(trial_vectors.ROOT)): p.read_text() for p in trial_vectors.ROOT.rglob('*.json')}
        self.assertEqual(on_disk, trial_vectors.files())

    def test_a_version_with_models_and_tasks_matches_the_kotlin_reference(self):
        # The same file and id as core's TrialProtocolTest.lunchV2.
        v2 = {'title': 'Lunch', 'x-previous': '9a18a36eeeee9c58d381b9cebbef1cd31759ca937370e35c581319472e98845d',
              'x-tracks': [{'track': 'glucose'}, {'track': 'heart_rate', 'predict': False}],
              'x-models': [{'track': 'glucose', 'name': 'GluFormer small', 'sha256': 'ab' * 32}, {'track': 'glucose', 'name': 'linear'}],
              'x-tasks': [{'id': 'hunger', 'kind': 'question', 'prompt': 'How hungry are you?', 'answer': 'scale', 'min': 1, 'max': 5, 'when': 'guess'},
                          {'id': 'meal', 'kind': 'question', 'prompt': 'What did you eat?', 'answer': 'choice', 'choices': ['Pasta', 'Salad', 'Nothing'], 'when': 'join'},
                          {'id': 'finger', 'kind': 'measure', 'prompt': 'Type your fingerstick glucose', 'unit': 'mg/dL', 'min': 20, 'max': 600, 'when': 'every', 'every_s': 3600}]}
        self.assertEqual(trial_id(normal_trial(v2)), '058a37cd125a7b9f53b1cbe64df356531a9bbc357c2094fc6b0e3d3a9d0122b8')
        self.assertEqual(trial_id(normal_trial({'title': 'Lunch', 'x-previous': '', 'x-models': [], 'x-prediction': {'track': 'glucose'}})),
                         '9a18a36eeeee9c58d381b9cebbef1cd31759ca937370e35c581319472e98845d')
        for bad in ({'x-models': [{'track': 'heart_rate', 'name': 'm'}]}, {'x-previous': 'ABC'},
                    {'x-tasks': [{'id': 'q', 'kind': 'question', 'prompt': 'p', 'answer': 'choice', 'choices': ['a'], 'when': 'join'}]},
                    {'x-tasks': [{'id': 'glucose', 'kind': 'question', 'prompt': 'p', 'answer': 'text', 'when': 'join'}]}):
            with self.assertRaises(BadTrial):
                normal_trial({**v2, **bad})

    def test_the_canonical_form_is_fixed(self):
        self.assertEqual(canonical(normal_trial(SHARED)).decode(), SHARED_CANONICAL)

    def test_the_id_is_the_hash_of_that_form(self):
        self.assertEqual(trial_id(normal_trial(SHARED)), SHARED_ID)

    def test_a_consent_form_is_part_of_the_file_and_needs_its_fields(self):
        form = {'controller': 'Example University', 'contact': 'trials@example.org', 'purpose': 'Teaching', 'retention_days': 90, 'legal_basis': 'consent'}
        spec = normal_trial({'title': 'Workshop', 'x-subject': 'host', 'x-prediction': {'track': 'glucose'}, 'x-consent': form})
        self.assertIn(b'"type":"Protocol","x-consent":{"contact":"trials@example.org","controller":"Example University","legal_basis":"consent","link":"","purpose":"Teaching","retention_days":90},"x-nonce"', canonical(spec))
        self.assertEqual(trial_id(spec), CONSENT_ID)
        for bad in ({**form, 'contact': ''}, {**form, 'retention_days': 0}, {**form, 'retention_days': '90'}, {**form, 'link': 'ftp://x'}, 'yes'):
            with self.assertRaises(BadTrial):
                normal_trial({'title': 'Workshop', 'x-prediction': {'track': 'glucose'}, 'x-consent': bad})

    def test_a_field_these_rules_do_not_know_is_refused(self):
        with self.assertRaises(BadTrial):
            normal_trial({'title': 'Workshop', 'x-prediction': {'track': 'glucose'}, 'x-rounds': {}})
        normal_trial({'title': 'Workshop', 'x-prediction': {'track': 'glucose'}, 'other': 1})   # only x- fields are rules

    def test_a_streamed_trial_names_its_subject_and_others_do_not(self):
        streamed = normal_trial({'title': 'Workshop', 'x-subject': 'host', 'x-prediction': {'track': 'glucose'}})
        self.assertIn(b'"x-nonce":"","x-subject":"host","x-tracks"', canonical(streamed))
        self.assertEqual(trial_id(streamed), STREAMED_ID)
        self.assertNotIn(b'x-subject', canonical(normal_trial({'title': 'Workshop', 'x-subject': '', 'x-prediction': {'track': 'glucose'}})))
        with self.assertRaises(BadTrial):
            normal_trial({'title': 'Workshop', 'x-subject': 'p1234', 'x-prediction': {'track': 'glucose'}})

    def test_key_order_and_spacing_do_not_change_the_id(self):
        other = json.loads('{"x-prediction": {"track": "heart_rate"},   "title": "  Squats   and pulse "}')
        self.assertEqual(trial_id(normal_trial(other)), trial_id(normal_trial(SHARED)))

    def test_defaults_follow_the_track(self):
        self.assertEqual((DEFAULT_PULSE['start_in_s'], DEFAULT_PULSE['horizon_s'], DEFAULT_PULSE['step_s'], DEFAULT_PULSE['smooth_s']), (0, 3600, 300, 300))
        self.assertEqual((DEFAULT_SUGAR['start_in_s'], DEFAULT_SUGAR['horizon_s'], DEFAULT_SUGAR['step_s'], DEFAULT_SUGAR['smooth_s'], DEFAULT_SUGAR['unit']), (0, 3600, 300, 0, 'mg/dL'))

    def test_any_changed_rule_is_another_trial(self):
        for key, value in (('horizon_s', 1800), ('start_in_s', 60), ('smooth_s', 60), ('step_s', 60)):
            changed = {'title': 'Squats and pulse', 'x-prediction': {'track': 'heart_rate', key: value}}
            self.assertNotEqual(trial_id(normal_trial(changed)), trial_id(normal_trial(SHARED)), key)

    def test_non_ascii_titles_keep_their_letters(self):
        spec = normal_trial({'title': 'Пульс после приседаний', 'x-prediction': {'track': 'heart_rate'}})
        self.assertIn('Пульс'.encode('utf-8'), canonical(spec))

    def test_text_is_normalised_the_same_way_everywhere(self):
        spec = normal_trial({'title': '\t Squats \n\r and   pulse ', 'summary': 5, 'organizer': None,
                             'x-prediction': {'track': 'heart_rate'}})
        self.assertEqual((spec['title'], spec['summary'], spec['organizer']), ('Squats and pulse', '', ''))
        self.assertEqual(trial_id(spec), SHARED_ID)
        long = normal_trial({'title': 'ж' * 100, 'x-prediction': {'track': 'heart_rate'}})
        self.assertEqual(long['title'], 'ж' * 80)
        kept = normal_trial({'title': 'a\u00a0b', 'x-prediction': {'track': 'heart_rate'}})
        self.assertEqual(kept['title'], 'a\u00a0b')

    def test_a_trial_names_shared_and_predicted_tracks_in_one_order(self):
        one = normal_trial({'title': 'Lunch and pulse', 'x-tracks': [
            {'track': 'heart_rate', 'predict': False}, {'track': 'glucose'}, {'track': 'steps', 'unit': 'count', 'predict': False}]})
        two = normal_trial({'title': 'Lunch and pulse', 'x-tracks': [
            {'track': 'steps', 'unit': 'count', 'predict': False}, {'track': 'glucose', 'predict': True}, {'track': 'heart_rate', 'predict': False}]})
        self.assertEqual([t['track'] for t in one['x-tracks']], ['glucose', 'heart_rate', 'steps'])
        self.assertEqual(trial_id(one), trial_id(two))
        self.assertEqual([t['track'] for t in predicted(one)], ['glucose'])
        self.assertEqual(trial_id(one), MIXED_ID)
        self.assertEqual(track_rules(one, 'steps')['unit'], 'count')
        with self.assertRaises(BadTrial):
            track_rules(one, 'sleep')
        shared_only = dict(one, **{'x-tracks': [dict(t, predict=False) for t in one['x-tracks']]})
        self.assertNotEqual(trial_id(normal_trial(shared_only)), trial_id(one))

    def test_a_random_part_makes_two_trials_of_the_same_rules_two_trials(self):
        salted = normal_trial(dict(SHARED, **{'x-nonce': 'k3j9x0q2ab'}))
        self.assertEqual(trial_id(salted), '60fcdbd72c74bb6b7e4660af168b622d9d576f258ca7cb762a7ad202f6cddf8c')
        self.assertNotEqual(trial_id(salted), SHARED_ID)
        for bad in ('with space', 'x' * 33, 7, 'é'):
            with self.assertRaises(BadTrial):
                normal_trial(dict(SHARED, **{'x-nonce': bad}))

    def test_bad_files_say_which_field(self):
        cases = [({}, 'title'), ({'title': 'x'}, 'x-tracks'), ({'title': 'x', 'x-prediction': {'track': 'a b'}}, 'track'), ({'title': 'x', 'x-prediction': {'track': 7}}, 'track'),
                 ({'title': 7, 'x-prediction': {'track': 'glucose'}}, 'title'),
                 ({'title': 'x', 'x-prediction': {'track': 'steps'}}, 'unit'),
                 ({'title': 'x', 'x-prediction': {'track': 'glucose', 'horizon_s': 1000}}, 'steps'),
                 ({'title': 'x', 'x-tracks': []}, 'x-tracks'), ({'title': 'x', 'x-tracks': ['glucose']}, 'JSON object'),
                 ({'title': 'x', 'x-tracks': [{'track': 'glucose'}, {'track': 'glucose', 'predict': False}]}, 'once'),
                 ({'title': 'x', 'x-tracks': [{'track': 'glucose', 'predict': 'yes'}]}, 'predict'),
                 ({'title': 'x', 'x-tracks': [{'track': 'glucose'}] * 17}, '16'),
                 ({'title': 'x', 'x-prediction': {'track': 'glucose', 'step_s': 2.5}}, 'step_s'),
                 ({'title': 'x', 'x-prediction': {'track': 'glucose', 'low': 500}}, 'high'),
                 ({'title': 'x', 'x-prediction': {'track': 'heart_rate', 'horizon_s': 7200, 'step_s': 5}}, 'steps')]
        for body, word in cases:
            with self.assertRaises(BadTrial) as bad:
                normal_trial(body)
            self.assertIn(word, str(bad.exception))


class GridTest(unittest.TestCase):
    def test_a_curve_starts_after_the_delay_and_has_both_ends(self):
        moments = grid(PULSE, 1000)
        self.assertEqual((moments[0], moments[1], moments[-1], len(moments)), (1060, 1075, 1240, 13))
        self.assertEqual(grid(SUGAR, 1000), [1000, 1300, 1600, 1900, 2200, 2500, 2800])

    def test_a_curve_ends_when_its_last_truth_can_be_known(self):
        self.assertEqual(ends(PULSE, 1000), 1240 + 15)
        self.assertEqual(ends(SUGAR, 1000), 2800 + 150)


class TruthTest(unittest.TestCase):
    def test_without_smoothing_the_nearest_reading_within_half_a_step_counts(self):
        readings = [(1290, 100), (1310, 104), (1700, 150)]
        self.assertEqual(truth_at(SUGAR, readings, 1300, after=1000), 100)
        self.assertEqual(truth_at(SUGAR, readings, 1600, after=1000), 150)
        self.assertIsNone(truth_at(SUGAR, readings, 2200, after=1000))

    def test_with_smoothing_the_truth_is_the_mean_of_the_window(self):
        readings = [(1045 + i * 5, 100 + i) for i in range(7)]  # 1045..1075, values 100..106
        self.assertEqual(truth_at(PULSE, readings, 1060, after=1000), 103)
        self.assertEqual(truth_at(PULSE, readings + [(1500, 999)], 1060, after=1000), 103)

    def test_a_reading_from_before_the_lock_is_never_the_truth(self):
        readings = [(990, 80), (1000, 82), (1005, 90)]
        self.assertEqual(truth_at(SUGAR, readings, 1000, after=1000), 90)
        self.assertIsNone(truth_at(SUGAR, readings[:2], 1000, after=1000))

    def test_no_change_is_the_last_reading_or_the_last_window(self):
        self.assertEqual(last_value(SUGAR, [(700, 100), (1000, 110), (1300, 150)], 1000), 110)
        self.assertEqual(last_value(PULSE, [(940, 60), (975, 70), (985, 74), (1000, 78), (1010, 200)], 1000), 74)
        self.assertEqual(last_value(PULSE, [(900, 66)], 1000), 66)
        self.assertIsNone(last_value(SUGAR, [(1300, 150)], 1000))


class ScoreTest(unittest.TestCase):
    def test_a_curve_is_scored_point_by_point_against_truth_and_no_change(self):
        readings = [(1000, 100)] + [(1000 + 300 * i, 100 + 10 * i) for i in range(1, 7)]
        result = score(SUGAR, 1000, [100, 108, 118, 130, 142, 150, 158], readings)
        self.assertEqual((result['status'], result['known'], result['of']), ('scored', 6, 7))
        self.assertIsNone(result['points'][0]['truth'])  # the reading at the lock itself is not after it
        self.assertAlmostEqual(result['error'], (2 + 2 + 0 + 2 + 0 + 2) / 6)
        self.assertAlmostEqual(result['base_error'], (10 + 20 + 30 + 40 + 50 + 60) / 6)
        self.assertEqual(result['base'], 100)

    def test_a_curve_with_truth_for_under_half_its_points_is_missing(self):
        result = score(SUGAR, 1000, [100] * 7, [(1000, 100), (1300, 110), (1600, 120), (1900, 130)])
        self.assertEqual((result['status'], result['known'], result['error']), ('missing', 3, None))
        four = score(SUGAR, 1000, [100] * 7, [(1000, 100), (1300, 110), (1600, 120), (1900, 130), (2200, 140)])
        self.assertEqual(four['status'], 'scored')

    def test_a_smoothed_track_with_long_steps_averages_only_its_smoothing_window(self):
        rules = track_rules(normal_trial({'title': 'x', 'x-prediction': {'track': 'heart_rate', 'step_s': 300, 'horizon_s': 600, 'smooth_s': 60, 'start_in_s': 0}}), 'heart_rate')
        readings = [(1300 - 100, 200), (1300 - 20, 80), (1300 + 20, 90), (1300 + 100, 200)]
        self.assertEqual(truth_at(rules, readings, 1300, after=1000), 85)
        self.assertEqual(ends(rules, 1000), 1600 + 30)

    def test_a_kept_baseline_is_not_changed_by_a_reading_that_arrives_late(self):
        late = [(990, 300)] + [(1000 + 300 * i, 100) for i in range(1, 7)]
        kept = score(SUGAR, 1000, [100] * 7, late, base=100)
        self.assertEqual((kept['base'], kept['base_error']), (100, 0))
        self.assertEqual(score(SUGAR, 1000, [100] * 7, late)['base'], 300)
        self.assertIsNone(score(SUGAR, 1000, [100] * 7, late, base=None)['base_error'])

    def test_a_curve_of_the_wrong_length_is_refused(self):
        with self.assertRaises(ValueError):
            score(SUGAR, 1000, [100, 110], [])

    def test_a_first_guess_with_nothing_seen_before_has_no_baseline(self):
        readings = [(1000 + 300 * i, 100) for i in range(1, 7)]
        result = score(SUGAR, 1000, [100] * 7, readings)
        self.assertEqual((result['error'], result['base_error'], result['base']), (0, None, None))


if __name__ == '__main__':
    unittest.main()
