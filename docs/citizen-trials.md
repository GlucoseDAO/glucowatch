# Citizen trials: a first architecture (a proposal, nothing built)

People predict one of their own tracks from *now*, on the phone or the watch. The prediction is scored
against what happens, for example 2 hours later. The idea is sugar-sugar.study, but on the device and
always predicting forward, so imported history cannot be used to cheat. Glucose is the prototype and heart
rate the second test. Any track a person picks should work, and people can make trials of their own.

Constraints are the app's own (`AGENTS.md`): no project server, F-Droid rules (no closed SDK, no downloaded
code), health data stays on the phone unless the person exports it, and demo data works offline.

Reviewed once by a second model family (Codex, 2026-12-09); its changes are folded in below.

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
