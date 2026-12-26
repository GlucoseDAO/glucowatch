# The trial file: an open protocol

A trial is one JSON file. It holds everything a participant's app needs to run the trial the same way as everyone
else: what is shared, what is guessed and how a guess is judged, what is asked, which models every guess is set
against, and the consent form. Any app may implement it. Two implementations exist and are tested on the same files:

- Kotlin, for the apps: [`core/.../trial/TrialProtocol.kt`](../core/src/main/kotlin/glucowatch/core/trial/TrialProtocol.kt)
- Python, the reference: [`scripts/trial_rules.py`](../scripts/trial_rules.py)

A machine-readable outline is [`docs/trial-protocol.schema.json`](trial-protocol.schema.json) (JSON Schema 2020-12).
The schema checks shapes only. The rules below that it cannot express (a model must name a guessed track, a task's id
must not be a track's name, the canonical form) are checked by the two implementations.

How trials run, for hosts and participants: [trials.md](trials.md). Why the protocol is shaped this way:
[citizen-trials.md](citizen-trials.md).

## Identity and versions

A trial's **id** is the SHA-256, in lowercase hex, of its canonical JSON:

- keys sorted, no spaces, UTF-8, strings escaped as RFC 8785 does (only `"`, `\` and control characters);
- every default filled in, so a file that leaves out a field and one that spells out its default are the same trial;
- text fields normalised: runs of spaces, tabs and line ends become one space, the ends trimmed, cut to the field's
  length;
- lists sorted: tracks by name, models by track, name and hash, tasks by id.

Changing any rule, question, model or word of the consent form makes another trial, with another id. Consent records
name the id, so they say exactly which text a person agreed to.

**`x-previous`** links a version to the one it replaces. An app that edits a trial writes the earlier trial's id
there. Because the field is part of the new version's id, each id fixes its whole line of descent. A participant's
app that knows the earlier version can then list what changed (`TrialProtocol.changesFrom`). A first version leaves
the field out.

**Unknown fields.** A field starting `x-` that an app does not know makes it refuse the trial with "update the
app". An older app therefore never runs a trial with rules it would ignore. Other unknown fields are not rules and
are ignored. A new field is added only in a way that leaves the ids of files without it unchanged: it is written
only when it is set.

## Fields

| Field | Required | What it is |
|---|---|---|
| `title` | yes | up to 80 characters |
| `summary` | no | up to 400 characters |
| `organizer` | no | up to 80 characters |
| `dot`, `type` | written by the app | always `"0.1"` and `"Protocol"` |
| `x-tracks` | yes, unless `x-tasks` has a question | 0 to 16 tracks; see below. One `x-prediction` object in place of the list is read as a list of that one track. A trial with no track is a questionnaire (below) |
| `x-nonce` | no | up to 32 letters and digits a host's app adds, so two trials with the same title and rules are still two |
| `x-subject` | no | `"host"`: the host streams and everyone guesses the host's readings. Left out: each person guesses their own |
| `x-consent` | no | the host's consent form; see below |
| `x-leaderboard` | no | `"off"`: the app shows a participant only their own results, and the host everyone's. Left out: everyone sees the leaderboard. An invitation made for such a trial may read only that person's own data on the server, and the host's when the host streams |
| `x-previous` | no | the id of the version this one replaces |
| `x-models` | no | up to 8 models every guess is compared against; see below |
| `x-tasks` | no | up to 20 questions and measurement requests; see below |

### A track

| Key | Default | What it is |
|---|---|---|
| `track` | (required) | a name of letters, digits and `_`, up to 32: `glucose`, `heart_rate`, `steps`, ... |
| `unit` | known tracks: `mg/dL`, `beats/min` | required for a track the rules do not know |
| `predict` | `true` | people draw guesses for it; `false`: only shared |
| `start_in_s` | 0 | a guess starts this long after it is locked (0 to 3600) |
| `horizon_s` | 3600 for known tracks, else 1800 | how far a guess reaches: a whole number of steps, at most 240 |
| `step_s` | 300 | one point every step; a drawing snaps to these moments |
| `smooth_s` | heart rate 300, else 0 | truth is the mean of the readings in a window this wide; 0 takes the nearest reading |
| `low`, `high` | glucose 30–450, heart rate 30–230, else 0–1000 | the values a reading may have |

A guess is scored by its mean absolute error against what happened, beside "no change", a flat line at the last
value the person saw. Only readings that arrived after the lock count. A guess with truth for fewer than half its
points is "missing", never a score.

### The consent form (`x-consent`)

`controller` (who is responsible for the data), `contact` (to ask, withdraw or ask for deletion) and `purpose` are
required, as is `retention_days` (1 to 3650). `legal_basis` and `link` (an http(s) address of the full information
sheet) are optional. An app shows the form before joining and records the person's yes against the trial's id.

### Models to compare against (`x-models`)

```json
{"track": "glucose", "name": "GluFormer small", "sha256": "<64 hex digits of the model file>"}
```

Two models on one track have different names (compared without case), since the results name a model by its name.
Each guess on `track`, which must be a guessed track, is scored beside the forecast this model made for the same
moment, so a person sees how they did against each model. `sha256` is the hash of the model file a participant
imports (an ONNX model), so everyone compares against the same weights. A participant whose app has no file with
that hash is told which one to import, and their guesses are still scored. Left empty, `name` refers to one of the
app's own predictors. A model runs only when a guess is locked, never in the background.

### Questions and measurement requests (`x-tasks`)

```json
{"id": "hunger", "kind": "question", "prompt": "How hungry are you?", "answer": "scale", "min": 1, "max": 5, "when": "guess"}
{"id": "meal", "kind": "question", "prompt": "What did you eat?", "answer": "choice", "choices": ["Pasta", "Salad", "Nothing"], "when": "join"}
{"id": "finger", "kind": "measure", "prompt": "Type your fingerstick glucose", "unit": "mg/dL", "min": 20, "max": 600, "when": "every", "every_s": 3600}
{"id": "mood", "kind": "question", "prompt": "How do you feel?", "answer": "scale", "min": 1, "max": 5, "when": "at", "at": ["08:00", "20:00"]}
{"id": "after_meal", "kind": "measure", "prompt": "Fingerstick 2 h after the meal", "unit": "mmol/L", "min": 1, "max": 33, "when": "after", "after": "meal", "delay_s": 7200}
```

| Key | What it is |
|---|---|
| `id` | letters, digits and `_`, up to 32, not a track's name; the answers are stored under it |
| `kind` | `question`, or `measure` for a value the person takes themselves. A measurement is kept as a track of its own |
| `prompt` | the text the person answers, up to 200 characters |
| `answer` | `scale` (whole numbers `min` to `max`, at most 100 apart), `number` (`min` below `max`), `choice` (2 to 8 different `choices`), or `text`. A measurement is always a `number` and needs a `unit` |
| `when` | `join` (once), `guess` (with each locked guess), `every` (every `every_s` seconds, 900 (15 minutes) to 604800 (a week), while the session runs), `at` (at each time of day in `at`), or `after` (`delay_s` after each event named by `after`) |
| `at` | for `at` only: 1 to 8 different local times of day, `HH:MM` from `00:00` to `23:59`; the canonical form sorts them |
| `after` | for `after` only: `meal` (carbs logged), `bolus` (an insulin dose the person gave; a loop's automatic doses do not count), `workout` (the end of a recorded workout), or `guess` (a locked guess) |
| `delay_s` | for `after` only: how long after the event the task is asked, 0 to 86400 (a day) |

Defaults written into the canonical form: `choices` `[]`, `min`, `max` and `every_s` 0, `unit` `""`. `at` is
written only for an `at` task, and `after` and `delay_s` only for an `after` task (`delay_s` even when 0), so files
made before these keys keep their ids. A reminder
for an `every` task is a local notification on the person's phone.

**When a task is asked, and what an answer stores.** A `join` task is asked until it is answered or skipped, before
the start too. A `guess` task is asked for the person's latest locked guess, once. An `every` task is asked when
the session starts and again `every_s` after its last answer or skip. An `at` task is asked from its latest time of
day that passed while the session runs, in the phone's time zone, until that asking is answered or skipped or its
next time comes; a time before the session started is not asked. An `after` task is asked once `delay_s` has passed
after the latest event of its kind that happened while the session runs, once per event, and lapses unanswered a
day after it fell due; events come from the person's own data on their phone (in a streamed trial, a participant's
`after` tasks follow only their own guesses). Every answer starts blank; a blank one stays
asked, and a skip skips that one asking (a skipped `guess` task leaves the guess locked). An answer is stored as
series `<id>.value` at the moment it was given: the number for `scale`, `number` and `measure`, and for `choice`
the position of the chosen option, counted from 0. An answer asked with a guess (a `guess` task, or an `after`
task that follows a guess) also stores
`<id>.guess_made`, the guess's lock time. An answer to an `at` task, or to an `after` task that follows a meal, a dose or a workout, also
stores `<id>.asked_for`, the asking it answers: the time of day it fell due, or the time of that event. A `text` answer stays on the
person's phone and is never sent.

### A questionnaire: questions and no tracks

A trial whose `x-tracks` is empty or left out is a questionnaire: it asks the questions and measurements in
`x-tasks` (at least one) and nothing else. There are no readings, no guesses and no scores; the app shows only
the questions and the answers. Its canonical text carries `"x-tracks":[]`, so leaving the key out or writing it
empty gives the same id. A streamed trial (`x-subject`) needs a track, since its people guess the host's
readings. A file with no track and no question is refused.

## A trial as a link

A whole trial file fits in one link, for a QR code or a chat message:
`glucowatch://trial-file?f=` followed by the file's canonical text, compressed with raw DEFLATE (no zlib header)
and written in base64url without padding. Reading the link gives back the canonical text, so the trial keeps
its id. The link holds no server and no login: it carries only the rules and is never an invitation. GlucoWatch
offers no link longer than 2000 characters, because a longer one makes a QR code that phone cameras read
badly; such a trial is sent as a file. In Python:

```python
import base64, zlib
c = zlib.compressobj(9, zlib.DEFLATED, -15)
link = "glucowatch://trial-file?f=" + base64.urlsafe_b64encode(c.compress(canonical) + c.flush()).decode().rstrip("=")
```

## An example

```json
{
  "title": "Lunch",
  "x-previous": "9a18a36eeeee9c58d381b9cebbef1cd31759ca937370e35c581319472e98845d",
  "x-tracks": [{"track": "glucose"}, {"track": "heart_rate", "predict": false}],
  "x-models": [{"track": "glucose", "name": "linear"}],
  "x-tasks": [{"id": "hunger", "kind": "question", "prompt": "How hungry are you?", "answer": "scale", "min": 1, "max": 5, "when": "guess"}]
}
```

**Test vectors** for any implementation are in [`docs/trial-protocol-vectors/`](trial-protocol-vectors/):
`valid/` files with their canonical text and id, `invalid/` files with the reason each is refused. They are written
from the Python reference by `uv run scripts/trial_vectors.py`. An implementation that gives the same canonical text
and id for every valid file, and refuses every invalid one, reads trials the same way as these apps.

The tests also hold fixed ids for files like this one, in both languages:
[`TrialProtocolTest.kt`](../core/src/test/kotlin/glucowatch/core/trial/TrialProtocolTest.kt) and
[`test_trial_rules.py`](../scripts/test_trial_rules.py). An implementation that gives the same ids for those files
reads trials the same way.
