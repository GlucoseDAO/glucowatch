#!/usr/bin/env python3
"""The trial hub's rules: who may post, when a guess counts, what scores it, and what the feed hides."""
import json
import tempfile
import threading
import unittest
import urllib.error
import urllib.request
from http.server import ThreadingHTTPServer

from trial_hub import Hub, Refused, handler_for, normal_trial, trial_id

PULSE = {'title': 'Squats and pulse', 'x-prediction': {'track': 'heart_rate'}}


class Clock:
    def __init__(self, now=1_000_000.0):
        self.now = now

    def __call__(self):
        return self.now


def value(rid, t, v):
    return {'id': rid, 'kind': 'value', 'n': 'heart_rate', 't': t, 'v': v}


def guess(rid, for_t, v):
    return {'id': rid, 'kind': 'guess', 'n': 'heart_rate', 't': 0, 'v': v, 'for_t': for_t}


class TrialFileTest(unittest.TestCase):
    def test_the_same_choices_give_the_same_id_whatever_the_key_order(self):
        other = {'x-prediction': {'track': 'heart_rate'}, 'title': 'Squats and pulse'}
        self.assertEqual(trial_id(normal_trial(PULSE)), trial_id(normal_trial(other)))

    def test_defaults_come_from_the_track(self):
        rules = normal_trial(PULSE)['x-prediction']
        self.assertEqual((rules['unit'], rules['horizon_s'], rules['slack_s']), ('beats/min', 180, 60))
        glucose = normal_trial({'title': 'g', 'x-prediction': {'track': 'glucose'}})['x-prediction']
        self.assertEqual((glucose['unit'], glucose['horizon_s']), ('mg/dL', 1800))

    def test_a_changed_horizon_is_another_trial(self):
        longer = {'title': 'Squats and pulse', 'x-prediction': {'track': 'heart_rate', 'horizon_s': 300}}
        self.assertNotEqual(trial_id(normal_trial(PULSE)), trial_id(normal_trial(longer)))

    def test_a_trial_without_title_or_rules_is_refused(self):
        for bad in ({}, {'title': 'x'}, {'title': 'x', 'x-prediction': {'track': 'a b'}},
                    {'title': 'x', 'x-prediction': {'track': 'steps'}},
                    {'title': 'x', 'x-prediction': {'track': 'heart_rate', 'horizon_s': 5}},
                    {'title': 'x', 'x-prediction': {'track': 'heart_rate', 'horizon_s': 180.5}}):
            with self.assertRaises(Refused):
                normal_trial(bad)


class RulesTest(unittest.TestCase):
    def setUp(self):
        self.clock = Clock()
        self.hub = Hub(clock=self.clock)
        self.tid = self.hub.create(PULSE)
        self.ann = self.hub.join(self.tid, 'Ann')
        self.t0 = self.clock.now

    def post(self, *records, who=None):
        return self.hub.post(self.tid, (who or self.ann)['token'], list(records))

    def play(self, said, came, before=70):
        """One round: a reading, a guess three minutes ahead, the reading that came. Returns the person's state."""
        self.post(value('v0', self.clock.now, before))
        self.post(guess('g0', self.clock.now + 180, said))
        self.clock.now += 180
        self.post(value('v1', self.clock.now, came))
        self.clock.now += 61
        return self.hub.state(self.tid)['people'][0]

    def test_a_guess_is_scored_against_the_reading_that_came_and_against_no_change(self):
        me = self.play(said=110, came=118)
        self.assertEqual((me['scored'], me['mean_error'], me['mean_base_error'], me['beat_base']), (1, 8.0, 48.0, 1))

    def test_no_change_wins_when_it_was_closer(self):
        me = self.play(said=110, came=72)
        self.assertEqual((me['mean_error'], me['mean_base_error'], me['beat_base'], me['paired']), (38.0, 2.0, 0, 1))

    def test_a_guess_must_be_about_one_horizon_ahead(self):
        for lead in (10, 100, 260, 3600):
            answer = self.post(guess(f'g{lead}', self.clock.now + lead, 100))
            self.assertEqual(answer['accepted'], 0, lead)
            self.assertIn('ahead', answer['rejected'][0]['why'])
        self.assertEqual(self.post(guess('ok', self.clock.now + 150, 100))['accepted'], 1)

    def test_the_hubs_clock_decides_not_the_senders(self):
        late = guess('late', self.t0 + 180, 100) | {'t': self.t0}
        self.clock.now += 170
        self.assertEqual(self.post(late)['accepted'], 0)

    def test_a_reading_from_before_the_lock_is_never_the_truth(self):
        self.post(value('v0', self.clock.now, 70))
        self.post(guess('g0', self.clock.now + 180, 110))
        self.clock.now += 180
        self.post(value('old', self.t0 - 5, 110))
        self.clock.now += 61
        me = self.hub.state(self.tid)['people'][0]
        self.assertEqual((me['scored'], me['missing']), (0, 1))

    def test_no_reading_in_the_window_is_counted_as_missing_not_dropped(self):
        self.post(value('v0', self.clock.now, 70))
        self.post(guess('g0', self.clock.now + 180, 110))
        self.clock.now += 400
        self.post(value('v1', self.clock.now, 110))
        state = self.hub.state(self.tid)
        self.assertEqual((state['crowd']['scored'], state['crowd']['missing']), (0, 1))
        self.assertEqual(state['people'][0]['locked'], 1)

    def test_the_nearest_reading_to_the_moment_is_the_truth(self):
        self.post(value('v0', self.clock.now, 70))
        self.post(guess('g0', self.clock.now + 180, 100))
        self.clock.now += 160
        self.post(value('early', self.clock.now, 90))
        self.clock.now += 22
        self.post(value('near', self.clock.now, 104))
        self.clock.now += 80
        self.assertEqual(self.hub.state(self.tid)['people'][0]['guesses'][0]['truth'], 104)

    def test_another_persons_reading_never_scores_my_guess(self):
        bob = self.hub.join(self.tid, 'Bob')
        self.post(guess('g0', self.clock.now + 180, 110))
        self.clock.now += 180
        self.post(value('b1', self.clock.now, 110), who=bob)
        self.clock.now += 61
        ann = next(p for p in self.hub.state(self.tid)['people'] if p['name'] == 'Ann')
        self.assertEqual((ann['scored'], ann['missing']), (0, 1))

    def test_a_record_sent_twice_counts_once(self):
        self.assertEqual(self.post(value('v0', self.clock.now, 70))['accepted'], 1)
        again = self.post(value('v0', self.clock.now, 70), value('v0', self.clock.now, 70))
        self.assertEqual((again['accepted'], again['duplicates']), (0, 2))
        self.assertEqual(len(self.hub.state(self.tid)['people'][0]['values']), 1)

    def test_values_outside_the_range_and_other_tracks_are_refused(self):
        answer = self.post(value('hi', self.clock.now, 900), value('nan', self.clock.now, float('nan')),
                           value('fut', self.clock.now + 900, 80), value('g', self.clock.now, 80) | {'n': 'glucose'},
                           value('bad id!', self.clock.now, 80), 'not a record')
        self.assertEqual((answer['accepted'], len(answer['rejected'])), (0, 6))

    def test_posting_needs_the_token_from_joining(self):
        with self.assertRaises(Refused) as refused:
            self.hub.post(self.tid, 'made-up', [value('v0', self.clock.now, 70)])
        self.assertEqual(refused.exception.status, 401)

    def test_a_guess_stays_hidden_in_the_feed_until_it_is_due(self):
        self.post(value('v0', self.clock.now, 70))
        self.post(guess('g0', self.clock.now + 180, 110))
        early = self.hub.feed(self.tid, 0)
        self.assertNotIn('v', next(r for r in early['records'] if r['kind'] == 'guess'))
        self.assertNotIn('110', json.dumps(self.hub.state(self.tid)))
        self.clock.now += 180
        self.post(value('v1', self.clock.now, 118))
        self.clock.now += 61
        later = self.hub.feed(self.tid, early['cursor'])
        score = next(r for r in later['records'] if r['kind'] == 'score')
        self.assertEqual((score['v'], score['truth'], score['error']), (110, 118, 8))

    def test_the_feed_never_hands_out_tokens(self):
        self.post(value('v0', self.clock.now, 70))
        everything = json.dumps([self.hub.feed(self.tid, 0), self.hub.state(self.tid), self.hub.export(self.tid)])
        self.assertNotIn(self.ann['token'], everything)

    def test_an_admin_key_guards_creating_trials(self):
        guarded = Hub(clock=self.clock, admin_key='s3cret')
        with self.assertRaises(Refused):
            guarded.create(PULSE)
        self.assertEqual(guarded.create(PULSE, 's3cret'), self.tid)


class PersistenceTest(unittest.TestCase):
    def test_a_restarted_hub_has_the_same_trial_people_and_scores(self):
        with tempfile.TemporaryDirectory() as folder:
            clock = Clock()
            hub = Hub(folder, clock=clock)
            tid = hub.create(PULSE)
            ann = hub.join(tid, 'Ann')
            hub.post(tid, ann['token'], [value('v0', clock.now, 70)])
            hub.post(tid, ann['token'], [guess('g0', clock.now + 180, 110)])
            clock.now += 180
            hub.post(tid, ann['token'], [value('v1', clock.now, 118)])
            clock.now += 61
            before = hub.state(tid)
            again = Hub(folder, clock=clock)
            self.assertEqual(again.state(tid), before)
            self.assertEqual(again.post(tid, ann['token'], [value('v1', clock.now, 118)])['duplicates'], 1)


class HttpTest(unittest.TestCase):
    def setUp(self):
        self.clock = Clock()
        self.server = ThreadingHTTPServer(('127.0.0.1', 0), handler_for(Hub(clock=self.clock)))
        threading.Thread(target=self.server.serve_forever, daemon=True).start()
        self.base = f'http://127.0.0.1:{self.server.server_address[1]}'
        self.opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))

    def tearDown(self):
        self.server.shutdown()
        self.server.server_close()

    def call(self, path, body=None, token=None):
        headers = {'Content-Type': 'application/json'} | ({'Authorization': f'Bearer {token}'} if token else {})
        request = urllib.request.Request(self.base + path, json.dumps(body).encode() if body is not None else None, headers)
        try:
            with self.opener.open(request, timeout=10) as answer:
                raw = answer.read().decode()
                return answer.status, json.loads(raw) if answer.headers['Content-Type'].startswith('application/json') else raw
        except urllib.error.HTTPError as error:
            return error.code, json.loads(error.read().decode())

    def test_a_whole_round_over_http(self):
        status, made = self.call('/api/trials', PULSE)
        self.assertEqual(status, 201)
        tid = made['id']
        self.assertEqual(self.call(f'/t/{tid}/trial.json')[1]['x-prediction']['track'], 'heart_rate')
        me = self.call(f'/t/{tid}/join', {'name': '<b>Ann</b>'})[1]
        self.call(f'/t/{tid}/records', [value('v0', self.clock.now, 70)], me['token'])
        self.assertEqual(self.call(f'/t/{tid}/records', [guess('g0', self.clock.now + 180, 110)], me['token'])[1]['accepted'], 1)
        self.clock.now += 180
        self.call(f'/t/{tid}/records', [value('v1', self.clock.now, 118)], me['token'])
        self.clock.now += 61
        state = self.call(f'/t/{tid}/state')[1]
        self.assertEqual(state['crowd']['mean_error'], 8.0)
        export = self.call(f'/t/{tid}/export.jsonl')[1]
        self.assertEqual(len(export.strip().splitlines()), 5)
        for path in ('/', f'/t/{tid}', f'/t/{tid}/board'):
            status, text = self.call(path)
            self.assertEqual(status, 200)
            self.assertNotIn('__', text.split('<script>')[0])

    def test_refusals_carry_a_reason_and_a_status(self):
        self.assertEqual(self.call('/t/nope/state')[0], 404)
        tid = self.call('/api/trials', PULSE)[1]['id']
        status, answer = self.call(f'/t/{tid}/records', [value('v0', self.clock.now, 70)], 'made-up')
        self.assertEqual((status, 'token' in answer['error']), (401, True))
        self.assertEqual(self.call('/api/trials', {'title': ''})[0], 400)


if __name__ == '__main__':
    unittest.main()
