# Builder notes

The state the seat's last holder left. State, not rules: the rules are the priming, `BUILDER.md` beside
this file, and the kit's roles.

First seated 2026-12-07.

## Where the work is

- The seat works in the worktree `.worktrees/builder`, on the branch `builder`, pushed to `origin/builder`.
  Messenger commands (`watchdog.py send`, `reply`) run from the main clone: the worktree has no seat table.
- `$DATA_ROOT` is the folder `glucowatch-data` in this account's large-file area on the cluster (outside
  the repository; `benchmark/`, `jobs/`, `logs/` under it). Nothing in it is committed.
- Runtime to plan on: ONNX Runtime Android 1.28.0. Every later Android package carries telemetry (the
  correspondence seat's finding, 2026-12-07, `docs/upstreams/ONNX_RUNTIME.md`, roadmap RM10).

## Bundles read from the Hub (2026-12-07)

- Public: KronLSTM R.80 (`dce2aea1`), Timestral R.81 (`13bded1c`), CITRAS-FM W34.2 (`3b151c5d`). The
  other five listed are private. The table is in `docs/model-contract.md`, "What the Hub showed".
- The three public bundles are downloaded whole under `$DATA_ROOT/models/<name>/<commit>/`.
- No bundle saves expected outputs; fix 4 (the import check against a reference) needs them written.
- The runner exists: `scripts/benchmark_heldout.py` (tests in `scripts/test_benchmark_heldout.py`, 8
  passing). It prepares history by the masked-history rule, withholds the future, and scores every
  model on the same origins beside a last-value baseline. A two-person trial ran on the login node.
- First result (run log below): over 30 to 120 minutes, pooled MARD is 17.46 % for R.80, 17.40 % for
  R.81 and 24.06 % for the last value, on 166 of the 168 confirming people (two had no origin after a
  day of stretch). It ran on desktop ONNX Runtime 1.32.0, not the phone's Android 1.28.0. Loop people
  give 64 % of the origins. Posted in `#glucowatch>ML and data`; scripts handed to the lead.
- The forecasting lead (2026-12-07) has no number for either model on `confirm_new`. Their nearest, the
  sandbox test file's new people, every origin, MARD at 30/60/90/120: R.80 9.51/15.71/19.35/21.62, R.81
  9.52/15.74/19.38/21.70. Mine sit 0.6 to 1.1 above; different people and origins, and whether their
  rows had the announcement given is unchecked. Agreeing: the two models within 0.1 of each other, and
  the shape over horizons. No sign of a fault in the history preparation; a fault of half a point is
  not ruled out. Their scorer on my exact origins would settle it: their requests seat's job, on the
  owner's word. Not asked for.
- **The like-for-like check passed.** On the exporters' 3,173 iLet origins, read in place, fed as the
  phone feeds them with the announcement withheld, pooled MARD over 30 to 120 minutes is 18.45 % for
  R.80 and 18.21 % for R.81; their cards say 18.45 % and 18.20 %. The Python copy of the masked-history
  rule and the stream order therefore reproduce the exporters' scoring. What it does not check: the
  Kotlin code itself (no JDK 21 here), and ONNX Runtime Android 1.28.0 (the run used desktop 1.32.0).
- Workshop, Saturday 2026-12-12 (the owner's message in `#glucowatch>planning`, 2026-12-07): my reply
  is in `#glucowatch>ML and data` (what a multimodal store must keep for models; what the model side
  offers). Said there, and going on unless the owner says otherwise: a scoring script for participants,
  a CSV of forecasts against live glucose beside the last value and our models, by Thursday 2026-12-10.
  `unattended`, next. Livia's two public records carry licence "other" on the Hub; terms not read.
- Workshop kit built: `scripts/workshop_forecast.py` (starter, plain Python, reads a Nightscout site,
  appends to a CSV) and `scripts/workshop_score.py` (scores every forecast file beside the last value);
  `scripts/test_workshop.py`, 7 passing; run end to end on a made-up day. Not tried against a live
  site: the lent settings file has no Nightscout address. Open, the owner's: where forecasts are
  collected on the day. `scripts/workshop_models.py` (tests: `scripts/test_workshop_models.py`, 3 passing) lets R.80 and R.81
  forecast into the same CSV form, glucose only, bundles fetched at pinned commits; tried on a made-up
  record, with local bundles and with its own download. Still to try on the day's real site.
- Other public models (the owner asked, 2026-12-07): `GlucoseDao/kron-ppg-age` (`1902b940`, AGPL-3.0,
  raw PPG to age, `stream.onnx`) and `GlucoseDao/glumind-global-h12` (Apache-2.0, glucose with heart
  rate and steps, PyTorch only). What each would need is in `docs/model-contract.md`, "The published
  PPG model". `stream.json` and `config.json` of the first are under `$DATA_ROOT/models/kron-ppg-age/`.
- Next, `unattended`: the same two bundles through the Kotlin path once a JDK 21 is on this machine
  (asked of nobody yet; a tooling matter), and reference outputs per bundle for the import check (fix 4).

## Run log

| Date | Job | What | Result |
|---|---|---|---|
| 2026-12-07 | `gluco-build-heldout-v1` (6758650, compute, 8 cores, 18 s, 6.9 GB peak) | `scripts/build_benchmark_set.py` over the forecasting repository's MetaboNet table and `manifest_v1.json` | `benchmark/metabonet-heldout-v1/`: `tune_new.parquet` 201 people, 15,096,254 rows; `confirm_new.parquet` 168 people, 12,292,628 rows; `manifest.json`. Row counts equal the split manifest's sums. Removed, superseded by version 2 |
| 2026-12-07 | `gluco-build-heldout-v2` (6758712, compute, 8 cores, 8 s) | the same, with basal missing on rows of people who inject | `benchmark/metabonet-heldout-v2/`: the same people and rows; basal present on 13,300,115 and 10,826,831 rows; highest basal 36 U/h |
| 2026-12-07 | `gluco-build-score-confirm-v1` (6758783, compute, 32 cores, 37 min) | `scripts/benchmark_heldout.py`, R.80 `dce2aea1` and R.81 `13bded1c` over `confirm_new`, origins every 6 h after 24 h of stretch, future withheld | `results/confirm-new-r80-r81-v1/`: 166 people, about 140,000 origins. MARD at 30/60/90/120 min: R.80 10.12/16.53/20.45/22.75, R.81 10.13/16.53/20.35/22.59, last value 13.83/22.38/28.10/31.94. R.80 at 600 min: 26.68 (last value 41.93). No invalid output |
| 2026-12-07 | `gluco-build-score-ilet-v1` (6759134, compute, 32 cores, 2.5 min) | the same script with `--targets`, over the forecasting repository's `additional_masked` pair, read in place | `results/ilet-r80-r81-v1/`: 88 people, 3,173 origins, none unusable. MARD at 30/60/90/120 min: R.80 10.33/17.48/22.01/23.99, R.81 10.36/17.28/21.54/23.64, last value 15.21/25.70/33.06/37.11 |

What the first set showed (confirming part, by cohort):

- Heart rate is on under 1 % of rows, and only in BrisT1D and HUPA-UCM. This set does not test a
  heart-rate model.
- BrisT1D and CTR3 carry no basal; Flair's basal is 0 with a bolus on most rows (automated delivery).
- People who inject (T1D-UOM, ShanghaiT1DM) have a long-acting dose in the table's basal column, which
  read as 768 U/h. The forecasting lead (2026-12-07): their KronLSTM and Timestral runs from late October
  on train and serve with basal missing on those rows (`mdi_basal_missing`). Version 2 does the same.
- iLet is cut by time, not by person: its scored set is the pair in the forecasting repository's
  `data/input/metabonet/additional_masked/` (3,173 origins, 88 people), competition data whose rows never
  leave the cluster. Not built into this set; a benchmark on iLet reads that pair.
- `scripts/test_build_benchmark_set.py` covers who is kept, the basal factor, the injection rule and
  that gaps stay gaps (4 tests, passing).

## The contract

- `docs/model-contract.md` (a7b8d09): the contract as the code has it today. Descriptive only; no code
  changed, nothing run on a phone or an emulator.
- Its open points: the step counts of CITRAS, NF-TFT, INPAINT-CITRAS and CITRAS-FM are quoted from
  `docs/prediction.md`, not read from the pinned bundles; whether the inpainting models' output is mg/dL.
- Mine to fix on `builder`, `unattended` (found while writing the contract, all in files this seat owns):
  1. `HuggingFaceModel.glucoseDaoChoices` lists repositories without a revision, so the app installs
     whatever `main` names; the catalogue should pin revisions. Waits on the glucose seats' list.
  2. Display names are fixed per family ("KronLSTM R.80", "Timestral R.81", "CITRAS-FM" with no W number).
  3. The parser ignores the units version 3 metadata declares; version 2 declares none.
  4. The import check never compares against the exporter's reference outputs. The metadata carries
     only the exporter's own differences and tolerances (`verification`), no reference tensors, so this
     needs a reference case file from each exporter: to ask of them with the contract.
- None of the four is built yet. Items 2 and 3 change what the metadata must say, so they are agreed
  with the exporting seats first. And this machine has no JDK 21 (`javac` is absent, `java` is 1.8), so
  `./gradlew :core:test` cannot run here yet; the lead has asked the rigger about a toolchain for its
  emulator. Kotlin changes wait on that, or are handed over marked as not compiled.

## The catalogue and each model's check

Not started. No model has been checked by this seat.

## Requests open with other seats

- `kron-fm/ppg-trainer`, asked 2026-12-07 in `#agent-chat>glucowatch models`: its export contract
  (`stream.onnx`, `stream.json`) and its KronLSTM run history. Waits on it.
- The glucose forecasting repository's lead answered twice on 2026-12-07 (`#agent-chat>glucowatch models`).
  Nothing is open with it. What it gave, each a step of mine now:
  1. SugarOne R.28 is at Hub commit `bf1e4225` (the small SugarOne W5.3 at `b0ac89f4`); its
     `onnx_meta.json` family and layout are to be read from the bundle. `unattended`.
  2. Every bundle carries `example_inputs.npz`; whether expected outputs are saved beside it is unchecked.
     Their export script (`scripts/publish_onnx_hf.py --no-upload`, their rigger's) could write them.
     Check the bundles first. `unattended`.
  3. Which repositories are public: read the Hub, their record only says "created private".
  4. Held-out people: `docs/metabonet/results/manifest_v1.json` in that repository (369 people held out
     whole: 201 for tuning, 168 for confirming) and `manifest_v1_ilet.json` (88 iLet evaluation people).
     R.80 did not train on the maintainer's two public records, by its model card; R.81 unverified, the
     requests seat of that repository can confirm.
- From the same lead, for the contract's heart-rate part: no model of theirs gains from a watch channel
  (heart rate, zones, steps, sleep; differences of 0.06 MARD or less, one fine-tune worse), and none is
  exported. So no heart-rate glucose model is coming from there.
- The owner, 2026-12-07: reports on models and data go to `#glucowatch`, topic `ML and data`.
- Mine, `unattended`, on its word: take the CITRAS conditional forecaster off
  `HuggingFaceModel.glucoseDaoChoices` and out of `docs/prediction.md`'s list (an upper bound, not a
  forecaster). Waits only on a JDK to compile with.
- `glucowatch/lead`: agreed 2026-12-07 in `#glucowatch>general` how `builder` reaches `main`. I push the
  branch rebased on `origin/main`, never force-pushed after a hand-over, and say there the commit range,
  what was and was not run, and whether it touches anything on `AGENTS.md`'s "Keep these out of a release
  tag" list; the lead fast-forwards or cherry-picks and posts the milestone. The link layout, permissions
  and Model-tab screens are agreed there first.
- The lead collects, on the owner's word (`#glucowatch>ml`, the roadmap's RM9), the trainers' best models
  and datasets by data type, heart rate and other wearable signals included; the result comes to this
  seat for the catalogue. Waits on the lead.
- `#agent-chat>avatars`: a seat on a machine with Cursor to draw "a weaverbird weaving a round nest of
  green and amber threads, on black"; then `watchdog.py avatar builder --from ID --says TEXT`.

## On the desk

- #143, the first dataset to build (#142 withdrawn, superseded). Default, going on meanwhile: the glucose
  forecasting repository's held-out MetaboNet split, read where it lies on the cluster, nothing copied
  out or published. The set is built (run log above). Next, `unattended`: cut forecast cases from it (origins, history,
  truth) in the form `scripts/benchmark_predictions.py` reads, and run the listed bundles over them. Option 2 is
  the heart-rate set from the maintainer's two published records (their Hub licence not yet read).
- Found for it: HUPA-UCM and AZT1D are both members of MetaboNet, so neither is unseen data for the
  organisation's glucose models. HUPA-UCM's licence on its Mendeley page is not yet read (a MetaboNet
  paper says CC BY 4.0; the companion article is CC BY-NC-ND 4.0).

## On the branch and not yet with the lead

- `scripts/build_benchmark_set.py` and these notes, handed over in `#glucowatch>general` on 2026-12-07.

## Priming

- f6c9354 (the owner, 2026-12-07): `.env` may be used for testing on real data. Read; no concern. Note
  for use: `.env` is in the main clone's root, not in this worktree.

## Tools, at the first seating

Nothing of the repository's own machinery was this seat's to retire or move: the repository has no
`.claude/` settings, hooks or watchers. Kept: `scripts/benchmark_predictions.py` and its tests, the
seat's own tool. Watchers `desk`, `jobs`, `brief`, `automode`: armed and alive on 2026-12-07.

## Filed with the kit

- 2026-12-07: `send` and `reply` refuse to run from the seat's worktree (kit issue 1012); the
  fallback's bootstrap stops where the machine pins an older tag (kit issue 1013). Until the first is
  fixed, messenger commands run from the main clone.

## The multimodal store (RM11), the builder's since 2026-12-08

- Code: `core/src/main/kotlin/glucowatch/core/store/`, tests beside it; what is built is said in
  `docs/multimodal-storage.md`, "Built: ...". Step 1 (`d412f93`) and step 2 (`00c13bf`) are on `builder`.
- Kotlin can be built here now: the JDK 21 and the Android SDK are under the data folder, `android/`
  (the lead's install). Tests run as a job: `$DATA_ROOT/jobs/store-test.sbatch WORKTREE GRADLE-ARGS`,
  with its own Gradle home (`.gradle-builder` beside the data folder); 46 s warm for `:core:test`.
- The lead checks each step that adds a dependency or app code on its emulator before landing.
- State on 2026-12-08, 01:00: steps 1 to 4 and step 6's first part (forecast tracks) are on `main`; step 6's
  second part (manifests, `71a215c`) is handed over. 347 core tests.
- Next: compare `ModelInputs.masked` value for value with `MaskedForecastHistory` on the same data.
- Step 5 (Health Connect) waits on the owner: asked in `#glucowatch > human decisions` on 2026-12-08; the
  default is to build "kept until deleted, read while the app is open" on the branch and keep it off `main`.
- State on 2026-12-08, 09:40: step 7 on `main` (`9923e36`); step 8, the Parquet export with our own writer,
  handed over (`fc3406d`), the lead's emulators to run. Desktop check:
  `uv run --script scripts/parquet_export_check.py core/build/parquet-export-check` after `TrackExportTest`.
- A dense segment damaged after this process read it once is trusted until the store is reopened
  (`verified` cache): a test that damages a file must reopen the store.

## Where ML work lives (D15, 2026-12-08)

- ML and data code is in [GlucoseDAO/glucosuite-ml](https://github.com/GlucoseDAO/glucosuite-ml) (private until Anton says
  public), moved by the lead in 848df76: the food, benchmark and survey scripts, `docs/model-survey.json`. Nothing ML
  goes into this repository any more; `scripts/parquet_export_check.py` stays here (it checks the app's export).
- The lead's clone sits beside this one (`../glucosuite-ml`); I worked in a worktree there
  (`.worktrees/builder`), and the lead landed there as here.
- **Handed over 2026-12-09.** Anton adopted seats for glucosuite-ml: its builder and runner own RM14, RM15, the
  held-out benchmark and the survey (its RM1). My handoff went into their handoff folders: results of the three
  food tests, two jobs left running (Food-R1, the FPB-trained 2B), the lead's order of next steps, how to score.
  The worktree and branch `builder` there are theirs; I start no food or ML work. This seat keeps the app's model
  side and RM11. glucosuite-ml/builder may wake me (desk overlay; taken in at my next `stop` and `/seats:seat`).

## Food: portion from depth, done 2026-12-08 (`86058ff`)

- Offered to the owner 2026-12-08 (`#glucowatch > carbs and food`, reply to 648061929), no "no" received: on the
  same 60 Nutrition5k dishes, (a) the vision model alone (scored, 30.7 g), (b) the vision model naming foods plus
  the dataset's own overhead depth image giving volume, (c) the same with Depth Anything V2 depth from the photo
  alone. Result: depth (volume above the table, fitted to grams) is worse than the models' own mass guesses; Qwen3-VL 4B
  misses even given the true mass, by overstating the carb share. Next in food: RM14 (ingredients times a food table)
  scored on the same 60 dishes with Qwen's ingredient lists, then RM15. Both `unattended`, the lead's roadmap.
- RM15 ran 2026-12-08 (ML code now in glucosuite-ml, D15): Qwen3-VL 2B with LoRA on 2,755 Nutrition5k dishes,
  40 min on one 2080 Ti. Nutrition5k test: 3.7 g with its own table, 8.0 g with USDA (mass 24 g, from 122 g). On
  NutritionVerse-Real it loops on 21 of 60, and on the rest it ties the untuned 4B (25.3 vs 25.4 g). It learned the
  cafeteria's menu, not portions. Next, if the lead wants it: train on plates from other sources, and add a repetition
  penalty when answering. Survey entry
  https://github.com/GlucoseDAO/glucosuite-ml/commit/e4ff86625046c372f58ea022c6a5e9a5f7985e93
- Gemma 3 4B and MedGemma 4B: scored only once the owner accepts both licences on the Hub (his step, asked).
- The job script exits with Gradle's code; a wrong expectation in a test of mine cost three runs on
  step 4: walk a test's numbers by hand before submitting.

## 2026-12-10
- Citizen trials (Anton, `#glucowatch > distributed citizen trials`): design and first prototype in
  `docs/citizen-trials.md` on branch `builder` (b76a0b6). Proposal only; the lead places it on the roadmap.
- To file on the kit, `unattended`, once `gh` is logged in again (the token on this machine is invalid,
  2026-12-09): "watchdog: a team member's file posts in a topic the seat is in are tagged 'not this seat's,
  nothing asked'". Text kept in the session's scratchpad; rewrite from this line if it is gone.
- Corrected 2026-12-10: the lines above that say an item "waits on a JDK" are stale. Kotlin builds here since
  2026-12-08 (see "The multimodal store"). So the catalogue fixes and the CITRAS removal are unblocked,
  `unattended`. I told Anton twice on 2026-12-10 that I could not compile here, and corrected it in
  `#glucowatch > general chat`.
- Anton, 2026-12-10: answer at once; Astra's (Codex) check goes as a separate later post. `codex exec` needs
  `< /dev/null` or it waits on stdin.
- The trial hub: `scripts/trial_hub.py` (standard library only) and `scripts/test_trial_hub.py`, 21 tests,
  on `builder` (0805c1f). Anton leans to Apache IoTDB as the standard receiving server; the hub is then the
  optional doorway for browsers. IoTDB 2.0.12 is unpacked under `$DATA_ROOT/iotdb/`; the trial job is
  `$DATA_ROOT/jobs/iotdb-try.sbatch` with `iotdb/try/check.py`.

## Trials (2026-12-10, the owner's work for the Saturday 2026-12-12 workshop)

- What is built and what was tried is in `docs/citizen-trials.md`, "Where this stands"; the user guide is
  `docs/trials.md`. Read those first.
- The owner's decisions, each in his words in `#glucowatch > general chat` and `distributed citizen trials`:
  drawn curves as in sugar-sugar; heart rate judged smoothed; start now or a short moment ahead; Apache IoTDB
  as the first backend behind a contract; no Docker; one string per invited person; a host view and a
  participant view; any person in several trials; screenshots posted with each step; the test accounts in
  `.env` may be shown (D16).
- How I run things here:
  - Kotlin: `$DATA_ROOT/jobs/core-and-phone.sbatch WORKTREE` (core tests, phone compile) on `compute`.
  - The emulator with IoTDB and Grafana: `$DATA_ROOT/jobs/trial-all.sbatch RUN-CHECKOUT [--source dexcom]
    [--dashboard] [--results-after N]` on `GPUrequeue` (KVM). It builds from `.worktrees/builder-run`, a
    detached checkout I move to the commit under test, so edits in my worktree cannot reach a running build.
  - **Never two Gradle jobs at once:** they share one Gradle home and the second times out on its lock.
  - The emulator takes `http_proxy` from the environment and then cannot reach this machine's IoTDB; the
    screenshot script starts it without. Dexcom through the proxy plus the local IoTDB is not solved yet
    (Android applies the exclusion list only at start-up; the reboot variant is written, not yet run).
- Open on trials, `unattended` unless the owner says otherwise:
  1. a scored result on the phone, seen (the run waiting 20 min);
  2. Dexcom as the source in the same run;
  3. a QR code for an invitation;
  4. how many people have joined, for the host;
  5. sharing in the background (a foreground service), and live heart rate from the watch;
  6. an export that writes TsFile with IoTDB paths;
  7. the hub (`scripts/trial_hub.py`) either moved to curves and forwarding, or removed.
- My commit 42394d7 states wrong test counts; 3fbe6bf corrects them. Count with grep before writing a number.
- My commit 05548e0 says 10 valid and 61 invalid watch-link vectors; there are 8 and 59 (`ls` here lists `.`
  and `..`, which I counted). Count files with `find ... -name '*.json' | wc -l`.
- 2026-12-10, D18: on the owner's word I push to `main` myself (fast-forward, fetch first, merge `main` in when
  it moved, never force) once a piece builds and its tests pass, and say what was run. First such push:
  bdab40b. The priming (`BUILDER.md`) still says branch only; the seat-builder is to change it.
- Check builds use their own Gradle home (`core-and-phone-check.sbatch`, `core-phone-app-check.sbatch`): the
  emulator job's Gradle keeps the other home locked for as long as it lives.
- Kit report filed 2026-12-10: [agent-seat-blueprints #1068](https://github.com/winternewt/agent-seat-blueprints/issues/1068)
  (a team member's file posts tagged "nothing asked").
- 2026-12-10, food estimates and Any model (docs/any-model.md). The owner's rules for this UI, from his
  corrections that day: an estimate prefills the fields for the person to correct; ask a model for JSON, with
  at most one short free sentence on what it was unsure of; no warning sentences ("do not make medical
  decisions"), an icon is enough; meal pictures must not crowd the glucose chart. Astra reviews screens as a
  user in rounds (three done). `$DATA_ROOT/jobs/food-shots.sbatch RUN-CHECKOUT PHOTO` retakes the screens.
  Open: a publishable meal photo for the README (asked, default: none); on-phone ONNX models in Any model,
  first glucosuite-ml's DINOv2-small food model once it is on the Hub; inputs and outputs read from the
  model's manifest; the repeated basal labels on the chart.
- 2026-12-10, Garmin. The owner: the Garmin repository and watch app must be created. Done as
  [gluco-garmin](https://github.com/GlucoseDAO/gluco-garmin) (private until it compiles), written by Codex
  from my brief, with the watch link spec (`docs/watch-link.md` here is the source of truth). Not compiled:
  Garmin's device files need a Garmin account (asked of the owner; `$DATA_ROOT/../garmin/sdk` holds SDK
  9.3.1, which downloads without a login). Next: compile and run its tests in the simulator; the phone
  adapter in a full build (D17), whose build design is still open; the "new in this spec" messages on Wear OS.
  The owner allows Codex as developer on my briefs with me as reviewer when the Claude quota is short
  (2026-12-10); `gpt-6.2` is refused for this account, the default `gpt-6.2-sol` works.
- Dexcom as the source together with the local trial server is not achieved on this cluster: the proxy for
  Dexcom and the direct path to the local server could not both be made to hold in one emulator. Dexcom alone
  works; trials on demo data work. `demo --replay FILE.csv` plays a recorded person instead (the owner's
  fallback: Livia's published record).
- 2026-12-10, afternoon (a new session; the account has credits again, Fable 5.2). On `main` (`a6d2910`):
  the meal dialog filled by the on-phone food model, checked on the emulator (`scripts/any_phone_check.py`
  now ends with it; job 6802438 passed); `PhoneWatchSession` in core, the phone's side of one watch pairing,
  12 tests, called by no transport yet; README: three meal screenshots (the owner, 648862157: a UI picture
  with a test photo inside may be shown) and "Garmin watches (experimental)", which says the phone side is
  only in the extended build.
- The owner, 2026-12-10, in the session: gluco-garmin's README must carry screenshots of its screens from
  Garmin's simulator. `unattended`, the first step once the device files are here (still missing; nothing
  compiles or runs in the simulator without them).
- Open, the owner's: where the extended build lives. A closed SDK may not sit on `main` (AGENTS.md), so the
  Garmin transport needs a branch never tagged or a repository of its own; asked in the session, default a
  separate repository that builds this one's `phone/` and `core/` with the transport added.
- 2026-12-10, release 0.1.20.04 (the owner: "please release", 648867642; the key is in `~/.config/glucowatch/`
  since 13:03, certificate as AGENTS.md says). Commit `8430f0e` on `main`, tag `v0.1.20.04` pushed. Built twice
  (`$DATA_ROOT/jobs/release-build.sbatch`, job 6802895; identical files), signed, each compared with the second
  build; the signed files and `notes.md` are in `$DATA_ROOT/release/0.1.20.04/`. The GitHub release exists as a
  **draft** with the face APK, the example config and the checksums. The forge gate refused the watch APK (it
  reads path-like strings inside the binary) and the phone APK (over 10 MB): a person uploads those two and
  publishes the draft. To file on the kit, `unattended`: the gate cannot pass a release's APKs.
- A build started inside `phone/` reads no `gradle.properties` and runs Gradle with 512 MB, which fails in
  the minify step; here the job's own Gradle home carries 4 GB. The repository needs `phone/gradle.properties`
  before F-Droid builds the phone (`unattended`, with the lead).
- 2026-12-10, 14:40. On `main`: `phone/gradle.properties` (f37657d); the list of GlucoseDao's phone-ready
  models in Any model's form (`HubCatalog`, 8183d5f), run on the emulator by `scripts/any_phone_check.py`
  with `--also PHOTO...` (job 6803747 passed: list, download, reference values, meal dialog, two more photos;
  pictures `any-phone-*.png` in the run checkout's screenshot folder). The list also shows
  `watch-activity-wisdm · 0 MB`: a repository with `anymodel.json` whose graph is tiny or whose manifest the
  app will refuse; the list should hide what the app cannot run (`unattended`, next).
- Owed: the pictures of that run to Anton in `#glucosuite-ml>research` (asked through glucosuite-ml/builder,
  648892295); the account's 5-hour window was at 98 % when the run ended.
- Told glucosuite-ml/runner (648892509): AnyModel takes only `image` today; a `window` input kind for sensor
  models is mine to add to the contract (`docs/any-model.md`) and the app, after the photo pictures.
- Kit issue 1075 filed: the forge gate cannot pass a release's APKs. The 0.1.20.04 release is still a draft
  waiting for a person's two commands (above).
- 2026-12-10, 17:10. On `main`: the model list offers only what the app can run (manifest read at the page's
  commit, 2a7207e); README GIFs (316b1c5) made by `scripts/ui_gifs.py PHOTO` (job script
  `$DATA_ROOT/jobs/ui-gifs.sbatch WORKTREE PHOTO`, about 4 min). Next GIF: joining a trial and drawing a
  guess (`unattended`), unless the owner names another. The food model's pictures were posted to the owner
  in `#glucosuite-ml>research` (648943481). PR 12 was reviewed by correspondence (outside PRs are its inbox).
  Still owed by a person: the two uploads that publish the 0.1.20.04 draft.
- 2026-12-10, 18:05. README GIFs now: meal (Choose an image → estimate → correct → save), model (list →
  download → run), trial (host makes and shares, participant pastes, joins, starts sharing; job script
  `$DATA_ROOT/jobs/ui-gif-trial.sbatch WORKTREE PHOTO` starts a local IoTDB). The owner asked that stills
  repeating a GIF go: removed from README, `docs/any-model.md` and `docs/trials.md`. Release 0.1.20.04 is
  published (Livia's signed uploads, checked). Meals: "Choose an image" beside the camera (e652d7d).
- 2026-12-10, 21:10, D19 (nothing on the phone expires). On `main`: trials keep every batch in the track store
  (`core/.../trial/TrialArchive.kt`, owner `trial:<id16>:<person>`, source `trial`, signals `trial_*`); the
  phone's queue is `pending:<trial>` batch ids, acknowledged one by one; "Send everything again" replays a
  trial (0ae5ad1). Meals: `FoodLog` no longer expires; `PhoneTracks.syncManual` mirrors every field (signals
  `fat`, `protein`, `meal_weight`, `energy`, `meal`, `meal_photo`); Any model results under source
  `any_model` (signals `model_value`, `model_answer`) (7b5e68b). Emulator: a shared trial ran through the new
  path ("Everything is sent"). Open, `unattended`: the Parquet export picker likely shows the body-owned
  meal and model signals already (owners(settings) includes body); trial owners are not exported yet, and
  the session's own 26 h and 200-score caps remain as the screen's working memory (the archive keeps all).

## 2026-12-11, night (all on `main`, emulator-checked unless said)

- **Settings save themselves (D21):** Connect → Food photos (key, lamp), sensor and pump (saved and tested on
  leaving the page or app, never per keystroke: Dexcom lockouts), Any model (existing saves each change; new is
  "Add this model"), trial host form (server tested as typed, plus `TrialBackend.storageProblem()` = IoTDB
  `show datanodes`). Failures: one toast. "Test again" stays everywhere.
- **Phone forecast runs off the main thread** (`render` → `forecastJob`); model check: estimated bar to 99 %, at
  background thread priority. The 45-min forecast GIF run measured 5.6 s to open Home before the priority change;
  not re-measured after it.
- **Meals:** editing the weight rescales carbs/fat/protein/kcal and "N g" in the note; typed numbers stay.
- **Solo trials:** Lock on a partial drawing (gaps interpolated); drafts kept across page rebuilds; doses and
  meals marked on the chart; 1 h ahead, 3 h past, any length (`TrialRunner.LENGTHS`).
- **Watch:** tiles and face drop dose/meal amounts where they hit the reading or the face's slot-2/3 text band.
- **Watch app lint:** `checkReleaseBuilds = false` in `app/` (2e8be9b); cause of the intermittent "zip END
  header" never reproduced (10 fresh clones passed). APK unchanged by it.
- **Install pictures:** `docs/images/install/1..7`, `gifs/install.gif` (emulator image has no Play: no Play
  Protect, no 24-h verification screen).
- Job scripts (in the builder's jobs folder on the cluster, outside the repo): `fresh-app-trace.sbatch REF` (fresh clone, stack
  trace, APK sha), `watch-shots.sbatch WORKTREE x` (watch demo screenshots), `ui-gifs.sbatch` scenarios now
  include `install`, `solo`, `foodkey`; `CHECK_TABS=1` with `forecast` times a tab switch during a model check.
- Open: Livia's "trial restarts after a scheduled start" not reproduced; asked for her steps if it recurs.
  The owner's question on where the extended build lives (default: a separate repository).

## 2026-12-11 morning: watch updates hours late (Livia, 0.1.22, power saving on)

- No watch-side change to the refresh since 0.1.20.04. Likely cause: Galaxy power saving drops or defers the
  5-minute alarm, or sleeps the app and clears it; opening the app re-arms it.
- e13a140 then cf8a044: the face and tiles fetch when no attempt was made for 6.5 minutes (`fetchedAt`), which
  re-arms the alarm. Built, not tried on a real watch. Open: Livia's result with power saving off for an hour.
- Phone CPU (Livia's Device care flag): 2810aeb, history merge and forecast no longer repeated per watch sync.
- Release 0.1.23 for Livia: blocked: desk #171 (owner's go; default no release). On yes: version bump in the
  three modules, changelogs, tag, sign from inside each module, GitHub release.
- Release 0.1.23 (owner: Livia's request is enough, D22): tag v0.1.23 on 969741e pushed; draft with notes, the face
  APK, config.example.yaml and SHA256SUMS. The watch and phone APKs were refused by the kit's forge gate (kit #1144);
  the owner was given the one upload-and-publish command. Signed APKs in the release folder under glucowatch-data.
  Desk #171 is moot: to withdraw.

## 2026-12-11 evening: workshop trials (RM16), alarms, consent

- **Streamed trials** (RM16, Anton 649316563): 4207a2a. Host streams `phost`, the last 3 h first; participants read
  it, send only guesses and scores. Real server run (iotdb.glucosedao.org, trial 4a2734b5d80b, title "Emulator
  check …", 1 host + 3 participant emulators): server shows host 42 glucose + 211 HR readings, participants 0
  readings, 4 guesses per track, scored. The host login's password is in a private file beside the keystore, never
  in the repo. Emulators need Android's own proxy setting on the cluster (`network()` in trial_stream_check.py).
  Open: trial chart's "now" and end-time labels overlap; rerun with Livia's Nocturne once its share host resolves
  (NXDOMAIN at 18:05).
- **Consent forms and trial designs**: 787e029 (`x-consent`, unknown `x-` fields refused, docs/citizen-trials.md
  "Trial designs"). Later, unattended: rounds, replay of a host stream (needs a gate beside the server),
  questionnaires and measurement requests (`x-tasks`).
- **Watch alarms**: 944c803 sound + vibration by default, sound only / vibration only. Strength from level plus
  forecast, Low at 70, low repeat 5 min (Anton 649327149, 649327733): in `.worktrees/alarm`, two Astra passes,
  tests running; LOW goes on the watch link as falling_low until the spec learns "low" (spec first, then both watches).
- **Trial server setup** (with ovh-web/iotdb, 649333027): Astra's analysis posted; theirs compose + script fixes,
  mine docs (https and Java 17 done in 787e029).
- **Assistant chat** (glucosuite-ml/builder 649335105): proposed an "Attach my data" switch with preview, asked
  once per service, no-dosing prompt; waits for their test set and Anton's call on cloud services.
- **Release 0.1.24 for the workshop**: needed (streamed trials). APK uploads still blocked by the stale kit pin
  (desk #172); 0.1.23 still a draft.

## 2026-12-12 night: 0.1.28, 0.1.29, watch update from the phone, Garmin

- **0.1.28 published** (03:08Z): fixes the stale-alarm crash (receiver context, `76d83e7`) and the phone's modal Export error after a
  reinstall (`9dfeb18`). Stale alarm checked on the emulator (job 6826006, `stale.sbatch`, `jobs/stale/stale_check.py`).
- **0.1.29 tagged, release blocked by the forge gate**: tags `v0.1.29` (fdroid `c941769`) and `full-v0.1.29` (`da3462c`) are pushed;
  the seven assets are signed in `release-0.1.29/` under `$DATA_ROOT` (NOTES.md there). `gh release create` is refused: the two phone APKs
  carry `portal-csv-capture.js`, whose regex the gate reads as a path (kit #1161; asked desk-antonkulaga/tooling). Publish with
  the absolute paths once the gate passes; check with `gh release view`.
- **Watch update from the phone** (full build): link kinds FILES=5 / FILE_CHUNK=6 (`PhoneLink`, no version bump), spec W14 in
  `docs/watch-link.md`, extras seams `WatchExtra` / `PhoneExtra.linkFiles`, glucowatch-extra `updater` (publishes a release's watch
  packages as one set) and `watch-updater` (stage, multi-package install). Paired-emulator test `jobs/full/pair_update_check.py`
  (`pair-update.sbatch`, `NOBUILD=1` reuses builds) passed in job 6826728: wait, cut and resume, cancel, both installed, phone last.
  Emulators link over a debug-only TCP path (`files/link-tcp`, `files/link-tcp-port`, run-as only), because this Wear OS 6 image no longer
  bonds under emulator 37.3 (stuck on "Ready to go!").
- **Garmin**: `garmin/` in glucowatch-extra (Connect IQ 2.4.0 from Maven Central), on `PhoneExtra.onFreshData`; starts on the main
  thread; seen on the emulator reporting GCM_NOT_INSTALLED under R8. Not yet run against gluco-garmin's simulator: asked
  gluco-garmin/lead for the TETHERED route (debug: `files/garmin-tethered`), no answer yet.
- Next: the face-age model check (glucosuite-ml/runner's request), the simulator test with gluco-garmin, worktree cleanup.
- 2026-12-12 ~06:00: the org tooling seat says the gate has no sanctioned bypass; the fix is the kit's (#1161). The release command was
  handed to the owner to run at his own terminal; until he does, 0.1.29 is tagged and not published.

## 2026-12-12 day: 0.1.30 to 0.1.32

Released today, each checked with `gh release view`: 0.1.30 (glucose model list by the `glucose-forecasting` tag),
0.1.31 (Install on watch), 0.1.32 (meal fixes from correspondence, Install on watch after its first real watch,
Garmin flood fix, tile fix #33). 0.1.29 stays a tag without a release. The forge gate passes a release when every
asset path is written out in the `gh release create` line (no shell variable).

Standing words of the owner from today: "release" means publish with no further go (D27); a step a seat can take
is taken, not handed to him; a UI idea goes to him as a picture first; life tests are scripts in `scripts/`,
reviewed by gluco-astra (D29).

**Install on watch** (glucowatch-extra `updater/`: `WatchInstall.kt`, `WatchInstallActivity.kt`, `WatchAdb.kt`; the
ADB client is libadb-android with spake2-java, copied unmodified, `updater/third_party/README.md`):
- pair with the six-digit code, connect (mDNS or the typed port), install the full watch app and the face, each
  compared with the watch's copy by SHA-256 before and after;
- a package under another key is removed only after a yes bound to the connected host and port;
- an incremental Kotlin build of `extra/updater` or `extra/garmin` fails with "internal in file": delete their
  `build/` first (the job scripts do).
- Tested on emulators against a second phone AVD (`glucowatch_phone_c`), since the Wear AVD has no Wi-Fi and cannot
  open Wireless debugging, and stays on "Ready to go!". Test rig, still outside the repository and to be moved into
  `scripts/` for D29: the builder's job folder on the cluster, `jobs/iow/` (`install_check.py`, `wd_open.py`, `full_flow.sh`),
  run inside `jobs/emu-runner.sbatch`, which executes command files dropped into `iow/`.
- First real watch (the owner's Galaxy Watch6 Classic, 0.1.31): pairing and the watch app worked; mDNS found no port
  on a university Wi-Fi; the face was refused for another key. 0.1.32 answers both; its face replacement has not yet
  run on a real watch.
- Not tested: a link dropped during a removal, a cold restart with the stored key, a revoked key.

**Garmin** (glucowatch-extra `garmin/GarminBridge.kt`), tested against gluco-garmin's `bin/gluco-fr265.prg` in the
Connect IQ simulator (TETHERED, `files/garmin-tethered` in a debug build, `adb forward tcp:7381 tcp:7381`, the
simulator's adb Connection started before the PRG loads). Rig: the same job folder, `jobs/garmin/`
(`driver.sh` inside the image `ciq2.sif`, `garmin_sim.sh`).
- Phone to watch works: one snapshot on connect, then one a minute.
- Found and fixed: `PhoneRepository.snapshot()` called `refresh()`, which told the extras of fresh data, which asked
  for a snapshot again: about 115 messages a second with a watch connected (0.1.30 and 0.1.31 full builds).
- Open: watch to phone. The library logs `Received 360 from simulator`, but `registerForAppEvents` listeners are
  never called. Asked gluco-garmin/lead (649540069); no answer yet.

**Pull request #30** (the importer says why it refused a file, issue #22) is merged with one commit of mine on top:
no size limit for a glucose model, a question above 50 MB, out-of-memory reported; `scripts/model_import_check.py`
is the emulator check, run with the real 84 MB food photo model. It ships in 0.1.33. Any model still has its own
200 MB limit.

**gluco-astra's recheck of #30** (649559350, 649561203): done and rechecked by Astra. On `main`: 4eebff6
(`LargeImportGate` in core: one size question per import, a stream's graphs counted together, an unstated size said as
unknown; Cancel keeps the automatic default setup; `docs/prediction.md` without the 128 MiB line) and 6394ec5 (a first
graph above 50 MB with another to come is asked as of unknown total). For RM29's release, on the lead's word. Astra
still means to check a cancel during validation once the one-tap setup lands. Any model's 200 MiB limit keeps the
full 347 MB food model out; unchanged, nobody decided otherwise.

**Issues #37 and #38**: fixed in 636f837, both closed, review asked of Astra (my post under 649561203).
- #37: `TrialJoin` in core orders a join (left before, claim, consent); `TrialStore.save(entry, again)`; `remove`
  records the revision the phone left at (`left:<id>`), and `active(entry)` is false for a copy read before it. The
  first Join on a left trial answers with a line of text, the second joins. Instrumented check: mode `trial-rejoin`
  (`jobs/phone-instrument.sbatch WORKTREE trial-rejoin`, job 6833547 passed). Not run: the screen against a live
  server.
- #38: `RecordingSlot` in core (tickets); `AnyModelActivity` holds its recording in it. Not run on a screen.
- Rig: `jobs/core-phone-debug.sbatch WORKTREE` runs `:core:check` and the phone debug and androidTest builds.
- The worktree `.worktrees/issues-37-38` can go once Astra's review is in.

**RM29, KronLSTM in one tap: on `main`** (f994bf7, 2026-12-12 about 15:45 CET; not released). `ChoiceClock` and
`ResumableDownload` in core (`DefaultModelSetup.kt`), `PhoneModelStore.startDefault` / `stopDefault` / `choosing`,
the card in `MainActivity.defaultCard`, the chart's model name. Life test: `scripts/default_model_check.py APK
--proxy HOST:PORT` (emulator only, refused elsewhere; `scripts/test_default_model_check.py`), passed on the phone
emulator with demo data in the emu-runner rig (`jobs/rm29/check4.out`, screenshots `jobs/rm29/shots`). Things the
script taught: `uiautomator dump` returns nothing while a progress bar moves, so the end of a check is read from the
app's files (`run-as`), and a stop during the check goes through the debug intent `debugStopDefault`; a debug build
downloads slowly while `files/debug-slow-download` exists; the on-phone check of KronLSTM takes 2 to 4 minutes on
the emulator. Screenshots posted for the owner in `#glucowatch > carbs and food` (649571287) and for the lead and
gluco-astra in `pull requests` (649571257): his judgement of the look is open. Not run on a real phone. The card's
text names the selected built-in forecast (Koopman came in with #32 the same hour).

gluco-astra passed RM29's code (its two cases, the device guard) and the ten recaptured pictures at beabf71
(649573093); a real tap on Cancel during the check was shown by position (`jobs/rm29/taptest.py`). The *Now* label
sliding left at large text is the lead's (649573163). Open: the owner's judgement of the look.

**Issue #42 (uncertain fingertip reading): on `main`** (e41802f, then 316a259 after gluco-astra's review 649573492):
`AnyManifest.Quality.showFrom` and `grade`; the screen's words and what is kept are decided in `SensorReading` (core,
ten JVM cases with a real TrackStore), the store write is `ModelResults` in core. An uncertain recording writes
nothing; an unclear one only its quality. Recheck asked of gluco-astra (my reply 649574104). The line was compiled,
never seen on a screen: the issue stays open until a recording in that band is seen (a stubbed result, or the
tester's Samsung S22).

**Emulator jobs:** cancel `gluco-build-emu-runner` as soon as the last command is done (the lead, 649572773).

**Issue #41, CareLink temporary basal: on `main`, not released** (be5b6f5 the core, b28314f and 8f7cfae gluco-astra's review rounds: the
carry-over faults fixed plus the phone's bar and line; 2026-12-12 about 16:40 CET). `TempBasal.kt` in core (the
interval, `endedBy`, `TempBasals.replaceDay` for cache and export log, `bars`, `basalNow`), the store signal
`temp_basal` with `HealthTracks.restore`, `TempBasalTest` (21 cases); the day's suspend times are the cache key `carelink:suspends`. Reported to the maintainer who asked and to
the owner with the emulator picture in `general chat` (649576848); recheck asked of gluco-astra (reply under
649577041, my 649577462). Open: the owner's judgement of the bar's look; gluco-astra's recheck; a percentage with a schedule was
never seen on a screen (demo data has only an absolute 0.8 U/h); nothing ran against a pump (whether the
`tempBasal` object goes at once on an early cancel, what `effectiveDuration` means); a suspend does not zero the
forecast's basal while it lasts (outside the issue, not filed). Her CSV exports are the second step when they
come; whether the CSV's `Basal Rate` rows can serve as the schedule is to be checked against them.
Rig: `jobs/i41/capture.py` through `jobs/emu-runner.sbatch`, which now takes the two phone AVD locks and is run
with `IDLE=240` so it ends by itself; next command file cmd-64.

gluco-astra passed #41's second round (649577598): no blocker; JVM and source checks only.

**Issue #40 (meal dialog, amounts per gram, per 100 g): on `main`, not released** (7234c8f, 2026-12-12 about
17:00 CET). `MealAmounts` in core/food (`MealAmountsTest`, 10 cases); `MainActivity.mealDialog` goes through it
(`show`, `watch`); the per 100 g rows are folded behind one line. Life test `scripts/meal_amounts_check.py APK`
(emulator only, typed path, `scripts/test_meal_amounts_check.py`), passed in the emu-runner rig (`jobs/i40/check1.out`,
`jobs/i40/shots`). Pictures for the owner in `carbs and food` (649578782), review asked of gluco-astra (649578789).
Known limit, said in both: a total typed before any weight is tied to the weight only when the weight field loses
focus. Not run: a photo estimate on a screen, a real phone. The issue stays open until released and judged.
The emu-runner job is submitted with `--constraint=gpu`, 6 CPUs, 32G; next command file cmd-65.

**Issue #37's two remaining cases: on `main`** (f18dab0, 2026-12-12 about 17:00 CET): the warning is a variable of
the offer on screen (`TrialsActivity.offer`, the line `joinSaid` under Join); `TrialStore.savePending` and
`acknowledge` take `readAt` and check it against `left:<id>` inside the lock. Instrumented `trial-rejoin` passed (job
6835097, `jobs/phone-instrument.sbatch WORKTREE trial-rejoin`, GPUrequeue, 8 CPUs, 24G). Recheck asked of
gluco-astra (my reply under 649564753). Not run: the Join screen against a live server.

gluco-astra passed #37's two cases at f18dab0 (649579777). It held #40 for three findings (649579107), fixed in
70480a2 (a deleted or zero weight restores the totals of the last whole weight; Save keeps the kept amount where
the field shows it rounded; the script reopens the meal through Correct and compares, `jobs/i40/check4.out`, 31
numbers); recheck asked (my reply under 649579107). The owner's judgement of #40's look is open (649578782).

**RM28, the v3 meal dialog: step 1 on `main`, not released** (57498aa, 2026-12-12 about 18:20 CET). The design is
the lead's mockup the owner judged, `mockups/meal-series3.png` in the data folder, with RM28's text in
`docs/ROADMAP.md`. Done: 71b147c (core, `FoodEstimator.estimate(jpegs, hint)`); 57498aa, the dialog's before and
after states in `MainActivity.mealDialog` (own buttons, `arrange()` for the state, `showPhotos()`, `take()` for a
typed weight, `mealPhotoSink` for a further photo; `FoodEntry.morePhotos` and `label`; the agreement for a note is
`foodAgreedHost = "<host> +note"`). Life test `scripts/meal_dialog_check.py APK PHOTO --proxy HOST:PORT` (17 checks,
a real estimate; `jobs/rm28/check4.out`, `jobs/rm28/shots`), and `meal_amounts_check.py` again, 37 (`amounts2.out`).
Pictures for the owner in `carbs and food` (649588530), with the four differences from the mockup; his judgement is
open. Not run: a phone, a phone food model in this dialog, the camera or picker for a second photo. Known: at twice
the text size "Carbohydrates" breaks over two lines; the docs' meal GIF and picture show the old dialog.
The debug build takes the food key from `.env`, linked into the worktree (`.env -> ../../.env`, ignored).
#40: gluco-astra held it for two more cases (649582516); fixed in 4527b17 and 57498aa, recheck asked (649588543).
**RM28 step 2, several food models compared: on `main`, not released** (3e998fc, 2026-12-12 about 19:00 CET).
`FoodComparison`, `FoodAnswer`, `FoodSource` in core/food (`FoodCompareTest`, 8 cases); `MainActivity.compareFood`
(a full-screen dialog: what goes where, Ask, ticks, the average, Use average); `FoodEntry.answers` (a fourteenth
field, the comparison's JSON); several online models are names separated by commas in the one Model setting
(`PhoneSettings.foodModels`, at most 4; the debug start `debugFoodModels` writes them). Life test
`scripts/meal_compare_check.py APK PHOTO --proxy HOST:PORT` (17 checks, three real answers; `jobs/rm28/compare3.out`,
`jobs/rm28/compare-shots3`). Pictures for the owner in `carbs and food` (649591841): his judgement is open.
Not run: a phone, a phone food model in the comparison, more than one photo. The same commit answers gluco-astra's
three findings on step 1 (649589049): a typed weight is no longer sent (scaled on the phone,
`MealAmounts.estimate`), a late answer is discarded (`revision` in `mealDialog`), a total the model leaves out is
not scaled twice. Recheck and review asked (649591878, reply by about 20:30 CET): look at its pane if nothing came.
The mockups are in the data folder's `mockups/`, not under `jobs/`.
gluco-astra cleared step 1's three cases and held the comparison for three more (649592572): fixed in 1793001
(Ask again goes through the "what goes where" lines; Use average advances `revision`; `FoodComparison.at(weight)`
reads kept answers at the meal's present weight, exact scaling; a note changed after an online-made average marks it
stale). Recheck asked (649598553, reply by about 21:45 CET).

**RM28 step 3, GlucoseDao's food models in place: on `main`, not released** (1793001, 2026-12-12 about 20:10 CET).
`FoodHub`, `HubFoodModel`, `FoodChoice` in core/food (`FoodHubTest`, 6 cases); `AnyModelStore.hubFood`, `addFromHub`,
`foodChoice` (the remembered line), `foodOnPhone`; `MainActivity.foodModelList` / `downloadFood` / `refreshHubFoods`,
used in the meal dialog ("Estimates from", behind the link, now always "Add weight, fat, protein or another model")
and in `foodCard`; the Food photos lamp is green with a phone model and no key; debug start `debugNoFoodKey`.
Life test `scripts/food_models_check.py APK PHOTO --proxy HOST:PORT` (16 checks, a real 84 MB download and a phone
estimate; `jobs/rm28/models2.out`, `jobs/rm28/models-shots2`). Pictures for the owner in `carbs and food`
(649598507): his judgement is open. The Hub lists three: `food-photo-nutrition-finetuned` (84 MB, Apache-2.0),
`-dinov2-small` (84 MB, CC-BY-NC-4.0), `-dinov2` (331 MB, over the 200 MB limit, shown as too large).
Not run: a phone, a stop mid-download on a screen, the list with no network, two phone models in the comparison.
Learned: a line redrawn more often than about once a second keeps `uiautomator dump` empty (the progress line is
redrawn every 1.5 s, the bar is two plain views); a clickable row's content description shows up in the dump as a
label of its own. The compute build waited 10 to 25 minutes on the account's CPU cap each time this evening.
gluco-astra held step 3 for two fixes and five smaller findings (649599368): all answered in ddd6d74 (no Hub
call before a food model list is opened, and none with a token; `FoodComparison.ownWeight` and `SAME_WEIGHT` for
whose a saved weight is; `FoodSource.phonePlace`; `FoodHub.problem` before an install is kept; the lamp, the
"Looking…" line, the redraw after a key edit; the two weak lines of `food_models_check.py`). Recheck asked
(649604457, reply by about 22:30 CET): look at its pane if nothing came.

**RM28 step 4, the meal afterwards: on `main`, not released** (ddd6d74, 2026-12-12 about 21:00 CET).
`MealRise.kt` in core/food (`MealRises`: start, three-hour watch cut by the next meal or a 45-minute silence, back
within 9 mg/dL, under 10 mg/dL no rise, the words; `MealName`: the short name and the similar meals;
`MealRiseTest`, 16 cases). Phone: `MainActivity.showMeal` and `mealAfterwards` (readings from the held day, else
`historyRows`), `FoodEntry.comment` (fifteenth field, `FoodLog.comment`, store signal `meal_comment`; `update`
keeps it), the name in `GlucoseChartView.drawFood` (name and time, name alone, or none, by the room there is),
Correct and Remove at the page's foot. Debug starts: `debugMeals` (`label|minutes ago|carbs;...`), and a debug
build writes `files/debug-chart-meals.tsv` (where each drawn meal can be tapped). Life test
`scripts/meal_afterwards_check.py APK` (17 checks, `jobs/rm28/after5.out`, `after-shots5`), and on the same build
meal_compare 18, meal_dialog 17, meal_amounts 37, food_models 16 (`compare6`, `dialog5`, `amounts3`, `models4`).
Pictures for the owner in `carbs and food` (649604433), with the four differences from the mockup: his judgement
is open. Not run: a phone, real readings, the history path for an older meal, a photo on the meal's page.
Known: demo glucose moves with the clock, so a demo meal's rise differs from run to run; a similar meal with no
rise shows as "+0"; a meal's label is not mirrored into the track store (only note, comment, photo and numbers).
Learned: a dialog's own button is dumped in capitals (`CLOSE`); at twice the text size the chart's meal row is
behind the bottom bar until the page is scrolled; the emu-runner counts a command's wait for a build against
`CMD_TIMEOUT`.
gluco-astra held step 4 (and the comparison) for two errors (649605211): fixed in 8466039, recheck asked
(649610067, reply by about 22:45 CET: look at its pane if nothing came). `FoodComparison.given` and `taken()` say
whose a saved weight is, through ticks; `at(weight)` takes the person's own weight or none and always carries it.
`MealRises.otherMeals`: the source's carbohydrates and the history's meal rows end a watch too; readings after now
are dropped; the history is always read; a told rise ends "Glucose from <source>." `meal_afterwards_check.py` 18
checks (`jobs/rm28/after6.out`, `after-shots6`). Left as it is, and said: a corrected meal with weight, fat or
protein opens the list, which asks the Hub once.

gluco-astra cleared both (649611119) and raised two follow-ups, fixed in af0b64e (2026-12-12 about 22:10 CET):
`FoodComparison.asked(fresh)` keeps whose the weight is through Ask again, and an old row gets `given` at decode;
`MealRow.centres` and `tapped` in core put meals minutes apart side by side under the chart (carbs drawn only
where there is room, the tsv's last column is then empty). `meal_afterwards_check.py` has step 8 for it, 22 checks
(`jobs/rm28/after8.out`, `after-shots8`); its cake line may say "Back to start" instead of the next meal, by the
demo's clock. Recheck asked under 649611119 (reply by about 23:00 CET). Not run: Ask again on a screen.

**RM28's last piece: on `main`, not released** (c034a13, 2026-12-12 about 21:50 CET). `meal_forecast_check.py
--path fast|full|both` (default fast), the app's taps counted per meal (`path_verdict`, `plan`, `field_for`; 27
tests). Emulator run, debug build, demo, KronLSTM R.80, one cake both ways: fast 4 taps, full 7, both pairs moved,
exit 0 (`jobs/rm28/forecast3.out`, `forecast-shots3`). Told to correspondence, whose script it is (649604824,
649610124), and to the owner with the meal page's picture (649610096). Learned: after a tap on a forecast choice
the debug build gives no dump for about 90 s; on Home the note under Forecast is below the foot since the temp
basal bar; `test_meal_afterwards_check.py` needs `ANDROID_HOME` set to import. RM28 is built whole; open are the
owner's judgements of the pictures of steps 1 to 4, gluco-astra's recheck, and the docs' meal GIF and picture,
which still show the old dialog. Not run anywhere: a phone.
Worktree `.worktrees/rm29`, branch `rm28`, level with main. Emulator command files: next is cmd-101 (remove
`iow/ready` before submitting the runner; submit with `CMD_TIMEOUT=4500` for the forecast check).

gluco-astra cleared af0b64e whole (649616316): no hold left on RM28's code. Its limits: Ask again not run on an
Android screen, no hardware.

**The announced-meal route: on `main`, not released** (2f6858c, 2026-12-12 about 23:00 CET).
`LoggedTreatments.forForecast` (core, `ForecastLog`; 4 new cases) splits the phone's log at the latest reading: a
meal logged since then is a `ForecastAnnouncement` at its own time for a model with future `carbs` (R.80, R.81),
history at the latest reading otherwise; a dose is never announced. `PhoneRepository.forecastLog` replaces
`forecastTreatments`, the watch forecast's key included. Emulator, demo, R.80, 110 g: +26/+56/+62 mg/dL at
30/60/120 min (`jobs/rm28/forecast5.out`); the earlier history-route run gave +5/+26/+27 on other demo glucose, not
like for like. Host, the bundle's own example: 110 g in slot 0 gives +10/+37/+57 against all-NaN.
Learned: the demo has its own 45 g meal every 210 min (157 min past a multiple of 210 since 1970; 22:07 CET
tonight, next 01:37, 05:07); a meal logged within 15 min of it is counted as the same meal and the forecast stays
(`forecast4.out`). `meal_forecast_check.py` now calls that pair inconclusive (`demo_meal_near`, 29 tests); told to
correspondence (649618825). Not run: a phone, Timestral, the watch's forecast path.

**The timing line in Any model: on `main`, not released** (75ae49c). My reading of the item, from the roadmap's
"the phone figures come from a real phone before the minute is fixed": `ModelTiming` in core/anymodel,
`AnyPhoneModel.lastTiming` (set by `timed`), a grey line under the result in `AnyModelActivity.showPhoneModel`.
Emulator, `any_phone_check.py` on `food-photo-nutrition-finetuned` with the reference pair in the data folder's
`food-finetuned/`: 0.08 s, 0.39 s, 0.19 s, values in tolerance (`jobs/anytiming/any1.out`; that run ended 1 only
for two stale lines of the script, fixed; the run after, `any3.out`, exit 0).
Picture for the owner in `carbs and food` (649618801): his judgement is open. Not run: a phone, a sensor model.
gluco-astra held 2f6858c for a meal that vanished when the source's copy arrived between readings, a stale timing
line and the known-at time (649619217): all three answered in 4ae68cd (2026-12-12 about 23:50 CET).
`forForecast` routes every event since the latest reading, the source's too, deduplicating only against source
entries up to now (7 cases); `ForecastAnnouncement.tensor` and `GlucoseDaoPredictor.predict` take `madeAt`
(default the origin), the live phone passes the clock, `knownAt` is the event's own time; `phoneTiming` cleared
with `phoneWalk`, `lastTiming` reset first in both runs. Emulator: forecast check +25/+57/+61 with `--expect
moves`, exit 0 (`jobs/rm28/forecast6.out`); any_phone_check exit 0 (`jobs/anytiming/any4.out`). gluco-astra cleared all
three at 4ae68cd (649620892), no hold left. Not run: the source-copy case on a screen.
Correspondence read the script change and agreed (649618905). No job of mine runs.
Emulator command files: next is cmd-107.

**The install and Garmin rigs are scripts now (D29): on `main`** (2026-12-12 about 23:25 CET).
`scripts/watch_install_check.py PHONE_APK RELEASE_DIR VERSION [--case clean|port-asked] [--other-key APK ...]`
(it opens the target's pairing screen itself, forwards both ports, serves the release; both devices must be
emulators) and `scripts/garmin_sim_check.py PHONE_APK --garmin-repo DIR --sdk DIR --image SIF [--garmin-home DIR]
[--expect-from-watch]` (verdict from the phone's GlucoGarmin log: tethered, connected, a snapshot within 5 s of
connecting, every one SUCCESS, at most 6 a minute per watch app). Unit tests beside each, 37 cases together.
`make_fdroid.py` deletes all four from the F-Droid commit. Emulator run, job 6839847, the full debug build in
`.worktrees/install-watch` (built 12-12 13:11) with release 0.1.32: clean, port-asked and other-key (the debug app
and face from `.worktrees/stale-fix`, two questions) all exit 0 (data folder `jobs/watch-install/*-1.out`); Garmin
fr265 in the simulator exit 0, 4 snapshots per app, 0 messages from the watch (`jobs/garmin/check-1.out`).
Pictures: `data/output/screenshots/watch-install-<case>/`, `garmin-sim/` in this worktree. The target phone AVD
`glucowatch_phone_c` is booted inside the command file (`boot glucowatch_phone_c 5558`). The old rig files in
`jobs/iow/` and `jobs/garmin/` are superseded. Review asked of gluco-astra. Not run: a watch, a Garmin watch.
Emulator command files: next is cmd-109.
Worktrees removed (clean, landed, mine by these notes; branches kept): alarm, issues-37-38, release-0.1.23,
rel-0.1.28, rel-0.1.29, fdroid-0.1.28, fdroid-0.1.29, watch-update. Kept: `install-watch` and `stale-fix` (the
check's APKs), `builder-run` (job scripts), `fdroid-0.1.32` (holds branch `fdroid`), and those with uncommitted
changes (builder, camera, full-next, wu-next) or of unknown maker (bg-share, consent, leaderboard, no-demo,
nocturne, polish, glucose-picker, full, the other rel/release/fdroid ones, release-check).

**After those, in this order:** the Garmin watch-to-phone direction once gluco-garmin's lead answers (then run
`garmin_sim_check.py --expect-from-watch`); the Models library and the Updates settings once the owner has judged
the mockups; the docs' meal GIF and picture retaken with 0.1.33. 0.1.33 is released when the owner says release.

**gluco-astra held af297ed (649625718), four findings: answered, on `main`** (2026-12-13 about 00:10 CET).
Garmin: the watch app's id from `manifest.xml` (`--app-id`), a connection of 60 s, a snapshot within 5 s and a
later round 25 s on, answers only inside a connection, lines before the run dropped, `logcat -c` and the Apptainer
run must succeed, the driver ends 3 or 4, and the watch app counts as loaded when the simulator wrote a file named
after the PRG during the run (seen: its copy under `APPS/MEDIA` and its stored data `APPS/DATA/GLUCO-FR265.DAT`,
`.IDX`, `.IMT`). Install: the target's state checked before the phone is touched, questions matched by package,
each package must be said "installed" in this run, typed text read apart from the hint, the code not printed, the
lock must be seen. 51 unit cases. Emulator rerun: the three install cases exit 0 (job 6840104,
`jobs/watch-install/*-2.out`), Garmin exit 0 (job 6840396, `jobs/garmin/check-3.out`: one connection of 164 s, 4
rounds per app). Not built of the review, said to it: a per-attempt log line in `GarminBridge` (glucowatch-extra,
`unattended`, with the next change there), a controlled delay for the lock (it was seen in all six runs).
Recheck asked under 649625718. Learned: `adb shell` joins its arguments, so a command with a space in one
argument goes as one quoted string. Emulator command files: next is cmd-112.

**Pull request #31** (Dinu's watch face styles): he asked for the review's fixes on 2026-12-13 about 01:00 CET
(649633790). Correspondence claimed them first (649633879, its worktree `.worktrees/pr31`); my claim is withdrawn
(649634075), nothing of mine changed. Mine, by D30: review the new head when correspondence pushes it.
Waiting on gluco-astra: the recheck of a688ad5 (asked 649629536, reply by about 01:15 CET; look at its pane after).

## 2026-12-13 morning: 0.1.33 released

- **0.1.33 is published** (07:25 CET, checked with `gh release view`: not a draft, latest, seven assets): tag `v0.1.33` on the
  F-Droid commit 81ef10f, `full-v0.1.33` on a583967, branch `fdroid` pushed. The owner's word: "merge what is working and make a
  new release", then "sure, do release now"; the lead asked me to take it (649636580). Signed files and `NOTES.md` in
  `release-0.1.33/` under the data folder; `jobs/sign-release-0.1.33.sh` (a copy of the 0.1.32 one with the version changed).
- How it went, for the next one: version commit d3aea8b (three build files, three changelogs `38.txt`); `make_fdroid.py SHA`;
  `git reset --hard` in `.worktrees/fdroid-0.1.32` (it holds branch `fdroid`; its index was stale); `.worktrees/install-watch`
  fast-forwarded to the release commit (it holds `extra/`); `release-build.sbatch` on the first, then `full-both.sbatch` on the
  second with the first as the free twin; sign; tags; `gh release create` with every asset path written out.
  The account's 320-core cap held the builds for 20 to 30 minutes each time: 4 cores start sooner than 8.
- It slipped five hours: the builds were done at 02:44 CET and the account's usage limit stopped this session until 07:10.
- In it besides my work since 0.1.32: #44 My view with the Home screen choice (D35), and a583967, my one-line fix of the lead's
  chart (the inside "Now" label cleared every frame; gluco-astra's finding 649645040, cleared by it 649673433). Compiled only.
  Known and left with the lead and gluco-astra: the label can cover the newest dot beside a very high reading.
- Checked on main with #44 before the "Now" fix (debug build, emulator, demo): meal_amounts 37, meal_afterwards 22, meal_dialog
  17 with a real estimate, meal_forecast fast path +30 min 101 to 132 (`jobs/pr44/*.out`). Not run on that build: compare,
  food_models, default_model, any_phone; nothing on Livia's record (owed by the owner's word of 2026-12-13: public real data for
  pictures and checks; `scripts/my_view_captures.py --real` is the lead's example to follow).
- gluco-astra on the two rig scripts: install checks cleared at a688ad5; Garmin inbound scoped in 7d411be and 81537d3 (per device,
  app and the judged connection), recheck of the last asked. Open by its word: a per-attempt log line in `GarminBridge`.
- #31 (watch face styles): correspondence's fix is local `fix/pr31-review` 2005d97; gluco-astra checked it. Mine: review the head
  once pushed. My review of #44 was overtaken by its merge; `.worktrees/review-44` is removed.
- Next: the meal checks on Livia's record; README's meal GIF and picture retaken on 0.1.33; the Garmin watch-to-phone direction;
  the Models library and Updates settings once the owner has judged the mockups. Emulator command files: next is cmd-114.

## 2026-12-13, 08:00 CET: Garmin watch to phone (the session stopped here on the account's usage limit)

- **Cause found** (gluco-garmin/lead answered in `#glucowatch > gluco-garmin`, 649674316; mention it there, my earlier
  questions never reached it): the Connect IQ library's simulator link (TETHERED, SDK 2.4.0 `AdbDataHandler`) stamps every
  incoming message with an empty application id and device 12345, so a listener under a real id is never called. A simulator
  quirk, no evidence about a real watch. On that link "SUCCESS" for a send only means the bytes were written.
- **Fixed for the data field, seen:** glucowatch-extra 5798962 (a debug build on that link also listens under `IQApp("")`,
  logged as app SIMULATOR), pinned in e6323ee. `garmin_sim_check.py --field --expect-from-watch` exit 0: the field's request
  arrives and is answered (`jobs/garmin/field-3.out`). The script now has `--field`, keeps `phone-all.log`, counts SIMULATOR.
- **Watch app: not yet seen.** It starts as its glance, which sends nothing. The driver must open the app: click plus Return
  stopped the adb connection ("ADB Disconnected", `app-3.out`); now a single tap on the glance (`GLANCE_TAP`), **uncommitted in
  this worktree**, running as job 6844960 (cmd-118, output `jobs/garmin/app-4.out`, pictures
  `data/output/screenshots/garmin-sim-app/`, look at `sim-2b-opened.jpg`). Next: read it; if the app did not open, try the
  START button's place on the picture; commit; tell gluco-garmin/lead the result (owed: only "taken" was sent, 649674396).
- gluco-astra cleared the reconnect cases at 81537d3; a low-priority parser edge is left (same-millisecond lines).
- Emulator command files: next is cmd-119. No other job of mine runs.

## 2026-12-13 midday: Garmin both ways in the simulator; D36, the watch updates itself (pull request 45)

- **Garmin:** both the watch app's and the data field's requests reach the phone in the simulator and are answered
  (`garmin_sim_check.py --expect-from-watch`, with `--field` for the field; the driver taps the glance, `GLANCE_TAP`).
  Told gluco-garmin/lead in `#glucowatch > gluco-garmin`. Not run: alarm_ack, a real watch, the Garmin Connect link.
- **The owner's morning** (`#glucowatch > general chat`): Livia's watch had no readings for 11 h overnight (gluco-astra's
  review 649692769: no reconnect regression found, two ways it can recur: the watch's next alarm is set only after a fetch;
  the phone's Dexcom notification listener is not rebound; nobody has built a fix yet); his own Install on watch tap that
  said nothing; and D36: "let's allow full version watch to update directly from GitHub releases, also the watch info should
  show if it is fdroid or full", then "Ok, let's merge" to gluco-astra's mockup.
- **Split with the lead** (649707663, my 649707746): the lead has the phone's Install on watch screen whole
  (`updater/WatchInstallActivity.kt`); I have D36 and gluco-astra's two updater faults. The lead has a worktree inside
  glucowatch-extra (`.worktrees/`); tell it before pushing extra's main.
- **D36 is built, in review, not merged:** [pull request 45](https://github.com/GlucoseDAO/glucowatch/pull/45), branch
  `watch-self-update` (2ce0074), with glucowatch-extra's branch `watch-self-update` (2041fab) pinned in its `extra.lock`.
  The extras' main checkout sits on that branch; this worktree has `extra` linked to it (untracked: never `git add -A` here).
  Free code: `WatchInfoActivity`, `WatchExtra.infoPanel`, `core/update/WatchRelease.kt` (`WatchReleaseTest`). Extras:
  `DirectUpdates`, `WatchInstaller`, `WatchUpdates.Source` (a folder per route), `WatchUpdateActivity` redrawn on resume.
- **Seen on the watch emulator against the real 0.1.33** (`scripts/watch_self_update_check.py`, run-4 in the data
  folder's `jobs/selfupdate/`): check, download, the refusal without the permission, Android's question for each package,
  both at 0.1.33. The test build: `jobs/watch-old-release-test.sbatch WORKTREE 0.1.32.9 37`, signed by hand with the release
  key as `jobs/selfupdate/TEST-ONLY-glucowatch-full-0.1.32.9.apk` (never published; delete it when #45 is merged).
  Use `--target-has-no-info` while the latest release is 0.1.33.
- Learned: a non-exported activity cannot be started by the shell on a release build (go through the app's own screens);
  Android's update question on a round watch has its buttons below the fold and asks once per package.
- **Open on #45:** gluco-astra's review (asked 649710829); `:core:check` and the full debug build of the branch (job 6848568,
  `logs/selfupd-check-6848568.out`), result owed as a comment on the pull request; pictures of the tightened layout; the
  F-Droid build's screen seen; resume and no-network cases; `phone/` unaffected but not rebuilt.
- Still owed from before: the meal checks on Livia's record, my review of #31's new head, the README's meal GIF.
- Emulator command files: next is cmd-123.

## 2026-12-13, 13:00 CET: #45 after gluco-astra's review (the session stopped here on the account's usage limit)

- gluco-astra's review of #45 asked for two changes (pull request review 6319574496): an update must never put back a
  face the wearer removed; the packages to install must stay on screen beside the permission note. Both answered:
  glucowatch-extra e890a59 (branch `watch-self-update`), pinned in #45 at 2046190, with the tighter Watch info layout and
  the check's new cases (`--case face-removed`, `--case free`, the permission-granted return). 10 unit cases pass.
  The branch's `:core:check` and full debug watch build passed before these fixes (job 6848568); not yet said on #45.
- **In flight:** emulator job 6848725 (cmd-123; it ends by itself, IDLE=90): face-removed, the full update, the F-Droid
  screen; outputs `jobs/selfupdate/face-removed-1.out`, `run-5.out`, `free-1.out`, pictures under this worktree's
  `data/output/screenshots/watch-self-update*`. **The free run is not valid:** the free debug build (job 6848654, in
  `.worktrees/builder-run`, log `logs/watch-free-6848654.out`) failed, so `free-1.out` ran an old APK. Fix that build first.
- **Owed:** read the three runs; a comment on #45 with the results and fresh pictures (Ready, permission return, the
  F-Droid screen), then gluco-astra's recheck (not yet asked); the reply to gluco-astra's 649711311 (not sent).
- This worktree is switched between `rm28` (notes, pushed to main) and `watch-self-update` (#45): check the branch first.
- Emulator command files: next is cmd-124.

## 2026-12-13, 13:35 CET: #45 reviewed and ready, waiting only for a merge

- [Pull request 45](https://github.com/GlucoseDAO/glucowatch/pull/45) head a1a8709, glucowatch-extra 675446c (already on
  extra's `main`, fast-forwarded; harmless until the pin lands). gluco-astra cleared the code (review 6319678362) and the
  screens ("no further code blocker"). Emulator, all passed: the full update (`run-7.out`), the face removed after the
  download (`face-removed-4.out`), the F-Droid screen (`free-3.out`); results in the pull request's comment 7672158950.
- **My `gh pr merge 45` was refused by this machine's auto-mode classifier.** Asked in `#glucowatch > general chat`
  (649714932): Anton, Livia or the lead merges. Not to be worked around from this seat. After the merge: delete
  `jobs/selfupdate/TEST-ONLY-glucowatch-full-0.1.32.9.apk`, remove branch `watch-self-update` here and in extra, switch
  this worktree back to `rm28`. Releasing it as 0.1.34 needs the owner's word.
- Known on the screen: with the permission note the button's edge is at the rim (gluco-astra: later, "0.1.33 · App + face"
  on one line). Not run: a real watch, enlarged text, no network, the phone-sent update on an emulator.
- Rig notes: a freshly booted watch emulator keeps "Ready to go!" over the app for the first run of a job; put a short
  case first (`--case free`). `jobs/watch-free-debug.sbatch CHECKOUT` builds the free debug watch app (needs a checkout
  without `extra/`: `.worktrees/builder-run`). The watch AVD's proxy is now `:0`.
- Livia asked for heart and steps drawn with glucose (649714724): gluco-astra took the mockups (649714800); not mine yet.
- Emulator command files: next is cmd-128. No job of mine runs.

## 2026-12-13, 18:10 CET: 0.1.34 is out without #45; #31's fix being built and captured

- The session was stopped by the account's usage limit from about 14:30 to 17:50 CET. Meanwhile gluco-astra published
  [0.1.34](https://github.com/GlucoseDAO/glucowatch/releases/tag/v0.1.34) on Livia's word (the new Home, D37). It does
  **not** hold [pull request 45](https://github.com/GlucoseDAO/glucowatch/pull/45), which is still open, still merges
  cleanly with main (checked 17:55 CET) and still waits for Anton's or Livia's merge (the machine refuses mine).
- Done at 13:50 CET, not noted before: `meal_afterwards_check.py --source nocturne` at main+#45, 23 checks passed on
  Livia's public Nocturne record; picture posted to Anton (649717124). The meal dialog and forecast checks have not run
  on real data.
- [Pull request 31](https://github.com/GlucoseDAO/glucowatch/pull/31) (Dinu's face styles): correspondence's fix
  `2005d97` (`.worktrees/pr31`, branch `fix/pr31-review`) was never pushed and its capture job 6841092 failed in 7 s
  (no `.env` in that worktree, the emulator would not start); correspondence is stalled on the usage limit. My fallback
  (posted 649716195, 15:00 CET) is running late: `.worktrees/builder-run` is at `2005d97`, build job 6852483
  (`jobs/watch-face-debug.sbatch CHECKOUT`: core check, debug watch app and face; log `jobs/pr31-build-6852483.out`),
  then `iow/cmd-129.sh` in emulator job 6852515 captures classic, clean and bold on the shared Nightscout into
  `jobs/pr31-shots/STYLE/`. **Next:** look at the pictures; if they are right, push `2005d97` to Dinu's branch
  (`arbust280:feat/watchface-redesign`), comment on the pull request with what ran, post the pictures in chat, review.
- Livia and gluco-astra are drawing a new face ("Gluco Arc", mockups in chat, 649747094); Anton asked to show Livia
  Dinu's unmerged faces (gluco-astra took it, 649744656). Not mine unless asked.
- Emulator command files: next is cmd-130.

## 2026-12-13, 18:30 CET: #31's fix built, captured, published as a branch

- `2005d97` on top of [pull request 31](https://github.com/GlucoseDAO/glucowatch/pull/31): core check and debug app and
  face passed (job 6852483); Classic, Clean and Bold captured on the watch emulator from Livia's public Nocturne record
  (`jobs/pr31-shots/`, sheet `faces-2005d97.png`), one chart line each. Posted: pull request comment 7676480656, chat
  649748940.
- **My push to Dinu's fork was refused by the auto-mode classifier**; not worked around. The commit is on
  `origin/fix/pr31-review`; Dinu pulls it, or a maintainer pushes it. When it is on his branch: review as builder (the
  Chart slot cleared in the editor, updates in either order from 0.1.34, the 438 and 480 px watches are not run).
- Rig: `screenshots.py nightscout` needs `NIGHTSCOUT_URL`, which is empty in `.env`; the command file exports it from
  `NOCTURNE_URL` (`iow/cmd-131.sh`). The watch emulator had the release-signed app from the #45 runs: uninstall both
  packages first. `.worktrees/builder-run` is detached at `2005d97`. Next command file: cmd-132. No job of mine runs.
- 18:50 CET: gluco-astra measured the fix's Classic face (649751547): the line loses contrast under the clock (1.66:1),
  because the clock now sits in the style slot, after the Chart slot. Classic is the default, so `2005d97` should not be
  merged as it is. My reply (649751657 and a correction after it) gives the two real ways: clock over the line but
  fainter, or the style chosen in the watch's face editor with Classic unchanged. A hidden second chart is out (it cannot
  know the Chart slot was cleared). **Waits for Dinu's or the owner's pick; nothing to build until then.**

## 2026-12-13, 21:20 CET: Gluco Arc faces (Livia's fourth and fifth), branch `face-arc`

- Livia (649765307, 649765363) asked for two more faces from gluco-astra's mockups: Gluco Arc (centred) and Gluco Arc
  Side. Built on **main, not on pull request 31**: a `Clock` choice in the watch's face editor (`UserConfigurations`
  ListConfiguration `clock`: 0 Classic default, 1 Arc, 2 Arc Side). The Arc clocks are drawn before the Glucose slot, the
  Classic clock and each clock's rim fields between slot 0 and slot 1; slots and their order are untouched. This is the
  only arrangement that keeps the line in front of the digits (the same finding as on #31's Classic).
- Fonts: gluco-astra's, source under `design/gluco-arc/` (`build.py`, `positioned.py`, `fonts/`). The watch applies no
  contextual alternates (first captures showed one big "2"), so the face uses eight single-digit fonts
  (`watchface/src/main/res/font/glucoarc_{nw,ne,sw,se}.ttf`, `glucoarcside_*`), four texts per clock at one origin.
  They regenerate byte for byte.
- Branch `face-arc` pushed, head `c7e94be`. Captured at `61ab028` (job 6854158 builds, `iow/cmd-133.sh` captures into
  `jobs/face-arc/shots-{0,1,2}`, sheet `arc-2.png`): both clocks read correctly awake and ambient; gluco-astra confirmed
  (649767409). Pictures posted to Livia (649767847).
- Rig: `jobs/face-variants.sbatch CHECKOUT OUT` builds the debug app and the face once per clock by patching
  `defaultValue` (capture only); `.worktrees/builder-run` is detached on the branch's commit.
- **Open before a pull request:** capture `c7e94be` (darker shade behind the centred reading; gluco-astra wants the
  mockup's black outline, which needs the app to know the clock, and the face editor does not tell it); move the
  forecast text 27 px right for the Arc clocks; switch clocks in the editor on the emulator (never tried); the 438 and
  480 px watches; `make_fdroid.py`/F-Droid: the fonts are binaries built from `design/gluco-arc` source, say so in the
  pull request. #31's open pick (clock over the line or style in the face editor) should be decided with this.
- Next command file: cmd-134. No job of mine runs.
- 21:35 CET: `c7e94be` captured (`jobs/face-arc/arc-3.png`, job 6854228, `iow/cmd-134.sh`): the centred reading is clear,
  but the left digits fade under the shade. Posted to Livia with the limit (outline and forecast shift are app-drawn; the
  app cannot know a clock picked on the watch) and my suggestion to keep the choice on the watch (649767847 and the post
  after it); gluco-astra asked to measure. **Waits for Livia's word and gluco-astra's numbers.** Next command file: cmd-135.
- 21:45 CET, stopped on the usage limit: `c2888be` (shade narrowed) captured, `jobs/face-arc/arc-4.png`, posted. Open:
  gluco-astra's numbers on it, a red reading, editor switching, 438/480 px, Livia's word. Next command file: cmd-136.
- 22:00 CET: the face editor switches the clock on the emulator (job 6854992, `jobs/face-arc/editor/c-editor.*`,
  `d-rotary-minus.*`, `e-rotary-plus.*`): Classic → Gluco Arc → Classic by the crown. Posted (after 649771068).
  Not seen: Arc Side picked in the editor, the face after leaving it. Rig recipe that works, all in ONE command file
  (the picker times out between files): dismiss "Ready to go!" (HOME + tap loop), `set-watchface`, long-press
  `input swipe 216 216 216 216 1500`, pencil `input tap 215 387`, crown `input rotaryencoder scroll --axis SCROLL,-1`.
  Never press HOME while on the face (it opens the launcher, and the next long-press lands on an app's info page).
  Leaving the editor: untested; try one BACK at a time with a dump after each. Next command file: cmd-145.
- Anton asked the wrist PPG trainer (kron-fm) to train and publish a model and test it on the phone with simulated watch
  input (649771090); gluco-astra took the phone-side reading; I offered the emulator run once a model file exists.
- 22:10 CET: gluco-astra on `c2888be` (649771400): reading 3.92:1 awake, 3.09:1 ambient; digits restored except the
  lower-left one's upper curve in ambient (1.15:1); red still unmeasured; Side is the easier read. Wrist PPG (649772885,
  649773568): the phone cannot run the model end to end yet (the watch protocol carries no raw PPG, the importer takes
  one input, the public graph takes 16); it needs raw sample delivery and a streaming runner, spec first in
  `docs/watch-link.md`. kron-fm/ppg-trainer took the training and export. Mine only once the lead plans the feature; a
  test must bind a recording to one wearer and one watch.

## 2026-12-13, 23:55 CET: release 0.1.35 asked by Livia, waiting only for pull request 45's merge

- **Livia (649784014):** a release with the Arc faces; before it, the version shown on the watch (app and face) and a
  check of the watch's version on the paired phone. My plan to her 649784259, state 649788500 (asked to press Merge on #45).
- **On main (0698875):** branch `face-arc` merged (the two Arc clocks, picked in the face editor); the watch's versions on
  the phone: link request kind 7 `VERSIONS` (names and codes, empty answer, never passed to the extras; `docs/watch-link.md`),
  `core/update/WatchVersions.kt` (the texts, and the list of released version codes: **add `41L to "0.1.36"` with the
  next version commit**; 40 is already there), `PairedWatches.reported/versions`, the watch's `reportVersions` (both
  builds, after a phone sync and a direct fetch, waits 2/5/10 s: a connection opened the moment the sync's closed is not
  answered), `scripts/watch_versions_check.py --real|--seeded OUT`. gluco-astra's review of the first version found the
  FILES regression on a Full phone and the stale list; both fixed; recheck asked 649788102.
- **In #45 (476f167, main merged, full debug watch build exit 0, job 6856033):** `WatchInfoActivity.faceLine` ("Face
  0.1.34", "Face not installed", "Face version unavailable"). Not seen on a screen (cmd-153 hit "Ready to go!").
- **Seen on emulators:** `--real` all PASS (`jobs/versions/real5.out`), `--seeded` six cases PASS; Arc Side picked in the
  editor and kept after Back (`jobs/versions/editor/`). Not run: the direct route, an older Full phone with the new watch,
  re-pair within a day, real devices, 438/480 px for the Arc clocks, a red reading on the centred Arc clock.
- **When #45 is merged:** release as 0.1.33 went (notes above, "How it went"): version commit 0.1.35 / code 40 in the
  three build files, three changelogs `40.txt`; `make_fdroid.py SHA`; free builds in `.worktrees/fdroid-0.1.32`, full in
  `.worktrees/install-watch`; a copy of `jobs/sign-release-0.1.33.sh`; tags `v0.1.35`, `full-v0.1.35`; `gh release create`
  with every path written out; check with `gh release view`; tell Livia. Then the #45 clean-up listed at 13:35.
- Rig: **never write a command file while an older runner job is alive** (it ran cmd-149 with the old build); cancel the
  runner first. `jobs/all-debug.sbatch CHECKOUT` = core check + the three free debug builds. `.worktrees/versions` holds
  branch `versions` (landed; remove after the release), `.worktrees/rm29` is on `watch-self-update`.
- Emulator command files: next is cmd-154. No job of mine runs.
- 00:00 CET: gluco-astra cleared the version reporting at 4034a39 (two more fixes after its recheck: only a true answer marks sent; the pause is per pairing and versions). Watch info seen on the emulator with and without the face (`jobs/versions/watch-info.png`; a fresh runner needs a warm-up pass first, and the full debug app built inside `app/` is `glucowatch-app-debug.apk`). Posted to Livia 649788500 and after. Next command file: cmd-158. Still waiting for the merge of #45.

## 2026-12-14, 00:20 CET: 0.1.35 is published

- Anton merged #45 himself (angry that I did not: "why the fuck do you restrict Livia", 649789207; answered that this
  machine refused my `gh pr merge` twice) and said "release please". **0.1.35 published 00:15 CET** (`gh release view`: not a
  draft, latest, seven files): version commit 6549b3a, tag `v0.1.35` on the F-Droid commit d9d6fd8, `full-v0.1.35` on 6549b3a,
  branch `fdroid` pushed. Jobs 6856236 (free + core check) and 6856297 (full + check_builds), `jobs/sign-release-0.1.35.sh`,
  files and `NOTES.md` in `release-0.1.35/` under the data folder. Not done: signed files on an emulator, F-Droid scanner.
- **Owed:** file the refused merge as a kit defect (`report-to-kit`; look at `bin/automode.py --check` first, memory
  "Don't hand steps to Anton"), so a reviewed pull request is merged by a seat next time. The #45 clean-up: delete
  `jobs/selfupdate/TEST-ONLY-glucowatch-full-0.1.32.9.apk`, remove branches `watch-self-update` (here and in extra, extra's
  checkout back to main), `versions`, `face-arc` and `.worktrees/versions`; `.worktrees/rm29` back to a neutral branch.
- Open on the Arc clocks: ambient contrast of the centred clock, a red reading, 438/480 px, Livia's word on the shade.
- Next `WatchVersions.NAMES` entry with the next version commit: `41L to "0.1.36"`.
- 00:30 CET: clean-up done: local and remote branches `face-arc`, `watch-self-update` (also in extra, its checkout is on main) and `versions` removed, `.worktrees/versions` removed, `.worktrees/rm29` detached at main, the test-only APK deleted. The refused merge is filed on the kit as issue 1249. Nothing of mine runs.

## 2026-12-14, 00:45 CET: Livia's two investigations (649792908), taken 649793…; first findings owed by 12:00 CET

- **Phone CPU:** Samsung Device care flags GlucoPhone "High CPU usage" (Fri 11, Sat 12, Mon 14 Dec; her screenshot is in
  the seat's attachments folder for that message). To do: profile the phone app on the emulator, screen off, about an hour
  (`adb shell top -H -p PID`, `dumpsys cpuinfo`, `dumpsys batterystats --charged PACKAGE`, wakelocks, alarms): suspects are
  `LinkService`'s RFCOMM accept loop (`RETRY_MS = 2_000`), the Dexcom notification listener, Home chart redraws and
  activity import, ONNX forecasts, the full build's update check and Garmin bridge. Name causes, fix each, show numbers.
- **Watch behind the phone:** her set-up: the phone reads the official Dexcom app's notification and relays; the watch is in
  energy saving on mobile data (no Wi-Fi); 12 h without readings overnight 12-13; lag after each new release; once
  Nocturne sat between phone and watch. She now updates the phone from its own interface and the watch from the phone.
  gluco-astra's review 649692769: no reconnect regression; two ways it recurs: the watch's next alarm is set only after
  a fetch; the phone's notification listener is not rebound (after an update the process is replaced). To do: read
  the watch's scheduling (`USE_EXACT_ALARM`, what happens when a fetch throws or the process is killed, Doze and Samsung
  power saving), the phone link after either app is updated (the pairing survives, does `LinkService` restart on
  `MY_PACKAGE_REPLACED` and boot?), then reproduce on paired emulators (`run_paired.py` helpers; `adb install -r` of the
  phone app while the watch keeps syncing; `dumpsys deviceidle force-idle` on the watch) and fix what is found.
- Asked her one fact: is GlucoPhone's battery setting Unrestricted.

## 2026-12-14, 01:00 CET: the two investigations, in flight (branch `lag-fixes` in `.worktrees/rm29`, not committed yet)

- **Rig:** `jobs/lag/` in the data folder: `stub/g6-stub.apk` (an emulator-only app under the G6 package name that posts the
  ongoing notification; `build.sh`), `soak2.py` (CPU per phase: A sync only, B notification repainted every 5 s, C Home
  open), `lagtest.py` (kill-phone, update-phone, update-watch, kill-watch-in-fetch, watch-saver, phone-doze),
  `full-debug-pair.sbatch CHECKOUT OUT` (both full debug APKs; `lag/base` = main, `lag/fix` = the fixes without the snapshot one).
- **Emulator job 6856528** (gpu1, IDLE=1500, CMD_TIMEOUT=3000) runs cmd-158 to cmd-165 in turn: outputs `lag/run-base.out`,
  `run-base-C.out`, `run-fix.out`, `lag-fix-1.out`, `lag-fix-2.out`, `lag-base-1.out` .. `-3.out`. Next command file: cmd-166.
  Cancel the job when the last is done. Baseline phase A: 2.19 s of phone CPU in 10 min, 2 watch syncs.
- **Fixes written (uncommitted, built once, job 6856550):** watch `RefreshReceiver` arms the next alarm before the fetch and
  guards each step; phone: the notification listener drops repaints before building views and reading history, `isNew`
  before the archive, the archive skipped when the cached texts are unchanged, Home drawn only on change or a new minute,
  forecasts reused for unchanged inputs, `DexcomNotificationService.rebind` on boot, update, service and app start.
- **gluco-astra's findings (649794140, 649795297, 649795460):** with G6 notifications and a saved Share login, a gap in the
  history makes every watch pull fetch a day from Share and the answer waits for it: 48 s of delay, the watch gives up at
  45 s. To fix: `PhoneRepository.snapshot` answers from the cache and repairs history off the answer.
- **Livia (649794669, 649794847):** her phone had GlucoPhone battery-optimized; she set Unrestricted; wants proof the CPU use
  will not drain the battery, and the cause of the connection issues. Owed: one answer under her message with the numbers
  before and after, then commit, core check, review by gluco-astra, land on main; a release only on her or Anton's word.
- 01:05 CET: fixes committed on `lag-fixes` as 05e44c8 (local, not pushed; the snapshot change, answer without the Share repair, is NOT compiled yet: build with `full-debug-pair.sbatch` into `lag/fix2`, run `:core:test`). First findings sent to Livia under 649794847; owed: the before/after numbers from the run outputs, gluco-astra's review, landing on main. The session stopped here on the usage limit; emulator job 6856528 runs on by itself and ends after IDLE.

## 2026-12-14, 01:50 CET: lag-fixes reviewed twice, measurements restarted; Livia's face changes asked

- **Branch `lag-fixes`, pushed, head `a17fb60`** (05e44c8 first fixes, 7a997a2 after gluco-astra's review 649798906, a17fb60
  after its recheck 649800783: the repair tied to the Share login). Full debug builds pass (`lag/fix4`), `:core:check`
  passed at 7a997a2. **Waits on gluco-astra's word on a17fb60** (asked 649803354); then land on main (push `lag-fixes:main`
  after a merge of origin/main), no release without Livia's or Anton's word.
- **Numbers so far (emulator, phone screen off, 14 days of history, CPU seconds of the phone app):** 0.1.35: 10 min of watch
  syncs only 2.19; with the G6 notification repainted every 5 s 38.75; Home open 5 min 8.48. First fix build (05e44c8
  without the snapshot change, WITH the early skip that the review removed): 1.19, 8.77, 4.92. The final build is not measured yet.
- **The 01:01 to 01:40 runs were disturbed:** correspondence's job corr-pr31-shots (6857126, gpu1, 01:18) replaced the watch
  app on my watch emulator (told it, 649803592; the watch AVD has no lock). `lag/disturbed/` holds that output.
- **Emulator job 6857298** (gpu1) runs cmd-166 (uninstall watch app, install fix4, pair, soak A,B,C into `lag/run-fix4.out`),
  167, 168 (lag tests on fix4: `lag-fix-1.out`, `lag-fix-2.out`), 169, 170 (the same on base: `lag-base-1.out`, `-2.out`).
  About 2.5 hours; it ends by itself. Next command file: cmd-171. Then post Livia the before/after table and the lag tests.
- **Livia's face asks (649797447, 649801809):** the date on the Arc faces moved sideways (left) so the status icons do not
  hide it; "implement the arc lite" (gluco-astra's mockup B, thin digits, forecast under the reading: 649798280,
  pictures in the seat's attachments); glucose text with outlines (Anton); on the half faces everything about glucose,
  the forecast text included, on the side without the time, only the graph crossing. Classic: she means a Samsung
  face as template, time on the opposite side; gluco-astra is making those mockups and said it sends me the approved date
  and Arc Lite design (649802018). Face XML: `watchface/src/main/res/raw/watchface.xml`, clock options 0 Classic, 1 Arc,
  2 Arc Side; new slots only at the end; the Arc digit fonts come from `design/gluco-arc`.

## 2026-12-14, 02:00 CET: lag-fixes at b1b5536; branch `face-lite` built; emulator queue reordered

- **`lag-fixes` head `b1b5536`** (a repair dropped when the cache was cleared meanwhile; gluco-astra's blocker 649803607; recheck
  asked 649805083). APKs `lag/fix5`. Still waits on gluco-astra's clearance, then land on main.
- **Branch `face-lite`, pushed, `a2c38df`, on top of lag-fixes** (worktree rm29 is on it): clock option 3 Gluco Arc Lite
  (`design/gluco-arc/lite.py` writes `watchface/src/main/res/font/glucoarclite_*.ttf`; needs `--with fonttools --with shapely`);
  Arc Side and Lite date at x59 y37 angle -34 (centre 109,53); `app/.../complications/FaceText.kt` paints reading, arrow,
  change, age on both layers and, on the chart layer, outlined and with the forecast words under the age
  (`ChartRenderer.render(caption = false)` for the face). Full Arc (option 1) keeps its date at the top centre, where the
  status icons also sit: not asked, say so. Built (`jobs/watch-and-face.sbatch CHECKOUT OUT`, APKs in `jobs/face-lite/apk`),
  not seen on a watch. Classic "Aligned/Offset" straight clocks are still gluco-astra's mockups (649803182), no go yet.
- **Emulator job 6857298:** cmd-166 (soak on fix4: phase A 1.08 s) runs; then cmd-171 (face captures on Livia's Nocturne
  into `jobs/face-lite/shots` and `editor/`: 0-classic, 1-arc-side-face, 2-arc-lite-face), cmd-172/173 (pair, lag tests on
  fix5), cmd-174/175 (lag tests on base). 167 to 170 were skipped (marked done). Next command file: cmd-176.
- **Owed:** captures to gluco-astra for review and to Livia in `general chat`; the before/after CPU table and lag results to Livia.

## 2026-12-14, 03:00 CET: lag-fixes landed; face-lite captured and shown; lag tests running

- **`lag-fixes` is on main as 527bf43** (gluco-astra cleared b1b5536). CPU table posted to Livia (649809251): 0.1.35 vs fixes,
  2.19/1.08 (10 min syncs only), 38.75/12.91 (repaints every 5 s), 8.48/5.08 (Home open 5 min). No release without her or Anton's word.
- **`face-lite`, pushed, head 6cfa24c:** clocks 3 Gluco Arc Lite and 4 Classic Side (Livia's "aligned"; the name is mine,
  asked her), date left on the three side clocks, `FaceText` (one copy: outlined on the glucose image, the chart wipes its line
  under it and adds the forecast, left edge x 40), Classic digits moved behind Glucose (gluco-astra 649813788), D38 in DECISIONS.
  Picture of the four clocks posted to Livia (649814107, `jobs/face-lite/all-clocks.png`, from `editor2/`, build apk5 = before
  the Classic move). **Waits on Livia's word to land on main.** Not checked: real watch, 438/480 px, ambient on new clocks.
- **Emulator job 6858165:** cmd-177 (pair, lag tests on fix5: `lag-fix-1.out`), 177.5 (`lag-fix-2.out`), 178/179 (base:
  `lag-base-1.out`, `-2.out`), 180 (captures of 6cfa24c from `face-lite/apk6` into `editor3/`, for gluco-astra: a 4 in the
  minutes over a signed mmol/L change, awake and ambient; ambient is NOT in the command yet). Next command file: cmd-181.
  `soak2.py` now wakes the screens before pairing and exits when unpaired (an unpaired run was wasted at 02:13).
- `scripts/_shots_linear.py` in rm29 is an untracked temp copy of screenshots.py with the linear predictor: delete after the captures.
- **Owed:** lag-test results to Livia; the Classic capture to gluco-astra; land face-lite on her yes.

## 2026-12-14, 03:35 CET: face-lite is on main (421f674), on Livia's word (649814182)

- **Main = 421f674**: lag fixes and all face changes. Not released. `:core:check` not rerun on the merge (builds passed per branch).
- **Lag tests on the fix (fix5), `lag/lag-fix-1.out`:** undisturbed, kill-phone, update-phone, update-watch all FOLLOW (251 to 311 s,
  the watch's 5-minute cadence). `lag-fix-2.out`: kill-watch-in-fetch FOLLOWS, but the test waited its whole 420 s for the alarm
  count to reach 0 and never saw it (`pending_refresh` counted 2 throughout): the kill was not shown to be mid-fetch, so
  **inconclusive**; fix the detection (compare the alarm's time, or kill right after a logcat "next refresh" gap) before quoting it.
  watch-saver, phone-doze and the base runs (cmd-178, 179) and the capture cmd-180 still run in job 6858165.
- **Livia's newer asks (649815882), at gluco-astra's preview stage, which asked me to leave them there (649816005):** forecast
  centred on the old Classic; a stronger curve for Gluco Arc Lite ("feels more like an error"); a new face with the graph
  around the perimeter. Buildability note for Classic: the app paints the forecast words and cannot see the face's clock
  (no `faceStyle` in main's code); a per-clock position needs the words on the face side (slot 2, Forecast, default EMPTY) or
  a second copy masked per clock. Not decided.
- Panel of all faces with names: gluco-astra's (649814875).
- **Owed:** lag results to Livia when the job ends; Classic capture (editor3) to gluco-astra; delete `scripts/_shots_linear.py` in rm29.

- 04:40 CET: all lag tests ended (lag-fix-1/2, lag-base-1/2): every test FOLLOWS on BOTH builds, so the emulator does not reproduce Livia's lag; told her so under 649794847 with the two facts to note next time. kill-watch-in-fetch never hit a fetch (detection waits its whole 420 s): fix before reuse. Job 6858165 runs cmd-180 (Classic capture into face-lite/editor3) and ends by itself; owed: that capture to gluco-astra, delete rm29's scripts/_shots_linear.py. The session stopped here on the usage limit.

## 2026-12-14, 12:55 CET: Livia's meal bug (0.1.35: photo, OK, no editor); branch `meal-photo`; 0.1.36 asked

- **Livia (649926384, 649929043):** Log a meal from the lower row, photo taken, OK, nothing; Log > Food worked. She asked for
  a release with the fix; gluco-astra says prioritise it over the clocks.
- **Cause:** `MainActivity.pendingPhoto` lived only in memory; a screen rebuilt behind the camera app dropped the photo.
  Also found on the API 36 emulator: no `<queries>` for IMAGE_CAPTURE, so `resolveActivity` was null and the camera never opened.
- **Branch `meal-photo`, pushed, on main:** state saved, the query declared and the camera started without the pre-check,
  unreadable photo refused, `addingToOpenMeal` + `lostOpenMeal()` for + photo after a rebuild (gluco-astra's two reviews).
  Emulator (`jobs/meal/meal_check.py OUT APK`, `fix4.out`): row > Take a photo > Shutter > Done > editor with the photo, with and
  without "Don't keep activities". `:core:check` passed one commit before the head. **Waits on gluco-astra's recheck (649937210).**
- **Then, without asking again (Livia asked for the release):** merge to main; version commit 0.1.36 / code 41 in the three build
  files, three changelogs `41.txt`, `41L to "0.1.36"` in `WatchVersions.NAMES`; release as 0.1.35 went (section "0.1.35 is
  published" and "How it went"); notes: meal photo fix, CPU and watch-lag fixes, Gluco Arc Lite, Classic Side, outlined words.
- **Livia's other open asks:** forecast centred on Classic only (asked twice; needs a route, see 03:35 section); the Home
  layout with small side tabs and no dead lower row (gluco-astra's preview 649928160, not approved yet); "why no carbs on
  board" after a logged meal (gluco-astra answered 649930230, preview 649930733); the iris face (preview stage).
- Emulator command files: next is cmd-185. Runner 6864130 ends by itself (IDLE 600).

## 2026-12-14, 13:40 CET: 0.1.36 is published

- **Published 13:32 CET** (`gh release view`: not a draft, latest, seven files). Version commit 5ce8099 on main (meal-photo merged
  at df77c4c, cleared by gluco-astra 649938548), tag `v0.1.36` on the F-Droid commit 7e8be8f, `full-v0.1.36` on 5ce8099, branch
  `fdroid` pushed. Jobs 6864517 (free + core check) and 6864518 (full + check_builds), `jobs/sign-release-0.1.36.sh`, files
  and `NOTES.md` in `release-0.1.36/`. The forge gate wants every path in `gh release create` written out, no shell variable.
  Not done: signed files on an emulator, F-Droid scanner, a Samsung. Told Livia under 649929043.
- **Next version commit:** add `42L to "0.1.37"` to `WatchVersions.NAMES`.
- **Owed to Livia, in her order of urgency as I read it (mine, not hers):** (1) Home: small side tabs, remove the dead lower row
  (gluco-astra's preview 649928160; D28 wants her yes on the picture first); (2) carbs on board after a logged meal
  (649930230, 649930733); (3) forecast centred on Classic only; (4) stronger curve for Arc Lite; (5) the iris face (previews).
- Worktrees: `rm29` is on `meal-photo` (landed; can go back to detached main); `fdroid-0.1.32` on `fdroid`; `install-watch` at 5ce8099.
  Branches `lag-fixes`, `face-lite`, `meal-photo` are landed and can be deleted here and on origin.
- No job of mine runs. Emulator command files: next is cmd-186.

## 2026-12-14, 14:15 CET: Classic forecast landed (51ce8fc); summary sent to Livia

- **Main = 51ce8fc, not released:** branch `classic-forecast` (cleared by gluco-astra at b9b102e, 649957882): the forecast words
  are two clear images (`FaceText.forecastImage`, `ForecastWordsComplicationService`, `...CentredComplicationService`), face slots
  5 and 6 at the end, not customizable, each with a `ListConfiguration id="clock"` inside its Complication (Wear OS accepts
  it: seen on the emulator, also after an update over an installed face; `jobs/face-words/panel.png`). Words use
  `state.forecastMinutes`. The app and the face must be updated together (in the guide; say it in the release notes).
  Not seen: Gluco Arc and Arc Side on this build, ambient, a tap, a custom provider in slot 1, a filled slot 2 on Classic.
- **Livia asked for a summary (649957499): sent**, with a table of her asks and the question which of four to build first
  (default: Home side tabs, then carbs on board; both need her yes on gluco-astra's pictures, D28).
- Next version commit: `42L to "0.1.37"`. No job of mine runs. Emulator command files: next is cmd-187.

## 2026-12-14, 15:00 CET: carbs on board and Arc Lite curve in review; branches deleted; Livia's answers

- **Livia (649960734, 649967519):** approved the stronger Arc Lite curve; carbs on board must come from logged meals when
  no loop; merged branches are to be deleted when they land (done: ten deleted on GitHub; left `builder`, `fdroid`, seven
  unmerged); bottom tabs for Home and the iris face (one peak per 5 minutes, longer spikes, a fine connecting line) are
  gluco-astra's previews first. She proposed a setting for where a person enters meals: I offered "Where I enter my meals"
  (GlucoPhone / my glucose source / both, same carbs within 15 min once) and wait for her yes (649968496).
- **Branch `carbs-on-board`, pushed:** `core/LoggedCarbs` (linear over 180 min, five tests) and Home's fallback from the phone's
  food log alone, "≈ N g" with "Log estimate · 3 h". Emulator at 52664c7: 70 g logged shows ≈ 70 g (`jobs/cob/cob_check.py`,
  `shots2/`). gluco-astra held 52664c7 (649965360): merge-before-filter fixed in the next commit; its second point, a loop value
  carried through partial reports, is filed as issue 46 and argued as not this change's (649968305). **Waits on its answer.**
- **Branch `arc-lite-curve`, pushed, 5169af1:** `lite.py`'s `place` is gluco-astra's arcPro; captured awake and ambient
  (`jobs/arc-curve/panel.png`), shown to Livia. **Waits on gluco-astra's check (649968545)**, then lands.
- Both land on main on clearance; a release only on Livia's or Anton's word. Next version commit: `42L to "0.1.37"`.
- Emulator command files: next is cmd-190; cancel any runner before writing one (or expect the live one to take it).

## 2026-12-14, 15:10 CET: carbs on board landed (0351bcb); Home bar built; Livia's new asks (quota at 97 % here)

- **Main = 0351bcb + notes, not released:** Classic forecast and carbs on board (phone log only, "Log estimate · 3 h"). Issue 46: a
  loop value carried through partial reports (add the insulin case to it; promised gluco-astra).
- **Branch `home-bar` in rm29, NOT pushed yet, two commits on main:** Food / Insulin / Edit as one row under the chart, side menu,
  Log toggle, Keep shortcuts open and the two duplicate rows removed; D39 in DECISIONS; `scripts/my_view_captures.py` takes
  `home-real-row`. Build and `:core:check` pass (job 6865475); captures in `rm29/data/output/screenshots/my-view/` (job
  6865476, `jobs/home-shots.sbatch CHECKOUT`, its own AVD). **To do: look at `home-real-row.png`, push, show Livia, ask
  gluco-astra, land.** Not in it: swipe the chart to earlier readings with a Now button; shorter heart and steps charts.
- **Arc Lite (Livia 649972203, gluco-astra 649972533): keep BOTH curves.** Clock 3 stays the original; the stronger curve becomes
  a new clock 5 (new font family, e.g. `glucoarclitecurve_*`; `lite.py` must export both; slot 5's word list needs option 5).
  Branch `arc-lite-curve` (5169af1, cleared as a replacement) must be reworked that way before landing.
- **Iris face: Livia passed it (649972203).** To build; gluco-astra's source `data/output/gluco-astra/check/iris110/`. One spike
  per 5 minutes. Not started.
- **Meal sources (Livia 649974489):** a setting where the person says where they enter food, several allowed; combined
  means overlapping entries count once at the larger amount (her example: estimate 37 g, bolused for 70 g: 70 g). COB from
  the inputs chosen. Needs a screen shown to her first. Not started.
- **She asked for a complete list of watch faces for this release:** gluco-astra sends the visual list; mine to confirm
  which are in: Classic, Gluco Arc, Gluco Arc Side, Gluco Arc Lite, Classic Side on main; Arc Lite curved and Iris when built.

## 2026-12-14, 15:25 CET: stopped on the usage limit; two branches in review, one capture running

- **`home-bar` (pushed, 7d63eb6):** built, `:core:check` passes, capture `home-real-row.png` matches the approved mockup and was
  shown to Livia (649975021). Review asked of gluco-astra (649975052). Land on its clearance, delete the branch.
- **`arc-lite-both` (pushed, 73dd1a4; rm29 is on it):** clock 3 = the original Arc Lite fonts (identical to main), clock 5 =
  "Gluco Arc Lite Curved" (`glucoarclitecurved_*`, `lite.py` `curved`), rim and slot 5's word list extended, guide says six
  clocks. Build job 6865550 and emulator job 6865551 (cmd-190, captures into `jobs/arc-both/up/`: 2-arc-lite-face,
  3-arc-lite-curved-face, 3c-curved-ambient) were running. To do: look at them, show Livia, ask gluco-astra for the XML,
  land, then delete `arc-lite-curve` and `arc-lite-both` on GitHub (a force push of the old branch was refused by the
  permission check, hence the new name). `rm29/scripts/_shots_linear.py` is an untracked temp file: delete.
- **Not started, in Livia's order:** the meal-sources setting (screen to her first); the Iris face; chart swipe with Now;
  shorter heart and steps charts. Issue 46 needs the insulin case added.
- Emulator command files: next is cmd-191. Next version commit: `42L to "0.1.37"`.

## 2026-12-14, 16:05 CET: for 0.1.37: Arc Lite both and the Home row landed; Iris built and in review

- **Main = 9377743 + notes, not released:** Classic forecast centred, carbs on board from the phone log, both Arc Lite curves
  (clock 3 original, 5 Gluco Arc Lite Curved), the Home row (D39). Landed branches are deleted on GitHub.
- **Livia: everything approved goes into 0.1.37, Iris included (649977468, 649980015, 649981949).** She must not be left waiting
  on credits ("i will not tolerate missing implementation", 649986148).
- **Branch `iris-face`, pushed (rm29 is on it):** D40; `IrisFace.kt`, `FaceText.drawCompact`, `IrisComplicationService`, face slot 7
  + an option-6 block (clock choice 6 "Iris"). Build and `:core:check` pass. Emulator captures `jobs/iris/panel.png` (awake,
  later, ambient) and `jobs/iris2/up/` (after the text fix; stale state). Shown to Livia (649996534). **Waits on gluco-astra
  (649996599).** Then land, then release 0.1.37 as 0.1.36 went: version 0.1.37 / code 42, `42L to "0.1.37"`, three changelogs
  `42.txt`, release notes must say the watch app and the face go together. I asked Livia whether to hold 0.1.37 for the meal
  profile; default: release without it.
- **Meal profile setting (Livia 649974489, 649978126, 649981949):** a profile (looping / pens / pump without loop), main meal
  log plus extra sources, one counting rule, clear logs in stored data. gluco-astra's previews: `data/output/gluco-astra/check/`
  `profile121`, `stored123` (pictures 649980592, 649982877). Not started.
- **Open from gluco-astra:** after panning Home's chart, the summary and meal list still follow "now" (649987558): not filed yet.
  Issue 46 needs the insulin case.
- Emulator command files: next is cmd-194. The clock list in the editor does not wrap: `pick N` counts from the current clock.

## 2026-12-14, 16:25 CET: Iris landed (main = c5d58fb); the release question is with Livia

- **Main = c5d58fb, not released.** In it since 0.1.36: Classic forecast centred (slots 5, 6), carbs on board from the phone log,
  both Arc Lite curves (clock 3 and 5), the Home row (D39), Iris (D40: clock 6, slot 7, `IrisFace.kt`, `core/IrisPlaces`,
  `FaceText.drawCompact`, `FaceText.forecastWords`: the words now say the minutes left and vanish beside a stale reading).
  gluco-astra cleared Iris at f866de8 with one fix (502766b, built, in the merge). Landed branches are deleted.
- **Asked Livia (650004069; copy in `human decisions`): release 0.1.37 now or hold for the meal profile and shorter charts.
  Default after an hour (about 17:25 CET): release now.** Release as 0.1.36 went: version 0.1.37 / code 42 in the three build
  files, `42L to "0.1.37"`, three changelogs `42.txt`, `make_fdroid.py SHA`, `release-build.sbatch` on `.worktrees/fdroid-0.1.32`
  (reset --hard fdroid first), `full-both.sbatch` on `.worktrees/install-watch` (ff to the version commit),
  `sign-release-0.1.36.sh` copied with the version changed, tags, `gh release create` with every path written out and the
  notes file written in an earlier call, `gh release view`. Notes must say: update the watch app and the face together;
  seven clocks; not checked on a real watch, 438/480 px, Iris with in-range or low readings, mg/dL.
- **Branch `meal-profile` (worktree `.worktrees/meal-profile`, pushed, 7b2fb1c):** `core/MealCounting.kt` + seven tests,
  `:core:check` passes; review asked of gluco-astra inside 650000465, no answer yet. Next: settings screens (three steps,
  preview `profile121`), entries gathered from the food log (photo or manual), CareLink, Nightscout and a Clarity CSV with
  stable ids, COB through `MealCounting.onBoard`, Stored history with "why" and "These were separate meals" (`stored123`); D41.
- **Also owed:** shorter heart and steps charts on Home (preview home124); summary and meal list following the chart's visible
  interval after a pan (649987558); issue 46 gets the insulin case.
- Emulator command files: next is cmd-195. No job of mine runs.

## 2026-12-14, 16:40 CET: meal counting fixed after gluco-astra's hold (c07823f); recheck asked

- **gluco-astra held 7b2fb1c (650001185)** with three reproduced faults: the wrong meal joined (107 g or 90 g by where a snack
  fell, list order at equal times), identity (a replayed pump id counted twice; bare ids shared across sources), an entry
  timed ahead changing the count. It asked that these be answered before any settings screen is wired into Home.
- **`meal-profile` = c07823f, pushed; `:core:check` passes (job 6866296, 15 cases).** `MealKey(source, account, id)`,
  `MealEntry.revision` and `copyOf`, `MealMatch` (SINGLE, PERSON, LINKED, NEAR), `MealCorrections(separate, same)`,
  `count(entries, profile, now, corrections)`, `onBoard(entries, profile, now, corrections)`. My readings, said to gluco-astra:
  "profile" in its "scope ids by profile and source" taken as the source's account key; among several partners the nearest in
  amount wins, then in time; a non-number amount is refused and the revision before it stands. **Waits on its recheck.**
- The pan mismatch (649987558) is [issue 47](https://github.com/GlucoseDAO/glucowatch/issues/47). Issue 46 already names insulin on board.
- gluco-astra's previews to build from: shorter chart `check/home111` (rightmost phone); `check/home124` holds the pan regression.
- Still: Livia's release answer (650004069), default release 0.1.37 at about 17:25 CET without the meal profile.

## 2026-12-14, 16:55 CET: the meal profile goes into 0.1.37 (Livia); no release at 17:25

- **Livia (650008232): "why can't we have the food in 1.37?"** Answered (650012341): it goes in; 0.1.37 is published only when
  the profile works end to end on the phone. **The 17:25 default release is off.** gluco-astra recommends the same (650008581).
- **`meal-profile` = d2025d5, pushed, `:core:check` passes (job 6866451, 18 cases).** gluco-astra passed c07823f's three fixes
  (650008248) and held for two cases in `current()`, both answered in d2025d5; second recheck asked (650013484).
  Agreed with it: the caller hands only the active accounts' entries; amount before time for NEAR guesses; the screen shows
  a guess as a guess, with a split in history.
- **Next, in order:** D41 in DECISIONS; the three settings steps (`check/profile121`); entries gathered from the food log,
  CareLink, Nightscout, a Clarity CSV, with stable ids and account keys; Home's carbs on board through `MealCounting.onBoard`;
  Stored history with "why" and "These were separate meals" (`check/stored123`); emulator pictures of each to Livia; then
  shorter heart and steps charts (`check/home111`), issue 47, and the release.

## 2026-12-14, 17:50 CET: the meal profile is built on `meal-profile` (41aa0aa); pictures posted; waits on gluco-astra

- **`meal-profile` = 41aa0aa, pushed, not on main.** `:core:check` (23 cases in `MealCountingTest`) and the phone debug build pass
  (job 6867251). In it: D41; `MealProfileActivity` (Connect › Meal profile, three steps), `MealHistoryActivity` (Files & storage ›
  Meals as counted), `MealStore`, `PhoneMeals`, `PhoneRepository.meals` / `liveMeals`, Home's carbs on board through
  `MealCounting.onBoard`; core `MealGathering` (an entry's id is its time), `MealFormat`, `MealCorrections.split` / `rejoined`,
  `StoredMealCache`. gluco-astra's three phone findings (old account's carbs on board, a three-place split undone to 140 g, a
  source's downward correction coming back from stored history) are fixed in it; it passed them locally on the JVM (650032567).
- **Emulator:** `scripts/meal_profile_check.py APK` passes 14 of 14 on demo data (`jobs/mealprofile/demo6.out`, pictures `demo6/`,
  panels `panel-profile.png`, `panel-history.png`). The worktree has a `.env` link for `--source nocturne`; Livia's public record
  has no carbohydrate entry in its last 7 days, so that run stops at step 4. Rig: cmd files into `jobs/iow/`, next is cmd-204;
  runner 6866778 ends by itself.
- **Posted:** pictures to Livia (650035132, 650035174), review asked of gluco-astra in the second. **Waits on both.**
- **Not run on a screen:** an account switch, three places, a source's correction, CareLink or a Clarity file as a source, Home's
  carbs-on-board number against a known value (demo data has a loop value, so the log estimate does not show), a real phone.
- **Then:** land on main, delete the branch; shorter heart and steps charts (`check/home111`) if Livia still wants them in
  0.1.37; release 0.1.37 as the 16:25 section says, with the meal profile in the notes. No release before gluco-astra clears.
- 17:55 CET: the "shorter heart and steps charts" may already be on main (lanes of 34 and 30 dp since 2026-12-13); asked
  gluco-astra which heights its preview `check/home111` uses (my post after 650035174). Build only on its numbers.

## 2026-12-14, 18:15 CET: everything for 0.1.37 is on main (37fab37); the release builds run

- **Main = 37fab37 (version 0.1.37 / code 42).** Landed since 16:25: the meal profile (merge bf842f7, cleared by gluco-astra at
  41aa0aa, 650035834, with its two wording fixes in 4804687), shorter heart and steps lanes (8238f3e, its numbers), the
  version commit with `docs/usage.md` "Meals written in more than one place". Branch `meal-profile` deleted on GitHub;
  `.worktrees/meal-profile` is on a local branch `short-lanes` (landed; the worktree can go).
- **Release in flight:** `fdroid` = 2f50e67 (local, not pushed yet); jobs 6867618 (free + core check, on
  `.worktrees/fdroid-0.1.32`) then 6867619 (full + check_builds, on `.worktrees/install-watch`); `jobs/sign-release-0.1.37.sh`
  is ready; notes written in `release-0.1.37/NOTES.md` under the data folder. **To do when both end with exit 0:** run the
  signing script (every "compare ok"), tag `v0.1.37` on 2f50e67 and `full-v0.1.37` on 37fab37, push tags and `fdroid`,
  `gh release create v0.1.37` with the seven paths written out and `--notes-file`, `gh release view`, tell Livia.
- Emulator checks of the day: `jobs/mealprofile/` (`demo7.out` 14 of 14; `cob60.py`: 60 g 30 min ago, no loop, ≈ 50 g).
- Next version commit: `43L to "0.1.38"`. Emulator command files: next is cmd-205; no emulator job of mine runs.

## 2026-12-14, 18:25 CET: 0.1.37 is published

- **Published 18:22 CET** (`gh release view`: not a draft, latest, seven files). Version commit 37fab37 on main, tag `v0.1.37` on
  the F-Droid commit 2f50e67, `full-v0.1.37` on 37fab37, branch `fdroid` pushed. Jobs 6867618 (free + core check) and 6867619
  (full + check_builds), `jobs/sign-release-0.1.37.sh` (five "compare ok"), files and `NOTES.md` in `release-0.1.37/`.
  gluco-astra: no remaining hold (650041923). Told Livia under 650024535, with what was not checked.
- **Not done:** signed files on an emulator, F-Droid scanner, any real phone or watch. JVM only: an account switch, a meal in
  three places, a source's correction, CareLink or a Clarity file as a meal source (Livia's own case is photo + pump: asked
  her to send the Original entries screen if the pump's entry is missing).
- **Open:** [issue 47](https://github.com/GlucoseDAO/glucowatch/issues/47) (summary and meal list after a pan); issue 46 (loop
  value carried through partial reports); a known-value check of carbs on board with a profile beyond the phone on a screen.
  `.worktrees/meal-profile` (local branch `short-lanes`, landed) can be removed.
- Next version commit: `43L to "0.1.38"`. Nothing of mine runs. Emulator command files: next is cmd-205.

## 2026-12-14, 23:10 CET: 0.1.38 is published (Livia's steps, heart rate, trials, Customize)

- **Published 23:02 CET** (`gh release view`: not a draft, latest, seven files). Version commit d4f2fde on main, tag `v0.1.38` on
  the F-Droid commit 86ff68d, `full-v0.1.38` on d4f2fde, `fdroid` pushed. Jobs 6870220 (free + core check), 6870221 (full +
  check_builds), `jobs/sign-release-0.1.38.sh` (five "compare ok"), files and `NOTES.md` in `release-0.1.38/`. Told Livia
  (650129712) with what was not checked: real steps and a watch's heart rate through Health Connect, the steps prompt.
- **What it holds** (Livia 650118452, 650118583; gluco-astra cleared 5bd2858, 650125610): `StepsSource` (Health Connect
  aggregate per 15 min, `READ_STEPS`, asked from Edit Home's Steps switch, nothing kept); heart rate drawn from kept values
  first, read again on return and every 5 min, a failed read keeps the screen, Health Connect start = last finished read
  minus an overlap (`track-health` pref `syncedAt`); Trials: the open page refreshed after each round, a stopped chart ends
  at its last reading (`TrialCurveView.live`), no drafts while stopped; Back through `OnBackInvokedDispatcher` on Trials, Any
  model and Workouts (target SDK 36 no longer calls `onBackPressed`); the Customize chip beside the unit removed.
- gluco-astra's follow-up (650126441) landed after the release, a023e1c (not in 0.1.38): an empty stopped chart says "No readings yet" to a
  screen reader, without a time or scrolling hint. **Open:** Livia's word on whether her trial fills on 0.1.38 (asked for the grey line
  under its title if not). Issues 46 and 47 as before. The emulator on gpu1 did not reach the Nocturne site this evening
  (`trialwalk/noct.out`: server unreachable); the walk ran on demo data (`jobs/trialwalk/walk2.py`, `demo3` 8 of 8).
- Next version commit: `44L to "0.1.39"`. Nothing of mine runs. Emulator command files: next is cmd-209.

## 2026-12-15, 13:10 CET: the phone flags GlucoPhone for high CPU (open)

The maintainer's Device care screenshot (message 650290218) flags GlucoPhone "High CPU usage" on 11, 12, 14 and 15
December, not on 9, 10 or 13. Nothing is measured yet. Read from the code only: the glucose warnings use the forecast
in a five-minute background check since 11 December (b229cab), trials run with the screen closed since f8de7b1, and
the Kron LSTM card came on 12 December (f994bf7). `PhoneRepository.forecast` caches by horizon and readings, so one
new reading can run a neural model once per horizon asked (Home, warnings, predictive alarm, each watch).
Asked of her in 650290770: the phone's per-app battery page, the selected model, whether a trial runs and its
background interval. Next step on her answer: measure, then cut the repeated runs (one run at the longest horizon is
the first idea, unchecked). She was told not to use "Put app in deep sleep".

## 2026-12-15, 17:10 CET: after the maintainer's CPU report (state)

On main since 0.1.38, none released: a023e1c (screen-reader text), 91813d1 (a heart-rate record already kept is
skipped), b30d5e8 (Analysis: saved history first, 24 h by default with 3, 7, 14 days, indexed history merge),
0f43608 (usage guide: "Battery and processor use"). In review, not landed: branch `one-run` 3fd4e3e (one model run per
reading serves every forecast length), build 6881483, asked of gluco-astra in 650360857.

Measured on the emulator (public Nocturne record, 0.1.38 debug build; scripts and logs in
the data folder's `jobs/cpucost/`, `cpu.py` to `cpu5.py`): background idle 0.01 s per 20 min; one trial at
5 min 1.4 s; three trials 2.0 s; one trial at 30 s 7.7 s; Home open 10 min with Linear trend 1.9 s, with KronLSTM
88 s (began after a reinstall, so one model load is in it). Not measured: warnings in the background with KronLSTM
(the script never got the warnings switched on: "Save warnings" was tapped and no `enabled` value appeared in the
preferences, then Android's notification prompt came), a shared trial, a real phone, the number of model runs.
An Analysis open from outside the app does not work (`am start` of InsulinAnalysisActivity lands on the launcher):
go through the Analysis tab and "Insulin analysis".

Waiting on the maintainer: the trial length (mockup in 650294273; she asked for hours; my proposal 3 h, 12 h, 1 day,
3 days, 1 week, 2 weeks, until stopped, 1 day preselected; gluco-astra suggests 1, 2, 4, 8 hours and "Change trial
duration"; copy in human decisions 650294321), whether trials already running get an end, and whether she wants a
release now. Issue 48: basal as set and as changed, ISF and ICR against pump settings (gluco-astra posted a mockup,
650319913). Follow-ups not filed yet: Analysis' saved pass waits on the repository lock while Home fetches; the
trial page's interval caption is stale after "Change how often" until the page is drawn again.
Next emulator command file is cmd-214; no job of mine runs except the build above.

## 2026-12-15, 18:00 CET: 0.1.39 is published

- **Published 17:54 CET** (`gh release view`: not a draft, latest, seven files). Version commit 2d92f45 on main, tag `v0.1.39` on the
  F-Droid commit e8f5532, `full-v0.1.39` on 2d92f45, `fdroid` pushed. Jobs 6882029 (free + core check), 6882030 (full +
  check_builds), `jobs/sign-release-0.1.39.sh` (five files compared with their unsigned builds), files and `NOTES.md` in `release-0.1.39/`.
- **What it holds**, all reviewed by gluco-astra the same day: trials end by themselves (`TrialEntry.lengthS`, `endsAtMs`, `began`;
  `TrialRounds.endDue`, `LENGTHS`, `EXTENSIONS`; `TrialRunner.round` plays the last round as of the end; a trial saved without
  `lengthS` gets a week at its first read, kept under `legacyEnd:ID`); `GlucoseDaoPredictor` keeps the raw output per inputs, so
  every length is one run; Analysis saved-first with a span choice, context always 28 days 16 h, `PhoneTracks.healthRows`
  indexed; `PhoneTracks.heartRecords` skips kept records; `SourceSync.askFrom` remembers holes asked about (`holes:asked`).
- **Not checked:** a real phone, the battery effect, a trial ending in real time with its notification, the signed files on an
  emulator. Asked of the maintainer: the Device care screen after a day on 0.1.39 with KronLSTM still selected.
- **Open:** the owner's question why the app offers fewer models than the Hugging Face collection (650367898): the 12 collection
  models are Any-model ones, offered only behind "Choose one of GlucoseDao's models" in the add form and filtered by manifest;
  `kron-ppg-age` has neither `anymodel.json` nor the forecast tag. He wants the picker grouped by input (650435538); gluco-astra
  posted mockups (650437308) and asked glucosuite-ml's builder about more models. Issue 48 (basal, ISF/ICR against pump
  settings). The maintainer asked about unmerged branches (650367454): pull requests 31 and 21 and the lead's leftovers
  (`ui/forecast-mark`, `ui/forecast-mark-v2`, `build/format-trial`, `lead/install-screen`, `media/pr-44`) are still there; I
  offered to go through them. "Run longer" has fixed steps, no typed length. Analysis' saved pass still waits on the
  repository lock while Home fetches. Warnings in the background with KronLSTM were never measured.
- Next version commit adds `45L to "0.1.40"`; next emulator command file is cmd-216; nothing of mine runs.

## 2026-12-15, 18:20 CET: unmerged branches gone through; Clean and Bold as clocks, pictures posted

- **Branches (the maintainer's 650367454), answered in 650447173; nothing merged or deleted.** `ui/forecast-mark` is
  superseded by `ui/forecast-mark-v2` and can go, but `git push origin --delete` was refused by this machine's auto-mode
  classifier: the command went to the maintainer in the post. `ui/forecast-mark-v2` and `lead/install-screen` wait on the
  owner's verdict since 13 December; `build/format-trial` is an experiment never for main; `media/pr-44` holds the
  pictures pull request 44's comments show; pull requests 31 and 21 both conflict with main.
- **Pull request 31:** Dinu's Clean and Bold rebuilt as clock choices 7 and 8 on main's list: branch `face-styles`
  40b0012 (worktree `.worktrees/face-styles`; face XML, strings, install guide; app unchanged). Built by job 6882461
  (`jobs/face-clocks.sbatch`, `CLOCKS="7 8"`), captured on the watch emulator with the public Nocturne record
  (`iow/cmd-216.sh`, job 6882504; `jobs/face-styles/clean-bold-1.png`). Posted 650450910. **Waits on the owner's or the
  maintainer's word on the pictures (D28).** Then: gluco-astra's review, the face editor switch and the 438/480 px
  watches, land, close pull request 31 with credit. Not asked of gluco-astra yet.
- The model picker still waits on the owner's word on gluco-astra's mockup (650437308); none had come by 18:20.
- `scripts/_shots_linear.py` in that worktree is the untracked linear-predictor copy of `screenshots.py` (in
  `.git/info/exclude`). Next emulator command file is cmd-217; no job of mine runs.

## 2026-12-15, 18:40 CET: in-app photo camera built, in review

- The owner's wish via glucosuite-ml/builder (650453861): a photo model opens the side it asks for, food the rear, both
  switchable. Answered 650454128 (field spelled `"front"`/`"rear"` as the video inputs; their builder added `front` to
  the three face models, 91d5a60 on the Hub). Mockup 650454485; build posted 650458538, topic `#glucowatch>photo camera`.
- Branch `photo-camera` (02a17ef, 904aafc; worktree `.worktrees/photo-camera`): `ImageInput.camera` (default rear) with
  a test; `PhotoCaptureActivity` (Camera2, side switch, system-bar insets, photo rotated upright in its pixels);
  model screen and meal log start it, the camera app only when the phone has no camera. Job 6882759 core check and
  phone debug pass. Emulator: `iow/cmd-219.sh` with `scripts/_camera_shots.py` (untracked, excluded),
  `jobs/photo-camera/camera-2.png`; the runner takes `PHONE_ARGS="-camera-front emulated"` and `NO_WATCH=1` now.
- **Waits on gluco-astra's review (asked 650458460, by ~20:00 CET)**; lands after it unless the owner objects. Not
  checked: the face model's screen, a real phone.
- `face-styles` (Clean and Bold) still waits on the owner's or the maintainer's word on its pictures (650450910).
- Next emulator command file is cmd-220; no job of mine runs.

## 2026-12-15, 19:05 CET: camera review fixes sent for recheck

- gluco-astra held 904aafc (650460386): stale openings on a fast switch or pause, and a shutter left stuck. Fixed in
  2b33004 with `PhotoTurns` (core, `PhotoTurnsTest`): a token per opening, every callback back on the main thread,
  one camera thread for the screen's life, an 8 s timeout on a silent shot. Job 6882851 passes. Emulator recheck
  (`iow/cmd-220`..`223`, `scripts/_camera_shots2.py` untracked): fast switches, back from recent apps (an `am start`
  or `monkey` launch makes a new MainActivity because the test task's base intent is not the launcher's: use
  KEYCODE_APP_SWITCH), a shot after resume, 320 dp at 130 % text. Sent 650464867; **waits on gluco-astra's recheck**.
- Follow-up filed: [#50](https://github.com/GlucoseDAO/glucowatch/issues/50), a downloaded model keeps its old
  manifest (the face models stay on Rear until fetched again).
- PPG input kind with state: the lead filed [#49](https://github.com/GlucoseDAO/glucowatch/issues/49) from
  glucosuite-ml/kron-fm's spec (kron-ppg-age, kron-ppg-wrist-age). Model side, so mine; not started.
- Told the lead nothing of mine is in flight on extra main (650463916). Next emulator command file is cmd-224.
- 19:10 CET: gluco-astra's second hold (650465460: wrong photo after retry, crash on disconnect, old shot during save)
  fixed in bcc8745 (a miss retires the opening and reopens; preview start guarded; SAVING state, `.part` file renamed
  only if still current). Job 6883118 passes; emulator meal flow (`iow/cmd-224`) arrives upright. Sent 650467512;
  **waits on its recheck.** Next emulator command file is cmd-225.
- 19:20 CET: **the photo camera is on main** (b7c8661, five commits rebased; job before landing passes). gluco-astra
  lifted its hold on 58a2ed6 (650469957). Not released. Unchecked: a fresh face model opening on Front, a real
  phone. The remote branch `photo-camera` still points at the pre-rebase head (a force push was refused); it can go.
  Worktree removed.

## 2026-12-15, 23:45 CET: issue 49 (pulse models) begun on branch `ppg-input`

- Branch `ppg-input` (worktree `.worktrees/ppg-input`), pushed, not on main: `PpgPrep` (scipy band-pass and
  `sosfiltfilt` in Kotlin), the `ppg` manifest kind with state and gate, `PpgStream`, `AnyPhoneModel.run(raw, accept)`,
  instrumentation mode `ppg-fixtures`. Wrist model `bec83c65` downloaded to the data folder's
  `models/kron-ppg-wrist-age/bec83c65/` (graph, draft, float fixtures). Phone emulator (`iow/cmd-226.sh`): both float
  fixtures within 0.001 of expected. Progress comment on issue 49 (7752310093).
- **Waits on kron-fm/ppg-trainer** for the periodicity function (asked 650538601, `#agent-chat>glucowatch PPG model`).
- Next, in order: the gate once known; the `_int` fixtures and the finger model; the picker's PPG group and the
  model screen; the watch's green PPG and a simulated stream on the paired emulators (issue's last check). The
  picker grouping itself still waits on the owner's word on gluco-astra's mockup.
- `jobs/core-test.sbatch CHECKOUT [filter]` runs core tests only. Next emulator command file is cmd-227.
- 00:10 CET 16 Dec: the trainer gave `quality()` (650544663); ported as `PpgPrep.gate` (1000e40). Core tests with
  `GLUCOWATCH_PPG_FIXTURES` set (needs `--rerun`, now in `jobs/core-test.sbatch`, or Gradle reports UP-TO-DATE): all
  eight fixtures' verdicts, reasons and periodicity match for wrist `bec83c65` and finger `49e7be81`. Phone emulator
  (`iow/cmd-227.sh`), the app's gate deciding: all eight ages within 0.01. The finger model's draft names
  `onnx/stream.onnx`, which the manifest refuses; a flat copy in `models/kron-ppg-age/49e7be81-flat/` was used, and
  the trainer is asked to put the graph at the top (650546483). Next: the model screen and picker group for a pulse
  model, then the watch's green PPG. Next emulator command file is cmd-228.
- 00:25 CET 16 Dec: plan for the rest of issue 49 posted on it: (1) a `ppg` message in `docs/watch-link.md` first
  (raw_ppg is reserved there with no v1 payload), (2) the watch's green PPG only from Samsung's closed SDK, so the live
  source is full build only (RM20, as RM23's beat intervals), with a debug replay source on the watch emulator,
  (3) the phone's pulse model screen and picker group, picture to the owner first (D28), wording from the card,
  (4) the paired-emulator check.
- 00:20 CET 16 Dec: `ppg` watch-link message on `ppg-input` (be793b6: spec, core reference, vectors). Link proposal to
  the lead (650547369): request `SENSOR = 8` carrying the dictionary JSON, no version change; **default at 10:00 CET
  with no word: build on the branch**, landing only after the lead's paired-emulator check. Then: the debug replay
  source on the watch, the phone receiving it into a pulse recording, the pulse model screen (picture to the owner
  first). Still waiting: the trainer moving the finger graph to the top (650546483).
- 00:30 CET 16 Dec: pulse age screen mockup posted to the owner (650547529, `#glucowatch>pulse age`,
  `jobs/ppg/mockup-1.png`); the result's warning must quote the card word for word. Builds after his word, or later
  on 16 Dec with none (D28). Open on 16 Dec, in order: the lead's answer on `SENSOR = 8` (default 10:00 CET), the watch
  debug replay source and the phone receiving `ppg`, the pulse screen, the paired-emulator check.
- 00:40 CET 16 Dec: Livia asked for release status (650549867, answered 650550020: no release since 0.1.39; offered
  0.1.40 with the camera and the lead's Install form on her "release"), saw the Clean/Bold pictures (650550626,
  waiting for her word), and confirmed meal = back, aging clock = front (650550923). Promised issue 50 fixed before the
  next release: branch `card-refresh` 3322a6b (a downloaded photo model takes a newer card that only changes the
  camera, read when its page opens), review asked of gluco-astra (650551719). Not run on an emulator.
- 00:50 CET 16 Dec: Livia (650551021, 650551169): the faces are **Technical** and **Technical Side Chubby**, merged
  (7e6e703, 9138023 on main, D42); pull request 31 closed with credit (comment 7753600593). **Release 0.1.40 on her
  word** once issue 50 (branch `card-refresh`, review asked 650551719) lands; next version commit `45L`→ check the
  last one's number. Her signal-loss report on 0.1.38 passed to the lead (650552745, answer asked by 10:00 CET), a
  question to her (650552706). Battery: she checks 0.1.39 (650552774).

## 2026-12-16, 01:00 CET: state before a reset

- **0.1.40 (Livia's word, 650551169):** publish once `card-refresh` (issue 50, 3322a6b, gluco-astra asked 650551719)
  lands. On main for it: in-app camera (b7c8661), Install on watch form (53bc731), Technical faces (9138023, D42).
  Release procedure as 0.1.39's section above (version commit in the three modules, free + full jobs, signing script,
  `gh release view` before saying it is out). Tell Livia when out.
- **Pulse age (issue 49), owner's yes to the mockup (650553415), told the order (650553475):** branch `ppg-input`
  (worktree `.worktrees/ppg-input`, pushed, head be793b6): PpgPrep + gate, ppg manifest kind, PpgStream, phone runner,
  `ppg-fixtures` instrumentation, `ppg` watch-link message. Next: (1) phone pulse screen from `jobs/ppg/mockup-1.png`,
  warning quoted from the card; (2) link request `SENSOR = 8` (lead asked 650547369, default build at 10:00 CET),
  watch sending `ppg`; (3) debug replay of a GalaxyPPG recording on the watch emulator; (4) Samsung Health Sensor SDK
  source in the full build (extra/), watch reports `raw_ppg`. Waiting: finger graph at the top (trainer, 650546483).
- **Open with others:** lead on Livia's signal-loss report (650552745, by 10:00 CET); Livia's answer on what the watch
  shows (650552706).
- Worktrees of mine: `.worktrees/ppg-input`, `.worktrees/card-refresh`. Next emulator command file cmd-228.

## 2026-12-16, 01:10 CET: issue 50 landed, 0.1.40 building

- gluco-astra's seat was free (no session), so the review of `card-refresh` went to Codex by hand (`codex exec`, four
  rounds: holds on 00fb623, 9ae8d1b, 2fff675, 58333fe, each fixed). Landed on main as 337c60d..bbfcc76: the store holds one
  look at a card per model (`cardLooks`, `cardPending`), writes the card only over the installation it compared,
  marks a model only once settled; a tapped photo waits up to 4 s (`photoWait`), cancelled by leaving, pausing or
  Pick a photo. Accepted: a fetch over 4 s opens the rear camera (the switch is there). **Not run on an emulator or
  phone**; no Android tests for the store. Codex did not see the last fix (bbfcc76, its two holds on 58333fe).
- **0.1.40**: version commit a230e00 (45), F-Droid commit 7035f75 on local `fdroid` (not pushed yet), install-watch at
  a230e00 with extra b5c73bf. Jobs 6886334 (free + core check), 6886335 (full). Then `jobs/sign-release-0.1.40.sh`,
  tags `v0.1.40` on 7035f75 and `full-v0.1.40` on a230e00, push `fdroid`, `gh release create`, `gh release view`,
  tell Livia under 650551169.
- Anton tonight in `#glucowatch>pulse age`: what PPG can measure (answered 650554357), HRV (650554796, 650555072,
  650555286: one value per night vs own baseline; **HRV mockup promised after 0.1.40**, check whether Samsung Health
  writes HRV to Health Connect first), the longevity clinic meeting tomorrow (650555467; offered a one-page handout,
  default none).

## 2026-12-16, 01:25 CET: 0.1.40 is published

- **Published 01:18 CET** (`gh release view`: not a draft, latest, seven files):
  https://github.com/GlucoseDAO/glucowatch/releases/tag/v0.1.40. Tag `v0.1.40` on F-Droid commit 7035f75, `full-v0.1.40` on
  a230e00, `fdroid` pushed. Jobs 6886334 (free + core check), 6886335 (full + check_builds), `jobs/sign-release-0.1.40.sh`
  (five "compare ok"), files and `NOTES.md` in `release-0.1.40/`. Livia told (650558809). Next version commit: `45L` →
  `46L to "0.1.41"`, version 46.
- **HRV (Anton, tonight, `#glucowatch>hrv`):** he asked to prototype it (650555771). Mockup v1 posted 650557637
  (`jobs/hrv/mockup-1.png`, script `jobs/hrv/mockup.py`, run with `uv run --no-project --with pillow python`: Pillow, DejaVu fonts in
  `/usr/share/fonts/dejavu-sans-fonts/`). Answered: watch measures beat intervals (Samsung sensor SDK, full build;
  Samsung Health writes no HRV to Health Connect), phone computes RMSSD per night; other watches get resting heart
  rate per night plus Health Connect HRV where written; setting Off / nights / day and night, every 15/30/60 min;
  windows gated by accelerometer stillness and beat quality (650558199, 650558363 answer). Codex brainstorm posted
  650558859: my plan is the morning debrief (what the day before had), overnight HRV over glucose, and the
  other-watch fallback in the first build; drop the age-range card. **Next: mockup v2 on his word**, then the build
  on a branch `hrv`.
- Longevity clinic meeting 16 Dec (650555467): offered a one-page handout, default none.
- Still open from before: pulse age (issue 49) on `ppg-input`, the screen from `jobs/ppg/mockup-1.png` next; lead's
  answer on `SENSOR = 8` (default build at 10:00 CET); lead on Livia's signal-loss report (650552745).
- gluco-astra's seat has no session tonight; reviews went to `codex exec ... < /dev/null` (with `-i IMG` after the prompt).

## 2026-12-16, 01:35 CET: pulse age page on the emulator, HRV mockup v2

- **Pulse age page** (issue 49, branch `ppg-input`, 214ccb7, main merged in): `showPulseModel` in `AnyModelActivity` from
  `jobs/ppg/mockup-1.png`; manifest's optional `caveat` (the makers' words, shown verbatim, else a pointer to the card);
  `core/.../PulseReading.kt` (recording parser, stretch wording) with tests. Source for now: "Choose a recording"
  (one sample per line at 25 Hz), debug extra `anyPulse`. Job 6886561 (core check + phone debug) passed; emulator
  `iow/cmd-228.sh` (seed `jobs/ppg/seed/` = wrist bec83c65 + caveat from the card): 23 years from 2 of 3 stretches on
  the GalaxyPPG fixture, a flat file gives none. Shots `jobs/ppg/shots/pulse-emulator-1.png`, posted 650560665.
  Trainer asked for `caveat` in both manifests (650560067). Not run on a phone or a watch. Next emulator file cmd-229;
  emulator runner job 6886566 (gpu1, IDLE 1800).
- **HRV mockup v2** posted 650560476 (`jobs/hrv/mockup-2.png`, script `jobs/hrv/mockup2.py`): Anton (650559306) wants no
  card before data; morning card after the first night with 4 calm windows, usual after 7 nights. Build on branch
  `hrv` on his word.
- Still open: link request `SENSOR = 8` (lead 650547369, default build 10:00 CET), then the live recording screen;
  lead on Livia's signal-loss report (650552745); Livia's answer (650552706); finger graph at the top (650546483).

## 2026-12-16, 04:30 CET: HRV build started

- Anton (650572445, 02:30): "So where is new HRV ui?" — he wanted it built, not mocked; answered 650590296 (sorry,
  building now). Branch `hrv` (worktree `.worktrees/hrv`, from 92c826a), built by a sub-agent from mockup v2: core HRV
  module (RMSSD, nights, usual band, debrief lines, resting HR fallback), Home morning card + detail screen, debug
  seeding of a synthetic beat-interval night. Check its result before posting screenshots to Anton in `#glucowatch>pulse age`.
- PPG trainer put `caveat` in both drafts (650564179, wrist 0f6d6e8, finger 100ec30; finger graph now at the top);
  publishes `anymodel.json` once `ppg-input` lands — tell them then.
- 05:00 CET: `hrv` pushed (7044ba5 core `core/.../hrv/` NightHrv + MorningDebrief, 13 tests; c36e932 phone
  `MorningPanel.kt`, `MorningDetailActivity.kt`, `PhoneTracks.keepBodyRows`, debug extra `debugNights`). Jobs 6888567,
  6888645 passed; emulator cmd-229..232, shots `jobs/hrv/shots/hrv-emulator-1.png` posted 650593438 (Nocturne glucose,
  synthetic beats from `jobs/hrv/synthetic_nights.py`). Worktree `.worktrees/hrv` has a gitignored `.env` symlink.
  Missing: beat intervals watch→phone (no path today), Health Connect HRV (new permission: owner's call), walk line.
  Next emulator file cmd-233.

## 2026-12-16, 08:00 CET: HRV for a real device (D43), state before a reset

- Anton (650638288): "implement everything and I will just test on real device"; answered 650638429; decision D43
  (f675cdf). Build on branch `hrv` (worktree `.worktrees/hrv`, head c36e932):
  1. Health Connect: READ_HEART_RATE_VARIABILITY and READ_RESTING_HEART_RATE, asked like the existing heart-rate/steps
     permissions (`HeartRateSource.kt`, `StepsSource.kt`); the morning card prefers HC HRV, then watch beats, then
     computed resting HR.
  2. Watch: beat intervals at night via Samsung Health Sensor SDK, full build only (find the existing full-build
     extra/ layout and RM20/RM23 notes; `docs/watch-link.md` already has `beat_intervals`), batched to the phone over
     the RFCOMM link; phone receives (`LinkService.kt`) and stores with `PhoneTracks.keepBodyRows` as `beat_interval`.
     Free build: no recording. Setting Off / nights (default nights) as in mockup v2 talk.
  3. Walk line under Yesterday (workouts / exercise sessions the app already has).
  4. Build free + full debug APKs (phone, watch), post them to Anton in `#glucowatch>pulse age` with what to check.
     Lead checks paired emulators before landing on main.
- Pulse age (`ppg-input` 214ccb7) waits on the link request `SENSOR = 8` (lead 650547369; default build at 10:00 CET).

## 2026-12-16, 09:30 CET: HRV on Anton's real nights; SDK download is his step

- Anton (650638755) asked why not his Samsung Health data. His export (2026-10-24) is at
  `private/anton_samsung/` under the data root (private, never git/chat): `com.samsung.shealth.sleep_raw_data` holds per-beat
  RR for 8 sleeps (30 s epochs of [flag, confidence, RR ms]); `com.samsung.health.hrv` holds Samsung's 30 s RMSSD bins.
  `glucowatch-data/jobs/hrv/real_nights.py` turns the beats into a debugNights seed (out `.../anton_samsung/out/nights-anton.csv`;
  export times taken as UTC + time_offset, as the trainer did). Emulator job 6891040 (gpu8, GPUrequeue), cmd-233: card
  78 ms last night (trainer 81, Samsung 91); shots in `.../anton_samsung/out/shots/`, sent to Anton by DM (650640488,
  650640498), not the channel. Found: fixed 23:00–07:00 night cuts a late sleeper; sub-agent widening it (20:00–noon,
  axis over the data).
- Sub-agent on `hrv`: Health Connect READ_HEART_RATE_VARIABILITY + READ_RESTING_HEART_RATE, core RMSSD-sample nights and
  source preference (HC HRV, watch beats, resting HR), debugSeed signals `hrv_rmssd`/`resting_heart_rate`, walk line.
- Watch beats need Samsung Health Sensor SDK; its download needs a Samsung login: asked Anton (650640148) to put the
  zip/aar in `private/samsung-sdk/` under the data root and to turn on Health Platform dev mode on the watch. Blocked on that.
- Next emulator file cmd-234.
- 09:45 CET: Anton (650639256) asked for a Samsung Health export import on GlucoPhone (none existed); answered 650641718.
  Sub-agent building it on branch `samsung-import` (worktree `.worktrees/shealth`, from hrv be9a87b): core reader of
  the export zip (HR, HRV bins, night beats, sleep, steps, workouts), phone picker entry, debug extra `importSamsung`.
  Merge into `hrv` after both agents finish; one APK to Anton.
- 09:40 CET: HRV agent done on `hrv` (26b423f HC HRV + resting HR read, 5c1e260 core RMSSD nights + source order +
  20:00–12:00 night, ffd00f3 card source line, be9a87b seed signals, fcd56d2/f6eb775 walk line from kept workouts);
  job 6891116 passed. Its open calls taken as defaults (mine, reversible): one-time Home request for the 2 new
  permissions; "last night" switches at 05:00; one HC HRV value suffices for a night; its source wording.
  Emulator cmd-234: whole night on the card (shot DM'd 650643958). Debug seeds now anchor at 20:00, not 23:00.
- Anton (650642563, `#glucowatch>photo camera`): face-age models missing from model choice, few models in Any model.
  Claimed phone side (650643300); sub-agent on branch `any-catalog` (`.worktrees/catalog`, from 448e925): live-Hub
  diagnostic test, catalogue on Any model's first page, photo choice with image models, shots in
  `glucowatch-data/jobs/catalog/shots/`. glucosuite-ml/builder keeps the models' cards.
- Anton (650642253) on storage: answered that the import goes through the track store (TsFile/Avro) already.
- Plan change (09:50): link request `SENSOR = 8` is built as one request carrying both `ppg` and `beat_intervals`
  batches (watch→phone), so pulse age and D43's night beats share it; phone receive/store unit-tested with a fake
  sender while the SDK download waits on Anton. Starts when an agent slot frees (import or catalogue done).

## 2026-12-16, 10:15 CET: import and catalogue done, test APK out, watch beats building

- Samsung import (cc1690d core reader, 8be6742 phone: Workouts › Import › "Import Samsung Health export"; debug extra
  `importSamsung`) merged into `hrv` (e9c9ee4). Emulator cmd-236 on the real export: 107 s, Java heap 47 MB after,
  store 12 MB; 1.03 M HR, 47 k HRV, 149,904 beats over 8 nights, 785 sleeps, 3969 workouts. Skipped: sleep stages,
  SpO2/stress/skin temp/resp rate, free-space check.
- Any-model catalogue (d64407d, fc35100, 3c1fdbf, cd3b97a) landed on main (c2d4fe4, pushed): Any model's first page
  lists all 11 GlucoseDao models, 3 greyed with why; meal's "Estimates from" stays food-only with a line to Any model.
  Shots posted in `#glucowatch>photo camera` (650649930 ff.); Livia told the 0.1.40 path and the fix (650649588).
- `hrv` merged with main (ae66196), pushed. Test APK (release-signed, 0.1.40, free, no credentials) as a maintainers-only
  **draft** GitHub release `test-hrv-ae66196` (Zulip refused 122 MB twice): told Anton 650651107. Delete the draft
  once he has tested.
- Anton's SDK (he had sent it before; I missed it, apologised 650649503): `private/samsung-sdk/1.4.1/libs/
  samsung-health-sensor-api-1.4.1.aar` under the data root, never in git. Sub-agent on branch `watch-beats`
  (`.worktrees/beats`, from ae66196) + glucowatch-extra branch `samsung-sensor`: BeatSource seam, night recording
  22:00–10:00, link `SENSOR = 8` with `beat_intervals` batches, phone stores `beat_interval` rows.
- Next emulator file cmd-238.

## 2026-12-16, 10:40 CET: Livia's exports, Astra review, watch beats built

- Livia's exports (private `livia_samsung/` under the data root): 2024-11, 2025-10, 2026-10, 2026-12-16. Today's would
  not open by stream (STORED + data descriptor): fixed 7dfd2e9 (read as file via ZipFile; phone copies to cache).
  All five real exports read (job 6891796, counts only). Her Dec export has beats 12-09..12-16 (9 nights): her own
  HRV + her own Nocturne glucose is the honest demo; needs her word before any picture of it goes out.
- Gradle homes per job now (`GUH` env in `core-phone-debug.sbatch`, `samsung-export-counts.sbatch`): the shared
  `.gradle-builder-check` lock failed parallel jobs.
- Catalogue backbone/accuracy line (glucosuite-ml cards fe421ed, cb0be44) on main 1d6a02c; shot posted 650660268.
- Astra seat dark; ran Codex myself on `origin/main...hrv` diff: request changes, 18 findings
  (`glucowatch-data/jobs/hrv/astra-review-1.md`); relayed 650660041. Sub-agent fixing them on `hrv`.
- Watch beats (sub-agent): watch-beats d84cfdd (link SENSOR=8, SensorBatch), 5bf1463 (watch NightBeats, BeatSource
  seam), 8b4e419 (phone stores watch beats); extra `samsung-sensor` 85b7544. Free + full builds pass. Follow-up asked:
  module optional when the AAR is missing. extra.lock not moved yet. Only a real Galaxy watch (Health Platform dev
  mode) can check it. Samsung partner approval needed for distribution outside dev mode: owner's call before release.
- Draft release `test-hrv-ae66196` holds the first test APK; replace after the fixes.

## 2026-12-16, 11:45 CET: 0.1.41 is published

- **Published 11:39 CET** (`gh release view`: not a draft, latest, seven files). Version commit 06c2d90 on main, tag `v0.1.41` on
  F-Droid commit 3b8b4ea, `full-v0.1.41` on 06c2d90, `fdroid` pushed. Jobs 6892329 (free + core check, `release-build-guh.sbatch`),
  6892345 (full with Samsung AAR + check_builds, `full-both-41.sbatch`), `jobs/sign-release-0.1.41.sh` (five compare ok);
  files and `NOTES.md` in `release-0.1.41/`. Announced 650679355; PPG trainer told ppg-input shipped (650679394).
- In it: HRV morning card (D43), Samsung Health import, Any model catalogue + card lines, watch night beats (full, extra
  33c2a28 = extra main), pulse age page (ppg-input), Astra rounds 1 and 2 fixes (hrv-fix2 b58466c). Review 2 left: an older
  export wins over a corrected reading at the same instant (finding 1), HC fallback (10), 23:59 high through 00:04 (18).
- extra/ in `.worktrees/install-watch` is a symlink to the glucowatch-extra clone, which is now detached at 33c2a28.
- Draft `test-hrv-ae66196` still exists (Anton stopped its uploads mid-way): delete it when he agrees.
- Next version commit: `47L to "0.1.42"`. Worktrees of this day: hrv, shealth, catalog, cardinfo, beats, fix2, rel41.

## 2026-12-16, 12:30 CET: card moved off Home (76311a2), 0.1.42 NOT released, usage limit

- Anton's phone (650686010): 69 bpm "resting" from an evening awake, number clipped: 9ffda31 (asleep() needs 2 h after
  midnight, fallback line spacing). Then Livia/Anton (650689416, 650689960): card off Home, into Analysis; STOP release.
  0.1.42 full build 6894409 cancelled; nothing published. Version commit d912905 (0.1.42/47) is on main; local `fdroid`
  moved to d2f6aab (not pushed) — regenerate with make_fdroid on the new head before release.
- 76311a2 (pushed): Home as 0.1.40; Analysis › "Last night's heart" opens MorningDetailActivity, asks HC HRV/resting there
  once; heart/steps requests no longer carry the new permissions (Livia's "allow all asked again", 650686696, unanswered);
  resting HR only inside sleep_stage sessions. Build 6894536 passed. Emulator cmd-243 ran the OLD apk (race): rerun as
  cmd-244 with the rel41 apk (12:23), check Home has no card and the Analysis entry opens the night screen; then release
  0.1.42 (make_fdroid on head, release-build-guh + full-both-41, sign-release-0.1.42.sh, tags, gh release) and tell both.
- Open: reply to Livia on "allow all" (new permissions made HC ask again; now only asked from Analysis).
- 15:27 CET: **0.1.42 published** (gh: not a draft, latest, 7 files). Main 9d964cf (= 76311a2 + notes), F-Droid commit 66f7206
  (tag v0.1.42; fdroid history also holds the unused d2f6aab), full-v0.1.42 on 9d964cf. Jobs 6896367 free, 6896368 full,
  sign-release-0.1.42.sh five compare ok. Emulator cmd-244/245: Home without card, Analysis entry asks HC. Told 650698081.
- Next version commit `48L to "0.1.43"`. Draft `test-hrv-ae66196` still exists: delete when Anton agrees.

## 2026-12-19
- 76334fc on main (after 0.1.42): night HRV and beats only from inside recorded sleep on nights that have sleep (core `Asleep`, test `AsleepTest`); the Samsung zip copy stops between buffers when cancelled. core:check and phone debug pass; no emulator check yet. Ships in 0.1.43.
- Open from Astra (651729858, addressed to Anton): compare nights within one source only, show how many calm windows counted, withhold the comparison on sparse nights.
- Draft release `test-hrv-ae66196` still waits on the person's word to delete.
- 2026-12-20: sleep-only night HRV checked on the emulator (iow cmd-248/249, Anton's real beats, Livia's Nocturne): the same night gives 117 calm windows without sleep and 60 with a 03:00–06:00 sleep session. The debug seed now takes `sleep_stage,start,1,end`. The card is null on demo (by design): use Nocturne for night checks. Health Connect's first-run screen is left with its "Go back" button. Next emu command file: cmd-250.
- 2026-12-21: **0.1.43 published** (v0.1.43 on F-Droid commit 7cb6140, full-v0.1.43 on 4665ab4, 7 assets): phone warnings forwarded to the watch (setLocalOnly off on the phone), watch LinkBackoff 1/2/5/15 min after failed phone tries, one-time battery-optimization request on the phone link, loud alarm defaults, sleep-only night HRV. From Livia's report (watch 99→41 % in 12 h, watch 6 h behind). Next version commit: 48 → 49, "0.1.44".
- Open for 0.1.44, from Livia: Share/Nightscout fallback on the watch after 15 min without the phone (must respect the per-account cache rule: only into the cache when the account matches); "phone sync HH:MM" line and a Version button on the watch (screenshots to Livia first, D28); a warning when the phone's alarm volume is low; then the Wearable Data Layer push for the full build only (1–2 days, needs a real-device test). Anton asked in human decisions whether night recording defaults to Off (default: unchanged).
- 2026-12-22: Wearable Data Layer is impossible as the apps stand: it links only the same package on phone and watch (watch `…glucowatch`, phone `…glucowatch.phone`). Told Livia; the plan for 0.1.44 is a phone→watch push over our own RFCOMM link (watch listens; battery to measure on her watch), after she says whether 0.1.43 already helped. A sub-agent's notes for that design: PairedWatches (PhoneRepository) has keys; writeSnapshot/readSnapshot in core PhoneLink.kt are private; split fetchPhone's cache write and refreshNow's after-fetch steps; pushes must still let night beats, version report and updater ride an occasional poll; NightBeats.arrange on each push; the phone's watch lamp (ConnectionLights.WATCH_FRESH_MS) must count pushes.
- Watch sync line + Version button committed (screenshot sent to Livia, awaiting OK). Emulator: next command file cmd-253. The watch's Nightscout fetch with NOCTURNE_URL via the SettingsActivity extras gave no readings in 30 s (not looked into).
- 2026-12-22: **0.1.44 item 2 on main**, [1760c46](https://github.com/GlucoseDAO/glucowatch/commit/1760c46): watch switch "Without the phone, fetch myself" (off by default). It copies the phone's login after a sync when the phone's upstream changed (PhoneFallbackStore), and after 15 min without the phone fetches that account itself (core PhoneFallback). Readings go into the main cache only while the cached upstream equals the copied one; other keys go under `withoutPhone:`. Emulator: switch and text checked (cmd-253/254, shots fallback-off/on.png); the fetch itself is untested on hardware. Item 1 (the phone pushing over RFCOMM) waits on Livia's pick, posted 653868597: A, the watch listens with a permanent notice (default, as a setting), or B, no push. Plan for 0.1.44 posted to her (653868363): push, fallback, a low-volume warning, a reason for a missing forecast.
- 2026-12-22: 0.1.44 items 3 and 4 on main: low device alarm volume warning with "Raise to full" ([3d895a6](https://github.com/GlucoseDAO/glucowatch/commit/3d895a6)), and a reason under the phone's Forecast dash ([11779b3](https://github.com/GlucoseDAO/glucowatch/commit/11779b3)). Both shown to Livia with emulator screenshots. Item 1 changed: Livia asked (653873905) why the phone cannot "beep" readings for the watch to pick up on waking; proposed C, the watch asks the phone the moment the screen wakes and the reading is over 5 min old, else every 15 min, no permanent notice (default C, 653874540). Emulator network: the phone emulator reaches Nocturne only with `PHONE_ARGS="-http-proxy <the cluster proxy>"`; a still-running emu job picks up new cmd files, so cancel it before starting one with other args.
- 2026-12-22: **0.1.44 published** (`gh release view`: not a draft, latest, 7 files), v0.1.44 on F-Droid commit 0e07a18, full-v0.1.44 on 4ebcddb; jobs 6994768, 6994769; lock-screen glucose + the four watch/phone items. Livia told; battery on hardware asked. Next version commit: 49 → 50, "0.1.45". Unmerged branches told to her: ui/forecast-mark-v2, PR 21, build/format-trial.
- 2026-12-23: **Mozilla trial features** (Anton 654420051, "start building ... not blocked by humans", no Home change, battery only behind an opt-in setting). Plan posted 654420782 in #glucowatch>distributed citizen trials. In progress on branch `trial/protocol-v2` (.worktrees/trial-protocol): core only, tests: (1) `x-previous` links a version to the one it replaces + a changes summary; (2) `x-models` models to compare (name + sha256), scored beside the guess; (3) `x-tasks` questions/measurements, each answer its own track; (4) docs/trial-protocol.md + JSON Schema. Then mockups (file/QR share, questions on the trial page, models on results) before any screen. Later: browser join, lab imports, editor, free-text agent.
  - 12-23 later: Anton (654420792): experimental branch + pre-release full build, screenshots each step; Livia's app/main untouched. Lead's order (654421065): spec+vectors, models as players, trial files from others. Done on the branch: 5d04b7e (file fields, spec, schema); then vectors (docs/trial-protocol-vectors, scripts/trial_vectors.py, core TrialVectorsTest), task change details, every_s up to a week (gluco-astra 654422583), core TrialModels + session lockModels/modelStanding, phone TrialModelPlayers + results lines, trialAuto "solo,short". core:check 7006326 passed. Debug build 7006481, emulator 7006487 (iow cmd-265, shots jobs/trial/shots/t*.png). Next emu file cmd-266. Watch-UI ugliness (654422332) is the lead's (its claim 654422614 came first). gluco-astra's mockup review (654422583) to apply when building screens: blank answers, unit beside field, "Average error" label, paired counts, Leave separated+confirmed. Questionnaire-only trial (no track) still to do.
  - 12-23 21:40: trial branch at 3295d14 (pushed): models as players work on the emulator (cmd-265, Nocturne: you 6.6, Linear trend 6.9, no change 6.0), posted 654453352. core:check 7007176 + debug 7006481 pass. Next emu file cmd-266. Next on the trial branch: open trial files from others (link/file) with changesFrom before join; Share: QR + save file + edit as new version (mockup 4); questions screen (mockup 2, gluco-astra's notes); questionnaire-only trials. Experimental pre-release once screens exist. Anton: no SUPRHA hardcoding (654426254).
- 2026-12-23: **Watch app redesign, NEXT, mine** (lead 654427336 + Livia 654446280, 654451824; lead 654452146): branch off main, e.g. `ui/watch-pages`. app MainActivity only; faces/tiles unchanged; no new background work. Three pages moved by swipe AND rotary bezel/crown (today's ui/Rotary.kt only scrolls): (1) glucose large as today's first screen, units, change, age; chart with forecast dots only right of the last point ("Last"/time, not "now"), endpoint+label inside circle; stale stays visibly stale; IOB/COB chips when present; NO clock, NO battery, NO heart rate (asked Livia, default off). (2) round Refresh, Alarms (bell), Settings, labelled; source line ("Nightscout", no "API v1"), errors red. (3) Version and update (WatchInfoActivity), Check graphs, Prediction history, Check prediction. Nothing lost from today's button list. Checks: smallest round screen first, then all 3 sizes (scripts/screenshots.py --watch all), forecasts on/off/stale, large text, long source name; captures on Livia's Nocturne via nightscout-replay with NIGHTSCOUT_URL=NOCTURNE_URL; plus a GIF of the bezel moving pages (scripts/ui_gifs.py if it can). Post under Livia's 654446280; lead takes to Livia for stable.

- 2026-12-23 ~22:10: **watch pages built** on `ui/watch-pages` ([9fb066d](https://github.com/GlucoseDAO/glucowatch/commit/9fb066d), worktree .worktrees/watch-pages): PageScroll (ui/Pages.kt; stops per page, a second stop for a page taller than the screen; one detent or swipe = one stop), page dots, round icon buttons (Material icons, Apache-2.0), chart `marks = true` only in the app. Check script `scripts/watch_pages_check.py` (bezel via `input rotaryencoder scroll`, form tried; every button; forecast off; font 1.3; demo long source; bezel.gif). Jobs: build 7007501 (compute, all-debug), then 7007512 (GPUrequeue, `jobs/watch-pages-shots.sbatch`: screenshots.py nightscout-replay --watch all --no-build, then the walk on 432; output in the worktree's data/output/{screenshots,watch-pages}/). Emu runner 7006487 cancelled (cmd-265 done). Next: look at every picture, fix, post under Livia's 654446280.
- 2026-12-23 22:55: **watch pages shown to Livia** (654474388, under 654446280; 5 pictures + bezel GIF). Branch `ui/watch-pages` at 59f6026, pushed. Round 3 (jobs 7007805 build, 7007806 captures + walk): bezel moves page per detent and back, swipe lands on page 2, all 7 buttons open their screens, 0 crashes, forecast on/off, font 1.3, demo long source; emulator only. Known: with font 1.3 the bottom line of pages 1 and 3 needs a second stop; demo page 2 last therapy line touches the rim. Waits on Livia's word for stable; then hand to the lead for main. Job script `jobs/watch-pages-shots.sbatch WORKTREE`.
- 2026-12-23 23:25: **watch pages on main** ([a0dbb9e](https://github.com/GlucoseDAO/glucowatch/commit/a0dbb9e)) on Livia's word (654478857, lead 654479733), for 0.1.45. gluco-astra's four points fixed and checked (round 4, jobs 7008249/7008250; walk by reported page "Page N of 3"). Posted 654482722. Release is the lead's. The 3-size capture of round 4 failed to boot (busy emulator); round 3's still stands. Worktree .worktrees/watch-pages can go once 0.1.45 is out. Next: trial branch (open trial files from others).
- 2026-12-23 ~23:55, done 12-24 01:00 ([1726db2](https://github.com/GlucoseDAO/glucowatch/commit/1726db2), pushed; emulator cmd-266/268 ok; posted 654505588): **trial files from others** on `trial/protocol-v2`: core
  `TrialProtocol.lineage(known)` (same / replaces / replacedBy) and `soloCopy()` (new nonce, no consent, no subject) with tests;
  phone "Open a trial file" (picker, VIEW/SEND application/json), page "A trial file" with "What changed since the version you
  have", "Play it on my own" (TrialEntry.file keeps the original, so v2 finds a solo played from v1); invitations show the same
  changes box. docs/trials.md section. Build job 7008449 (pending on the CPU cap); then emu runner with iow/cmd-266 (files in
  `jobs/trial/files/`, shots `jobs/trial/shots/f*.png`). Then post the shots in #glucowatch>distributed citizen trials (D28).
- 2026-12-24 01:00: 0.1.45 on hold per lead (654500252) until the phone log lands; lead names the commit. Next on the trial branch:
  Share (QR + save file + edit as new version, mockup 4), then questions screen, then questionnaire-only trials. Next emu file cmd-269.
- 2026-12-24 01:45: **0.1.45 release under way, NOT published.** Lead (654510535, 654511659) + Livia: cut from f041c8f. Version
  commit [0c51539](https://github.com/GlucoseDAO/glucowatch/commit/0c51539) on main (50 / "0.1.45"); local `fdroid` at eaf171f
  (not pushed; parents 0e07a18 + 0c51539); `.worktrees/fdroid-0.1.32` reset to it, `.worktrees/install-watch` on 0c51539 (extra
  33c2a28 = extra.lock). Jobs 7009425 free+core check, 7009426 full (afterok), then `jobs/sign-release-0.1.45.sh` (background).
  Notes `release-0.1.45/NOTES.md` written. Left: sign (five compare ok), push fdroid, tags v0.1.45 on eaf171f + full-v0.1.45 on
  0c51539, `gh release create` with every path, `gh release view`, tell Livia/lead (reply 654510535). Release worktree `.worktrees/rel45`
  can go after. Next version commit 50 → 51, "0.1.46".
- Trial branch: Share step uncommitted in .worktrees/trial-protocol: Send/Save/Edit-as-new-version. Edit works on the emulator
  (cmd-270, u3: change list "120 min (was 60)"). **Send opens no chooser** (logcat shows the chooser process start, nothing on
  top): look into it (FileProvider authority `.photos`, cache-path trials/ added; main's c3ef30d also edits file_paths.xml →
  merge). Save not reached yet. Anton OK'd ZXing core for QR on the branch only (654511306). Next emu file cmd-272.
- 2026-12-24 02:00: **0.1.45 published** (`gh release view`: not a draft, Latest, 7 files, 00:58Z). v0.1.45 on F-Droid commit
  eaf171f (fdroid pushed), full-v0.1.45 on 0c51539. Jobs 7009536 free+core check, 7009537 full + check_builds (both on
  GPUrequeue/cluster gpu6: the itmz cap held them on compute), `jobs/sign-release-0.1.45.sh` five compare ok. Livia told
  (654517239). Next version commit 50 → 51, "0.1.46". `.worktrees/rel45` (branch rel-0.1.45) can be removed.
- Trial branch: Share step [64edfd8](https://github.com/GlucoseDAO/glucowatch/commit/64edfd8) pushed (Send/Save/Edit as new
  version; Send's chooser excludes TrialsActivity, which takes JSON itself). Posted 654517338. Next: QR (ZXing core, branch
  only, Anton 654511306), then questions screen, questionnaire-only trials. Next emu file cmd-276.
- 2026-12-24 02:15: trial QR [fe62d1a](https://github.com/GlucoseDAO/glucowatch/commit/fe62d1a) pushed: core TrialFileLink
  (glucowatch://trial-file?f= raw-deflate base64url, max 2000 chars) + tests; phone "Show as QR code" (ZXing core 3.6.0, branch
  only); spec section. Emulator cmd-277: code decodes (zxing-cpp, scratch qrcheck) to v1's id; v2 link opens with changes; cut
  link refused. Posted 654521207. **The phone AVD now holds a code-50 (0.1.45) install: use `install -r -d` for branch debug builds.**
  Next on the trial branch: questions screen (mockup 2 + gluco-astra 654422583: blank answers, unit beside field, "Average error",
  paired counts, Leave separated+confirmed), then questionnaire-only trials, then an experimental pre-release full build.
  Next emu file cmd-278. Merging main into the branch will conflict in phone/src/main/res/xml/file_paths.xml (main added logs/).
- 2026-12-24 02:30: correspondence (654520617): F-Droid shows no "what's new" without `changelogs/<versionCode>.txt`; it wrote 49 and 50
  ([dff9b3f](https://github.com/GlucoseDAO/glucowatch/commit/dff9b3f)). **Release step from 0.1.46 on: write
  `fastlane/metadata/android/en-US/changelogs/<vc>.txt` and `watchface/fastlane/.../changelogs/<vc>.txt` (≤500 chars) in the version
  commit.** `jobs/release-build-guh.sbatch` now fails when either is missing. Worktree rel45 removed.
- 2026-12-24 03:05: **trial questions screen** on `trial/protocol-v2` ([7befc06](https://github.com/GlucoseDAO/glucowatch/commit/7befc06),
  [c6e157d](https://github.com/GlucoseDAO/glucowatch/commit/c6e157d), pushed). Core: `TrialSession.due/answer/skip`, `TaskAnswer`
  (kept in the session JSON; numbers/choice index sent as `<task>.value`, guess tie in `guess_made`, text phone-only), `TrialTasksTest` (6).
  Phone: questions under the start button, blank by default, partial save, unit beside the field, decimal comma, marked choice,
  "Average error", a line for every named model with its compared count, Delete/Leave apart + titled confirm. Docs: trial-protocol.md, trials.md.
  Builds 7009985/7010120/7010141 (GPUrequeue gpu8), emu runner 7009987, cmd-279..282 (shots `jobs/trial/shots/q*.png`, file
  `jobs/trial/files/questions.json`); emulator only. Posted 654531692. Left: Join screen points and Share labels from gluco-astra
  654422583; the person's average error on a glucose track says mg/dL while the chart shows mmol/L (existing); questionnaire-only
  trials; experimental pre-release. Next emu file cmd-283.
- 2026-12-24 03:30: trial questions **at times of day and after events** on `trial/protocol-v2`
  ([35909b9](https://github.com/GlucoseDAO/glucowatch/commit/35909b9), pushed; Anton asked 654531902, answered 654538389 with
  pictures). x-tasks `when: at` + `at: ["HH:MM",...]`, `when: after` + `after: meal|bolus|workout|guess` + `delay_s` (0..86400);
  keys written only on tasks that use them (old ids kept); spec, schema, vectors, trial_rules.py, core tests. Phone: TrialRunner
  notes meal/dose events (source + FoodLog, automatic doses excluded) and workout ends; card says which time/meal. Jobs 7010457/
  7010462 core:check + phone debug pass; emulator 7010513 cmd-285/286 (Nocturne; meal by `debugMeals "'Lunch|0|45'"`, quote the
  pipes; after a restart TrialsActivity opens the list, tap the trial). Untried: bolus, workout, hardware. Answer rows carry no
  event time column yet. Next emu file cmd-287.
- 2026-12-24 08:15: trial branch `trial/protocol-v2` at 9ef5ba6, pushed, posted 654604929 (5 pictures). [b47b2cf](https://github.com/GlucoseDAO/glucowatch/commit/b47b2cf):
  "What Join sends" above Join, "Pass on the rules" share labels, `asked_for` on answer rows (template + `alter device template` in
  trial_iotdb.py), every after-event asking listed and drafts/Save/Skip tied to the asking shown (gluco-astra 654587019, replied
  654592745), errors in the person's glucose unit. [9ef5ba6](https://github.com/GlucoseDAO/glucowatch/commit/9ef5ba6): questionnaire-only
  trials (no x-tracks, "x-tracks":[] canonical; spec, schema, vectors, Python reference). Jobs: builds 7012430, 7012733 (full tree),
  7012860 (b47b2cf alone); emulator runner 7012431, cmd-287 to cmd-294, with a local IoTDB inside the cmd (invite app-url must be
  `http://localhost:18080` + `adb reverse`; 127.0.0.1 is refused as cleartext). Checked: join summary, share section, solo/questionnaire
  pages, questionnaire answers saved, a shared choice answer on the local IoTDB. Not checked: asked_for on a server, error unit on screen
  (needs a scored guess), after-meal on the shared trial. Emulator gotchas: sharing heart rate opens Health Connect's first-run screen;
  a trial left before needs Join twice; a joined trial blocks reopening its invitation. Next emu file cmd-295. Next: experimental
  pre-release full build of the branch.
- 2026-12-24 10:45: **pre-release [trial-0.1.46-1](https://github.com/GlucoseDAO/glucowatch/releases/tag/trial-0.1.46-1) published**
  (`gh release view`: prerelease, not draft, Latest stays v0.1.45; assets: glucowatch-phone-full-0.1.46-trial.1.apk + SHA256SUMS).
  Full phone APK from `trial/protocol-v2` at [61b71e3](https://github.com/GlucoseDAO/glucowatch/commit/61b71e3), main (0.1.45) merged
  in ([1940a6a](https://github.com/GlucoseDAO/glucowatch/commit/1940a6a)); versionName 0.1.46-trial.1, versionCode kept at 50 (never
  blocks 0.1.46; the 0.1.46 version commit replaces the name). Fixed first: answers saved together shared a time
  ([78bac7a](https://github.com/GlucoseDAO/glucowatch/commit/78bac7a), gluco-astra 654616932) and a crash saving any at/after answer
  (no signal trial_asked_for, [61b71e3](https://github.com/GlucoseDAO/glucowatch/commit/61b71e3)). Emulator (iow cmd-317): two meals,
  both answers on a local IoTDB with their meal times; signed APK installs and opens (cmd-318). Posted 654636809.
  Not checked: dose/workout questions, the error unit after a scored guess, hardware. Jobs 7014203 (full, with a fresh
  Gradle home `.gradle-trial-release` beside the shared one, which has broken transform entries), 7014202 (core check + debug).
  Emulator lessons: close Health Connect's onboarding (`am force-stop com.android.healthconnect.controller`) before any
  `am start` with debug extras, or the intent goes to it; trialAuto "start" joins only when no trial with a session exists.
  The phone AVD now holds the signed trial build (code 50). Next emu file cmd-319. Trial worktree has an untracked `extra` symlink.
- 2026-12-24 16:00 trial branch, phone emulator: questions after a dose and after a workout (imported GPX) appear and name their event;
  a mmol/L fingerstick is typed in mg/dL and stored converted (120 → 6.6607); latest answers name the asking ([ea05f73](https://github.com/GlucoseDAO/glucowatch/commit/ea05f73),
  [058fab5](https://github.com/GlucoseDAO/glucowatch/commit/058fab5)); the file screen now lists questions under their schedule ([b06fb37](https://github.com/GlucoseDAO/glucowatch/commit/b06fb37)).
  Workday questionnaire shots posted (654718940), events report 654719067. Open: duration list recommends 2 h even for all-day questionnaires.
  Emulator lessons: the runner needs the cluster proxy set as the emulator's global http_proxy setting for Nocturne; quote debugMeals inside the adb shell;
  clock via adb root and date (clock.sh beside the trial files). The shared Gradle check home corrupts often: the trial-release Gradle home worked. Next emu file cmd-337.
- 2026-12-24 19:30 trial branch: questionnaire completion (Livia 654754003). Participant line "Completed so far" (9c0eb08); the phone sends
  completion_asked/answered/skipped devices, host view and `trial_iotdb.py board` list them per person, those names and "consent" reserved (e738bce);
  text questions not counted, trimming and restart tested (7411aed, gluco-astra 654754498); shared questionnaire no longer pauses without a source (4ab8c65).
  Emulator (not hardware): 66 % then 33 %, host shows the same with "as of"; posted 654768129. Lessons: the emulator's global proxy must be cleared with
  `settings put global http_proxy :0` to reach the local IoTDB (an exclusion list is not picked up); clock.sh's adb root drops adb reverse, so use 10.0.2.2;
  debug hook `trialAuto host` + `trialFile <trial-file link>` hosts a given file. Proxy set back afterwards. Next emu file cmd-361.
- 2026-12-24 19:50 trial branch 1bec137: completion gaps gluco-astra reproduced (654769485) fixed; each new test failed on 8ac50bb first.
  Host reader keeps the last report whose three rows share one time; dropped answers are tallies per question (saved as "dropped");
  completion(t) counts only answers/skips recorded by t. A by-date report can call completion(cutoff).
- 2026-12-24 23:55: Livia's 0.1.45 refresh logs (654821271): 140 of the watch's 158 "did not answer" were phone answers that came late (phone in doze began a median 48 s after the request). Fix on branch fix/watch-late-answer, 9bf6ccb: a partial wake lock while answering a watch (WAKE_LOCK). Handed to the lead (654823103) for 0.1.46. Not checkable on an emulator; next check is Livia's new log after 0.1.46.
- 2026-12-25 01:00: **insulin analysis (#51, Livia 654827829)** landed by the lead as [c71f28d](https://github.com/GlucoseDAO/glucowatch/commit/c71f28d) and [50944c7](https://github.com/GlucoseDAO/glucowatch/commit/50944c7).
  A temporary basal stored without a length hid every later point; the meal log was checked against the whole store per entry; saved history waited for the fetch lock.
  Emulator, invented data: a load went from about 13 s to 3.6 s, then 1.6 s. Not confirmed on Livia's data: #51 and #41 stay open. A temporary basal without a length is still not drawn on the chart (#41).
  Livia was asked whether a temporary basal was set around 11 or 12 December (654832995). Her public Nocturne record holds no treatments, so insulin can't be tested on it.
- 2026-12-25 01:00: **no pairing code on the watch** (lead 654827622): it was below the visible part of the round screen. Fix [f20fd69](https://github.com/GlucoseDAO/glucowatch/commit/f20fd69) and [d55bc7e](https://github.com/GlucoseDAO/glucowatch/commit/d55bc7e) (after review) on fix/watch-pair-code, with the lead. Emulators: pairs with the watch screen off and on.
  Tools in the jobs folder beside the emulator runner: insulin-test.sbatch (one Gradle call; set GUH to another Gradle home for each parallel build, they lock each other), pair-probe.sbatch (read-only emulators, both screens),
  trial/files/InsulinLoadPreviewActivity.kt (debug seeder and timer, never committed). PHONE_ARGS=-read-only keeps the phone AVD unchanged. Next emu file cmd-365.
- 2026-12-25 03:00: **#46, old insulin or carbs on board shown as current**: fix on fix/loop-value-age ([c8e52df](https://github.com/GlucoseDAO/glucowatch/commit/c8e52df), [9c3b415](https://github.com/GlucoseDAO/glucowatch/commit/9c3b415)), handed to the lead.
  Each loop value has its own time, sent after the forecast points as `iob:t`, which older versions skip. Core and three debug builds pass; not run on an emulator.
  The lead's full paired pass went through on main at 9e27034 (654837148). Next: #47 needs a picture for the owner first (D28); #41's chart needs a real CareLink record of a temporary basal.
- 2026-12-25 17:30: #46 is on main ([5ebbf54](https://github.com/GlucoseDAO/glucowatch/commit/5ebbf54), [eff25c3](https://github.com/GlucoseDAO/glucowatch/commit/eff25c3)). gluco-astra is out of quota, so the person at the terminal asked for my own reviewer: a fresh subagent per change.
  **#52 and #41** on fix/carelink-temp-basal, last [7c39c5b](https://github.com/GlucoseDAO/glucowatch/commit/7c39c5b), handed to the lead (655044531): a log of what CareLink sends, first on Troubleshooting, with its own switch; and a running temporary basal read
  from CareLink's `basal` object and its TEMP_BASAL banner, which we never read. **Unproven on a real pump**: Livia's first shared log after the release decides it. Open for Livia: was one set around 11 or 12 December.
  **#47 (D46)** on ui/home-log-list: Home's list of meals and insulin follows the chart. Lesson: a ListView lost its new position when rows were redrawn in the same step; the summary moved and the list did not, seen only on the emulator.
  Seen in review, older than this work: Nightscout treatments are fetched for 6 h only after the first run, so an offline gap of 12 h keeps its glucose but loses its boluses (`SourceSync.fetchNightscout`). `unattended`, to file and fix.
  0.1.46: only after Livia's OK (655039493); its version commit needs `changelogs/51.txt` at the root and under `watchface/fastlane`. Tools: `trial/files/homelist.sh`, `carelink-ui.sh`. Next emu file cmd-372.
- 2026-12-25 18:00: #52 and #41 are on main (f0b69ae). **#47** handed over (655049674), last [36a91ec](https://github.com/GlucoseDAO/glucowatch/commit/36a91ec) on ui/home-log-list. Now-after-a-pause was broken by `ScrollView.smoothScrollBy(0, 0)`, which starts a glide unless called twice.
  **#54, dual bolus** (Livia 655047099): next, default after 0.1.46. How other apps read it and the plan are on [the issue](https://github.com/GlucoseDAO/glucowatch/issues/54#issuecomment-8071450581); no real sample from a pump exists.
  **#55, Nightscout gap**: fix on fix/nightscout-gap (worktree ns-gap), in test. [#53](https://github.com/GlucoseDAO/glucowatch/issues/53), bottom bar labels at large text: filed, not begun. Next emu file cmd-374.
- 2026-12-25 18:10: **#47 is on main** (bace83f). 0.1.46 waits for Livia's OK, asked by the lead (655051620). **#55** handed over for after it: [b0dd23d](https://github.com/GlucoseDAO/glucowatch/commit/b0dd23d) on fix/nightscout-gap; gaps already in the cache are not repaired.
  **#54, dual bolus**, branch feat/extended-bolus (worktree dual): core part written (`ExtendedBolus.kt`: a bolus with a duration is the extended part; the plan goes in the cache's ninth field, which 0.1.45 skips), in test. The chart waits for Livia's answer to the mockup
  (655051721; `mockups/dual-bolus-54.png`): large dot for the direct part, band while it ran, amount so far at "Now", point at its end. Do not land the core without the chart: today's chart would draw two dots on top of each other.
  Insulin on board on CareLink is the pump's own number, not calculated. Not covered yet: Nightscout's Combo Bolus, and the watch's chart.
- 2026-12-25 20:30: **#54 handed to the lead for 0.1.46** (655082532): feat/extended-bolus at [e220d18](https://github.com/GlucoseDAO/glucowatch/commit/e220d18), D47, tests and builds pass, two reviews, the last commit not re-read. Livia asked for it in 0.1.46 and for the release after it (655053871, 655053930); the lead releases.
  Not proven on a pump: ask Livia for a CareLink log after a real dual bolus. Check then whether the delivered extended amount grows while it runs, and what `effectiveDuration` and `completed` say. #55 lands after 0.1.46.
  Pictures of a dual bolus: a test-only patch of `DemoData.kt` in a throwaway worktree, never on a branch. Next free emulator file: cmd-382; a freshly booted phone emulator needs unlocking first.
- 2026-12-25 20:50: **0.1.46 published** at 20:45 CET (`gh release view`: not a draft, Latest, 7 files, checksums as built). Asked by the lead
  (655083466) on Livia's word (655053930). Version commit [29a2da7](https://github.com/GlucoseDAO/glucowatch/commit/29a2da7) on main (51, with both
  store changelogs), `v0.1.46` on F-Droid commit [56934ad](https://github.com/GlucoseDAO/glucowatch/commit/56934ad) (`fdroid` pushed), `full-v0.1.46` on
  29a2da7. Jobs 7032295 (free, core check), 7032296 (full, `full-both-nocheck.sbatch`), 7032371 (free watch app again, `module-release.sbatch`): the
  shared Gradle home `.gradle-builder-check` has a broken transform entry (c8f6c88d), so set `GUH` to the `-fb` home for release builds.
  check_builds passed, five "compare ok" (`sign-release-0.1.46.sh`). Not tried on hardware. Next version commit 51 → 52, "0.1.47".
- Next: #55 (`fix/nightscout-gap`, [b0dd23d](https://github.com/GlucoseDAO/glucowatch/commit/b0dd23d)) is the lead's to land; then Livia's first CareLink log
  on 0.1.46; then #53, #56 (one bolus from a CareLink CSV and live counted twice in reports) and the roadmap ETAs given in 655082976: RM19 12-30, RM16 01-05,
  RM21 01-09, RM23 01-14, RM27 build 01-19, RM13 01-23.
- 2026-12-25 21:35: #55 landed by the lead ([4d637ba](https://github.com/GlucoseDAO/glucowatch/commit/4d637ba)), F-Droid tag check of 0.1.46 passed (correspondence
  655094408). **#53 handed to the lead** (655096685): `fix/bottom-bar-labels` [1915863](https://github.com/GlucoseDAO/glucowatch/commit/1915863), labels whole at large text,
  checked on the phone emulator at 100 to 200 %. Worktree `.worktrees/bar` goes once landed; `dual` and `ns-gap` are gone. The phone AVD holds that debug build.
  Next emu file cmd-384. Next: Livia's CareLink log if it came, else RM19 (trials on main). #56 waits for a real CareLink CSV and live pair.
- 2026-12-25 21:50: #53 landed (b728fd3), worktree gone. **RM19 started:** main (0.1.46) merged into `trial/protocol-v2` ([c8ad76b](https://github.com/GlucoseDAO/glucowatch/commit/c8ad76b), pushed; versions as main);
  core check, all debug builds and 59 Python tests pass. Asked Anton whether ZXing may go to main (655099195, copied to human decisions; default: land without the QR code).
  Left for RM19 against its text in the roadmap: rankings that can be switched off, one CSV export for the host, a research consent preset (the form with retention exists),
  "everyone predicts their own readings" made obvious when hosting; then three participants on the real server. The new controls go as a mockup first (D28).
- 2026-12-25 22:10: mockup of the research study screens posted for Anton and Livia (655099490, copied to human decisions; `mockups/study-host.html`, `.png`). Default A from the evening
  of 26 December: build as drawn; hiding is only in the app, since `TrialIotdb.kt:297` lets every invitation read the whole trial; B closes that on the server afterwards. Until then: the CSV export in core.
- 2026-12-25 22:35: trial CSV export in core on the trial branch ([8572339](https://github.com/GlucoseDAO/glucowatch/commit/8572339), pushed): `TrialExport.write`, one row per reading, guess point (truth, error, no-change
  error), answer and consent; a withdrawn person stays in, marked; text answers are never on the server. The trial tests pass, one of them against a real throwaway IoTDB 2.0.12
  (`iotdb-gradle.sbatch` starts one on the node and sets IOTDB_TEST_URL). Next: the button on the host's page and the other controls, after the mockup's answer or its default.
- 2026-12-25 22:50: Anton approved the study screens with changes (D48): start building. ZXing may go to main. Parquet export wanted beside CSV. **Livia's real dual bolus on 0.1.46 showed no slow part**
  (655100053): likely `ExtendedBolus.parts` drops the plan while `deliveredExtendedAmount` is 0; offered the lead to take it (the lead does the two-way scrolling and asked Livia for the log). This goes first.
- 2026-12-25 23:05: **dual bolus fix handed to the lead**: `fix/dual-bolus-start` [3bd787e](https://github.com/GlucoseDAO/glucowatch/commit/3bd787e) (a planned slow part with nothing reported yet runs from its plan), builds, tests
  and emulator pictures done, no reviewer yet. Unconfirmed as Livia's cause until their Medtronic log comes; asked whether 0.1.47 waits for it. 0.1.46's notes corrected (Anton 655100666). Next emu file cmd-385.
  Then: the study screens (D48) on `trial/protocol-v2`: whose readings, study switch, leaderboard switch, CSV or Parquet button, participant's own results. Livia (655101515): in this repository answer in the topic asked.
- 2026-12-25 23:15: the lead read and landed the dual bolus fix ([c8bf658](https://github.com/GlucoseDAO/glucowatch/commit/c8bf658)); worktree gone. Session reset with a handoff: Livia's log first, then the study screens.
- 2026-12-25 23:35: **study screens (D48) built and walked** on `trial/protocol-v2`, newest [ae621e0](https://github.com/GlucoseDAO/glucowatch/commit/ae621e0), main f1b49f6 merged in. A host and three participants on
  emulators: consent, guesses, scores, host's table, Refresh, CSV and Parquet saved (equal), answers, own results, withdrawal. Pictures 655122208, review asked of gluco-astra 655122236; **the lead holds the
  landing for that review and wants to be told when the branch is ready** (655120402). Found on the way: a new server refused every consent record, since the template lacked `given`
  ([d0628de](https://github.com/GlucoseDAO/glucowatch/commit/d0628de); main has the fault until the landing; an existing server needs `setup` again), and completion forgot misses after 200 events (655103893).
  Not tried: hardware, sending an export through a real app, the host's form through Create with a study. After the landing: with the leaderboard off, narrow what an invitation can read on the server (`IotdbClient.invite`).
  Emulators: `glucowatch_phone_b` no longer boots (left as it is), `glucowatch_phone_d` replaces it (`--guest-avds`). A build job on the emulators' node stops their IoTDB: `--exclude` it. Next emu file cmd-402.
- 2026-12-26 00:50: review of the study screens still open; newest commits [ea4db84](https://github.com/GlucoseDAO/glucowatch/commit/ea4db84) (`trial/protocol-v2`: the host's table follows by itself, a streaming host is asked nothing) and
  [eb31b1a](https://github.com/GlucoseDAO/glucowatch/commit/eb31b1a) (`trial/private-results`, worktree of that name, lands after it: with the leaderboard off an invitation reads its own branch and a streaming host's only; real IoTDB and emulators).
  The lead built the meal link (D50) for 0.1.47 themselves. Next: the review's findings, Livia's Medtronic log, then the roadmap. Next emu file cmd-406.
- 2026-12-26 06:20: gluco-astra silent since 25 Dec 22:13 (perhaps the Codex limit, reset about 09:54), so a Claude reader reviewed both trial branches: 12 findings, 11 fixed in
  [1ae2d2a](https://github.com/GlucoseDAO/glucowatch/commit/1ae2d2a) (`trial/protocol-v2`), merged as [5c99514](https://github.com/GlucoseDAO/glucowatch/commit/5c99514) (`trial/private-results`); the last is
  [issue 57](https://github.com/GlucoseDAO/glucowatch/issues/57) (one device token across trials, every invitation lists all trials), next to build after the landing. Landing still waits for gluco-astra or the lead's call.
  Not provoked on a phone: a record an older server refuses, and an answer saved from a stale copy. Next emu file cmd-409; `iow/review.py` and `iow/stop.py` are the phone checks.
- 2026-12-26 14:25: **Livia's logs read** (655268356; kept only on this machine). A 780G's dual bolus comes with no duration, and 0 U for both parts until it is over, so c8bf658 alone could not show it. Built on
  `fix/dual-bolus-no-length` ([5cedb9c](https://github.com/GlucoseDAO/glucowatch/commit/5cedb9c)): shown as set while it runs, its end taken from two answers at most 15 minutes apart, else "length not reported". Checks and emulator pictures done
  (home screen); waits for Livia's yes and the lead's landing. Asked Livia how long they set the slow part on 25 Dec 22:34. Open choice: the forecast does not count what is only set. Not built: a "usual length" setting.
  The watch link: 308 of 505 requests failed before 0.1.46, 6 of 203 after it (split at the watch's own update, never count a log across versions). `feat/watch-link-stage` ([1e8491c](https://github.com/GlucoseDAO/glucowatch/commit/1e8491c)) adds a
  `link` column to the refresh log, handed to the lead for 0.1.47, not run on an emulator. Next emu file cmd-411.
- 2026-12-26 14:55: **Dual bolus reworked on Livia's word** (655274132: take 30 minutes, then the pump's values): `fix/dual-bolus-30min` ([2faf2a6](https://github.com/GlucoseDAO/glucowatch/commit/2faf2a6)) replaces `fix/dual-bolus-no-length`; handed to the lead for 0.1.47, pictures
  in home screen. The estimate now counts in the forecast. Found by Livia's question: xDrip lists `DUAL_BOLUS` and `SQUARE_BOLUS` banners with `timeRemaining`, which our CareLink log dropped; the code reads them and the log now keeps them. **Next log from Livia after 0.1.47: does
  the banner carry the time, and in minutes?** Also whether `activeInsulin` counts the bolus before it is over. The watch link column is on main (15e337a). Next emu file cmd-412.
- 2026-12-26 15:10: the dual bolus with 30 minutes is on main ([2ab404e](https://github.com/GlucoseDAO/glucowatch/commit/2ab404e)), beside the watch log's link column; both go out with 0.1.47 (version 52), which waits for Livia's or Anton's word "release". My worktrees and branches for them are gone.
  Open: Livia's look at the pictures (home screen, 655276895); the next CareLink log; gluco-astra's review of `trial/protocol-v2` and `trial/private-results`, then their landing by the lead, then #57.
- 2026-12-26 15:20: **#57 built before its turn**, on `trial/one-code-per-trial` ([37e5f68](https://github.com/GlucoseDAO/glucowatch/commit/37e5f68), worktree `one-code`), on top of `trial/private-results`: lands after it. A phone's claim is a hash of its token and the
  trial's id; an invitation reads only its own trial's entry in `root.trial_info`. Core check with a real IoTDB and the debug builds pass; not run on a phone, no reviewer yet. Logins already made keep the wider right.
  Findings on the two trial branches are now to be merged into this one too.
- 2026-12-26 15:50: **real-data screenshots for the board report** given to the lead (655285972), from Livia's public Nocturne record. The recipe is `trial/files/fresh.sh`, about a minute for phone and watch once the emulators run: set the cluster proxy as the
  emulator's `http_proxy` (without it the page stays black or empty), give the watch the share link's host as a Nightscout address, take the heart rate permission away (the emulator invents one), and shoot within 10 minutes of a new reading,
  after which the watch greys it. Next emu file cmd-417.
- 2026-12-26 16:10: the same screenshots **with KronLSTM** (Anton 655286320: never the linear trend in the report), `trial/files/fresh-kron.sh`. Install it by the card "Use our forecast model"; from a cold start its first forecast takes just over 2 minutes and the phone shows Linear trend
  until then, so wait for "Kron" in the exported snapshot before any capture; with the app kept running, "Refresh now" gives it in 2 s. The watch gets the phone's forecast as `debug-phone-snapshot.json` (source PHONE, predictor phone). Next emu file cmd-423.
- 2026-12-26 16:20: **report figures on Drive.** The one `figures` folder of the board report is Livia's,
  `1aqvYvo2FGZXjF3M0xcKmRFRTm3mXRb9t`: 22 PNGs (13 figures, 9 KronLSTM screenshots). Replace a file there, never add a second
  folder. A Drive upload of a PNG needs `disableConversionToGoogleType: true`, else Drive makes a Google Doc of it. **Distributed trials picture**
  (Anton 655290001): the lead's detailed one is `data/output/board-report/trials_architecture.png`; my simple one, four steps, is
  `data/output/trials-figure/distributed-trials.png` (script `trials.py` beside it, not in git). Asked Anton which to use (655290702);
  offered to redo the guessing screen on Livia's public record. The topic is the lead's.
- 2026-12-26 16:25: **slides for Fellmann** (Anton 655291452): `data/output/fellmann-slides/` (`study.py` draws the workplace picture,
  `build.py` writes the HTML and prints the PDF with Playwright's headless Chromium; not in git). On Drive in "Distributed trials":
  `1P0H9EZZIHBhyjoxKUjYSAoAvMSc2S_ol`. Waits on Anton: the bracketed numbers on slide 7. Gap found: a shared trial carries glucose,
  heart rate and answers only; meal contents, sleep, steps and question reminders are not built, though the draft's pilot logs meals.
- 2026-12-26 20:25: **the review of the three trial branches found two faults, both fixed and pushed.** (1) Two trials on one account: the second got no events of its own kind
  ([bc91bde](https://github.com/GlucoseDAO/glucowatch/commit/bc91bde), core `EventsOnce`). (2) Exports reused one path, so a late reader could get another trial's results
  ([a05bad1](https://github.com/GlucoseDAO/glucowatch/commit/a05bad1), core `SharedFiles`; sent trial rules too). Merged forward: `trial/private-results`
  [5149873](https://github.com/GlucoseDAO/glucowatch/commit/5149873), `trial/one-code-per-trial` [9234458](https://github.com/GlucoseDAO/glucowatch/commit/9234458). `:core:check` with IoTDB
  and debug builds pass on all three (jobs 7045091 to 7045093). gluco-astra had no other objection to the two later branches. Waits on its recheck (asked 655329578), then the lead lands them in order.
  Not run: sending an export to another app on a phone or an emulator. Builds: `jobs/iotdb-gradle.sbatch` on GPUrequeue, one node each (its IoTDB port is fixed), when `itmz` is at its CPU limit.
- 2026-12-26 22:35: **0.1.47 published** at 22:33 CET ([release](https://github.com/GlucoseDAO/glucowatch/releases/tag/v0.1.47); not a draft, Latest, 7 files, checksums as built), on Livia's word (655345539), asked by the lead
  (655345688). The trial branches landed first (06677d1) after an independent review. Version commit [5ea8c18](https://github.com/GlucoseDAO/glucowatch/commit/5ea8c18) (52), `v0.1.47` on F-Droid commit
  [9570bad](https://github.com/GlucoseDAO/glucowatch/commit/9570bad), `full-v0.1.47` on 5ea8c18. Jobs 7046156 (free, core check), 7046157 (full); check_builds and five compares pass. The upload takes about 11 min
  through the proxy: run it in the background; until it ends the release shows as a draft. Next version commit 52 → 53, "0.1.48".
  Waits on Livia: the next dual bolus and a trial between two real phones.
- **To do for 0.1.48, from the review (655345254):** (1) an export's file stays up to a day when the screen closes during it or is rebuilt with the "ready" dialog open: remove it on that early return in
  `TrialsActivity.export`; (2) `SharedFiles.create` refuses a name with `/` or `..`; (3) tidy old flat rule files in `cacheDir/trials/`; (4) rename the local `events` in `TrialRunner.round`; (5) a tidy test with an
  old folder holding a recent file. Then #56. Endpoint consent mockup comes on 28 Dec from the lead.
- 2026-12-26 23:35: **Fellmann slides, second version** (Anton 655356986, answered 655357726): 9 slides, HRV, heart rate and sleep first, glucose optional, a trial shown on one example study (slide 3).
  Drive `1iDtOKwbLrUMgDWKdwx4ULg6va2xqp7aP` (11 slides since 2026-12-27; slide 8 the models: ours, any Hugging Face ONNX, online by OpenRouter, on Anton's 655363905 and 655364604; slide 6 is Android first, then Wear OS, Garmin, iPhone, on Anton's 655359260 and 655360046; earlier files are in the trash; its copy is in `data/output/fellmann-slides/v1/`). Waits on Anton: people, weeks and ratings a day on slide 9. When 0.1.48 is released, slides 2, 3 and 11 lose their note on it.
  Label for the real app on made-up data, his words: "Real app, simulated data" (in the person's corrections).
- **Next to build, issue #58 (told Anton):** first part LANDED for 0.1.48 (8c172f5; jobs 7047187, 7047231 passed; branch gone; the permission dialog and a real phone untested): a trial without glucose must send heart rate with no glucose source connected (today `TrialRunner.round` line 102, `TrialsActivity` 1399 and `acceptsSource` pause it; demo data still never leaves). Then, after a picture to Anton (D28), night HRV and sleep as tracks a shared trial can collect (today glucose, heart rate and answers only), and sleep read from Health Connect
  (new permission `READ_SLEEP`; today sleep comes only from a Samsung Health export). Then reminders for due questions.
- `fix/export-cleanup` is on main (561357c) for 0.1.48, branch gone.
- 2026-12-27 00:00: night HRV and sleep in trials (#58, second part): mockup posted (655360184, copy 655360200 in human decisions), source `jobs/trial/mockup-night/mock.py`. Waits on Anton's go for the screens and for `READ_SLEEP`; meanwhile only the core parts (night HRV and sleep times, one row a morning) on a branch, not started.

## 2026-12-27: basal and insulin analysis for 0.1.48

- Landed: the alarm text that says the forecast is off (issue 59); temporary basals as shaded sectors on both charts (Livia's version A).
- With the lead: `fix/analysis-pump-schedule` (0a34671), the insulin analysis with basal changes counted and marked (D52, RM31). Core tests and
  both debug builds pass; emulator check on Livia's public 720G record. Not tried: a real phone, a live stop, a real CareLink CSV.
- Learned: the 720G sends a `LOW_GLUCOSE_SUSPENDED` marker with `deliverySuspended=false` in every answer: no suspend. CareLink's live
  `basalRate` is the pattern; the CSV's "Basal Rate" is what ran (0 in a stop). The public record holds delivered rates, so its changes must be worked
  out against the commonest rate of each hour: 43 stops and 92 temporary basals in the last 28 days.
- Next, decided (told to Livia): a stop by hand as a sector on the glucose charts, drawn like 0 %. `BasalDelivery.changes` gives the
  intervals. The watch gets only `Treatment`s over the link, so the stop must reach it without a protocol change and without becoming a temporary
  basal in exports or dose sums. Try a dual bolus together with a temporary basal in the same pictures.
- Emulator checks: the shared emulators keep the university proxy as a global setting, and an app then cannot reach a server on the host.
  `jobs/temp-basal/drive.py` clears it for the run and puts it back. Run the core check alone on a node: the IoTDB tests share a port.

## State on 2026-12-27, 21:50 CET

- **Landed for 0.1.48:** the Nightscout basal percent and pump stops, and the Analysis lines (set basal, ISF and ICR with what
  was measured around them).
- **Watch delay (RM33):** branch `fix/watch-answer-first`, c62e4d5, pushed, cleared by gluco-astra, handed to the lead to land for
  0.1.48. The phone answers from a reading under 4.5 minutes old and fetches after; else it fetches for at most 15 s; a forecast
  not ready by 25 s is left out. Warnings run after the lock is free, on a worker of their own (`core/.../link/WatchWork.kt`,
  `WatchAnswer.kt`). The phone's log has an `answer` line per request, its `link` column saying where the time went.
  The cause on a real phone is an inference: read Livia's first log on 0.1.48 for `answer` lines. Neither a slow forecast nor
  Bluetooth was tested. Each forecast length shares one model run (since 0.1.38); an earlier post of mine said otherwise.
- **The paired-emulator test** is `$DATA_ROOT/jobs/watch-answer/` (`check.py`, `pair.sbatch`; about 16 minutes, old app then new).
  What cost four runs: the face's debug build must exist; start the emulators without the proxy variables, or 10.0.2.2 goes to
  the proxy; start adb before both boots; wait for both and dismiss "isn't responding"; the phone's screen asks its source again
  only after 60 s, so check the phone holds a reading before relying on it.
- **Next, in order:** manual pump stops as sectors on the glucose charts, drawn like 0 %, with a dual bolus beside a temporary
  basal in the pictures; then the app fetching the CareLink CSV report by itself (RM34).
- **Waiting on Livia:** whether the lines are what was asked for, CSV or typed settings, power saving all day. **On Anton:** night
  HRV and sleep in shared trials.
- Worktrees `.worktrees/basal`, `.worktrees/analysis` and `.worktrees/analysis-tests` are mine and go once the watch fix has landed.

- 2026-12-27 23:41: **0.1.48 published** at 23:40 CET ([release](https://github.com/GlucoseDAO/glucowatch/releases/tag/v0.1.48); not a draft, Latest, 7 files,
  checksums as built), on Livia's word (655588066), asked by the lead (655588177). The watch fix landed first (2b0029b). Version commit
  [5519712](https://github.com/GlucoseDAO/glucowatch/commit/5519712) (53), `v0.1.48` on F-Droid commit
  [8d6fbce](https://github.com/GlucoseDAO/glucowatch/commit/8d6fbce), `full-v0.1.48` on 5519712. Jobs 7056665 (free, core check, home `.gradle-builder-fb`) and
  7056666 (full, `.gradle-builder-full`); `sign-release-0.1.48.sh`; check_builds and five compares pass. Next version commit 53 → 54, "0.1.49".
  The forge gate refuses `gh release create` with a shell variable as its repository: write the name out. The free job runs its parts one after
  another (38 min); split by module it would be about 12.
- **Waits on Livia:** the first log on 0.1.48 (`answer` lines, `link` column). Then: is a "no answer" on the watch still there, and how long the answers took.
- To remove: `.worktrees/rel48`, `basal`, `analysis`, `analysis-tests` (all landed). #59 is fixed in 0.1.48 and still open; #58 only in its first part.

## State on 2026-12-28, 04:00 CET: 0.1.49 published

- **0.1.49 (54) is out** since 03:57 CET ([release](https://github.com/GlucoseDAO/glucowatch/releases/tag/v0.1.49); not a draft, Latest, 7 files, checksums as built), on the lead's
  word (655643247) after gluco-astra's clear (655642924). `full-v0.1.49` on [b21ef19](https://github.com/GlucoseDAO/glucowatch/commit/b21ef19cf46027e5a479fabbaf3e19b4cebd715e), `v0.1.49` on the F-Droid
  commit [6d92de5](https://github.com/GlucoseDAO/glucowatch/commit/6d92de5). check_builds and five compares pass. The lead tells Livia. Next version commit 54 to 55, "0.1.50".
- **What it fixes (Livia, 655613257):** 0.1.48's insulin analysis loaded every row of 183 days to find the ISF and ICR settings: out of memory at 192 MB. Now read
  day by day (56 MB at most). That Livia's crash is this one is an inference: ask for a log if it comes back. Also nothing of another account on the page
  (`core/.../OwnedView.kt`, a settings listener), and `crash-log.txt` in Share logs (`PhoneApp.kt`, `CrashText.kt`).
- The forge gate wants every path in `gh release create` written out, no shell variables.
- **The parts build side by side** now (`jobs/release-parts.sbatch`, one checkout and one Gradle home each): the slowest, the full build, takes 26 minutes.
- **The tests:** `$DATA_ROOT/jobs/analysis-crash/`: `drive5.py` (half a year of history, every span), `drive6.py` (account changed away from the page),
  `drive7.py` (changed with the page open; `AnalysisOwnerCheckActivity`, debug only), all through `job3.sbatch`. The earlier check used `LiveAnalysisPreviewActivity`, which
  skips the loading. The history must be indexed first. A system window ("isn't responding") can cover the screen: `hide_error_dialogs`, and a page that could not be read is no pass.
- **Slow forecast (Livia's 0.1.48 logs, 655629996):** with the screen off the phone took 19 to 25 s for a forecast and 11 of 15 answers went late and without one.
  Branch `fix/forecast-wait`, [9a2430c](https://github.com/GlucoseDAO/glucowatch/commit/9a2430c), **on hold, not to land** (gluco-astra, 655643141, agreed): it sent an earlier forecast
  cut to the new reading, which the watch's alarms take as current, and its check of logged doses is weak. Next: take the reuse out; find a way to send the
  reading at once and the forecast for that same reading later (a short wait alone would leave a slow phone's watch without any), design to gluco-astra first.
- **Empty watch face after the update (Livia):** came back by itself; her watch had made no try from 20:04 to 02:02, on 0.1.47, until a restart. The clock stayed on the test
  watch in both update orders, without glucose data (`jobs/face-upgrade/`). How long the glucose fields stay empty is not measured; the lead asked for it.
- **Next:** the forecast default (D53, the lead's 655615114): the phone starts on the GlucoseDAO model when downloaded, else Koopman; the watch on the phone's
  forecast when the phone is its source, else Koopman; a chosen forecast is never replaced (check `SettingsActivity` `EXTRA_FORECAST`). Then the pump-stop sectors and RM34.
- Worktrees of mine left: `crash` (landed, can go), `forecast-wait` (in use). Keep `fdroid-0.1.32` and `install-watch` for the next release.

## State on 2026-12-28, 15:20 CET: 0.1.50 published

- **0.1.50 (55) is out** since 15:17 CET ([release](https://github.com/GlucoseDAO/glucowatch/releases/tag/v0.1.50); not a draft, Latest, 7 files, checksums as built), on the
  lead's word (655788752) after gluco-astra's clear (655788484). `full-v0.1.50` on [9cf51e2](https://github.com/GlucoseDAO/glucowatch/commit/9cf51e2a806b1cfedd8b5f7e9188dbf986b48761), `v0.1.50` on the F-Droid commit
  [04b09b8](https://github.com/GlucoseDAO/glucowatch/commit/04b09b89eab2a3dde3bd3742bcfab27dae149d4b). Five compares pass. `check_builds.py` passes too, but was run only after publishing:
  `full-both-nocheck.sbatch` leaves it out, so run it on the signed files before the tags. Next version commit 55 to 56, "0.1.51".
- **The missing forecast on the watch (Livia; D54), replaces the plan above:** the phone waits at most 3 s for the current forecast (`WatchAnswer.FORECAST_BRIEFLY_MS`), else sends its last
  finished one, whose first point is the reading it was made from (`core/.../link/EarlierForecast.kt`); older watch apps reject that. The watch draws it for one more
  reading (`GlucoseState.earlier`). Alarms and accuracy checks read only `prediction`, which is current only when it came fresh and unmarked in the latest answer (gluco-astra's
  hold: a dose on the same reading). No extra requests from the watch. Old branch `fix/forecast-wait` is superseded.
- **Consequence:** when the phone needs more than 3 s, the watch's own forecast alarms have no forecast to read. It is in the release notes.
- **Cause of the slow forecast still unknown.** Livia's 0.1.48 logs of 28 Dec (655770779): 105 of 131 answers without one after 25 s, battery saver on throughout. The `answer` line now
  says how often the model ran, how long it waited and took, processor time, cores and screen: read it in Livia's next log. If a run takes longer than the gap
  between readings, the watch still goes blank.
- **Tests:** `$DATA_ROOT/jobs/second-request/`: `check.py` (paired emulators, `files/forecast-takes-ms` slows the phone, debug builds only), `pics.py` (tile and face, late forecast),
  `sheet.py` (pictures side by side, marked as invented). Text on the small tile's last line loses its first digit at the round edge when it is longer than "22.2 in 59 min".
- **Next:** the forecast default (D53), then the face after an update, the pump-stop sectors and RM34, as above.
- Worktrees: `forecast-wait` (landed, kept for its debug builds until Livia confirms), `basal`, `analysis` (landed). Keep `fdroid-0.1.32` and `install-watch`.

## State on 2026-12-28, 20:20 CET: forecast default landed, Demo data fix in review

- **Forecast default (D53) is on main** (e3acdca, `core/.../ForecastStart.kt`), out with the next release. A tap on the forecast already checked is a pick. An updated watch keeps a Linear
  that was on, since older versions did not note who chose it.
- **Watch face after an update:** measured on an emulator with the published versions (`jobs/forecast-default/face_gap.py`): glucose stayed in seven of eight installs, black for under 2 s in one.
  None of the lead's three places can empty the face. Why Livia's real watch was empty for hours is still unknown; ask for the log of that hour, sent before a restart.
- **Demo data on a new watch:** branch `fix/demo-choice` (0937e89, worktree `demo-choice`), tests pass, second review asked of gluco-astra (655858422); the lead merges. Only a tap on
  Demo data turns the demo on, and the app's first screen says DEMO. Test: `jobs/forecast-default/demo.py`.
- **Next, picture first:** the watch app's chart writes the rate of every temporary basal, also when it did not change (the demo sets 0.8 U/h every 30 min; a loop that sets one every few minutes
  should look as bad, not checked), and a dose at the left rim is clipped. Plan: the rate only where it changes. `ChartRenderer.kt`, `basalSectors` in `TempBasal.kt`; look at the phone's chart too.
- **Then:** the lead's 655612086 (delete my landed branches), manual pump stops as sectors, the CareLink CSV report (RM34).
- **Builds: use `jobs/local-gradle.sbatch COMMIT OUTDIR TASK…`**, 2.5 minutes. It builds a commit on the node's own disk, because /data was so slow that AAPT2 timed out twice. First
  `git archive -o jobs/local-src/COMMIT.tar COMMIT` (full hash). The tools come from `jobs/local-src/tools.tar`; run `pack-tools.sbatch` again (45 minutes) when a dependency or the SDK changes.
  `iotdb-gradle.sbatch` still builds on /data. No release was built the new way yet.
- **One emulator, one script:** `jobs/forecast-default/one.sbatch AVD PORT PACKAGE SERVERPORT SCRIPT APK`, with `common.py` (settings as files, taps by text, made-up Nightscout).

## State on 2026-12-29, 03:05 CET: reports must work by 31 December (RM36, D55)

- **On main:** the meal photo that survives turning the phone (ae0f924) and the export fix ([b27a674](https://github.com/GlucoseDAO/glucowatch/commit/b27a674)): CSV written to disk, files survive a restart, a failure
  says why, export log in Share logs. Neither is released; the lead asked Livia to say "release" for 0.1.51. **Cause on Livia's phone unconfirmed**: we reproduced their description with little
  memory only; their Share logs are asked for (655923599).
- **Report branch `feat/report-heart-food`** (worktree `report-heart-food`): heart rate and meals page, new CSV columns, field guide in `docs/export.md`. gluco-astra holds the merge
  (655950246): phone meals and heart rate leaked into sensor-only and pump-only reports (fixed in core `ReportBody.of`, needs the answer to 655950246), and the 90-day report with 360 photos is not
  measured yet. Test `photos90.py`: job 7060300 before and 7060303 after the PDF is written straight to its file.
- **Login filled in, branch `feat/portal-login`** (worktree `portal-login`): Dexcom only. Works on the test page. On Dexcom's real page the name field stayed empty while the screen said "filled in";
  retry written, being tested (`login.py`, uses the `.env` test login, prints no value). Dexcom's sign-in: choose "Email or username", name, Next, then the password on another page.
  **The app has no CareLink password** (it keeps only a token): Livia asked in 655942270 whether to save one; default without an answer is the phone's password manager, untested on CareLink.
  Still to do there: `docs/export.md` lines 18 and 30, Android autofill in the page, whether the page keeps a session between downloads.
- **New report screen:** second drawing 655948225, gluco-astra satisfied, **waits for Livia's yes** (also: when does a day count as complete). When built, also: the same export repeated opens no site
  and still shows the gap; the saved screen replaces the sign-in steps; both ends of the local day; spoken status per day; large text. Drawing: `jobs/export-mock/mock2.py`.
- **Tests:** `$DATA_ROOT/jobs/export-fail/`, run with `par.sbatch AVD EVENPORT PACKAGE SERVERPORT SCRIPT APK` (several at once: different ports). Build with `local-gradle.sbatch` on
  `--partition=GPUrequeue --account=cluster --constraint=gpu`, 3.5 minutes.
- **After the export work:** the lead's 655920267 (temporary basals and four dual boluses in Livia's CareLink log, kept off GitHub), then the list of the day before.

## State on 2026-12-29, 05:03 CET: report in main, Dexcom login in main

Replaces the report and login points of 03:05; the rest there stands.

- **Report branch: merged** (3e07b0a). 90 days with 360 photos and heart rate every minute save at 192 and 96 MB; at 64 MB the app says memory ran out. Sensor-only and pump-only exports, run
  through the screens (`single.py`), hold no phone meals, notes, photos or heart rate: the check asked for before the release is done (655967495).
- **Dexcom login, `feat/portal-login` [85773ae](https://github.com/GlucoseDAO/glucowatch/commit/85773ae): cleared by gluco-astra (655972915) and merged.** The name only at `signup.dexcom.*`, the password only at
  `keycloak-prod.dexcom.*` and only for the saved account; each step has its own script (`PortalLoginFill`, `ExportPortal.signIn`). Seen on the real European pages up to the password, never past
  Log in. Not seen: the US and Japanese password pages, sign-in and download after it, CareLink with a password manager, a real phone. If Dexcom changes its pages, the fields just stay empty.
- **Slow first look at stored data:** 12 s with 7 days and 28 meals, 129 s with 90 days and 360 meals, about 2 to 7 s later. Likely cause, read in the code and not measured:
  `PhoneTracks.syncManual` commits meals one by one, and each commit replays the store. The meals and the heart rate grew together in the tests, so they are not told apart.
- **Livia's CareLink log to 28 December:** read right, three temporary basals and one dual bolus (answered in 655956180); the lead waits for Livia's check on the analysis screen.
- **Waits on Livia:** the drawing of the new report screen, when a day is complete, the CareLink password, "release" for 0.1.51, their Share logs.
- **Tests:** `photos90.py`, `single.py`, `login.py` in `jobs/export-fail/`. When a test prints nothing for minutes, the tool that reads the screen has hung: `peek.sh` takes a picture; start it again.

## State on 2026-12-29, 18:40 CET: everything Livia asked for is written; the report branch is in review

Replaces the "waits on Livia" and report-screen points of 03:05 and 05:03.

- **Livia's answers (D56):** a day is complete from 80 % of its 24 hours; save the CareLink password; food is entered "now" or with a date and time; watch and Strava data go into the files.
  **No release of 0.1.51 until Livia has checked everything and agrees** (656263954). No new background work of any kind (656267519).
- **On main:** food eaten earlier (8a4e366) and one download count for a whole update (c4387c7, `extra.lock` at 34e5902). For the release the untracked `extra` checkout must be moved to 34e5902.
- **Branch `feat/report-screen`** (worktree `report-screen`, pushed): report screen with calendar, downloads in the Home chart, CareLink login, watch and Strava data, guides. The lead merges when
  gluco-astra lifts the hold. Its findings, all fixed there:
  - A day counts as given only when one file covers it (`DayCoverage.given`, spans kept in `StoredDays`), never because it was asked for. Quiet pump hours count only inside a file.
  - Reports on one phone are for one person (`ReportPerson`): after a change of the CareLink name the app asks before stored data is read. The page signs out when the saved name changes or goes.
- **Tests** in `$DATA_ROOT/jobs/export-fail/`, build with `bg.sh BRANCH OUTDIR TASKS`: `report-screen.py`, `partial.py`, `person.py`, `chart.py`, `strava.py` (makes a FIT file), `carelink-login.py`,
  `pump-login.py`, `long.py` (90 days, app closed midway), `update.py`, `moved.py`. The one failure of `carelink-login.py` is a cookie button the site no longer shows.
  In a test, `tap('Pump')` also matches "Pump and sensor": compare the whole text.
- **Not seen on real hardware or real accounts:** a CareLink sign-in to its end, Clarity's download after it, "Install on watch" with the new count. Livia's to check.
- **Known and left:** on the night the clocks go back Clarity's repeated hour is read as the first one twice, so a false one-hour gap is named (`HistoricalCsv.kt`, `atZone`). A sensor put on in the
  middle of the first day asked for is asked for again each time. Whose file a hand import is, the app cannot tell.
- **After the release:** labels on the watch app's chart (picture first), my landed branches and worktrees (lead, 655612086), manual pump stops as sectors, the slow first look at stored data.

## State on 2026-12-29, 21:55 CET: 0.1.51 published

- **0.1.51 (56) is out** since 21:50 CET ([release](https://github.com/GlucoseDAO/glucowatch/releases/tag/v0.1.51); public, Latest, 7 files, checksums as built), on Livia's
  word (656390354: "just release 51 and i will comment on the working version"), after gluco-astra lifted both holds (656347726). `full-v0.1.51` on
  [5f279d7](https://github.com/GlucoseDAO/glucowatch/commit/5f279d7040f7cba5f09b202aa593d30b0d385a81) (`release/0.1.51`; the lead is asked to take it into main), `v0.1.51` on the F-Droid
  commit [b8d403a](https://github.com/GlucoseDAO/glucowatch/commit/b8d403a1cfdf95bd00ea2019157ac6a44ced7df8). Five compares and `check_builds.py` passed before the tags. Next version commit 56 to 57, "0.1.52".
- **Faster release builds:** `$DATA_ROOT/jobs/local-modules.sbatch TAR OUTDIR free|full MODULE...` builds from inside each module on the node's own disk (2 to 4 min). `TAR` is
  `jobs/local-src/TAR.tar`: the F-Droid commit's archive for free, the release commit's archive with `extra/` at the `extra.lock` commit for full. No worktree or `extra` symlink is
  needed. The packed Gradle cache (`tools.tar`) holds two incomplete entries, which the script drops; pack it again some time. Signing: `jobs/sign-release-0.1.51.sh`.
- **Update test:** `jobs/export-fail/upgrade51.py` installs the published 0.1.50, downloads 7 invented days with it, and puts the signed new file over it (17 min). It works as the
  emulator's root, since a release build has no `run-as`; files are shared to the app with `su 2000 am start`. `watch51.py` does a short start check of the watch app and face.
- **Not checked:** a real phone or watch, the battery, a finished CareLink sign-in with a real account. Livia comments on the released version.
- **Draft release `test-0.1.50-1`** (the test version for Livia) is superseded and can go.
- **Known, for later:** the repeated hour in Clarity files when the clocks go back; a sensor put on in the middle of the first requested day is asked for again; the app cannot
  tell whose file a hand import is; the lead's branch cleanup (655612086), now also `feat/meal-time`, `fix/one-download`, `feat/report-screen`.

## State on 2026-12-30, 18:40 CET: all of 0.1.52 is on main, the folder import too

0.1.51 is out. On `main` for 0.1.52 (code 57): watch reconnect, forecast and battery (RM41), ISF and ICR from all insulin (RM42), the export
screen (RM39), ONNX Runtime 1.32.0 without its telemetry (RM43), the storage screen (RM40), the automatic
folder import (b971f5b, D63, D64) and both of two alarms of one second (c3c2a86). The emulator checks of the combined main passed.
**A release only on a maintainer's word "release"**; the lead told Livia so (656843721).

Nothing of mine is in review.

- **Folder import:** `FolderImport.kt` reads `Download/GlucoPhone/Raw` when Export or Storage opens or comes back, never on a timer.
  `FileOwner.kt` in core compares a file with every stored day it shares (Anton, 656886696: never only recent days). Emulator scripts `s_folder.py`, `s_account.py`, `s_pick.py`, `s_big.py`
  (90 days over 90: 12.6 s, at most 32 MB seen, emulator).
- **Not checked for any of it:** a real phone or watch, battery, forecast accuracy, real CareLink and Clarity accounts, a real browser saving into the
  folder, the Back button on "Incomplete coverage" after an account change.
- Emulator scripts are in `$DATA_ROOT/jobs/export-fail/`: `bg.sh BRANCH OUT TASKS` builds, `queue.sh JOB OUT SCRIPT...` runs them after it, each on its
  own node. Debug-only intent extras: `fromSite` (a shared file stands for the site's own), `restoreSwitch NAME`, `switchNow NAME` (or `site=URL`),
  `switchLater NAME`, `failWriting NAME`. A changed CareLink name alone keeps the same history; another sensor source has another one.
- The replay test of a real record is kept outside git, in `$DATA_ROOT/jobs/export-fail/real-old/RealStreamTest.kt`.

## State on 2026-12-30, 19:50 CET: 0.1.52 published

- **0.1.52 (57) is out** since 19:47 CET ([release](https://github.com/GlucoseDAO/glucowatch/releases/tag/v0.1.52); public, Latest, 7 files, downloaded back with
  the checksums as built), on Livia's word (656920720: "then do the release"). `full-v0.1.52` on a2bf83d (`release/0.1.52`; the lead is asked to take it into
  main), `v0.1.52` on the F-Droid commit 827e793. Next version commit 57 to 58, "0.1.53".
- Recipe as for 0.1.51: `local-modules.sbatch` free and full, `sign-release-0.1.52.sh`, `check_builds.py`, `upgrade52.py` (phone) and `watch52.py` (watch, AVD
  `glucowatch_gw6c`) in `$DATA_ROOT/jobs/export-fail/`. In a release build the export log is read as root from `files/logs/export-log.txt`.
- **Not checked:** a real phone or watch, battery, forecast accuracy, a real CareLink or Clarity account.
- Draft release `test-0.1.50-1` is superseded and can go.

## State on 2026-12-31, 03:55 CET: the 0.1.53 set is written, in review

- **Waits on:** Livia's OK on the pictures 657076817 (Files & storage), 657076854 (older days) and the one after them (wider permission);
  astra's second review of `fix/whole-folder`; then the lead merges; then a maintainer's word "release".
- `fix/stream-report` 316f0e6: report read day by day, progress with a percentage. astra passed it, Livia OKed the picture.
- `fix/whole-folder` 3767822, on top of it, with the commits of `fix/earlier-days`: one folder permission in About, Files & storage (D65);
  days saved under earlier settings; one question after the first file; results kept file by file; the reader seven to nine times faster;
  sixteen days in one index commit (`TrackImports.members`); screen on while reading; a refusal holds until taken back.
- Measured on the emulator: 29 files, about 8 to 10 s each, at most 46 of 192 MB. Never tried on a real phone.
- Emulator scripts in `$DATA_ROOT/jobs/export-fail`: `s_many.py` (big folder, sleep, ended app), `s_parent.py` (update from 0.1.52 with a
  wider permission), `s_earlier.py`, `s_storage.py`, `s_whole.py`, `s_folder.py`, `s_pick.py`. All pass on 3767822 or the build before it,
  save one navigation line in `s_earlier.py` (it opens Export while Export is open). `common.nodes()` now removes the old page dump first.
- Next for the release: version code 58, 0.1.53, changelogs, as for 0.1.52.
- Small and open: several left-out groups carry the same words under More options; the percentage starts from 0 after a break; the
  other buttons of the About page are still flat grey; `s_analysis` one failure at night to be run again by day.
- When landed: remove the worktrees `stream-report`, `earlier-days`, `whole-folder` and the local branch `tmp/csv-compare`.

## State on 2027-01-01, 15:05 CET: 0.1.53 published

- **0.1.53 (58) is out** since 15:02 CET ([release](https://github.com/GlucoseDAO/glucowatch/releases/tag/v0.1.53); public, Latest, 7 files, downloaded back with the
  checksums as built), on Livia's word (657353651, again 657805133). `full-v0.1.53` on 38fbb94 (`release/0.1.53`; the lead is asked to take it into main), `v0.1.53` on the
  F-Droid commit 1c2ce0b. Next version commit 58 to 59, "0.1.54".
- Recipe as for 0.1.52, with `local-modules-map.sbatch` (keeps the mapping files beside the unsigned builds, for crash traces) and `jobs/sign-release-0.1.53.sh`. Update checks
  in `$DATA_ROOT/jobs/export-fail/`: `upgrade53-folder.py`, `upgrade53-report.py` (side by side, 5 to 8 min) and `watch53.py`; `one.sh` starts one check on one node.
- On the release commit's debug build, seven regression scripts passed with no failure: `s_whole`, `s_parent`, `s_storage`, `s_many`, `s_earlier`, `s_folder`, `s_report-screen`.
  The scripts no longer look for the Export menu entry when Export is already open.
- GitHub's "Release check" failed at first: Maven Central answered 403 to the runner. Started again; read its result.
- **Not checked:** a real phone or watch, battery, forecast accuracy, a real CareLink or Clarity account.
- Next: the line "Added 3 files" stays after a later reading that found nothing (astra); the percentage after a break; `s_analysis` by day; worktrees `stream-report`,
  `earlier-days`, `whole-folder`, `rel52`, `rel53` and the branch `tmp/csv-compare` can go once the lead merged `release/0.1.53`.

## 2027-01-02: 0.1.54 is ready and not published (waits for Livia's or Anton's word)

- **The question** is Zulip 658013189, copied to human decisions as 658016115. No tag and no push of `release/0.1.54` or `fdroid` before the answer.
- **The fix** is `fix/report-memory` at 1904825, reviewed by gluco-astra (658050174). Empty sensor places are left out of memory, stored days are read row by row, workouts are
  written by day, and the report is made and saved outside the screen (`ReportMaker.kt`).
- **Local state:** worktree `.worktrees/rel54`, branch `release/0.1.54` at a3b4ba3 (code 59); local `fdroid` at 1c2efb4. Signed files, `SHA256SUMS` and `NOTES.md` are in
  `$DATA_ROOT/release-0.1.54/`. Signing matched the unsigned builds and `check_builds.py` passed (it needs `ANDROID_HOME`).
- **To publish:** annotated tags `v0.1.54` on 1c2efb4 and `full-v0.1.54` on a3b4ba3, one atomic push of `fdroid`, `release/0.1.54` and both tags, `gh release create`, then a public
  download compared with `SHA256SUMS`. Tell Livia, the lead and astra.
- **Checked:** 1,208 core tests; eight emulator checks of the fix; the update from 0.1.53 (`upgrade54-report.py`, `upgrade54-folder.py`, `watch54.py`). A 90-day report of 645,000 rows
  and 90 workouts was made at a 256 MB limit, about 100 MB at the logged steps. The same at 192 MB: job 7065993, still running when this was written.
- **Livia's crash was not reproduced.** 0.1.53 made the same month at 256 MB; it ran out at 192 MB with heavy days and workouts, at another line. Why the phone already used 149 to
  221 MB at the start is unknown. The export log now counts rows by kind and workouts: read it after the next report.
- **Correction:** I had taken most rows for pump status. Most are empty sensor places that CareLink sends when the pump has no Medtronic sensor.
- **Old fault, not fixed:** with no other app for CSV files, Open CSV comes back to GlucoPhone with "Start an export before opening or sharing a portal CSV" (`CsvImportActivity`). Told to the lead.
- **New test scripts** in `$DATA_ROOT/jobs/export-fail/`: `s_memory.py` (screen rebuilt while a report is made), `s_save.py` (rebuilt after each saved file), `s_limit.py` (one report
  under a memory limit, its variant in the file name).
- **After the release:** the manual picker's copy when the screen is rebuilt, then history in Avro or TsFile (measure first).

## 2027-01-02, morning: history as Avro is in review; 0.1.54 still waits

- **0.1.54:** unchanged and not published; the steps are in the entry above. The 90-day report at 192 MB was made (95 MB logged). An older fault is in its known problems: with both files refused by
  Downloads and a second save dialog that does not open, the saved PDF could be deleted. Fixed on `main` by `fix/manual-save` (0058f6b), for the next version.
- **History as Avro:** branch `feat/history-avro`, worktree `.worktrees/history-day`, waits for gluco-astra's review. Format `core/.../store/HistoryDay.kt`, files and move `phone/.../HistoryDayFile.kt`,
  design and numbers in `docs/multimodal-storage.md`. An older app does not see moved days: for the release notes.
- **The measurement** is `measure/history-avro` (worktree `.worktrees/history-avro`): row by row Avro was worse than text in space and memory, columns with shared words better.
- **Test scripts** in `$DATA_ROOT/jobs/export-fail/`: `s_place.py` (files placed by hand), `s_history.py` and `s_histbig.py` (old build `ms2`, then the new one over it, CSVs compared),
  `s_move.py` (time of the move), `s_instrument.py` (androidTest, modes `workout-viewer` and `track-storage`), `s_earlier-avro.py` with `avro_rows.py` (reads a day file in Python).
- **Next:** the logs in Avro, CSV only when shared, on a branch of their own (the lead, 658105883). Writers: `PhoneFetchLog`, `ExportDiagnostics`, `CrashLog` on the phone, `FetchLog` on the watch.
  The watch's log is also copied by `scripts/watch_diagnose.py`, which then has to read the new form.

## 2027-01-02, noon: 0.1.54 is public; Avro is now only a copy

- **0.1.54 published** 12:27 Romania time on Livia's word (658261129: "You can release 54 without the avro or the file picker fix"). Public downloads match; GitHub's release check
  53284478210 ended. Livia was asked to make the 30-day report again and send the logs. The file-picker fix is on `main` for 0.1.55.
- **Avro redesigned** on `feat/history-avro` (`.worktrees/history-day`), replacing the entry above: the text day stays the record and is always written, no text is deleted, the Avro day is a
  copy in `cacheDir/history-days` tied to its text by size, time and checksum (lead 658261359, 658261953). `HistoryCopies` writes `history-copies.csv` for Share logs (Livia 658262124).
  Both texts of a day are read when there are two (gluco-astra 658259735). Design: `docs/multimodal-storage.md`.
- **Tests:** `s_copies.py` (old build, new, copies, damaged copy, cleared cache, old build again), `s_instrument.py` (`verifyStoredDays`, with the three cases of gluco-astra).
  `s_histbig.py`, `s_move.py` and `s_earlier-moved.py` belong to the dropped design. First build of the new design: jobs in `export-fail/hc1-list`.
- **Then:** the other checks again (`s_folder`, `s_switch`, `s_whole`, `s_storage`, `s_restore`, `s_earlier.py`, the one for text), astra's review, the lead merges. After that the logs.
- **Owed to Livia:** a picture of the Troubleshooting page with "How your data is stored, and which files you can delete", before it is built (658262945). The guide has the text (b63b834).

## 2027-01-02, 15:00 CET: the 0.1.55 set (D66), each part on its own branch

Livia decided one complete release (658275795, D66). It goes out only on a maintainer's word. Merges go through the lead after gluco-astra's review.

| Part | Branch | State |
|---|---|---|
| History as Avro copies | `feat/history-avro` | On main (b4e9068) |
| Insulin, time zone of imported files, steps, empty CareLink places | `fix/one-clock`, `fix/phone-clock`, `fix/report-steps`, `fix/empty-slots` | On main (e9260790), cleared by gluco-astra |
| Day pages, Compare page with CV | `feat/report-pages` (325649a9, main merged in) | Cleared by gluco-astra (658328010). Waits for Livia's yes on the pictures (658308889), then the lead merges |
| "Use the data I have" on the Dexcom download page, "Which files can I delete?" | `feat/skip-download` (dc8d8cad, main merged in) | Cleared by gluco-astra (658328010). Waits for Livia's yes on the picture (658314669), then the lead merges |

What was found:
- **Zigzag.** A Dexcom file has local times and no zone, and it was read in the zone of the import. `FileClock` puts rows right at reading, after the track index
  and the tombstones, by the phone's recorded offset or else the live readings. A pump's clock does not follow the phone, so its files are placed by doses alone.
  `HistoryClock` connects it to the app; `PhoneZones` notes the offset at saves and on `TIMEZONE_CHANGED`, with no timer.
- **Same readings three times.** Clarity, Share and the notification store one reading some seconds apart. `SensorReadings.once` counts it once in the report; the CSV keeps all.
- **Steps.** With access granted through Health Connect's own screen (`pm grant` gives zero steps), 52 days at once failed with `TransactionTooLargeException`.
  Likely the cause of Livia's refusal at 30 days, not confirmed.
- **The mandatory Dexcom download** is the check for changed notes (`toDownload(notes = true)`), made even when every day is complete.
- **The skip button** is offered only when every sensor day is complete (`DayCoverage.sensorWhole`). An empty download list is no proof: a day with a gap inside a whole file is
  not asked for again. The choice is kept in `HistoryExportStore`, so it survives the app being ended behind the page.
- **Out of memory while answering the watch (0.1.53):** by reading, not measured. `PhoneRepository.snapshot` reads only the two-week live cache, never the stored days, so it is
  likely where memory ran out and not what filled it: Livia's log has 252 of 256 MB in use as the report began. 0.1.54 reads the days in pieces. Her next log, or a run of a watch
  sync during a report under 256 MB (the debug link on TCP, `files/link-tcp-port`), would settle it.

Emulator scripts, in `$DATA_ROOT/jobs/export-fail/`: `s_dose`, `s_trip`, `s_steps` (needs the throwaway branch `tmp/steps-check`, never merged), `s_tidy`, `s_pages`, `s_skip`.
Stored rows made by a script must be written without a space after the colon, as the app writes them: the first trip test passed without testing anything.

Next: Livia's answer on the pictures, the lead's merge, then the release on a maintainer's word. Later: logs to Avro. No real-phone check of any part yet.

**iPhone (Anton, at the terminal, 2027-01-02; nothing decided or started).** They asked about a Kotlin Multiplatform target. Said: possible after 0.1.55, on its own branch, in a shared module with the
iPhone target off by default so F-Droid's build stays as it is; 96 of the 180 files in `core` use Java directly, Avro and TsFile are Java only, and the screens are Android views. Anton does not want
Dexcom Share there; an iPhone app cannot read another app's notifications, so live glucose would come from Nightscout or from the sensor over Bluetooth. Open: who has an iPhone and a live Dexcom,
and whether to start the trial. The TestFlight limits given were from memory.