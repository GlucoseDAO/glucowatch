# Multimodal storage on the phone: a design

**The plan the owner accepted on 2026-12-07.** The core store, grid, dense recordings and Parquet writer
are built, and the phone integration is described in [Phone integration](#phone-integration-2026-12-09).
The original proposal below is retained as design history: the later **Built** sections and phone
integration describe the implementation. In particular, the CSV day-file proposal is superseded by
immutable Avro/TsFile segments and commits. Its visual version is a private page of the owner's
("GlucoWatch Track Storage"). Written by the lead seat on 2026-12-07 on the owner's word ("design good
multimodal storage on phone with possibility to combine tracks, similar how I did for Livia glucose
combined with heart rate and so on"). A second reader checked the
first draft against the code and ten of its points were corrected here; the builder seat's
requirements for the models are folded in. The open decisions are at the end.

## What the phone keeps today

| Data | Where | How long | Read back as |
|---|---|---|---|
| Live glucose and treatments | the source cache (`PhoneRepository`), with available observations archived before trimming | 14-day screen cache; archive until explicitly deleted | the chart, the relay to the watch, stored history |
| Normalized numeric history | `filesDir/tracks/{commits,segments,staging,quarantine}` (`PhoneTracks`, core store) | until explicitly deleted; no age or count limit | stored history, shared history queries, Parquet export |
| Logged meals and insulin | private food log, all fields mirrored into tracks; photos in `filesDir/food/` | until explicitly deleted; no 30-day expiry | food log and stored tracks; photos remain private files |
| Trial readings, guesses and scores | per-trial tracks; private chart history and full curve/result metadata stored separately from send batches | until explicitly deleting the trial; 26-hour/200-result screen caches do not expire the archive | recent trial charts/results, durable track records, shared batch retry/resend |
| Any model results | `model_value`, `model_result` (names, units and missing values), `model_answer` tracks | until explicitly deleted | stored tracks; supplied prompts/photos are not copied into these result tracks |
| Retained health history (glucose, insulin, carbs, pump events) | `filesDir/exercise-history/<account>-<UTC day>.json.gz` (`ExerciseHistoryStore`, `HistoryDayFile`; a faster copy is in the cache, see "The history's day files") | until deleted | `ExportRow` lists, the reports, forecast comparisons |
| Workouts, with their heart rate, speed, elevation and distance | `filesDir/workouts/strava/`, native originals plus compressed JSON; body-owned tracks indexed on import or range read | retained | workout viewer/PDF and stored tracks |
| Heart rate outside workouts | Health Connect pages retained as body-owned tracks (`HeartRateSource`, Android 14 and later, foreground permission) | retained after collection | heart-rate card and stored history |
| Steps | read from Health Connect while Home is open (`StepsSource`, Android 14 and later, its own permission), summed per 15 minutes by Health Connect | not kept | Home's steps lane |
| Sleep | not read | none | nothing |
| Stored forecasts | forecast tracks with model revision and origin (`PhonePredictionArchive`); old 40-entry file remains a compatibility index | durable tracks, paged history | forecast history and comparisons |

Provider and workout originals retain rich native metadata. Numeric history is exposed through
`PhoneTracks` and `HealthHistoryRepository` so history, comparisons and exports share reads rather
than creating a separate chart archive. Steps are shown but not collected into tracks, and sleep has no collector; the live model-input
path has not been migrated to manifest-driven multimodal queries.

As of **0.1.22**, retention follows [D19](DECISIONS.md#d19-nothing-on-the-phone-expires-data-goes-only-when-the-person-deletes-it-2026-12-10).
Syncing a feature's settings copy never sweeps away archive members missing from that copy. Explicit meal
deletion removes only that meal and its photo; explicit trial deletion removes that trial's archived
participants on this phone. Shared trial queues migrate from older JSON storage before the old payload is
removed. Acknowledged payloads stay archived, and an interrupted pending-list write is recovered from the
archive at the next trial round. Private chart history is never eligible for a server resend.

An upgrade preserves data still present on the device. It cannot restore records or photos already
deleted by an older version. Uninstalling the app or clearing its Android storage also removes its private
data. Export needed history before either action; Parquet exports contain tracks, not original photos.

## The model: tracks

A **track** is one signal from one source for one person: heart rate from Health Connect, heart rate
from a workout file, glucose from Dexcom Share. Tracks are never merged on disk. Combining is a read,
described below.

- **A signal registry in `core/`**, as source, the way `GlucosePalette` is the one place for colours.
  Each signal has one id used everywhere (`glucose`, `heartrate`, `steps`, `sleep`, `exercise`,
  `basal`, `bolus`, `carbs`), a unit, a shape, and its rule for the grid (below). The ids are the
  column names of the maintainer's published records
  ([pump months](https://huggingface.co/datasets/GlucoseDao/livia-dexcom-g6-minimed-720g-public),
  [earlier years](https://huggingface.co/datasets/GlucoseDao/livia-prepump-public)).
- **Three shapes** cover every signal named so far:

  | Shape | Fields | Signals |
  |---|---|---|
  | sample | time, value | glucose, heart rate, basal rate |
  | interval | start, end, value or label | steps in a block, sleep and its stages, an exercise, a temporary basal |
  | event | time, value, label | bolus, carbs, a note |

- **Raw stays raw.** A track keeps what its source gave, at the source's own times. Nothing is
  resampled or filled when written. One bound: a source denser than one sample a second is averaged
  to a second.
- **Every row has two times:** when it happened, and when the phone learned of it. Sleep, an exercise
  and a step block reach the phone after they end, and a pump upload can arrive hours late. The
  second time is what lets a model be replayed honestly (below) and tells a streaming model which
  of its inputs changed.
- **Time** is epoch milliseconds in UTC, with the zone offset the source recorded beside it, because
  a person who travels has sleep and meals in local time.
- **Identity** is the source, the time it happened and the source's own record id where it has one.
  The value is not part of it: a minute of heart rate read again when it is complete replaces the
  partial one, and the newest write wins.
- **Coverage is recorded.** "Nothing logged" and "zero" differ for every model the app ships. Each
  track keeps the stretches its source actually covered (the watch was worn, the import spans these
  days), so a grid can tell a missing value from a real zero.

## On disk

`filesDir/tracks/<owner>/<signal>/<source>/<UTC day>.csv.gz`, and beside the day files a small
`coverage.csv.gz`. No summary file is kept that could disagree with the day files after a crash;
counts are computed.

- **Two kinds of owner.** Glucose and pump tracks stay under the account key, as `AGENTS.md` requires
  and as `ExerciseHistoryStore` does, and each save checks that the account is still the one the
  fetch began with (the path alone does not stop a late write). **Body tracks** (heart rate, steps,
  sleep, exercise) belong to the person and the device, not to the glucose account: they live under
  `tracks/body/`, as workouts already do, so switching from Dexcom to Nightscout does not orphan
  them.
- **Days are UTC days**, as the existing history uses. An interval is stored in the day it starts.
  A read of a day range also opens the day before, so an interval that crosses midnight is found.
- **Written atomically from `core/`**: a temporary file moved into place, as `PredictionChecks`
  does. (The existing history uses Android's `AtomicFile`, which `core/` cannot.)
- **The format is defined and tested in `core/`**, with no Android class in it, so the JVM tests,
  the desktop CLI and a script of a workshop participant read the files the phone writes.
- **The existing history is not migrated.** An adapter presents the `exercise-history` day files and
  the workout JSON as tracks. A later step may move them; no step needs to.
- **Dense tracks append.** Rewriting a whole day on every save, as the existing history does, is
  fine for 288 glucose rows and wrong for heart rate. A dense track's day is a few hourly parts.
- **No new dependency.** The alternative is the SQLite that Android ships. See the decisions.

Size, estimated and not measured: heart rate once a minute is 1,440 rows a day and about 526,000 a
year, a few megabytes compressed. Workout heart rate once a second is 3,600 rows an hour. A watch
streaming once a second all day would be 86,400 rows a day and 31.5 million a year: not kept at that
rate outside workouts.

## Combining tracks: the grid

`TrackGrid.align(channels, from, until, asOf)` in `core/` returns the channels a reader asked for, each
at the step that reader named. It is computed when asked and never stored as the truth.

**The step is the reader's, not the store's** (the owner, 2026-12-07, of a fixed five minutes: "For
glucose it makes sense, but heart rate???"). Five minutes is right for glucose only because glucose
arrives every five minutes. A workout chart asks for one second. A model may ask for glucose at five
minutes and heart rate at one minute in one request and gets two aligned series of different lengths.
A model that needs the signal itself (raw pulse at 25 Hz, an ECG, beat-to-beat intervals) does not use
the grid at all: it reads a window of the track as stored. The rules in the table below are the ones
the published records used for a five-minute step; at another step the same kind of rule applies
(nearest, mean, sum) over that step.

- **Each channel names how a step is filled**, in the registry. The four channels the models read
  today already follow such rules ([model-contract.md](model-contract.md), "The four input
  channels"); the new ones copy the published records, whose dataset pages define each column:

  | Channel | Rule at a step |
  |---|---|
  | `glucose` | the nearest reading |
  | `basal` | mean rate |
  | `bolus`, `carbs` | sum |
  | `heartrate` | mean of the readings in the ten minutes up to the step, every heart-rate track together, workout heart rate included |
  | `steps` | sum, per five minutes over the latest finished block |
  | `exercise_minutes` | minutes of the last five inside an exercise |
  | `asleep` | 1 inside a sleep and not awake, 0 otherwise |

- **Causal twice.** A value at a step describes only the time up to that step. And with `asOf`, the
  grid uses only rows the phone had learned of by then. Without the second rule a grid built
  afterwards shows a night's sleep at steps where the live phone had nothing yet, and a model
  trained on the first is fed the second. The published records were joined afterwards; a model
  that reads sleep or exercise live needs this said, and it is a point for the training side too.
- **Missing is missing.** The grid holds no value where coverage has none, and never repeats a
  reading on its own. What a model does with a gap is the model's rule, stated in its contract (the
  streamed models carry basal forward a bounded number of steps): that stays in the model's input
  code, not in the store.
- **Workout heart rate is in the heart-rate channel.** The forecasting repository's first joined
  files left it out, kept 1 to 2 per cent of the workout minutes, and three training runs were
  discarded for it (the forecasting repository's record of those runs).

The grid has three readers: a model's input (the channels its metadata asks for), an export (a
combined CSV with these column names, beside today's event table, which stays), and a chart that
draws two signals on one time axis.

## Where tracks come from

| Source | Signals | State |
|---|---|---|
| Dexcom, Nightscout, CareLink, the provider CSVs | glucose, insulin, carbs | exists; presented as tracks by the adapter |
| Workout files (FIT, GPX, TCX, Strava archives) | heart rate, speed, elevation, distance | exists as workout JSON; presented as tracks by the adapter |
| Health Connect (the platform's own API, Android 14 and later; not Play Services) | heart rate; steps, sleep and exercise with one permission each | heart rate is read while a screen is open, one page, and not kept. Keeping it means reading every page, and either reading on each app start or asking for background read |
| Demo | glucose, treatments, heart rate | demo heart rate exists (`DemoData.heartRate`); demo data is never written to history today, and stays so: the demo's tracks are generated in memory |

Not in this design, each a later item if wanted: an import of a Samsung Health export, heart rate
sent by the watch over the phone link (a new message type, and `AGENTS.md` on `PhoneLink.VERSION`
applies), cycle data, heart-rate zones.

## What does not change

- Nothing leaves the phone unless the user makes it: an export, or (the owner, 2026-12-08) a model the
  user chose to run on an endpoint they named, after the app showed which channels and how much
  history that model is sent (roadmap RM13). On-phone models stay the default. Application backup
  stays off.
- Credentials and the account rules of `AGENTS.md`.
- Demo data works with no account and no network.
- No binary and no new library: the store is Kotlin in `core/`.

One thing does change, and it is the owner's to accept: the app would keep heart rate, steps and
sleep on the phone for as long as the user wants, where today it shows and forgets them.

## Steps, each landing on its own

1. The signal registry, the track file format, coverage and `TrackGrid` in `core/`, with tests on a
   small fixture and against a day of the published records' columns. No Android code.
2. The adapter over the existing history and the workout JSON, so the grid has glucose, insulin,
   carbs and workout heart rate without any new storage.
3. Heart rate from Health Connect kept as a track; then steps, sleep and exercise.
4. The combined export, and the grid as a model's input (with the builder: the contract gains
   channels; today the phone feeds a model only glucose, basal, bolus and carbs).

Step 1 needs only a JDK. None of it has been run: the lead's machine has no usable JDK 21 or Android
SDK yet.

## Decided by the owner, 2026-12-07

**No SQLite and no CSV.** ("I do not ... want to work with sqlite or csv.") The track layout, the two
times, coverage and the grid stand; where this document says `.csv.gz`, read "a binary track file".
The candidates, none yet built on Android: **Avro** (binary rows with the schema in the file;
appendable; Apache publishes `avro-android`, a subset for Android), **Parquet** (columnar, written
once; no official Android build, Hadoop-free writers exist) and a **NumPy archive** (no library, we
write it ourselves; numbers only). The lead's proposal: Avro for what the phone writes, Parquet for
the export, settled by a trial build of both writers in the phone app with R8 on. Arrow's Java
library is doubtful on Android, and formats that need a native library are left out.

## Measured on 2026-12-07, and what it changed

The three binary candidates were run on a desktop JVM and inside an Android 16 emulator with R8 on (the
trial branch `build/format-trial`, folder `format-trial/`; never part of a release). Data: a published
six-year record of one person (15 tracks, 2.1 million readings) and 30 days of minute heart rate.

| | TsFile | Avro | Parquet |
|---|---|---|---|
| Runs on Android | yes, after excluding one duplicate jar and keeping the classes it loads by name | yes | assembles after a repack of one jar; stops on Snappy, which has no Android library |
| 30 days of heart rate as whole numbers, on Android | 36 KB | 183 KB | not run |
| The six-year record as decimals, one file per track | 4.3 MB | 10.0 MB | 2.6 MB (desktop) |
| Write the six years, on Android | 0.70 s | 1.42 s | 0.69 s (desktop) |
| Read all of it back, on Android | 0.60 s | 0.42 s | 0.28 s (desktop) |
| Append one reading, on Android | about 2 ms | 0.5 ms | not possible |
| Added to the APK | 4.9 MB before the keep rules are narrowed | 0.94 MB | 9.1 MB |

Proposed from this, not yet confirmed by the owner: **readings in TsFile, logs and records in Avro, the
export in Parquet.** Not yet tested: a crash in the middle of a TsFile append, Android 10, a real phone.

Two simulations of corrections changed the design:

- **Late and corrected readings** (three days of glucose arriving late, 50 readings corrected): no format
  merges for us. Appended late rows sit beside the stale ones, out of order.
- **A batch imported again** (100 workouts stored; the archive re-imported with 20 corrected, 20 trimmed,
  20 new): merging row by row, latest arrival wins, left 12,000 readings that no longer exist. Retiring
  the older import of each workout first gave the right result in all three formats.

So every row also carries the **batch** that brought it, and the store keeps an **import log**.

## Beside the tracks

| Thing | Holds | Where | Format |
|---|---|---|---|
| Import log | one line per arrival (a fetch, an imported file, a model's run): batch id, source, time, the span it covers, the hash of an imported file, the batch it replaces | `imports/<month>` | Avro, appended |
| Blob | anything large and unchanging: a meal photo, an ECG recording, a chunk of raw pulse signal, an imported file as it came | `blobs/<content hash>` | as it is |
| Meal | time, what the person typed, the photo's hash | `records/meals/<month>` | Avro |
| Evaluation | what it is about (a photo, or a stretch of time), which model and version, when it ran, its output with confidences, and whether a model or the person said it | `records/evaluations/<month>` | Avro |
| Model | its manifest, its files, the state a streaming model carries, the person's settings | `models/<id>/<version>/` | JSON and ONNX |
| A model's output | a forecast, a number, a class, stored as a track whose source is the model | a track | TsFile |

- **A fourth shape, the waveform**: a recording too dense to store row by row (an ECG, raw pulse signal)
  is a blob, with one event row pointing to it. A sample may also carry a **confidence** where the
  source gives one (beat-to-beat intervals).
- **A re-import replaces by batch.** The import log knows which rows the older import of the same
  workout wrote, and retires all of them before the new ones go in.
- **One photo, many evaluations.** Each model that looks at a meal photo adds an evaluation; the
  person's correction is one more and wins. Carbs that reach a forecaster say who estimated them.
- **A model's manifest names its inputs by channel** from the signal registry, with step and window,
  its output kind, its state, its checks and its licence. The app then asks the grid for exactly those
  channels and needs no code per model. Today the phone runs one model and feeds it four channels;
  widening that is the model contract, the builder seat's document.

## What a Samsung watch records

From the README of the organisation's parser of Samsung Health exports
([samsung_health_extractor](https://github.com/GlucoseDAO/samsung_health_extractor)), built on real
exports. These reach us through the export file; which of them Health Connect also hands the phone live
is not yet checked.

| Stream | Shape | Rate |
|---|---|---|
| Heart rate, day to day | sample | every 10 minutes, or minute bins |
| Heart rate in a workout | sample | once a second, in each workout's own file |
| Steps | interval | 10-minute blocks |
| Exercise sessions, sleep and its stages | interval | per session, per stage |
| Heart-rate variability (SDNN, RMSSD) | sample | 30-second bins |
| Beat-to-beat intervals in sleep | sample with confidence | every beat, about the last week only |
| Blood oxygen, skin temperature, breathing rate, stress | sample | the watch's bins |
| ECG recordings | waveform | 30 seconds at 500 Hz, on demand |
| Weight and body composition, blood pressure | event | when measured |
| Cycle: period days, daily temperature | event | per day |

## After the reviews of 2026-12-07 (the owner's, and two by the builder seat)

These correct the sections above where they differ; the visual page already carries them.

- **Channels are separate, and their rates span five orders of magnitude.** Up to about one value a
  second a channel is a track of rows. A continuous signal at 25 Hz or more (raw pulse signal, an
  accelerometer) is a **dense track**: hourly files, read by time, kept only while a recording is on.
  A short recording at a high rate taken by hand (an ECG) is a blob with one event row. Continuous
  pulse signal is never a blob.
- **Raw pulse signal (PPG)** is stored as the sensor gave it: its own counts at its own rate, the rate
  in the file, one channel per light colour. Filtering, resampling and scaling belong to a model's
  manifest and are never stored. It is recorded together with the accelerometer at the same clock and
  with worn-or-not. On a Galaxy Watch the raw green signal at 25 Hz is readable through Android's
  standard sensor interface with the heart-rate permission only (measured on the team's own watch on
  2026-10-22 by the seat that trains the pulse models; not checked on other models or firmware), so a
  free build can record it; an earlier version of this document said it needed the maker's closed kit.
  Its size is an
  estimate (megabytes a day if always on) until one day has been written and read back on the emulator.
- **Heart-rate variability is three things, never mixed:** the maker's SDNN and RMSSD in 30-second
  bins (two channels, the maker as source); beat-to-beat intervals with a confidence (the raw
  material, which the watch keeps for sleep and about a week only); and what we compute, a column
  computed on read for the window asked or a track named after its method. **The grid never averages
  variability**: its rule is "recompute from the intervals, or take the bin as it is".
- **A forecast is its own kind of track**: each value has the time the forecast was made and the time
  it is for, and the model's commit. Forecasts made five minutes apart overlap, and without "made at"
  none can be scored. One number or class about a stretch of time (an age from a recording) is an
  evaluation, not a track.
- **Fill rules: the registry holds only the default.** A model's manifest may name its own fill per
  channel, and that wins for that model. The current glucose forecasters start a new stretch after 288
  missing steps, carry basal at most 24 steps, and read bolus and carbs as missing until the stretch
  logs one, then 0. For this the store must offer: **an event channel reads 0 inside a covered stretch
  and missing outside it.**
- **Pump basal rate and a long-acting injection are different channels**: a rate in U/h is a sample, an
  injection is an event. A file that mixed them gave a "basal" of 768 U/h.
- **A manifest also names** its preprocessing, the chunk it reads with a mask of valid samples, and
  when carried state is reset after a gap. The worked example is in `docs/model-contract.md`.
- **Two builds.** The store is the same in both; only the collectors differ. The build F-Droid makes
  collects what free software can and takes the rest by import (a Samsung Health export, a recording
  from an open device). An extended build adds a maker's closed sensor kit for what only it gives (beat-to-beat
  intervals, ECG live); raw pulse signal does not need it. F-Droid's reviewers read the whole tagged tree, so that kit cannot
  be on `main` even behind a switch: a separate repository that adds one collector module, or a branch
  never tagged for F-Droid. The owner has not chosen.
- **Open for the owner:** how many days raw dense signals are kept (one way: the raw signal for some
  days, the values computed from it for good).

## Where it would break: an adversarial review (GPT Astra 6.2, 2026-12-07)

Read-only over this document and `docs/model-contract.md`, asked to find the failure points. Its
findings are reasoning, not tests; the changes are accepted as what is built and tested first. The full
text is kept by the lead seat with its run logs.

**The main change: segments and commits, never a file edited in place.** Every arrival writes a new,
finished, checked file (a segment). One small commit record then makes it visible and retires what it
replaces, in one step. Readers hold one committed generation. A crash before the commit leaves the old
state whole; after it, the new one. The chain of commits is the single source of truth for which files
exist; the import log, coverage and blob references hang off it. This replaces "append to the month
file" and "rewrite the month" above, and removes both weak points measured in the trial.

| Failure | Change |
|---|---|
| Power loss half-way through a replacement, or an append that destroys a file's footer | immutable segments, published by one commit |
| A coverage file survives its data file, and "covered, nothing logged" reads as a false 0 | on start the commit chain and the files it names are checked; a damaged range is unavailable, never zero |
| A background fetch and an import replace the same month at once | one store lock for publishing; the generation and the account are rechecked inside it |
| A six-year import killed by Android, or a full disk | resumable imports with a checkpoint per file; space budgeted first; the old generation stays readable |
| A correction retires rows that an earlier forecast read | each forecast records the commit it read; replay is "unavailable" once retention removed that version |
| A deleted photo or day survives in an imported original, an evaluation, a forecast, a model's state | dependencies tracked; a deletion is a committed tombstone that removes what was derived and blocks re-import |
| An import claims coverage its source never supplied | coverage per channel, as exact intervals with their origin |
| Two readings at one time; a phone clock set back | the source's record id and revision where it has one; commits ordered by sequence, not by clock |
| Every chart pays for years of late segments | a segment index by track and time; compaction per month, published as a commit |
| Phone latency unproven (a week at 25 Hz is 15 million values in 168 files) | measure a cold 24-hour chart over 15 tracks on a low-memory Android 10 phone; min/max summaries for charts |
| A channel's unit or shape changes silently | each segment carries channel id, unit, shape and schema version; an older app refuses what it cannot read |
| Two file engines mean two recovery paths | start with one |

**What it does to the format choice.** With finished segments nothing is appended in place, so Avro,
which ran on Android first time and held the six-year record in 10 MB, can carry every sparse channel
and all records. TsFile stays the candidate for dense series (raw pulse signal), where its much smaller
files matter, to be added when a measurement on a device asks for it. **Accepted by the owner on
2026-12-07** ("I think overall suggestions are ok. Accept where you agree"), with all twelve changes.

On the fifth: a saved forecast is always kept whole, with the time it was made, and can be inspected
and scored without anything else. The commit it read is needed only to replay a different model on the
same moment fairly, from the inputs as the phone had them then.

## Built: the commit layer (step 1, 2026-12-08)

`core/src/main/kotlin/glucowatch/core/store/`: `TrackStore` and its commit record. It is the first
part of this design that exists as code. Nothing in the apps calls it yet.

```
<store>/
  commits/000000000001.commit    one Avro record: sequence, the checksum of the commit before it,
                                 the segments it adds (each with checksum, size, rows, owner, signal,
                                 source, unit, shape, batch, time span), the files it retires
  segments/<random id>.avro      rows of one signal from one source and one batch; never changed
  staging/                       files being written; nothing here is visible
  quarantine/                    a last commit that could not be read
  LOCK
```

- **Writing** a segment finishes it in `staging/` and syncs it. **Publishing** takes the store lock,
  loads what other writers committed, moves the segments into `segments/`, writes the commit record
  in `staging/`, syncs it, and renames it into `commits/`. The rename is the commit.
- **A segment is named by a random id**, not by its commit: its name must exist before the commit
  does. Only a commit makes it visible.
- **The lock** is a file lock plus a lock inside the process, so two threads and two processes are
  both serialized. A publish can name the commit it was based on and a condition to recheck inside
  the lock (the account a fetch began with); either failing publishes nothing.
- **The start-up check** replays the chain from the latest snapshot, checking each record's own
  checksum, its sequence and its link to the one before. A last commit that cannot be read is moved
  to `quarantine/` and the state before it stands. A damaged commit in the middle leaves the store
  readable up to it and not writable. A segment a commit names that is missing or of the wrong size
  is listed as unavailable; reading a segment verifies its checksum first and refuses it otherwise.
  It is never read as empty.
- **Reclaiming**: at start-up, files in `segments/` that no commit names are deleted (a publish that
  died before its commit), and staging files older than a day. Nothing is reclaimed from a store
  whose chain is damaged.
- **A snapshot commit** names every visible segment itself, so the commits before it can be removed.
  Compaction (step 4 on) will write them; without it a store grows by one commit and one segment per
  arrival, about 288 a day for glucose alone.
- **A row** has the time it happened, the time it arrived, and optionally a value, an end, a label,
  the source's record id, the zone offset and a confidence: one schema for the sample, interval and
  event shapes. The segment's Avro header repeats owner, signal, source, unit, shape, batch and the
  schema version, so a file explains itself without the commit.

Tested on the JVM (`TrackStoreTest`), with a second process killed at three points of a replacement:
after the segments are in place, after the commit record is written but not renamed, and after the
rename. The first two leave the old state whole and the stray segment reclaimed; the third leaves the
new state whole. Not tested: a power loss, which can lose what a killed process cannot (the test kills
the process, the operating system still writes its buffers); Android; and whether a directory can be
synced on Android's file system (where it cannot, the code goes on without).

Not in step 1: reading by time range across segments, the signal registry, coverage, retention of
retired segments (they stay on disk until a snapshot drops their commits), and records other than
track rows.

## Built: the signal registry, coverage and the grid (step 2, 2026-12-08)

`Signals.kt` and `TrackGrid.kt`, beside the commit layer. Nothing in the apps calls them yet.

- **The registry** (`Signals`) holds 13 signals, each with its id, unit, shape and default fill:
  glucose, basal, bolus, carbs, long_acting, heartrate, steps, hrv_sdnn, hrv_rmssd, beat_interval,
  sleep_stage, exercise, worn. The table is `docs/model-contract.md`, "Input channels, one by one".
  Dense signals (raw pulse, accelerometer) are not in it: they wait for step 7.
- **Coverage** is a second kind of segment for the same signal, source and owner: rows of exact
  intervals in which the source was recording. It is published in the same commit as the readings it
  vouches for, so the two cannot disagree after a crash.
- **A range read** (`TrackGrid.read`) returns the rows of one signal between two times, the covered
  stretches, and the stretches a damaged segment hides. One record is the source with its record id,
  or with its time where it has none; the newest arrival of a record wins. A retired batch is not
  read at all, which is what removes the ten minutes cut from a workout imported again.
- **The grid** (`TrackGrid.align`) takes a list of channels, each with its own step, and returns one
  column per channel. A step is the time after the step before it up to and including its own time.

  | Fill | A step's value |
  |---|---|
  | latest | the latest sample inside the step |
  | mean | the mean of the samples in a window ending at the step (the step itself unless named) |
  | sum | events inside the step; an interval's value by the share of the interval inside the step |
  | carried | the latest sample within a limit the reader names |
  | share | the part of the step inside an interval, 0 to 1, leaving out labels the reader excludes |

- **Missing and zero.** A sample channel with no sample is missing. A sum or a share with nothing in
  the step is 0 only if coverage holds the whole step, and missing otherwise. A step whose window
  touches a damaged segment is missing for that channel.
- **As of a time**, rows and coverage that arrived later are left out.

Differences from the text above, to be settled when a reader needs them: glucose is "the latest
reading inside the step", not the nearest on either side, because a step must not look ahead; a sum
that has events but only partial coverage returns the events it has; basal is the plain mean of the
samples in the step, which is right only once the adapter (step 3) writes basal as regular samples.

Tested on the JVM (`TrackGridTest`, ten cases): two channels at two steps, a gap kept missing, the mean
over two sources, zero against missing with and without coverage, steps shared out by time, time
asleep without the awake stage, "as of" hiding a late sleep and a late upload, the newest arrival and
a retired batch, a damaged segment, and owners kept apart. Not tested: speed. The grid reads every
overlapping segment whole and scans the rows once per step, which is fine for a day and too slow for a
year at one second; the segment index and compaction are later steps.

## Built: the older history read as tracks (step 3, 2026-12-08)

`LegacyTracks.kt`, and a change to the grid: it now reads from a `TrackSource`, which is the store
(`StoreTracks`), the older history (`LegacyTracks`), or several together (`CombinedTracks`).

- **Nothing is moved or rewritten.** `LegacyTracks` is given the phone's two existing loaders (the
  retained health history as `ExportRow` lists, the imported workouts) and says which signal each row
  is. No code in `phone/` calls it yet; the first caller is the export or a model's input (steps 6, 8).

  | Signal | From |
  |---|---|
  | `glucose` | sensor glucose rows |
  | `bolus`, `carbs` | bolus rows (with the pump's bolus id as the record id), meal rows |
  | `basal_delivered` | the pump's delivered basal, in units as reported |
  | `basal` | reported basal rows, which carry a rate |
  | `temp_basal` | one interval per temporary basal, from its start to its planned end: the amount as the value, `percent` (of the scheduled rate) or `U/h` as the label. Its own signal since issue #41, so a scheduled rate and a temporary basal of the same minute are two records. A store written before that holds an absolute temporary basal as a `basal` number; it is not read back as a scheduled rate |
  | `heartrate`, `speed`, `elevation`, `distance` | the samples of each workout, source `workout` |
  | `exercise` | one interval per workout, labelled with its sport |

- **`basal_delivered` is a signal of its own**, in units, so that a delivered amount is never read as
  a rate. A reader that wants a rate sums it at five minutes and multiplies by 12, as the model
  contract says. The registry also gained `speed`, `elevation` and `distance`.
- **What the older files cannot give.** They do not record when a row arrived, so it is taken to be
  the time it happened and "as of" hides nothing in this history. They hold no coverage, so a step
  with no bolus or carbs is missing, never zero; the live forecast path keeps its own record of that
  (`TherapyRange`) and is not changed.
- Not presented: the other row kinds (alarms, sensor state, calibration, suspend), pool lengths, and
  the profile's scheduled basal, which the forecast path computes from the profile today.

Tested on the JVM (`LegacyTracksTest`, three cases): each signal through the grid, the record ids and
the source filter, and the older history and the store answering one request together.

## Built: imports by batch, and deletion (step 4, 2026-12-08)

`TrackImports.kt`, and three additions to the commit record: a format number, each segment's member
and the checksum of the input it came from, and deletions.

- **A member** is the unit an import replaces as a whole: one workout of an archive, with every signal
  it carries. `member(...)` writes its segments and retires the older import of the same member in one
  commit, so minutes the new one no longer has do not stay behind.
- **Resuming is running it again.** Each member is its own commit. An import that is killed has lost
  at most the member it was on, and its unpublished files are reclaimed at the next start. Run again,
  it skips every member already there from the same input and goes on with the rest.
- **A complete import** ends with `complete(...)`, which retires the members the archive no longer
  holds. A partial import must not call it.
- **Room** is asked before an import: twice the input, since the old data stays until the new is
  committed.
- **A deletion** (`delete(owner, signal or all, from, until)`) is one commit. Segments wholly inside
  the stretch go. Segments partly inside are rewritten without those rows. A model's output that
  touches the stretch goes whole, whatever its signal: a forecast made from deleted readings is not
  kept in part. Coverage inside the stretch goes too, so the stretch reads as missing, not zero.
- **The files leave the disk** in the same call, and so does any earlier import of the same rows that
  was retired but not yet reclaimed. If the process dies after the commit and before the files are
  removed, the next start removes them.
- **A deletion is remembered** as a tombstone in the commit chain, carried through snapshots. An
  import of the same archive later, changed or not, leaves those rows out.
- **A commit record carries its format number**; a version of the app that meets a newer one refuses
  the store instead of guessing.

Tested on the JVM (`TrackImportsTest`, five cases): an archive imported again with one workout
unchanged, one trimmed, one gone and one new; an import killed at its third workout and run again; a
deletion checked on the rows, on the files, on a forecast, and against a re-import and a reopen; a
deletion killed between its commit and the removal of files; tombstones through a snapshot.

Not built, and each is a gap to know before this holds a person's data:

- **Copies outside the store.** The older history files, an imported original archive, a meal photo, a
  model's carried state: none of them is in the store yet, so a deletion here does not reach them. The
  dependency tracking the review asked for begins when those enter (steps 5 and 6).
- **Lifting a deletion.** There is no way to undo a tombstone, so data the person deleted and then
  wants back cannot be re-imported into that stretch.
- **A checkpoint inside one member.** A member is read and written whole in memory: right for a
  workout, not for one file holding years.
- **Erasure from the storage medium itself.** A deleted file is unlinked; flash storage may keep its
  blocks until they are reused.
- **Compaction.** Nothing writes snapshot commits on its own yet.

## Built: forecast tracks (the first part of step 6, 2026-12-08)

`Forecasts.kt`. A forecast is stored whole as one member of its model's track, under the signal
`glucose_forecast`, with the time it was made, the model's revision and the store commit its inputs were
read at. Forecasts made five minutes apart overlap and stay apart. The grid refuses the signal, so a
forecast is never read as a glucose reading.

The store commit is a label, not a way back (the lead's question, 2026-12-08): nothing reads the store as
of an older commit, and since step 7 the commits before the latest snapshot are removed. A replay of
another model on the same moment reads with `asOf` set to the time the forecast was made: what had
arrived by then, less what was corrected or deleted since. Exact inputs, if ever needed, would be stored
beside the forecast, not recovered from the chain.

- `Forecasts.save` and `Forecasts.load` (by the time a forecast was made, of one model or all).
- `Forecasts.score` sets each value against the glucose reading nearest its time, within 150 seconds;
  a value with no reading that close is left out. `Forecasts.errors` gives the count, the mean absolute
  error and MARD per model and distance ahead.
- Deleting a stretch of glucose removes the forecasts that reach into it (step 4's rule for what a
  model derived).

Tested on the JVM (`ForecastsTest`, four cases). Not built: nothing in the phone writes forecasts here
yet (`PredictionChecks` still keeps its latest 40), and the second part of step 6, model manifests and
the grid as a model's input, is not started.

## Built: model manifests and the grid as a model's input (the second part of step 6, 2026-12-08)

`ModelManifest.kt`. A manifest is JSON beside a model's files; its fields follow the worked example in
`docs/model-contract.md`.

```json
{"id": "timestral-r81",
 "source": {"hub": "GlucoseDao/...", "commit": "13bded1c...", "licence": "Apache-2.0"},
 "inputs": [{"tensor": "history", "step_minutes": 5, "steps": 864,
             "channels": ["glucose", {"signal": "basal_delivered", "fill": "sum", "times": 12}, "bolus", "carbs"],
             "rule": {"name": "masked_history", "bridge_steps": 288, "basal_carry_steps": 24}}],
 "output": {"tensor": "forecast", "kind": "forecast", "unit": "mg/dL", "step_minutes": 5, "steps": 24},
 "checks": {"plausible": [20, 600]}}
```

- **A channel** is a signal's id, or an object naming its fill, a window, a carry limit and a factor
  (`times`) for a model that wants another unit.
- **Refused when read**, not when run: a signal the registry lacks, a fill that does not exist, a
  signal read as stored named as a grid channel, a step or a number of steps that is missing or zero,
  an output kind the store cannot keep, a forecast with no step.
- **`ModelInputs.build`** returns the tensor for a run at a moment: its last step ends at that moment,
  nothing after it is read, and by default only what had arrived by then. It reads any `TrackSource`,
  so a model can be fed from the older history today.
- **The masked-history rule** of the current glucose forecasters is a named rule on an input of four
  channels, ported from `MaskedForecastHistory`.
- **An input read as stored** (raw pulse signal) is parsed and named, and `build` refuses it until
  dense tracks exist (step 7).

Tested on the JVM (`ModelManifestTest`, four cases): a manifest read, nine that are refused, the rule on
a hand-worked case, and a tensor built from the older history. `ModelInputsAgreementTest`
then builds the same input twice on 40 random cases (glucose with holes, boluses, meals, delivered
basal, a treatment log covering part of the window), once from the store and once with the live path's
`MaskedForecastHistory`, and requires the same value at every step of every channel. Not done: the
comparison has glucose on the five-minute grid, where the store takes the latest reading in a step and
the live path the nearest; off the grid the two can differ by one step. The profile's scheduled
basal is not a track, so a model fed this way sees only delivered and temporary basal; nothing runs a
model from a manifest yet, and the live forecast path is unchanged.

## Measured on 2026-12-08: one day of pulse signal at 25 Hz, on the Android emulator

Real Galaxy Watch windows from the public `ppg-windows` set, repeated to fill a day (2,160,000 samples),
in 24 hourly files, Android 16, R8 on. "Counts" are the same signal rescaled to whole numbers in a
16-bit range, as a sensor would give them; they are not a watch's own output.

| | Avro | TsFile |
|---|---|---|
| A day as whole-number counts | 9.2 MB | **2.8 MB** (1.3 bytes a sample) |
| A day as decimals | 10.2 MB | 6.5 MB |
| Write the day (counts) | 2.1 s | **0.4 s** |
| Read one hour (decimals) | 22 ms | 61 ms |
| Read a 5-second window | 19 ms (reads the hour) | **2.2 ms** (its own time filter) |
| Read a 10-minute window | 22 ms | **5.8 ms** |

So for a dense signal TsFile is about three times smaller and reads a model's 5-second chunk about nine
times faster, which is the case it was kept for (step 7). Always on, 2.8 MB a day is about 1 GB a year:
the retention decision matters. A real phone and a watch's real counts are not measured.

## Built: dense signals in TsFile (step 7, 2026-12-08)

`core/.../store/DenseTracks.kt`, with `TrackStore.writeDense` and `readDense`; tests in `DenseTracksTest`.

- **Six dense signals in the registry:** `ppg_green`, `ppg_red`, `ppg_infrared` (the sensor's whole counts)
  and `accel_x`, `accel_y`, `accel_z` (m/s², 32-bit decimals). They are read by time, never through the
  grid: `StoreTracks` and `TrackGrid` refuse them.
- **A dense segment is a TsFile** (`segments/<id>.tsfile`, schema 2) in the same commit chain as every
  other segment, so the crash rules of step 1 hold for it unchanged. Counts are stored as TS_2DIFF,
  decimals as Gorilla, both GZIP-compressed; the rate the source records at is a series of one point in
  the file (TsFile drops a measurement's own properties). Times rise strictly; a count that is not whole is
  refused. An hour of synthetic pulse signal at 25 Hz takes 1.47 bytes a sample on the desktop.
- **Recording** (`DenseRecorder`): samples are held in memory and committed as one segment per signal every
  10 minutes and at each hour's turn, all signals in one commit. A dying process loses at most that chunk.
  A sample not later than its signal's last one is dropped and counted; a sample in a deleted stretch is
  not written.
- **Merging** (`DenseTracks.compact(before)`): the chunks of each hour that ended are replaced by one
  segment per signal in one commit. Imported recordings (a member set) are not merged: their import
  replaces them whole. Chunks at different rates stay apart.
- **Reading** (`DenseTracks.read`) joins the segments of a window in time order; where two hold the same
  time the later commit wins. A damaged segment is a span in `unavailable`, never an empty stretch.
- **Deletion** cuts dense segments by time like rows.
- **The chain stays short:** every 64th commit is now a snapshot, and the commits before the latest
  snapshot are removed at start-up (this holds for every track, not only dense ones). A recording commits
  about seven times an hour; before this, each write re-read the whole chain.
- **Dependencies:** `org.apache.tsfile:tsfile:2.5.0` without `common` (its classes are in the main jar),
  and without `zstd-jni`, `snappy-java`, `lz4-java` and `xz`: three of them carry native code, and the
  store writes only GZIP, the JDK's own. The jar itself has no native code, no network classes and no
  service entries. It brings `antlr4-runtime` (BSD-3-Clause); both notices are in
  `core/src/main/resources/licenses/`.
- **Packaging:** Avro and TsFile both carry `META-INF/DEPENDENCIES`, which both apps now leave out. TsFile's
  error texts (160 KB) are left out of the watch app and of the phone's release build, which do not call
  the store; the phone's debug build keeps them for the store check. A release that records dense signals
  must take them back (`phone/build.gradle.kts`). R8 drops TsFile's classes from both release APKs; they
  gain only the two notices.

Not done: a collector that reads a watch's sensors (the phone or the watch; a separate step); a release
build's keep rules for TsFile (it loads some classes by name; no release build calls the store yet); how
long raw dense signals are kept (the owner's open question); Android 10 for the TsFile calls, which the
debug store check now exercises (seven dense checks); a real watch's counts.

## Built: the Parquet export (step 8, 2026-12-08)

`core/.../store/TrackExport.kt` and the writer under it, `core/.../store/Parquet.kt`; tests in
`TrackExportTest`, read back by `scripts/parquet_export_check.py`.

- **One call:** `TrackExport(store).export(owners, signals, from, until, folder)` writes the chosen signals of
  one generation of the store into a folder, and returns the files with their rows and bytes, and per
  signal the stretches a damaged segment hid. It never changes the store: the test compares every file of
  the store before and after.
- **A sparse signal is one file**, `<signal>.parquet`, every source's rows in time order. Columns: `time`,
  `end`, `value`, `label`, `source`, `arrived`, `record_id`, `offset_minutes`, `confidence`; the three times
  are UTC timestamps in milliseconds, a missing value is a null. The file is written even with no rows, so a
  signal whose range was deleted reads as an empty table.
- **A dense signal is one file per UTC day and source**, `<signal>/<yyyy-MM-dd>_<source>.parquet`, a row group
  per hour, read from the store one hour at a time so a phone holds at most an hour of one signal. Columns
  `time` and `value`: whole counts as INT32, decimals as FLOAT, as the store keeps them. The rate is in the
  file's metadata.
- **Spans:** `<signal>.spans.parquet` lists, per source, the stretches the source said it was recording
  (`covered`, so a missing event between them is a real zero) and those a damaged segment hid
  (`unavailable`, unknown, not empty). Written only when there is one.
- **Metadata** in every file: `signal`, `unit`, `shape`, `from`, `until` and `store_commit`, the generation
  read. Owners are not written.
- **A deleted stretch is absent**: the store no longer holds its rows, and nothing stands in for them. A
  deletion also takes the source's coverage with it, so that stretch is not listed as covered either.
- **The writer is our own**, about 300 lines, no dependency: flat columns, PLAIN values, data pages of
  version 1 holding at most 32,768 values, compressed with GZIP (the JDK's) or not at all, and the footer
  written in Thrift's compact form by hand. No dictionary, no statistics, no page index. parquet-java was
  tried first on the lead's branch and stopped on Android twice (Snappy has no Android library; its helper
  calls `Stream.toList()`, Android 14 and later); its writer also needs Hadoop's types on the class path.
- **Checked by three readers:** the test writes the export twice (GZIP and uncompressed), 13 files each,
  with a tab-separated copy of what the store held; pyarrow 26, DuckDB 2.0 and polars 2.2 each read all 26
  files and agree with the copy on every value, every null and every timestamp type. The cases include
  a file with no rows (every carb deleted), a value column with only nulls (sleep stages), two row groups and
  six pages (two days of heart rate at 1 Hz), text with a comma, quotes and an umlaut, a deleted minute of
  pulse signal, a day boundary in the middle of a recording, and a damaged segment from a second watch.
- **Size on the desktop, GZIP:** heart rate at 1 Hz 5.1 bytes a row (all nine columns), pulse signal at
  25 Hz 1.4 bytes a sample, an accelerometer axis 5.0 (noisy decimals do not compress). Uncompressed, the
  export is five times larger.

Not done: an export screen, sharing the files, an import from Parquet (none was asked for in this step);
the older history (step 3's legacy tracks) is not exported, only the store; delta encoding of the time
column, which would make dense files smaller.

## Phone integration (2026-12-09)

The normal phone screens now call the store through `phone/.../PhoneTracks.kt`; the earlier
"nothing in the apps calls it" statements above describe the individual core steps when they landed.

- Provider history keeps its rich original records in the existing compressed compatibility archive.
  Its normalized numeric tracks are indexed into `files/tracks/` as source/day members. Indexing the
  same observations again does not add a commit. Corrected values replace the same record identity,
  and unchanged observations retain their first known arrival. Existing archives are indexed by the
  selected range when opened/exported; their unknown arrival is approximated by event time.
- Newly imported workouts publish their signal set as one body-owned member. Existing recordings are
  indexed on demand. Native originals, aliases and the workout viewer remain in the existing archive.
- The foreground Health Connect reader reads every page, retains raw heart-rate sample times under
  the data-origin package and source record, and computes minute display averages on read. First
  collection looks back up to 14 days; later reads overlap a day. There is no new background permission
  or steps/sleep/PPG collector. Body history survives a glucose-account change. Revoking collection
  access does not erase previously saved observations.
- Numeric manual food/injection entries are exposed as body tracks with the food log's existing
  fourteen-day policy. Long-acting injections use `long_acting`, never the `basal` rate channel. Photos
  and notes remain in the food log; no meal/evaluation/blob migration is implied.
- `PhonePredictionArchive` writes saved checks to `Forecasts`, including the originating reading and
  model content revision. Older assigned checks are imported with an explicitly unknown revision;
  unassigned ones still need profile confirmation. The old forty-check file is a compatibility index,
  not the durable history limit. History is paged. The archive commit recorded at save is a label, not
  an exact replay snapshot; the live model-input path is unchanged by this UI integration.
- **About → Troubleshooting → How your data is managed** explains ownership, UTC/source timestamps,
  commit publication, older-file compatibility, missing versus zero, retained heart rate and export
  reuse. **Files & storage** shows provider-archive and committed-track counts separately and links to
  public originals and PDF/CSV/Parquet folders. **Browse stored history** selects a day, signal and
  source, draws actual observations and offers a time slider with recorded/arrival times.
- Provider PDF/CSV export reads saved history before opening a portal. The user can export those
  observations, download dates with no observations from the selected source, or explicitly refresh
  all selected dates. A day with observations is not claimed to be complete coverage. Missing-date
  requests and completed files survive browser/process eviction.
- **Export → Stored tracks (Parquet)** indexes the chosen saved range, pins one committed generation,
  and writes the core Parquet export. A bundle preserves per-signal files and source/day directories,
  with coverage/unavailable spans and a README. The bundle is streamed into
  `Download/GlucoPhone/Exports/Parquet`; originals/photos are not included. No provider is contacted.
- Profile guards run inside publication as well as around UI reads. Unavailable committed ranges do
  not fall back to a fake zero or resurrect an older compatible observation; tombstones also filter
  legacy numeric history. No general deletion UI is introduced: the core's documented limits on
  copies outside the store still apply.

Android integration checks use isolated synthetic profiles and files: corrected and repeated imports,
account/body ownership, forty-five retained forecasts and paging, deletion tombstones, stored-date
reuse, resumable export ranges and MediaStore Parquet publication. UI checks exercise the history
slider, inventory, foldable explanation, and CSV export from stored data without a portal.
Physical-phone collector behavior is not established by these checks.

The optimized emulator APK also runs the complete `StoreCheckActivity`: a week of sparse channels,
720,000 dense samples, compaction, exact-value comparisons, deletion, reopening and Parquet export all
pass. The phone retains TsFile's message resources and default encryption class, excludes warnings
for deliberately absent optional codecs, and guards the two primitive array builders used for
dense values. Optimized Android round trips are checked explicitly. Minification remains enabled.
The 364 core tests pass, the watch debug build compiles, and the phone release build passes from
inside its module directory, including R8 and release lint.

## The history's day files (2027-01-02)

The glucose and pump history stays one file per account and UTC day, outside the track store: a pump row has up to 28
fields, and a track row has one value.

**The compressed JSON text in `exercise-history` is the record.** Every version of the app writes and reads it, so a version
that is installed back sees everything. A day that is over (two days back in UTC or more) also gets a copy as Avro in
`cacheDir/history-days`, which reads faster (`glucowatch.core.store.HistoryDay`: a record holds up to 500 rows, each field as
a list of its own, with a checksum for each record and the number of rows for the file). The copy names the text it was made
of by size, time and checksum. Once the text is another one, or the copy is damaged or gone, the text is read and the copy is
made again. Android may clear the copies when space is short.

One reading of the history makes and checks copies for about three seconds and reads the other days as text, so there is no
job, timer or wake-up for it. The text of today changes with each fetch and gets no copy.

**A text is never lost.** When a day has both a compressed and a plain text, both are read. A text that is damaged, or says
something this version does not know, is read as far as it can be; the export log names the day as incomplete, and the next
save sets the original aside as `<file>.kept<n>`.

**The log** `history-copies.csv` goes with Share logs. It has one line when a copy is made and one when it is compared with its
text again, once, in a later run of the app: how many rows each has, and how many of which kind only one of them has. It holds
no readings, doses or accounts.

## Decisions for the owner

1. **(Superseded by the section above.)** Files or the platform's SQLite. Files (proposed): the store is plain Kotlin in `core/`, tested
   on the JVM and readable by the CLI and by a participant's script; a range read opens a file per
   day per track. SQLite: range queries, replace-by-identity and transactions for free; Android-only,
   so `core/` cannot test it and nothing off the phone can read it.
   A third way, raised by the owner: **Parquet** for finished days and for the export, with a small
   CSV log for the current day (a Parquet file is written once, and today's rows arrive one by
   one). It is what the training side reads, and compact for dense heart rate. It needs a library
   on the phone: the official writer leans on Hadoop classes, lighter ones exist on Maven Central,
   and none is confirmed to run on Android or to pass F-Droid's scanner. A trial build decides.
2. **Keep vitals on the phone at all**, and for how long. Proposed: yes, until the user deletes, per
   track, with the size shown, as the retained health history does now; a line in the privacy screen.
3. **Which signals first.** Proposed: heart rate (workouts through the adapter, then Health Connect),
   then steps and sleep.
4. **Background reading of Health Connect**, or only while the app is open. Background needs one more
   permission and gives a heart-rate track without holes; foreground only keeps the permission list
   as it is and leaves gaps whenever the app was closed longer than Health Connect's page.
