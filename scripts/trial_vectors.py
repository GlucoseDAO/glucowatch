#!/usr/bin/env python3
"""Writes the trial file's test vectors, docs/trial-protocol-vectors/, from the Python reference (trial_rules.py).

valid/NAME.json holds {"file": ..., "canonical": ..., "id": ...}: a trial file, its canonical text and its id.
invalid/NAME.json holds {"file": ..., "refused": ...}: a file every implementation must refuse, and words the
reason contains. core's TrialVectorsTest and test_trial_rules.py read the same files, so an implementation in
any language can test itself against them (docs/trial-protocol.md). Run with `uv run scripts/trial_vectors.py`;
`--check` fails when the files on disk differ from what the reference gives.
"""
import json
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent))
from trial_rules import BadTrial, canonical, normal_trial, trial_id  # noqa: E402

ROOT = Path(__file__).resolve().parent.parent / 'docs' / 'trial-protocol-vectors'
LUNCH_ID = '9a18a36eeeee9c58d381b9cebbef1cd31759ca937370e35c581319472e98845d'
HASH = 'ab' * 32
SCALE = {'id': 'hunger', 'kind': 'question', 'prompt': 'How hungry are you?', 'answer': 'scale', 'min': 1, 'max': 5, 'when': 'guess'}
TWO = [{'track': 'glucose'}, {'track': 'heart_rate', 'predict': False}]

VALID = {
    'one-predicted-track': {'title': 'Lunch', 'x-prediction': {'track': 'glucose'}},
    'shared-and-predicted-tracks': {'title': 'Lunch and pulse', 'summary': 'Guess glucose, share heart rate', 'organizer': 'Workshop',
                                    'x-nonce': 'k3j9x0q2ab', 'x-tracks': TWO},
    'unknown-track-with-unit': {'title': 'Steps', 'x-tracks': [{'track': 'steps', 'unit': 'count', 'horizon_s': 600, 'step_s': 60, 'low': 0, 'high': 5000}]},
    'streamed-by-host': {'title': 'Watch me', 'x-subject': 'host', 'x-prediction': {'track': 'glucose'}},
    'consent-form': {'title': 'Workshop', 'x-prediction': {'track': 'glucose'},
                     'x-consent': {'controller': 'Example University', 'contact': 'trials@example.org', 'purpose': 'Teaching',
                                   'retention_days': 90, 'legal_basis': 'consent', 'link': 'https://example.org/sheet'}},
    'leaderboard-off': {'title': 'Lunch', 'x-leaderboard': 'off', 'x-tracks': TWO, 'x-models': [{'track': 'glucose', 'name': 'linear'}]},
    'new-version': {'title': 'Lunch', 'x-previous': LUNCH_ID, 'x-prediction': {'track': 'glucose'}},
    'models-to-compare': {'title': 'Lunch', 'x-tracks': TWO,
                          'x-models': [{'track': 'glucose', 'name': 'GluFormer small', 'sha256': HASH}, {'track': 'glucose', 'name': 'linear'}]},
    'questions-and-measurement': {'title': 'Lunch', 'x-prediction': {'track': 'glucose'}, 'x-tasks': [
        SCALE,
        {'id': 'meal', 'kind': 'question', 'prompt': 'What did you eat?', 'answer': 'choice', 'choices': ['Pasta', 'Salad', 'Nothing'], 'when': 'join'},
        {'id': 'notes', 'kind': 'question', 'prompt': 'Anything unusual today?', 'answer': 'text', 'when': 'every', 'every_s': 604800},
        {'id': 'finger', 'kind': 'measure', 'prompt': 'Type your fingerstick glucose', 'unit': 'mg/dL', 'min': 20, 'max': 600, 'when': 'every', 'every_s': 3600}]},
    'asked-at-times-and-after-events': {'title': 'Days and meals', 'x-prediction': {'track': 'glucose'}, 'x-tasks': [
        {'id': 'mood', 'kind': 'question', 'prompt': 'How do you feel?', 'answer': 'scale', 'min': 1, 'max': 5, 'when': 'at', 'at': ['20:00', '08:00']},
        {'id': 'after_meal', 'kind': 'measure', 'prompt': 'Fingerstick 2 h after the meal', 'unit': 'mmol/L', 'min': 1, 'max': 33,
         'when': 'after', 'after': 'meal', 'delay_s': 7200},
        {'id': 'felt', 'kind': 'question', 'prompt': 'Did the guess feel right?', 'answer': 'text', 'when': 'after', 'after': 'guess', 'delay_s': 0}]},
    'text-normalised': {'title': '  Пульс\t«после»\n приседаний "x" \\ y ', 'summary': 'line\u0001bell', 'x-prediction': {'track': 'glucose'}},
    'questionnaire-only': {'title': 'Morning check', 'summary': 'Three questions a day, no readings', 'x-tasks': [
        {'id': 'sleep', 'kind': 'question', 'prompt': 'How did you sleep?', 'answer': 'scale', 'min': 1, 'max': 5, 'when': 'at', 'at': ['08:00']},
        {'id': 'fasting', 'kind': 'measure', 'prompt': 'Type your fasting fingerstick glucose', 'unit': 'mmol/L', 'min': 1, 'max': 33, 'when': 'at', 'at': ['07:30']}]},
    'questionnaire-with-empty-tracks': {'title': 'After meals', 'x-tracks': [], 'x-tasks': [
        {'id': 'after_meal', 'kind': 'measure', 'prompt': 'Fingerstick 2 h after the meal', 'unit': 'mmol/L', 'min': 1, 'max': 33,
         'when': 'after', 'after': 'meal', 'delay_s': 7200}]},
    'empty-new-fields-change-nothing': {'title': 'Lunch', 'x-previous': '', 'x-leaderboard': '', 'x-models': [], 'x-tasks': [], 'x-prediction': {'track': 'glucose'}},
}

INVALID = {
    'not-an-object': ([1, 2], 'JSON object'),
    'no-title': ({'x-prediction': {'track': 'glucose'}}, 'title'),
    'no-tracks': ({'title': 'x', 'x-tracks': []}, 'x-tracks'),
    'no-tracks-and-no-questions': ({'title': 'x', 'x-tasks': []}, 'x-tasks'),
    'streamed-questionnaire': ({'title': 'x', 'x-subject': 'host', 'x-tasks': [SCALE | {'when': 'join'}]}, 'needs a track'),
    'unknown-extension': ({'title': 'x', 'x-prediction': {'track': 'glucose'}, 'x-rounds': {}}, 'x-rounds'),
    'track-named-twice': ({'title': 'x', 'x-tracks': [{'track': 'glucose'}, {'track': 'glucose'}]}, 'named once'),
    'unknown-track-without-unit': ({'title': 'x', 'x-tracks': [{'track': 'steps'}]}, 'unit'),
    'horizon-not-whole-steps': ({'title': 'x', 'x-tracks': [{'track': 'glucose', 'horizon_s': 1000}]}, 'whole number of steps'),
    'high-below-low': ({'title': 'x', 'x-tracks': [{'track': 'glucose', 'low': 100, 'high': 50}]}, 'above'),
    'subject-not-host': ({'title': 'x', 'x-subject': 'p1', 'x-prediction': {'track': 'glucose'}}, 'x-subject'),
    'leaderboard-not-off': ({'title': 'x', 'x-leaderboard': False, 'x-prediction': {'track': 'glucose'}}, 'x-leaderboard'),
    'consent-without-contact': ({'title': 'x', 'x-prediction': {'track': 'glucose'},
                                 'x-consent': {'controller': 'U', 'contact': '', 'purpose': 'p', 'retention_days': 9}}, 'contact'),
    'previous-not-an-id': ({'title': 'x', 'x-previous': 'ABC', 'x-prediction': {'track': 'glucose'}}, 'x-previous'),
    'model-on-a-shared-track': ({'title': 'x', 'x-tracks': TWO, 'x-models': [{'track': 'heart_rate', 'name': 'm'}]}, 'does not guess'),
    'model-hash-too-short': ({'title': 'x', 'x-tracks': TWO, 'x-models': [{'track': 'glucose', 'name': 'm', 'sha256': '12'}]}, 'sha256'),
    'model-listed-twice': ({'title': 'x', 'x-tracks': TWO, 'x-models': [{'track': 'glucose', 'name': 'm'}, {'track': 'glucose', 'name': 'm'}]}, 'listed once'),
    'model-name-twice': ({'title': 'x', 'x-tracks': TWO, 'x-models': [{'track': 'glucose', 'name': 'Koopman'}, {'track': 'glucose', 'name': 'koopman', 'sha256': HASH}]}, 'different names'),
    'task-kind-unknown': ({'title': 'x', 'x-tracks': TWO, 'x-tasks': [{**SCALE, 'kind': 'poll'}]}, 'kind'),
    'scale-upside-down': ({'title': 'x', 'x-tracks': TWO, 'x-tasks': [{**SCALE, 'min': 5, 'max': 1}]}, 'scale'),
    'choice-with-one-option': ({'title': 'x', 'x-tracks': TWO, 'x-tasks': [{'id': 'q', 'kind': 'question', 'prompt': 'p', 'answer': 'choice', 'choices': ['a'], 'when': 'join'}]}, 'choice'),
    'measurement-without-unit': ({'title': 'x', 'x-tracks': TWO, 'x-tasks': [{'id': 'q', 'kind': 'measure', 'prompt': 'p', 'min': 0, 'max': 9, 'when': 'join'}]}, 'unit'),
    'repeat-too-often': ({'title': 'x', 'x-tracks': TWO, 'x-tasks': [{**SCALE, 'when': 'every', 'every_s': 60}]}, 'every_s'),
    'task-named-like-a-track': ({'title': 'x', 'x-tracks': TWO, 'x-tasks': [{**SCALE, 'id': 'glucose'}]}, 'name of a track'),
    'time-of-day-out-of-range': ({'title': 'x', 'x-tracks': TWO, 'x-tasks': [{**SCALE, 'when': 'at', 'at': ['24:00']}]}, 'times of day'),
    'times-without-at': ({'title': 'x', 'x-tracks': TWO, 'x-tasks': [{**SCALE, 'when': 'at'}]}, 'times of day'),
    'after-unknown-event': ({'title': 'x', 'x-tracks': TWO, 'x-tasks': [{**SCALE, 'when': 'after', 'after': 'sleep', 'delay_s': 60}]}, 'meal, bolus, workout or guess'),
    'delay-over-a-day': ({'title': 'x', 'x-tracks': TWO, 'x-tasks': [{**SCALE, 'when': 'after', 'after': 'meal', 'delay_s': 90000}]}, 'delay_s'),
    'delay-without-after': ({'title': 'x', 'x-tracks': TWO, 'x-tasks': [{**SCALE, 'delay_s': 600}]}, 'after an event'),
    'task-id-twice': ({'title': 'x', 'x-tracks': TWO, 'x-tasks': [SCALE, {**SCALE, 'prompt': 'again'}]}, 'used once'),
}


def files():
    out = {}
    for name, body in VALID.items():
        spec = normal_trial(body)
        out[f'valid/{name}.json'] = {'file': body, 'canonical': canonical(spec).decode(), 'id': trial_id(spec)}
    for name, (body, words) in INVALID.items():
        try:
            normal_trial(body)
        except BadTrial as e:
            assert words.lower() in str(e).lower(), (name, str(e))
        else:
            raise AssertionError(f'{name} was accepted')
        out[f'invalid/{name}.json'] = {'file': body, 'refused': words}
    return {path: json.dumps(value, ensure_ascii=False, indent=1) + '\n' for path, value in out.items()}


def main():
    wanted = files()
    if '--check' in sys.argv:
        on_disk = {str(p.relative_to(ROOT)): p.read_text() for p in ROOT.rglob('*.json')}
        if on_disk != wanted:
            sys.exit('docs/trial-protocol-vectors differs from the reference: run uv run scripts/trial_vectors.py')
        print(f'{len(wanted)} vectors match')
        return
    for path, text in wanted.items():
        target = ROOT / path
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(text)
    print(f'wrote {len(wanted)} vectors to {ROOT}')


if __name__ == '__main__':
    main()
