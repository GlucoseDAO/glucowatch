# Citizen trials: a first architecture (a proposal, nothing built)

People predict one of their own tracks from *now*, on the phone or the watch. The prediction is scored
against what happens, for example 2 hours later. The idea is sugar-sugar.study, but on the device and
always predicting forward, so imported history cannot be used to cheat. Glucose is the prototype and heart
rate the second test. Any track a person picks should work, and people can make trials of their own.

Constraints are the app's own (`AGENTS.md`): no project server, F-Droid rules (no closed SDK, no downloaded
code), health data stays on the phone unless the person exports it, and demo data works offline.

Reviewed once by a second model family (Codex, 2026-12-09); its changes are folded in below.

## Where this stands (2026-12-10)

The sections below this one are the design as it grew over a day of discussion with the owner. Where they
disagree with this section, this section holds.

### Decided with the owner

- **A trial names the data it asks for.** Each kind (glucose, heart rate) is either only shared or also
  guessed. The person who joins ticks their own boxes, Share and Predict, and never gives more than they tick.
- **A guess is a drawn curve,** as in sugar-sugar: the person drags a finger across their own chart, and the
  drawing snaps to a grid. The curve starts now or a short moment ahead and covers a set length.
- **Noisy tracks are judged smoothed.** Heart rate is scored against the mean of the readings in a window
  around each point; glucose against the nearest reading.
- **Sharing is a session.** Nothing is sent before Start or after Stop.
- **Apache IoTDB is the first backend,** behind a small contract so that others can follow. It is the
  database TsFile was built for, and it takes data over a REST API, which adds no library to the app.
- **A trial is shared as one link.** It carries the server, the trial's id and the participants' login.
- **No Docker.** IoTDB and Grafana are started from their official downloads.
- **The owner's test accounts may be shown** (`DECISIONS.md`, D16).

### Built

In the app (`core/.../trial/`, 42 tests):

| Part | What it does |
|---|---|
| `TrialProtocol` | the trial file, its canonical text and its id |
| `TrialScoring` | sets a locked curve against what happened, beside "no change" |
| `TrialSession` | one person's part: what they ticked, what is sent, locking a curve on fresh data, scoring it |
| `TrialBackend`, `IotdbClient` | the contract a server meets, and the IoTDB one |
| `TrialInvite` | the link |

On the phone: the **Trials** screen (`TrialsActivity`, `TrialCurveView`, `TrialRunner`, `TrialStore`). It can
make a trial, join one from a link, start and stop, draw and lock a guess, and show results. Sharing runs
while the screen is open; readings taken meanwhile go out when it is opened again.

For developers and organisers (`scripts/`, run with `uv run`):

| Script | What it does |
|---|---|
| `trial_rules.py` | the reference for the rules, in Python; the Kotlin code is tested against the same files |
| `trial_iotdb.py` | a local IoTDB: `start`, `setup`, `trial`, `demo` (made-up participants), `board`, `stop` |
| `trial_grafana.py` | a local Grafana on that IoTDB with a starter dashboard for a trial, and its picture |
| `trial_screenshots.py` | drives the Trials screen on the emulator against the local IoTDB |
| `trial_hub.py` | an earlier, self-contained hub with a browser page; still single-point guesses, kept as a possible doorway for people without the app |

### Tried for real

- **IoTDB 2.0.12, one node:** starts in about 8 s and used about 730 MB. Tried on it:
  - REST and MQTT inserts;
  - one typed template for every track of every trial;
  - a writing user that can store a new trial by itself;
  - a read-only user that is refused when it writes;
  - the leaderboard query.
- **Grafana 12.3 with IoTDB's data source:** connects as the read-only user; the dashboard's queries return
  every person's lines, guesses, errors and averages.
- **The phone on the emulator, on demo data:** made, joined, started, shared and locked a guess on glucose and
  on heart rate; it appeared on the server beside four made-up participants.

### Known limits

- **IoTDB does not load the TsFile the phone's store writes:** the store names its device `signal`, and IoTDB
  accepts only paths under `root.`. An export with IoTDB-style paths is needed before phone files can be
  loaded there. Live sharing does not need it.
- **Everyone in a trial writes with one shared login,** which travels in the link. A login per person, held
  to that person's own branch, is the next step.
- **A release build needs an https server.** Android refuses plain http outside development builds.
- **Heart rate reaches the phone by the minute** (Health Connect). A live feed from the watch is not built.
- **Not seen on a real phone or watch yet.**

## Built on what exists

- **The track store** (`core/.../store/TrackStore.kt`) is append-only.
  - Each row carries `time` (when it happened) and `arrived` (when the phone learned of it).
  - A reader can ask `asOf` a moment.
  - Commits form a checksummed chain.
  - The signal registry (`Signals.kt`) gives each signal its unit, shape and fill rule.
- **Forecasts as tracks** (`Forecasts.kt`), the scoring in `ForecastScore`/`ForecastError`, and the phone's
  forecast-against-truth drawing (`PredictionCompare.kt`).

Two limits of the store matter here:

- `Forecasts.save` replaces a forecast saved for the same model and moment.
- `asOf` reads are not a frozen past: a correction or a deletion made later changes them, and old
  snapshots are pruned.

So trials keep their own immutable records (point 2), not plain forecasts.

## The parts

1. **A trial is a declarative protocol** (JSON, no code), validated, canonicalised and hashed. The hash is
   the trial's identity, and it is shared as a file or a QR code. Its fields:
   - the target signal;
   - the horizons;
   - the answer form: a curve on a fixed grid, a value, a direction with a dead band, or a probability;
   - which tracks the predictor sees;
   - the eligible moments: any time, at a prompt, or after a logged meal or workout;
   - the outcome window and the rules for which source counts, coverage and gaps;
   - the allowed pairs of answer and metric;
   - the length;
   - the models to compare against;
   - optional n-of-1 arms.

   Shape alone does not decide how a track is scored: steps need totals over an interval, sleep needs
   labelled occupancy, and dense PPG needs a bounded feature extractor. So each kind of track gets a
   built-in adapter. The first adapters to test are glucose, heart rate, and one interval or event track.
2. **An entry is locked when it is made.** A record is written once per eligible occasion. It holds:
   - the answer;
   - `madeAt`, together with the monotonic clock and the boot count;
   - the inputs that were shown, pinned;
   - the forecasts the models made for the same moment, which give "you against the model" for free.

   Missed prompts are logged too, so every score has a fixed denominator. Truth is read once, after a fixed
   deadline, into a versioned extract, so a correction that comes later does not move a score already made.
3. **Rules against cheating.**
   - The prediction screen draws nothing after now.
   - Only outcome readings that arrived after the lock are scored.
   - A moment is eligible only while the newest reading came live from Dexcom or Nightscout, whose own
     reading times a clock moved by hand would not match.
   - Clock jumps and reboots are flagged.

   On a phone the person controls, this stops casual replay, not a determined cheat. Edited truth,
   rewritten logs and selective export remain possible. Offline results are self-reported and labelled so.
4. **An outside timestamp, as an option.** A salted hash of each entry goes to a public timestamp service
   (OpenTimestamps: free software, no account) before the outcome. It proves that the entry existed then,
   nothing more.
5. **Scoring.**
   - Each horizon gets its own score with its uncertainty. Overlapping windows and many occasions per
     person are accounted for.
   - Paired losses are compared, on identical occasions, against persistence (the last value carried
     forward) and against versioned models.
   - Coverage is always shown beside the score.
6. **N-of-1 arms are a small randomised trial.**
   - Eligibility is locked before the assignment is revealed. Assignments are concealed and balanced.
   - The endpoint, the number of occasions and the washout are set in advance.
   - Adherence and missing outcomes are recorded.
   - Effects are estimated within the person, by assignment, with uncertainty that allows for serial
     dependence (the CONSORT extension for N-of-1 trials).
   - An arm may ask only for everyday behaviour: a walk, the order of a meal, its timing. It never asks for
     a change to insulin, medication or a medical device's settings. The protocol validator refuses such an
     arm. This keeps trials run for fun clear of clinical-trial rules.
7. **Pooling without a server.**
   - A person exports a trial folder through the existing Parquet exporter. It holds the protocol hash, the
     entries, the truth extract, the denominators and the seal.
   - By default it carries a study-scoped pseudonym and relative times. Raw traces go only on explicit
     opt-in.
   - An offline validator and merger, keyed by protocol version, pseudonym and occasion id, deduplicates the
     folders and pools estimates per person, reporting how devices and sources differ.
   - **Sharing is the person's setting, local by default** (Anton, 2026-12-09: "local but also allows user
     configurating sharing"). Each trial has one or more *destinations*. The first destination is the
     file export, which needs nothing new. Others plug in behind the same interface, each one opt-in, each
     carrying only what the person ticked: an HTTPS endpoint the trial's organiser runs (free software), a
     Hugging Face dataset, a git repository, or a decentralised relay. The app needs none of them to run.
     Before a pooled destination ships, consent and deletion (GDPR Art. 9), F-Droid's anti-features, and
     any ethics approval need reading first; that reading is correspondence's.
   - **Consent comes from the protocol** (Anton, 2026-12-09). A trial that shares anything must declare:
     - who receives the data, and a contact for withdrawal;
     - the purpose;
     - which fields leave the phone;
     - the destination;
     - how long the data is kept.

     The app turns those fields into a consent screen before joining. It stores the consent (the protocol
     hash, the time, what was ticked) in the trial's log. Withdrawing stops sharing at once and sends a
     deletion request to the destination. A protocol that shares but lacks one of these fields cannot be
     joined. The app produces the form; the receiver stays responsible for the purpose being true.
   - **Where pooled data goes, easiest first** (2026-12-09; the second model's check and correspondence's
     reading of the terms folded in):
     1. Export by hand through the share menu: works with no new infrastructure and earns no F-Droid label.
     2. An upload-only drop folder the organiser makes, such as a Nextcloud File Drop link. Participants
        need no account and cannot see or overwrite each other's files.
     3. Syncthing, for automatic batches with no server. The organiser keeps one machine online, and
        discovery uses public relays.
     4. Hugging Face, as a gated private dataset, or Zenodo, for an anonymised result. These are for the
        organiser to publish what they pooled, not for raw uploads from phones:
        - a write token in the protocol would let any participant overwrite the others;
        - Zenodo's terms send unanonymised health data elsewhere.
     5. Live ingestion (FHIR `Observation`, or MQTT into a time-series database) comes last: a server, auth
        and retention to run, and the backend reads every record. Nightscout stays one person's own live
        view, never a pool.

     Encryption to the organiser's key works end to end for 1 to 3, not for 5. It lowers the risk, not the
     GDPR duties. An automatic upload, even an opt-in one, earns F-Droid's `Tracking` label.
8. **Where the parts live.**
   - `core`: `TrialProtocol`, `TrialEntry` with its log and seal, `TrialScorer` (generalising
     `ForecastScore` beyond mg/dL), and the track adapters.
   - `phone`: the trial list, the prediction screen with a drawn curve, results, and the protocol editor.
   - `watch`: an optional tile for direction guesses with the bezel, and "your guess 2 h ago, and now".

## The first prototype (for the workshop, Saturday 2026-12-12)

Anton's question: the simplest first version, as people would see and use it. Written after reading his DOT
draft (a protocol for distributed open trials) and its landscape survey, with the second model's check.

**What it is:** "Guess my glucose", one built-in trial on the phone. No accounts, no network beyond the CGM
source the app already reads, nothing leaves the phone.

1. **Start.** A "Trials" entry in the phone app's menu holds one card, "Guess my glucose: how well do you
   know your body?", and a Start button. A built-in trial that stays on the phone needs no consent screen.
2. **Guess.** The person sees their own glucose chart for the last 3 hours, with the next 2 hours empty.
   - They drag one dot to where they think glucose will be in 2 hours. That is a single number, not a
     curve, for the first version.
   - Then they tap **Lock in**.
   - The button works only while the newest reading is under 10 minutes old, and says why when it is
     greyed out.
3. **Wait.** The card shows a countdown, "Result at 14:35". A notification comes when the 2 hours are up.
4. **Reveal.** One screen shows three things against the real line:
   - their dot;
   - the "no change" guess, the last value carried forward;
   - the app's forecast model, when one is installed.

   Each comes with its error in mg/dL, and a line such as "You beat 'no change' 4 of 6 times".
5. **History.** A list of past guesses, each with its error. Above it, three counts: guesses locked,
   guesses scored, and guesses with a missing reading.
6. **Share.** The only thing that leaves the phone is an **Export** button, which sends a file of the
   results through the share menu.

**Demo mode** runs the same flow on the app's made-up data with a fast clock, so the workshop works with no
sensor. It also shows one missing reading and one corrected reading.

**Under the hood, kept small but compatible with DOT later:**
- The trial is a JSON file, hashed in DOT's way (JCS canonical form, SHA-256). Its prediction rules sit in an
  `x-prediction` extension that DOT lacks: what was predicted, how far ahead, when a guess locks, which
  reading counts, and how a guess is scored.
- Each guess is a locked entry of its own. It holds the trial's hash, an id for the occasion, and the last
  value the person saw. It is not stored through `Forecasts.save`, which overwrites.
- The real value is read once, after a cutoff. It must be a reading taken after the lock and arrived after it.

**Left for later:** the watch tile, other tracks, a trial editor, trial files from others, consent screens,
pooling, signatures and timestamps, relays, randomised arms, and the rest of DOT. DOT suits a later,
pooled version; for Saturday it adds dependencies (organiser acknowledgements, drand, relays) that a
person guessing alone on their phone does not need.

## The whole flow, and the Saturday version (2026-12-10)

**The flow, for the app:**
1. **Made:** an organiser fills a short form (the track, how far ahead, the scoring, where results go). Out
   comes a trial file and its QR code.
2. **Exchanged:** people scan the QR or open a link. The app shows the trial in plain words, and they join.
3. **Played:** each person sees their live line, locks a guess, and the phone scores it when the truth
   arrives.
4. **Streamed, if the trial says so:** the phone sends its live values, guesses and scores, under a
   pseudonym, to the address in the trial. A board page shows everyone's lines, the guesses, a
   leaderboard, and the crowd's average against the model.

**For Saturday, after the second model's check: one browser round, no app install.**
- Students have no installed app: the phone app is in no store yet, and an APK installed by hand plus its
  permissions takes too long.
- Most phones cannot read a pulse, so it is counted by hand.
- ntfy's public server can be spammed and rate-limited, and MQTT in a browser needs a bridge.
- Room Wi-Fi often isolates clients from each other.

So: one Python file on the organiser's laptop, on a phone hotspot, serving a join page, a guess page and the
board. The laptop's clock times locks and scores. A round: count your pulse, do squats, guess your pulse in
3 minutes, count again. CGM wearers type glucose in the same page. If the network fails: paper guesses.

## Streaming: the endpoint, the host, and the standard (2026-12-10)

- **An endpoint the person configures:** one URL in the trial file. Each event (a live value, a guess or a
  score) is posted to it as JSON, under a pseudonym, with an optional token. Any receiver works.
- **Phones in one room:** one phone or laptop hosts; the others find it through Android's own network
  discovery (`NsdManager`, no Google services). The host shows the board and forwards to the endpoint. True
  peer-to-peer over the internet is skipped: every way to do it still needs a relay.
- **The record format:** SenML (RFC 8428), JSON, with UCUM units, for example
  `{"n":"heart_rate","u":"beats/min","t":1765360000,"v":92}`. Posted over HTTP, with MQTT or Server-Sent
  Events where live updates are wanted. It maps one to one into Open mHealth or FHIR, and into InfluxDB's
  line protocol for Grafana.
- **Transports behind one interface** (send a record, receive records, find peers); the trial file names the
  ones it allows:
  - **First:** Ktor (HTTP and WebSocket, Maven Central) with `NsdManager`, for the room host and the
    configured endpoint.
  - **Next:** Nostr through Quartz (`com.vitorpamplona.quartz`, Maven Central, MIT, shipped by Amethyst on
    F-Droid). Its native secp256k1 library still needs checking against F-Droid's scanner.
  - **Not without changing the repository rule:** jvm-libp2p, which is not on Maven Central.
  - **Only for direct live streams:** WebRTC, which needs its native library built from source plus
    signalling and TURN relays, and iroh, whose Rust library must be built in the F-Droid recipe.
- **Apache IoTDB** as the receiving end once the app streams. It takes MQTT and REST and loads TsFile files
  as they are, so live data and phone exports end up in one place. Not run here yet.

## Trial designs: what runs, what is built now, what waits (2026-12-11)

Anton asked which kinds of trial the app should carry (synchronous, asynchronous, questionnaires, measurement
requests) and for consent forms a host's institution may require. Each design below is a set of fields in the
trial file and a set of series in each person's branch on the server, so a later one needs no change to what
runs now.

| Design | What people do | State |
|---|---|---|
| Live, own data | Everyone guesses their own readings while they play | Runs (0.1.22) |
| Asynchronous, own data | Each person plays whenever they like; no schedule, the host need not be online | Runs: a trial has no start time |
| Live, the host's data (streamed) | The host streams, everyone guesses the host's readings; no sensor needed | Built 2026-12-11 (`x-subject: "host"`) |
| Consent and data protection | The host states who is responsible, the purpose, a contact and how long data is kept; joining needs an explicit yes, recorded on the server; a participant can withdraw | Built now (`x-consent`) |
| Versions and models to compare | An edited trial names the version it replaces (`x-previous`) and the join page can list what changed; `x-models` names models every guess is scored beside | The file is built and tested (2026-12-23, [trial-protocol.md](trial-protocol.md)); the screens are next |
| Newer trial, older app | A trial file using a field this app does not know is refused with "update the app", not read wrongly | Built now |
| Rounds | Everyone locks at the same moments (every 15 min from a start time), for a class scoreboard | Later: `x-rounds` (start, every, window); a lock outside a window is refused |
| Asynchronous, the host's data (replay) | A late participant plays a recorded stretch of the host's data as if live | Later: needs a reader that releases readings only up to each participant's moving "now". IoTDB cannot limit reads by time per login, so it is a small helper beside the server, or the host's phone; `x-replay` reserved |
| Questionnaires | Questions at joining, with each guess, or at set times: a scale, a number, a choice, a short text | The file's `x-tasks` is built and tested (2026-12-23, [trial-protocol.md](trial-protocol.md)); the screens that ask and store answers are next |
| Measurement requests | "Type your fingerstick glucose", "count your pulse for 30 s", "log your meal", "walk 10 minutes", at set times or after a guess | The file's `x-tasks` of kind `measure` is built and tested (2026-12-23); each answer becomes a track of its own; the screens are next |

What keeps the later ones open:

- **The trial file.** Every design is an `x-` field. Its canonical form includes the field, so a trial that uses it
  has its own id. An app that does not know a field refuses the trial with "update the app" (built now), so an
  older phone never runs a trial with rules it would ignore.
- **The server.** Each person has a branch, and each kind of record is its own device under it: a track, the
  consent record, later a question or a measurement. A new kind is a new device, read by the same dashboards.
- **The phone.** The session takes readings from a source: the phone's own, or the host's branch (streamed).
  A measurement request is another source, the person typing; a replay is the host's branch read up to a point.

### Consent, as built

A host whose institution asks for it turns on **This is a research study** when making the trial and fills in the form. It becomes `x-consent` in the
trial file:

- `controller`: who is responsible for the data (a person or an institution);
- `contact`: where to ask questions, withdraw or ask for deletion (an e-mail or a web address);
- `purpose`: what the data is for;
- `retention_days`: how long the data is kept;
- `legal_basis` (optional): for example "consent, GDPR Art. 6(1)(a) and 9(2)(a)";
- `link` (optional): the full information sheet.

The participant's join page shows these before anything else, with one box to tick: "I have read this and agree
to take part". **Join** works only once it is ticked. The phone then writes the consent record on the server
(`root.trials.t<id>.p<person>.consent.given = 1` at the time of joining) and keeps the time on the phone. The
trial's id is the hash of its file, consent text included, so the record says exactly which text was agreed to.

**Withdraw consent** on the trial's page stops sharing at once, writes `given = 0`, and shows the contact to ask
for deletion of what was already sent. Deleting it is the server's operators' step: a participant's login may
write only its own branch, and IoTDB's delete right would let it erase its history in ways the host could not
audit.

The app produces the form and the record; the host stays responsible for what the form says being true, for any
ethics approval, and for deleting data on request.
