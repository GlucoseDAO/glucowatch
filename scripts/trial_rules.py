#!/usr/bin/env python3
"""The rules of a citizen prediction trial: the trial file, its id, the grid a drawn curve snaps to, and the score.

A trial names the tracks it asks people for (glucose, heart rate, ...). Every named track is shared while a
person's session runs; a track marked `predict` is also guessed: the person sees their own line up to now and
draws how it will go on (docs/citizen-trials.md). This module is the reference for those rules in Python;
`core/.../trial/` holds the same rules in Kotlin for the app, and both are tested on the same examples.

The file, as JSON:
    {"dot": "0.1", "type": "Protocol", "title": ..., "summary": ..., "organizer": ...,
     "x-nonce": "k3j9x0q2ab",    random letters and digits a host's app adds, so two trials with the same
                                 title and rules are still two trials; empty when a file is written by hand
     "x-subject": "host",        only in a streamed trial: the host streams the tracks from their phone and
                                 every participant guesses the host's readings, not their own
     "x-leaderboard": "off",     only when the host turned the leaderboard off: a participant's app then shows
                                 them their own results and nobody else's
     "x-tracks": [
       {"track": "glucose" | "heart_rate" | another name,   "unit": "mg/dL",
        "predict": true,      people draw guesses for this track; false means it is only shared
        "start_in_s": 0,      a curve starts this long after it is locked
        "horizon_s": 3600,    and covers this long
        "step_s": 300,        one point every step; the drawing snaps to these moments
        "smooth_s": 0,        the truth is the mean of the readings in a window this wide around each point;
                              0 takes the nearest reading. Heart rate is noisy, so it gets 30
        "low": 30, "high": 450}]}   what a value may be
The tracks are kept sorted by name, and a track is named once. A file with one `"x-prediction": {...}` object
in place of the list is read as a trial of that one predicted track. A guess is judged by its mean absolute
error, beside "no change", a flat line at the last value seen. The id of a trial is the SHA-256 of its
canonical JSON. All times in this module are epoch seconds.
"""
import hashlib
import json
import re

ID_RE = re.compile(r'^[A-Za-z0-9_]{1,32}$')
BLANKS = re.compile(r'[ \t\n\r]+')
NONCE_RE = re.compile(r'^[A-Za-z0-9]{0,32}$')
WHOLE_RE = re.compile(r'^-?[0-9]{1,9}$')
# The extension fields these rules read; a trial with another one is refused, as its rules would be ignored.
TIME_RE = re.compile(r'^([01][0-9]|2[0-3]):[0-5][0-9]$')
RESERVED = {'consent', 'completion_asked', 'completion_answered', 'completion_skipped'}
KNOWN_EXTENSIONS = {'x-consent', 'x-leaderboard', 'x-models', 'x-nonce', 'x-prediction', 'x-previous', 'x-subject', 'x-tasks', 'x-tracks'}
PREVIOUS_RE = re.compile(r'^([0-9a-f]{64})?$')
SHA256_RE = re.compile(r'^[0-9a-f]{64}$')

DEFAULTS = {
    'heart_rate': dict(unit='beats/min', start_in_s=0, horizon_s=3600, step_s=300, smooth_s=300, low=30, high=230),
    'glucose': dict(unit='mg/dL', start_in_s=0, horizon_s=3600, step_s=300, smooth_s=0, low=30, high=450),
}


class BadTrial(ValueError):
    """A trial file the rules do not accept; the text says which field."""


def canonical(value):
    """Canonical JSON: sorted keys, no spaces, UTF-8. Equal to RFC 8785 (JCS) for trial files, which hold
    strings, whole numbers and objects with ASCII keys."""
    return json.dumps(value, sort_keys=True, separators=(',', ':'), ensure_ascii=False).encode('utf-8')


def trial_id(spec):
    return hashlib.sha256(canonical(spec)).hexdigest()


def text(value, most):
    """A text field as the file keeps it: runs of spaces, tabs and line ends become one space, the ends are
    trimmed, and it is cut to [most] characters. Anything that is not a string counts as empty. Spelled out
    so that every language normalises the same way."""
    if not isinstance(value, str):
        return ''
    return BLANKS.sub(' ', value).strip(' ')[:most]


def normal_track(rules, predict_default=True):
    """One track of a trial, checked and with its defaults filled."""
    if not isinstance(rules, dict):
        raise BadTrial('A track is a JSON object')
    track = rules.get('track')
    if not isinstance(track, str) or not ID_RE.match(track):
        raise BadTrial('track is a short name such as heart_rate or glucose')
    base = DEFAULTS.get(track, {})

    def whole(key, fallback, least, most):
        raw = rules.get(key, base.get(key, fallback))
        if isinstance(raw, bool) or not isinstance(raw, int) or not least <= raw <= most:
            raise BadTrial(f'{track}.{key} is a whole number from {least} to {most}')
        return raw

    predict = rules.get('predict', predict_default)
    if not isinstance(predict, bool):
        raise BadTrial(f'{track}.predict is true or false')
    horizon = whole('horizon_s', 1800, 30, 24 * 3600)
    step = whole('step_s', 300, 5, 3600)
    if horizon % step or horizon // step > 240:
        raise BadTrial(f'{track}.horizon_s is a whole number of steps, at most 240 of them')
    low, high = whole('low', 0, -100000, 100000), whole('high', 1000, -100000, 100000)
    if high <= low:
        raise BadTrial(f'{track}.high must be above {track}.low')
    unit = text(rules.get('unit', base.get('unit')), 24)
    if not unit:
        raise BadTrial(f'{track}.unit is needed for a track the rules do not know')
    return {
        'track': track, 'unit': unit, 'predict': predict,
        'start_in_s': whole('start_in_s', 0, 0, 3600),
        'horizon_s': horizon, 'step_s': step,
        'smooth_s': whole('smooth_s', 0, 0, 3600),
        'low': low, 'high': high,
    }


def normal_trial(body):
    """Checks a trial file and fills its defaults, so the same choices always give the same id."""
    if not isinstance(body, dict):
        raise BadTrial('A trial is a JSON object')
    unknown = sorted(k for k in body if k.startswith('x-') and k not in KNOWN_EXTENSIONS)
    if unknown:
        raise BadTrial(f'This trial uses "{unknown[0]}", which these rules do not know. Update them.')
    title = text(body.get('title'), 80)
    if not title:
        raise BadTrial('A trial needs a title')
    listed = body.get('x-tracks')
    if listed is None and isinstance(body.get('x-prediction'), dict):
        listed = [body['x-prediction']]
    if listed is None:
        listed = []
    if not isinstance(listed, list):
        raise BadTrial('x-tracks is a list')
    # A questionnaire has no track: "x-tracks" is then empty or left out, and "x-tasks" holds its questions.
    if not listed and not listed_field(body, 'x-tasks', 20):
        raise BadTrial('A trial needs "x-tracks", a list of at least one track, or "x-tasks", at least one question')
    if len(listed) > 16:
        raise BadTrial('A trial has at most 16 tracks')
    nonce = body.get('x-nonce', '')
    if not isinstance(nonce, str) or not NONCE_RE.match(nonce):
        raise BadTrial('x-nonce is at most 32 letters and digits')
    subject = body.get('x-subject', '')
    if subject not in ('', 'host'):
        raise BadTrial('x-subject is "host" or left out')
    tracks = sorted((normal_track(item) for item in listed), key=lambda t: t['track'])
    if subject and not tracks:
        raise BadTrial("A trial that streams the host's readings needs a track")
    names = [t['track'] for t in tracks]
    if len(set(names)) != len(names):
        raise BadTrial('A track is named once in a trial')
    spec = {
        'dot': '0.1',
        'type': 'Protocol',
        'title': title,
        'summary': text(body.get('summary'), 400),
        'organizer': text(body.get('organizer'), 80),
        'x-nonce': nonce,
        'x-tracks': tracks,
    }
    # Whose readings everyone guesses: only written when the host streams them, so older trials keep their ids.
    if subject:
        spec['x-subject'] = subject
    consent = body.get('x-consent')
    if consent is not None:
        spec['x-consent'] = normal_consent(consent)
    leaderboard = body.get('x-leaderboard', '')
    if leaderboard not in ('', 'off'):
        raise BadTrial('x-leaderboard is "off" or left out')
    if leaderboard:
        spec['x-leaderboard'] = leaderboard
    # The version this one replaces, the models to compare against and the questions: written only when set,
    # so trials made before them keep their ids (docs/trial-protocol.md).
    previous = body.get('x-previous', '')
    if not isinstance(previous, str) or not PREVIOUS_RE.match(previous):
        raise BadTrial('x-previous is the id of an earlier version: 64 lowercase hex digits')
    if previous:
        spec['x-previous'] = previous
    guessed = {t['track'] for t in tracks if t['predict']}
    models = sorted((normal_model(m) for m in listed_field(body, 'x-models', 8)), key=lambda m: (m['track'], m['name'], m['sha256']))
    for m in models:
        if m['track'] not in guessed:
            raise BadTrial(f"Model {m['name']} compares on {m['track']}, which this trial does not guess")
    if len({(m['track'], m['name'], m['sha256']) for m in models}) != len(models):
        raise BadTrial('A model is listed once in a trial')
    if len({(m['track'], m['name'].lower()) for m in models}) != len(models):
        raise BadTrial('Two models on one track need different names')
    if models:
        spec['x-models'] = models
    tasks = sorted((normal_task(t) for t in listed_field(body, 'x-tasks', 20)), key=lambda t: t['id'])
    if len({t['id'] for t in tasks}) != len(tasks):
        raise BadTrial("A task's id is used once in a trial")
    for t in tasks:
        if t['id'] in names:
            raise BadTrial(f"Task {t['id']} has the name of a track")
    # The app writes devices of its own beside a person's tracks: their agreement and how much they answered.
    for name in names + [t['id'] for t in tasks]:
        if name in RESERVED:
            raise BadTrial(f'{name} is a name the app keeps for itself; choose another')
    if tasks:
        spec['x-tasks'] = tasks
    return spec


def listed_field(body, key, most):
    value = body.get(key)
    if value is None:
        return []
    if not isinstance(value, list):
        raise BadTrial(f'{key} is a list')
    if len(value) > most:
        raise BadTrial(f'{key} has at most {most} entries')
    return value


def normal_model(raw):
    """A model every guess on a track is compared against: a name, and the SHA-256 of its file, or empty for one
    of the app's own predictors."""
    if not isinstance(raw, dict):
        raise BadTrial('A model in x-models is a JSON object')
    model = {'name': text(raw.get('name'), 60), 'sha256': text(raw.get('sha256'), 64), 'track': text(raw.get('track'), 32)}
    if not model['name']:
        raise BadTrial('A model in x-models needs a name')
    if model['sha256'] and not SHA256_RE.match(model['sha256']):
        raise BadTrial('x-models.sha256 is 64 lowercase hex digits or left out')
    return model


def normal_task(raw):
    """A question or a measurement request, every key filled so the same task always gives the same id."""
    if not isinstance(raw, dict):
        raise BadTrial('A task in x-tasks is a JSON object')

    def whole(key):
        value = raw.get(key, 0)
        if isinstance(value, bool) or not isinstance(value, int) or not WHOLE_RE.match(str(value)):
            raise BadTrial(f'x-tasks.{key} is a whole number')
        return value

    kind = text(raw.get('kind'), 16)
    task = {
        'answer': text(raw.get('answer'), 16) or ('number' if kind == 'measure' else ''),
        'choices': [text(c, 40) for c in listed_field(raw, 'choices', 8)],
        'every_s': whole('every_s'), 'id': text(raw.get('id'), 32), 'kind': kind,
        'max': whole('max'), 'min': whole('min'),
        'prompt': text(raw.get('prompt'), 200), 'unit': text(raw.get('unit'), 24), 'when': text(raw.get('when'), 16),
    }
    when = task['when']
    at = sorted(text(t, 5) for t in listed_field(raw, 'at', 8))
    after, delay = text(raw.get('after'), 16), whole('delay_s')
    # 'after', 'at' and 'delay_s' are kept only on the tasks that use them, so files made before them keep their ids.
    if when == 'at':
        task['at'] = at
    if when == 'after':
        task['after'], task['delay_s'] = after, delay
    task = dict(sorted(task.items()))
    tid, answer, low, high, choices = task['id'], task['answer'], task['min'], task['max'], task['choices']
    if not ID_RE.match(tid):
        raise BadTrial("A task's id is a short name of letters, digits and _")
    if kind not in ('question', 'measure'):
        raise BadTrial(f'{tid}.kind is "question" or "measure"')
    if not task['prompt']:
        raise BadTrial(f'{tid}.prompt is the text a person answers')
    if answer not in ('scale', 'number', 'choice', 'text'):
        raise BadTrial(f'{tid}.answer is scale, number, choice or text')
    if when not in ('join', 'guess', 'every', 'at', 'after'):
        raise BadTrial(f'{tid}.when is join, guess, every, at or after')
    if kind == 'measure' and (answer != 'number' or not task['unit']):
        raise BadTrial(f'{tid}: a measurement is a number with a unit')
    if answer == 'scale' and (low >= high or high - low > 100):
        raise BadTrial(f'{tid}: a scale runs from min to a higher max, at most 100 apart')
    if answer == 'number' and low >= high:
        raise BadTrial(f'{tid}: a number has a min below its max')
    if answer in ('text', 'choice') and (low or high):
        raise BadTrial(f'{tid}: min and max belong to a scale or a number')
    if answer == 'choice' and (not 2 <= len(choices) <= 8 or not all(choices) or len(set(choices)) != len(choices)):
        raise BadTrial(f'{tid}: a choice has 2 to 8 different options')
    if answer != 'choice' and choices:
        raise BadTrial(f'{tid}: choices belong to a choice')
    if task['when'] == 'every' and not 900 <= task['every_s'] <= 604800:
        raise BadTrial(f'{tid}.every_s is 900 to 604800 seconds (a week)')
    if task['when'] != 'every' and task['every_s']:
        raise BadTrial(f'{tid}.every_s belongs to a task asked every so often')
    if when == 'at' and (not 1 <= len(at) <= 8 or not all(TIME_RE.match(t) for t in at) or len(set(at)) != len(at)):
        raise BadTrial(f'{tid}.at is 1 to 8 different times of day, each HH:MM from 00:00 to 23:59')
    if when != 'at' and at:
        raise BadTrial(f'{tid}.at belongs to a task asked at times of day')
    if when == 'after' and after not in ('meal', 'bolus', 'workout', 'guess'):
        raise BadTrial(f'{tid}.after is meal, bolus, workout or guess')
    if when == 'after' and not 0 <= delay <= 86400:
        raise BadTrial(f'{tid}.delay_s is 0 to 86400 seconds (a day)')
    if when != 'after' and (after or delay):
        raise BadTrial(f'{tid}.after and delay_s belong to a task asked after an event')
    return task


def normal_consent(raw):
    """The host's consent form: who is responsible, a contact, the purpose and how long data is kept, all required;
    the legal basis and an information link when the host has them."""
    if not isinstance(raw, dict):
        raise BadTrial('x-consent is an object')
    days = raw.get('retention_days')
    if isinstance(days, bool) or not isinstance(days, int) or not WHOLE_RE.match(str(days)):
        raise BadTrial('x-consent.retention_days is a whole number of days')
    form = {
        'contact': text(raw.get('contact'), 200),
        'controller': text(raw.get('controller'), 200),
        'legal_basis': text(raw.get('legal_basis'), 200),
        'link': text(raw.get('link'), 400),
        'purpose': text(raw.get('purpose'), 1000),
        'retention_days': days,
    }
    if not form['controller'] or not form['contact'] or not form['purpose']:
        raise BadTrial('Consent needs who is responsible, a contact and the purpose')
    if not 1 <= days <= 3650:
        raise BadTrial('Consent keeps data for 1 to 3650 days')
    if form['link'] and not form['link'].startswith(('https://', 'http://')):
        raise BadTrial('The information link is a web address')
    return form


def track_rules(spec, track):
    """The rules of one track of a trial, or BadTrial when the trial does not name it."""
    for rules in spec['x-tracks']:
        if rules['track'] == track:
            return rules
    raise BadTrial(f'This trial has no track "{track}"')


def predicted(spec):
    """The tracks of a trial that people draw guesses for."""
    return [rules for rules in spec['x-tracks'] if rules['predict']]


def grid(rules, locked):
    """The moments a curve locked at [locked] has a point for: its start, then every step to its end."""
    start = locked + rules['start_in_s']
    return [start + i * rules['step_s'] for i in range(rules['horizon_s'] // rules['step_s'] + 1)]


def half_window(rules):
    """Half the window a point's truth is read from: half the smoothing window when the track is smoothed,
    else half a step, which is how far the nearest reading may be."""
    return (rules['smooth_s'] if rules['smooth_s'] > 0 else rules['step_s']) / 2


def ends(rules, locked):
    """When the last point's truth can be known: its moment plus half the window its truth is read from."""
    return grid(rules, locked)[-1] + half_window(rules)


def truth_at(rules, readings, moment, after):
    """What really was at [moment], from the readings taken after [after]: their mean in the smoothing window
    around it, or with no smoothing the nearest one within half a step. None when no reading is close enough."""
    half = half_window(rules)
    near = [(t, v) for t, v in readings if t > after and abs(t - moment) <= half]
    if not near:
        return None
    if rules['smooth_s'] == 0:
        return min(near, key=lambda r: (abs(r[0] - moment), r[0]))[1]
    return sum(v for _, v in near) / len(near)


def last_value(rules, readings, locked):
    """What the person saw last when they locked: the mean of the readings in the smoothing window that ends
    at [locked], or with no smoothing the last reading. This flat line is the "no change" guess."""
    before = [(t, v) for t, v in readings if t <= locked]
    if not before:
        return None
    if rules['smooth_s'] == 0:
        return max(before)[1]
    window = [v for t, v in before if t > locked - rules['smooth_s']]
    return sum(window) / len(window) if window else max(before)[1]


NOT_GIVEN = object()


def score(rules, locked, guesses, readings, base=NOT_GIVEN):
    """Sets a locked curve against what happened. [guesses] is one value per moment of the grid; [readings] are
    the person's (time, value) pairs. Returns the points, each with its truth and errors where a reading came,
    and the summary: the mean absolute error of the guess and of "no change" over the points that have a
    truth. A curve with truth for fewer than half its points is "missing", never a score. [base] is the "no
    change" value the person saw at the lock, when the caller kept it; without it, it is read from the readings."""
    moments = grid(rules, locked)
    if len(guesses) != len(moments):
        raise ValueError(f'A curve for this trial has {len(moments)} points, not {len(guesses)}')
    flat = last_value(rules, readings, locked) if base is NOT_GIVEN else base
    points = []
    for moment, guess in zip(moments, guesses):
        truth = truth_at(rules, readings, moment, locked)
        point = {'t': moment, 'guess': guess, 'truth': truth}
        if truth is not None:
            point['error'] = abs(guess - truth)
            if flat is not None:
                point['base_error'] = abs(flat - truth)
        points.append(point)
    known = [p for p in points if p['truth'] is not None]
    paired = [p for p in known if 'base_error' in p]
    enough = len(known) * 2 >= len(points)
    return {
        'status': 'scored' if enough else 'missing',
        'points': points, 'known': len(known), 'of': len(points), 'base': flat,
        'error': sum(p['error'] for p in known) / len(known) if enough else None,
        'base_error': sum(p['base_error'] for p in paired) / len(paired) if enough and paired else None,
    }
