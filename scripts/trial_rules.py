#!/usr/bin/env python3
"""The rules of a citizen prediction trial: the trial file, its id, the grid a drawn curve snaps to, and the score.

A person sees one of their own tracks up to now and draws how it will go on. The trial file says what is
drawn and how it is judged (docs/citizen-trials.md). This module is the reference for those rules in Python;
`core/.../trial/` holds the same rules in Kotlin for the app, and both are tested on the same examples.

The file, as JSON:
    {"dot": "0.1", "type": "Protocol", "title": ..., "summary": ..., "organizer": ...,
     "x-prediction": {
        "track": "glucose" | "heart_rate" | another name,   "unit": "mg/dL",
        "start_in_s": 0,      the curve starts this long after it is locked
        "horizon_s": 1800,    and covers this long
        "step_s": 300,        one point every step; the drawing snaps to these moments
        "smooth_s": 0,        the truth is the mean of the readings in a window this wide around each point;
                              0 takes the nearest reading. Heart rate is noisy, so it gets 30
        "low": 30, "high": 450,   what a value may be
        "metric": "mean_absolute_error", "baseline": "last_value"}}
Its id is the SHA-256 of its canonical JSON. All times in this module are epoch seconds.
"""
import hashlib
import json
import re

ID_RE = re.compile(r'^[A-Za-z0-9_]{1,32}$')
BLANKS = re.compile(r'[ \t\n\r]+')

DEFAULTS = {
    'heart_rate': dict(unit='beats/min', start_in_s=60, horizon_s=180, step_s=15, smooth_s=30, low=30, high=230),
    'glucose': dict(unit='mg/dL', start_in_s=0, horizon_s=1800, step_s=300, smooth_s=0, low=30, high=450),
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


def normal_trial(body):
    """Checks a trial file and fills its defaults, so the same choices always give the same id."""
    if not isinstance(body, dict):
        raise BadTrial('A trial is a JSON object')
    title = text(body.get('title'), 80)
    if not title:
        raise BadTrial('A trial needs a title')
    rules = body.get('x-prediction')
    if not isinstance(rules, dict):
        raise BadTrial('A trial needs an "x-prediction" object')
    track = rules.get('track')
    if not isinstance(track, str) or not ID_RE.match(track):
        raise BadTrial('x-prediction.track is a short name such as heart_rate or glucose')
    base = DEFAULTS.get(track, {})

    def whole(key, fallback, least, most):
        raw = rules.get(key, base.get(key, fallback))
        if isinstance(raw, bool) or not isinstance(raw, int) or not least <= raw <= most:
            raise BadTrial(f'x-prediction.{key} is a whole number from {least} to {most}')
        return raw

    horizon = whole('horizon_s', 1800, 30, 24 * 3600)
    step = whole('step_s', 300, 5, 3600)
    if horizon % step or horizon // step > 240:
        raise BadTrial('x-prediction.horizon_s is a whole number of steps, at most 240 of them')
    low, high = whole('low', 0, -100000, 100000), whole('high', 1000, -100000, 100000)
    if high <= low:
        raise BadTrial('x-prediction.high must be above x-prediction.low')
    unit = text(rules.get('unit', base.get('unit')), 24)
    if not unit:
        raise BadTrial('x-prediction.unit is needed for a track the rules do not know')
    return {
        'dot': '0.1',
        'type': 'Protocol',
        'title': title,
        'summary': text(body.get('summary'), 400),
        'organizer': text(body.get('organizer'), 80),
        'x-prediction': {
            'track': track, 'unit': unit,
            'start_in_s': whole('start_in_s', 0, 0, 3600),
            'horizon_s': horizon, 'step_s': step,
            'smooth_s': whole('smooth_s', 0, 0, 3600),
            'low': low, 'high': high,
            'metric': 'mean_absolute_error', 'baseline': 'last_value',
        },
    }


def grid(rules, locked):
    """The moments a curve locked at [locked] has a point for: its start, then every step to its end."""
    start = locked + rules['start_in_s']
    return [start + i * rules['step_s'] for i in range(rules['horizon_s'] // rules['step_s'] + 1)]


def ends(rules, locked):
    """When the last point's truth can be known: its moment plus half the window its truth is read from."""
    return grid(rules, locked)[-1] + max(rules['smooth_s'], rules['step_s']) / 2


def truth_at(rules, readings, moment, after):
    """What really was at [moment], from the readings taken after [after]: their mean in the smoothing window
    around it, or with no smoothing the nearest one within half a step. None when no reading is close enough."""
    half = max(rules['smooth_s'], rules['step_s']) / 2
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


def score(rules, locked, guesses, readings):
    """Sets a locked curve against what happened. [guesses] is one value per moment of the grid; [readings] are
    the person's (time, value) pairs. Returns the points, each with its truth and errors where a reading came,
    and the summary: the mean absolute error of the guess and of "no change" over the points that have a
    truth. A curve with truth for fewer than half its points is "missing", never a score."""
    moments = grid(rules, locked)
    if len(guesses) != len(moments):
        raise ValueError(f'A curve for this trial has {len(moments)} points, not {len(guesses)}')
    flat = last_value(rules, readings, locked)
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
