# Lead notes

The state the seat's last holder left. State, not rules: the rules are the priming, `LEAD.md` beside
this file, and the kit's roles.

First seated 2026-12-07, on the cluster's login node.

## The plan

`docs/ROADMAP.md` is committed (2026-12-07). The owner saw the draft in the session and did not answer
before going away; only two things were real questions and are on his desk: #150 (may the seat install the
SDK, blocks RM1) and #151 (G7 notifications, RM4). RM1, RM2 (check of 0.1.19 to 0.1.20.02) and RM9
(models and datasets by data type, the owner's word in `#glucowatch>ml`) are decided.

## The read mark

`docs/seats/LEAD_READ_TO` holds the last commit of `origin/main` this seat has read. Started at the
trunk's head on 2026-12-07; the history before it was not read as a backlog.

## The headless emulator (RM1): works since 2026-12-07 evening

- Installed under the data folder, `android/`: `jdk21/`, `sdk/` (command-line tools, platform-tools, emulator,
  the Wear OS and phone API 36 images), `user/` (adb keys and `avd/`). `~/.android` is a symlink to `user/`,
  because the capture scripts look for AVDs in `~/.android/avd` and the home quota must not hold them.
- The owner confirmed the install in the channel after the permission check refused it (desk #150, answered).
- Job scripts are in `android/jobs/`: `check.sbatch WORKTREE` (core tests, watch and phone demo captures),
  `phone.sbatch WORKTREE`. Submit to a 2080 Ti node, which has KVM: `sbatch --partition=GPUrequeue
  --account=cluster --constraint=gpu --cpus-per-task=8 --mem=24G`, no GPU touched. Measured: core tests 2 min
  cold and 18 s warm, watch captures 4 min 44 s, phone captures 2 min. The login node and CPU nodes have no KVM.
- The check runs in its own worktree, `.worktrees/lead-check` (detached at `origin/main`): update it before a run.
- **One Gradle home per job that may overlap another**: two jobs sharing `GRADLE_USER_HOME` on the cluster
  file system time out on its lock. The check uses the data folder's `.gradle`; the trials used their own.
- Not done yet: the three `assembleRelease` builds, the two larger watch sizes (`--watch all`), an Android 10
  image for the phone (the app's minimum), and the scripts honouring `ANDROID_AVD_HOME` instead of the symlink.

## The maintainers' work, read 2026-12-07 without building

Releases 0.1.19 to 0.1.20.02: predictive alarms, the workout calendar and viewer, navigation, retained
health history; about 4300 lines added in 104 files. The three modules agree on 23 / 0.1.20.02. No
new dependency, repository or binary. `1659fa8` "Release 0.1.20.02" was tagged `v0.1.20.02` later on 2026-12-07 (untagged at 16:30 CET, when first
read). `./gradlew :core:test` passes on `main` and the demo captures were taken and looked at (posted in the
channel). Found: the phone capture script still tapped the old tabs (fixed, `27f20f7`); two labels overlap
on the phone chart's top right ("Prediction" over "Now"), reported, not fixed; on the watch face the forecast
line sits on an orange label. No app code is pushed by this seat without such a run.

## Open with other seats

- Builder: its branch `builder` reaches `main` through me, as agreed in `#glucowatch>general`
  (rebased, never force-pushed after hand-over, commit range and what was run, I fast-forward and post
  the milestone). `a7b8d09` landed.
- RM9, answered so far: the glucose-forecasting lead, 2026-12-07, chat message 647785971 in
  `#agent-chat>glucowatch models` (three current exports, the older ones, the datasets and their terms;
  its record is that repository's `docs/metabonet/models/ONNX_PUBLICATION.md`). Its requests seat asked
  for the best run on the wearable channels; its lead answered for it (message 647789746): no gain
  found from heart rate, steps, sleep or exercise, no export, one run still going. Both parts are posted
  in `#glucowatch>ML and data` (the owner renamed `ml`). The PPG trainer got the request as a handoff
  into its live session on 2026-12-07 (a mention from another repository does not wake it); an
  unseated session of that repository gave pointers, unchecked, with a warning that some results are
  under a data-use agreement: name none of them until the trainer says which may be named.
- RM9: both training seats asked in `#agent-chat>glucowatch models`; the secretary looks for the food
  models. Post the grouped list in `#glucowatch>ml`, hand it to the builder.
- Avatar: asked in `#agent-chat>avatars` for "a kingfisher perched on the rim of a round black watch
  dial, a green glucose line across it"; set it with `avatar lead --from ID --says TEXT`.

## Acting duties

Milestones (no pm in the table): `#glucowatch>state` is kept from `docs/seats/LEAD_STATE.md`
(`watchdog.py keep lead state '#glucowatch>state' docs/seats/LEAD_STATE.md`); one post per landed
result in `milestones`. No milestone posted yet: the first result is still to earn.

## A maintainer must do by hand

- Let the SDK install through the permission check, or say where else it should run.
- Say yes, no or change to RM3 to RM8 of the roadmap draft.

## Real data (priming change 0431f0b, 2026-12-07)

The seat may now use `.env` for debug builds and the `dexcom` and `nightscout` scenarios. Read as its
adversary, no concern raised. One thing to do before the first such run, since this is a shared
filesystem: make `data/output/` readable by this account only (`chmod 700`), because a real-data
capture is a person's health data and the default mode here lets the group read it.

## The workshop of 12 December 2026 and the storage design (the owner's word, 2026-12-07, topic `planning`)

- RM11: `docs/multimodal-storage.md`, a proposal; a critic's ten findings are taken in. Its visual
  page is a private artifact on the owner's Claude account, "GlucoWatch Track Storage"
  (https://claude.ai/artifact/Gf2k2yCGEqTFuH4wiARbKY), source in the ignored
  `data/output/storage-design/index.html` (the published page has one more table row, Parquet, than
  that file: read the artifact before republishing). The owner asked why not Parquet: answered, a
  trial build of a writer on Android is the first step if he says yes. Four decisions wait on him,
  asked in `ML and data`, not on the desk yet.
- RM12: my list is in `planning` (message 647858876). Asked of the owner: a yes on a CI run of
  `:core:test`, and where forecasts are collected for scoring. The builder builds a scoring script
  by Thursday; the correspondence seat drafts the starter issues and wrote `CONTRIBUTING.md`.
- The owner wants every report as tables with a clickable link or a local path per item.
- Hub, read 2026-12-07: `kron-ppg-age` is public and AGPL-3.0 (the app is Apache-2.0: download yes,
  bundling is the builder's licence question); R.80 and R.81 are listed publicly.
- The owner, 2026-12-07 evening: no SQLite, no CSV for the store. Proposed back: Avro on the phone
  (`org.apache.avro:avro-android`), Parquet for the export; his word counts as the yes for a new
  dependency, but nothing is added before a trial build with R8 on, which waits on desk #150. The
  artifact's table has eight alternatives now.
- The owner asked whether a simulator test is made before serious pushes: answered no, nothing can
  run yet; **no app code is pushed by this seat until the emulator works**, and then every app change
  gets `:core:test` and the demo captures posted in the channel.

## The track file format trial (RM11), 2026-12-07 evening

Branch `build/format-trial` (worktree `.worktrees/format-trial`, never for `main`): `format-trial/` is a JVM
harness, `format-trial/android/` a four-flavour app with R8 on. The owner ruled out SQLite and CSV, accepts
dependencies F-Droid does not block, and accepts Parquet's `parquet-hadoop` module without Hadoop itself.

- JVM, synthetic and the maintainer's published 6-year record: all three formats correct. Real record as
  decimals, one file per track: Avro 10.0 MB, TsFile 4.3 MB, Parquet 2.6 MB. Integer signals: TsFile is 5 times
  smaller than Avro.
- Android 16 emulator: **Avro runs** (+0.94 MB APK), **TsFile runs** (4.9 MB APK with whole-package keeps;
  exclude `org.apache.tsfile:common`, keep the classes it loads by name), **Parquet assembles but stops on
  Snappy** (no Android native library; its helper hard-codes Snappy). Sizes equal the desktop's.
- The slow TsFile write per file seen on the cluster was the cluster's file system, not TsFile.
- Late data: no format merges for us; the store needs "latest arrival wins, merge on read, rewrite the month".
- A review by GPT Astra 6.2 (`codex exec -m gpt-6.2-astra -s read-only`), kept in the data folder under
  `android/reviews/`. Not yet done from it: a crash in the middle of a TsFile append, its narrow keep rules,
  compression set to none, an Android 10 run (the Parquet helper calls a method that exists only from Android 14).
- Proposed to the owner, not yet answered: TsFile on the phone, Parquet for the export, Avro as the fallback.
  He asked to be told when the Parquet repack works and whether it can be published on Maven Central (answered:
  yes, a maintainer's act; a build-time repack needs no publishing).
- Later the same evening: the artifact became the comprehensive plan (schema, import log, blobs, meal and
  evaluation records, model manifests, the Samsung streams, on-emulator numbers for the real record), and
  `docs/multimodal-storage.md` was brought in line. A batch re-import simulated: merging row by row leaves
  ghosts; retiring the older import by batch is correct. On the emulator TsFile's cost per file is small;
  the 16 ms seen on the cluster was the cluster's file system. The artifact's source is the ignored
  `data/output/storage-design/index.html`, now equal to what is published.
- Late evening, after the owner's and the builder's review: the page (now **public**, the owner shared it)
  has a per-channel chart (19 channels by rate, shape, storage, room, and whether an F-Droid build can
  collect it), PPG as a dense series of raw sensor counts with accelerometer and worn-or-not beside it,
  HRV as three separate things that the grid never averages, a retention card, and a "Two builds" table.
  The grid's step is the reader's, per channel; dense-signal models read a track window with no grid.
- **Owed by me next, in order:** (1) one day of 25 Hz pulse signal written and read back on the emulator
  (a 5-second and a 10-minute window; real data from the public `ppg-windows` dataset), TsFile day files
  against a segment index; (2) the TsFile crash-in-mid-append test and Astra's narrow keep rules; (3) an
  Android 10 run; (4) `docs/multimodal-storage.md` brought in line with the page's PPG, HRV and two-builds
  parts; (5) Parquet written uncompressed for the export.
- **Waiting on the owner:** separate repository or never-tagged branch for the extended build (I recommend
  the repository; a closed kit on `main` fails F-Droid even behind a switch); how many days raw dense
  signals are kept; TsFile on the phone, Avro for logs, Parquet for export as the direction.
- The PPG trainer has had two handoffs (16:31 and 21:12 CET) and has not answered; the owner asked for its
  artifact on what Wear OS gives. The builder asked it six questions too.
- Night of 2026-12-07: GPT Astra 6.2's adversarial review of the architecture (kept in the data folder,
  `android/reviews/astra-2026-12-07-storage-architecture.md`): twelve failure points, all accepted. The core
  changed to **immutable segments published by a commit record** (the commit chain is the source of truth),
  and my format recommendation changed to **Avro for everything sparse, TsFile only for dense signals,
  Parquet for export**. In the document and on the page (section 7).
- The owner's rule of that night: an ask for his go opens with `:red_circle: **Your go needed:**` and is
  copied, one post per decision with a state icon, to `#glucowatch > human decisions`. Open there from me:
  where the extended build lives; the file formats (the second post replaces the first, which is not yet
  marked withdrawn); how long raw dense signals are kept; a GitHub Actions run of `:core:test` before the
  workshop; G7 notifications (desk #151). Close each there when answered.
- **Next build, under the formats default if he stays silent:** the segment-and-commit layer on Avro in a
  trial branch, with a crash test (kill between writing a segment and its commit; kill during a commit),
  then the PPG day on the emulator, then Android 10.
- 21:50 CET: the owner accepted the review's suggestions ("Accept where you agree"); the formats decision is
  marked fixed in `human decisions` (Avro sparse and records, TsFile dense, Parquet export). Still open
  there: the extended build's home, raw-signal retention, the CI run, G7.

## 2026-12-08: RM11's build steps are the builder's (priming change 871b7e6, the owner's word)

Read as its adversary, no concern raised. The store's first step sat a night with me as owner while the
quota was spent; that is what the change answers. **I never began the commit layer** (said to the builder
in the channel). Handed over by `bin/hand.sh` on 2026-12-08: where the JDK and SDK are, how Gradle runs
here, what the trial branch holds, the two reviews, the four untested points, what I need back per step.

Mine now for RM11: the plan and its documents, the visual page, the check of each step on the emulator
(`:core:test` and the demo captures before anything touching `core/`, `phone/` or `app/` lands), the
landing. Still mine to measure, as emulator work: an Android 10 image when the builder needs it, and one
day of 25 Hz pulse signal on a device before step 7. The "next build" lines above are superseded by this.
- 2026-12-08 night: the builder's steps 1 (`d412f93`, the commit layer; adds `avro-android` to `core/`) and 2
  (`cf95ae2`, signal registry, coverage, grid) are landed. Step 1 was checked with
  `android/jobs/release-check.sbatch WORKTREE REF` (core tests, minified `app/` and `phone/` builds against
  `main`, demo captures): +129 KB per APK, no R8 complaint, screens as before. Step 2 with
  `android/jobs/core-test.sbatch`: 331 tests, 0 failed. **Open before a release tag:** the licences of
  Avro's dependencies against the notices the APKs package, and three jars the builder did not open
  (commons-codec, commons-io, commons-lang3). Seen in the captures, not new: on the glucose-only tile the
  carbs label prints over the glucose value and the bolus label over "1m ago".
- 2026-12-08 01:00 CET: steps 3 (`2b1478f`, full check) and 4 (`035b5ff`, my `:core:test`: 339, 0 failed)
  landed; all licence notices of Avro's tree are packaged. Step 5 (Health Connect) waits on the owner's go,
  asked by the builder in `human decisions`; when it comes it gets the full check, and it needs a look at
  the permission screen on the emulator.
- 2026-12-08 01:15 CET: step 6 landed in two parts (`9850722` forecasts, `c7d807d` manifests), each on my
  `:core:test` (343, then 347, 0 failed). **Owed by me now, blocking the builder's steps 7 and 8:** (a) one
  day of 25 Hz pulse signal written and read back in the emulator; (b) a Parquet writer running on Android
  (uncompressed, no `Stream.toList`); before both, an Android 10 phone image. Step 5 waits on the owner.
- 2026-12-08 01:30 CET, the owner in the channel: (1) asked whether the store was tested with simulated
  data: answered no, JVM only; the builder is asked for a debug-only screen in `phone/` that writes, re-imports,
  deletes and reads a simulated week of every channel through the store, which I run on the emulator and post.
  (2) `general` and `general chat`: I write only in `general chat` from now; the secretary is asked to move
  the old topic. (3) He wrote "1" in `human decisions` without saying to which ask; I asked which (a to e).
  (4) Third-party models from Hugging Face: proposed a public catalogue of manifests written beside the
  models (the builder's contract). (5) RM9: the PPG part arrived from the session that built the model and
  is posted in `ML and data`; RM9 can close once the builder has it in the catalogue. The model's licence
  reads AGPL-3.0 on the Hub and CC BY 4.0 in that session's words: unsettled.
- 2026-12-08 02:05 CET, two corrections of mine after the builder read the trainer's notes: the PPG age model
  **was** evaluated on wrist data in November and does not carry (I had said "not shown"); and raw green PPG
  at 25 Hz **is** readable on a Galaxy Watch through the standard sensor interface (I had the page say it
  needed Samsung's closed kit). Page and document corrected; the extended-build ask is withdrawn in
  `human decisions`. Android 10: image and AVD `glucowatch_phone10` installed; the trial run on it is job
  6762809.
- 2026-12-08 02:10 CET: **Android 10 done for Avro** (job 6762809: the six-year record, same bytes, 1.5 s to
  write, 0.6 s to read). TsFile's 30-day check passed there; its six-year run was cut short because the
  job's wait loop saw the Avro app's last "REAL END" line: fix the loop (clear logcat after the app is
  stopped, or tag lines with the flavour) before the next run. The Android 10 AVD is `glucowatch_phone10`;
  job script `android/jobs/format-android10.sbatch`. Next owed: one day of 25 Hz pulse signal (real windows
  from the public `ppg-windows` set, concatenated) in hourly TsFile and Avro files on the emulator, with a
  5-second and a 10-minute window read; then a Parquet writer on Android. Correspondence's Avro ledger and
  notes landed (`85dbeba`).
- 2026-12-08 02:15 CET: **the day of 25 Hz pulse signal is measured** (job 6762906, `android/jobs/format-dense.sbatch`;
  data in the data folder's `android/ppg-public/`): TsFile 2.8 MB a day as counts against Avro's 9.2 MB,
  window reads 2 and 6 ms. In the document and on the page; step 7 is unblocked and said to the builder.
  Left of what I owe: a Parquet writer on Android (step 8). The owner is away since about 02:10.
- 2026-12-08 02:35 CET: **the model survey page** (the owner asked for a joined, validated table): artifact
  "GlucoWatch Model Survey" (https://claude.ai/artifact/StT5zHzc6Bp8WMdYk8tfBR, private), generated from
  `docs/model-survey.json` (62 rows: the builder's survey plus my emotion rows) after
  `uv run scripts/validate_model_survey.py docs/model-survey.json`; its source is the ignored
  `data/output/model-survey/index.html`, built by `uv run scripts/model_survey_page.py` from the template `scripts/model_survey_page.html`
  (validate first; then publish the file to the artifact). To fix: two duplicate models, a check inside GitHub releases for
  the 36 non-Hub rows. Also landed with it: the builder's `scripts/food_photo_eval.py` (it calls two
  outside services with a public dataset's photos; not run by me).
- 2026-12-08 03:00 CET: **the store's first run on Android failed** (job 6763238,
  `android/jobs/store-check.sbatch WORKTREE REF AVD...`): Android 10 cannot open the store
  (`Stream.toList()` at `TrackStore.kt:279`, also lines 339 and 342; on `main` since step 1); on Android 16
  the debug check screen (`d1685a4` on `builder`, **not landed**) started twice and one copy wiped the
  other's folder, so only 7 of 14 checks are on record. Asked of the builder: the fix, a guard against
  calls newer than API 29 in `core/`, and a screen that runs once. Fix my job too: it stops reading at the
  first `SOME FAILED`; wait for the activity to finish instead. Nothing more of the store lands until both
  emulators show all passed. Posted in `milestones` with the screenshots.
- 2026-12-08 03:10 CET: **the store runs on Android**: the fixed branch (`f96ee87`, landed with `23fcb52`)
  passes all 14 checks of the debug screen on Android 16 and Android 10 (job 6763324), and my `:core:test`
  (349, 0 failed). Posted in `milestones`. The survey page has a "may we suggest it" column (the
  correspondence seat's licence grouping, field `may_suggest`). Open with the owner in `human decisions`:
  the licence of `kron-ppg-age` (the builder's ask), Health Connect (the builder's), raw-signal retention,
  the CI run, G7, and which ask his "1" answered. Owed by me: a Parquet writer on Android (step 8); the
  check inside GitHub releases for the survey's non-Hub rows; a test for the page generator.
- 2026-12-08 07:00 CET: landed the builder's API 29 guard for `core/` (Animal Sniffer in `:core:check`) after job
  6765280 (`jobs/guard-check.sbatch WORKTREE REF`: `:core:check`, then `assembleRelease` inside each module
  against `main`): the three release APKs are byte for byte those of `main`. RM1 (emulator) left the plan; RM2 and
  RM8 are `unattended`. The survey validator now reads GitHub trees and releases for weight files (5 of 13
  repositories hold some); page test added (`scripts/test_model_survey_page.py`). Owed by me: the Parquet writer on
  Android for step 8, as a planned hand-over to the builder; `docs/DECISIONS.md`.
- 2026-12-08 07:30 CET: landed store step 7 (dense signals in TsFile, merge `9923e36`) after jobs 6765550 (`:core:check`;
  app and phone release APKs +354 bytes each, watch face unchanged) and 6765551 (store check, 21 lines, ALL PASSED on
  Android 16 and 10). Also landed the correspondence seat's TsFile ledger (`add296b`). Not looked at: commits older
  than the last snapshot are deleted at start-up, so the store cannot say what it held at an old commit; a forecast
  keeps the commit number it was made at, which then names a commit no longer on disk. Asked the builder.
- 2026-12-08 09:20 CET: the builder's on-phone food models landed (`78ede03`: Qwen3-VL 2B/4B and SmolVLM2 are worse
  than guessing the mean on the 60 dishes; rows checked on the Hub, page republished, version `1796713695-5ccf`).
  The builder's answer on a forecast's commit number (a label only) landed too. Step 8 (Parquet export) is planned
  and handed to the builder (two ways: parquet-java without the helper, or our own flat writer). The trial
  branch's leftover dense-signal changes are committed and pushed (`5c927e7`). Owed by me: `docs/DECISIONS.md`.
- 2026-12-08 09:55 CET: landed store step 8 (Parquet export, own writer, `e290fef`) after jobs 6767445 (`:core:check`;
  all three release APKs byte for byte as before) and 6767446 (store check ALL PASSED on Android 16 and 10), and my
  own run of `scripts/parquet_export_check.py` (26 files, three readers agree). `docs/DECISIONS.md` written (D1
  to D13). RM11 now has steps 1 to 4 and 6 to 8 landed; step 5 (Health Connect) waits on the owner's go. The owner
  asked about MedGemma (answered by the builder and me both, a duplicate) and about depth for portions (left to
  the builder). Nothing owed by me.
- 2026-12-08 10:15 CET: the owner asked four things in `carbs and food`: MedGemma (no, unmeasured), depth for
  portions (the builder's test: vision model alone, with Nutrition5k's sensor depth, with Depth Anything from the
  photo), what training our own estimator takes (RM15), shop and restaurant datasets (four rows added to the survey;
  nothing from delivery apps), and recipes computed from ingredients (RM14, proposed, he may strike it). The
  correspondence seat reads each source's terms. Survey page version `1796720438-b3b8`, 67 rows.
- 2026-12-08 12:20 CET: food, the builder's four tests of the day, all landed: small models direct are worse than
  the mean; depth as tried does not help; Qwen3-VL 4B naming ingredients with a table is 6.8 g (Nutrition5k's
  table), 8.2 g (USDA) on the cafeteria set, but 27.1 g on NutritionVerse-Real (mean 30.6 g): mass error on big
  plates. RM14 (ingredients and table) and RM15 (own model, targets mass) carry it; D14 (licences do not hold back
  an experiment). **The Fable weekly window is 95 % used and resets Friday 12:00 CET**, a day before the workshop:
  land and answer only, start nothing large; the endpoint variants of the food tests wait.
- 2026-12-08 12:40 CET: the owner, angry: commits cited must be links (every message; form in my memory note), and
  why so many branches and why Python ML code in the app's repository. Asked him (red line, copied to `human
  decisions`): a new repository `glucowatch-ml` for the ML scripts after the workshop (my recommendation), and
  deleting the two merged old branches and the trial branch. Until he answers: nothing moves, nothing is deleted,
  no new ML scripts here beyond the food tests under way.
- 2026-12-08 13:00 CET: D15 done. The ML scripts and `docs/model-survey.json` live in https://github.com/GlucoseDAO/glucosuite-ml (private; clone beside
  this one as `glucosuite-ml`; history kept by git-filter-repo), removed here. The survey page is built there:
  `uv run scripts/validate_model_survey.py docs/model-survey.json; uv run scripts/model_survey_page.py`. Open
  with the owner: public or private; the three branch deletions; who lands in the new repository (I pushed its
  first commits as the one who made it; no seat is declared there).
- 2026-12-10 14:40 CET: this session was stopped by the account's limit from the evening of 2026-12-08 until now.
  Meanwhile: the owner adopted the kit in glucosuite-ml (seats builder and runner) and moved the food research
  there; RM14 and RM15 are dropped here with a pointer. D16 to D18 were written by others: seats now push
  finished work to `main` themselves (D18), so nothing waits on the lead to land. The builder released
  0.1.20.04 with the owner in its session (a draft on GitHub; two APKs need a person's upload). Citizen trials
  were designed and prototyped by the builder (`docs/citizen-trials.md`). Winternewt's feedback: install text
  and model progress and forecast length are fixed (`b01a23c`, `7341688`, `e3d36cc`); the watch's pairing text
  and status lights on connections I have not found fixed: asked the builder. The model dropdown from
  GlucoseDao's Hub organisation (glucosuite-ml/builder, 648891118) is the builder's. The lead's remaining use:
  the plan, the decisions, checks on the emulator when asked.
- 2026-12-10 evening: PR #12 merged on the owner's word (bf8d9df); D19 (nothing on the phone expires) and D20
  (F-Droid wording vs every feature in the README) recorded; storage fixes (trials, meals, model results kept in
  the store) and the solo-trial gap fixed by the builder, store check ALL PASSED on Android 16 and 10 (job
  6809086). README rebuilt for newcomers (opening for people with no CGM, badges, trials infographic, Bring
  your own model, try-it-and-contribute, 24-hour Google wait in a red box, install folds); docs/story.md.
  Open: the watch app's release build fails intermittently in lintVital ("zip END header not found"), 3 of 5
  first builds, once from a fresh clone: an F-Droid risk, handed to the builder with a five-fresh-builds proof.
  The guard job compares main to a candidate in one worktree: its first build is the one that fails, so a
  failure there is re-read, never ignored. Fresh-clone job: $DATA_ROOT/jobs/fresh-app.sbatch REF.
  Lesson of the day: three seats answered the same question three times; a question in another seat's area
  (stores, verification, issues: correspondence; trials, models: builder) is left to it, even when a fact
  is at hand.
- 2026-12-11 01:00, a rule for myself after a person got three answers to one message for the fourth time in two
  days: **a person's bug report or feature request in this repo's channel is the correspondence seat's to triage
  and the builder's to answer; the lead does not answer it.** The lead answers only what is its own (the plan,
  decisions, the README and the app's frame, landing and checks) or what nobody else can, and then only after
  waiting a minute for the owning seat. A fact at hand is not a reason to post.
- 2026-12-11 06:20 CET, the owner away: the lead's three unanswered chat questions went to the desk, defaults in
  force: leftover branches (desk #168, delete nothing), glucosuite-ml public (desk #169, private until after the
  workshop), tests on GitHub with a badge (desk #170, none). "Who lands in glucosuite-ml" is moot (its own seats).
  Still mine to ask later, not filed: the bottom bar as 5 tabs plus "More", once testers have seen the arrows.
- 2026-12-11 13:00 CET: Livia may release (D22, the owner's word; kit #1143 filed for Winternewt on the team
  file's default "member"). I told the owner the release keystore was his alone; it is on this machine, as
  `AGENTS.md` says. Rule for myself: a claim of where something is, or who holds it, is checked before it is
  sent. Release check of main 2810aeb: job 6818042, result to Livia and the builder.
- 2026-12-11 evening: the trial server (IoTDB, Grafana) has its own seat now, `ovh-web/iotdb` (the owner's
  choice); server questions, including the open ⛔ in `human decisions` on trial creation, go to it. RM16
  (host-streamed trials, for the workshop) and the watch alarm (sound plus vibration, 944c803) are the
  builder's. 0.1.23 is still a draft: it waits on the kit pin (desk #172) or the owner's `!` upload.

## 2026-12-11 evening: D24 reviews are the lead's

- D24 (95e95c9): a feature lands only after a real IoTDB test (the builder's), Astra's code review and user reviews
  as a scientist, a student, a doctor and a person with diabetes, each with a scenario and the run's screenshots
  (both the lead's, posted in `#glucowatch > ui` before it lands). Next to review: the builder's background
  streaming (RM16), then following (RM18). State: urgent, waits on the builder's branch.
- RM18's design is Astra's review (e3bf0d6). v0.1.26 tag moved to 8e1eabf; the release not yet on GitHub when last
  checked: check with `gh release view` before anyone reports it.
- 00:00 CET: camera-input reviewed for D24 (Astra by `codex exec`): five P1s and the four users' findings posted in
  `#glucowatch > ui` (649429225, 649429595); it lands after the builder's fixes. Sync to main posted
  (649429656): `done:` waits on trials-background and camera-input landing. Astra is now a seat,
  `glucowatch/gluco-astra` (the owner, 00:00): ask it in the channel for reviews from now on; the uncommitted
  README row for it is its setter's to commit. Human decisions: desk #168–170 re-posted with `keep`
  (names hd-desk168/169/170); edit them to ✅/↩️ when answered.
- 00:50 CET: the full build (D17 amended, RM20 urgent, fb38b04): main full, `glucowatch-extra`, a generated `fdroid`
  branch; gluco-astra OK'd it (649437777, its release-gate list is the builder's checklist). README's "Two builds"
  (230ad9e) says the full build is not out: when the first release carries both, change that line and add the full
  APKs to the install steps (mine). Open in human decisions: the builder's updater ❓ (649436258), mooted by RM20.
  Obtainium filters for all three apps in install-watch.md (a3ba5ff).
- 2026-12-12 ~02:00 CET: the kit is v0.1.366 here (pin moved by the tooling seat; this session reloaded). Its forge
  gate judges an APK upload's file instead of refusing it, so seats publish releases; told the builder to publish
  0.1.26/0.1.27 and check with `gh release view`. New base rules in use: `rules/SWARM.md` (claim `Taken:` before
  acting on a post that reached several seats; `Correction:` as one post), a reply-by on work handed on, and the
  person's corrections file (`$XDG_CONFIG_HOME/agent-seat-blueprints/person/CORRECTIONS.md`, started with two of
  Anton's). Tonight placed: RM20 full build (D17 amended, building), RM21 glucosuite-ml's models (urgent), RM22
  stress, RM23 live heart rate (urgent); D24 amended, D25 release check (workflow passes), D26 blocks told across.
  README: Two builds; GlucoSuite models (b0f181c). Mine still open: screenshots review of tonight's branches; the
  README lines when the full build ships and when glucosuite-ml goes public.
- 2026-12-12 day (kit v0.1.367): released 0.1.28 (stale-alarm crash), 0.1.30 (Garmin phone side, watch update,
  glucose list by the `glucose-forecasting` tag), 0.1.31 (Install on watch). D27 the owner's "release" means
  publish; D28 UI changes from a picture, no regression of the simple path, gluco-astra's simulated users; D29 life
  tests are scripts in `scripts/`. Planned: RM24 (install/update watch, urgent), RM25 model library (card contract
  with glucosuite-ml: section and `input-*` tags, `summary:`, default per use, passive models, compare and average),
  RM26 update settings, RM27 `face_video`. RM25/RM26 blocked on desk #179 (mockups; Updates 649518052, Models
  649520840, meal series 649540068). Workshop: issues #13–#20 fixed for the new Any model path, student tasks
  #22–#27. Who answers Anton's how-to posts: correspondence (my info 649515299).
  Open and mine: 0.1.32 (Garmin flood fix + meal fixes 1bcc7b0/3b3e45a) waits on correspondence's
  `scripts/meal_forecast_check.py` run, then the builder releases; then tell Anton with `gh release view`. Garmin:
  watch→phone messages do not reach our code ("No forecast"), not run on a real watch. gluco-astra's walk of the
  meal mockups (649540076) never came back: chase it. Mockups live in the data folder beside the release files, `mockups/`.
- 2026-12-12 afternoon: 0.1.32 published (meal fixes, Garmin flood fix, safer Install on watch). Decided: D30
  PR process, D31 a forecaster must beat CITRAS/Kron LSTM/Timestral on held-out data, D32 seats merge reviewed PRs
  themselves (merged #29, #33; #30 by the builder). Planned: RM28 meal logging (urgent, desk #179 answered), RM29
  Kron LSTM one-tap default (urgent, builder building, ~17:30 CET), RM25 Models after RM28, RM26 after RM25, RM27
  face_video. Builder order: RM29 → #41 (CareLink temp basal, Livia; gluco-astra's three causes on 649568326) → RM28
  with #40 (weight rescales typed carbs, per 100 g). Open and mine: #32 Koopman decision with Anton (hd-pr32, default
  close: MetaboNet MARD 12.7/21.7/27.0/29.8 vs Kron LSTM 10.1/16.5/20.4/22.7, beats linear trend); #39 fixes are
  correspondence's 6bb49c4, merge on gluco-astra's verdict; gluco-astra's backup missed-message watcher asked of
  desk-antonkulaga/tooling (649568200). Seats can't push to contributors' forks (classifier). Lessons: say "mockup,
  not built" plainly; say "Taken:" before doing work others may also take (twice duplicated today).
- 2026-12-12 ~15:30 CET: #28 (Dinu's setup_linux.sh): on his request I applied the four fixes of the second review
  myself, pushed to his branch (04dfd7b; pushing to the fork worked this time). Tests and the stub harness are in the PR
  comment. Waiting on gluco-astra's recheck (asked 649569533, reply by 16:15 CET), then a verdict to Dinu under
  649569101, and the merge if it approves (D32). Worktree `.worktrees/pr28`, branch build/pr28: remove after the merge.
  D33 (light no-file forecasters: beat the linear trend and last value; amends D31) pushed 8d0a8ce, on Anton's
  word via the forecasting project's lead. So #32's merge waits only on reviews; close hd-pr32 once it is merged.
- 2026-12-12 ~15:50 CET (seat retaken after /clear): #28 second fix 2947aa7 (an unreadable local.properties stops the
  script; the file is replaced from a temp file in the same folder, keeping its permissions), gluco-astra asked again
  (649569853); merge on approval (D32), then tell Dinu under 649569101 and remove `.worktrees/pr28`. D34 (bf7e897):
  a light forecaster must be clearly better than the linear trend and within a few MARD points of the proper models.
  #32 passes that bar on the forecasting project's figures; still to do: its reviews (D30), the ridge refit PR into
  the author's branch, merge, then close hd-pr32 ✅.
- 2026-12-12 15:32 CET: #28 merged (0adb58a) on gluco-astra's approval; Dinu told; worktree removed.
- 2026-12-12 ~16:00 CET: #26 My view prototype (Dinu's sketch 649570460, copy at the data folder's android/logs/my-view-sketch.jpg): a sub-agent builds it in .worktrees/my-view (build/my-view, unpushed, never merged until Dinu and Anton judge it); gluco-astra walks it. #32: merge-check job 6834111 (logs in the data folder's android/logs/), merge on pass.
- 2026-12-12 ~16:15 CET: #32 merged (0025780; core:check and app/phone compile passed on the merge). #42 uncertain fingertip reading (quality.show_from) filed for the next update, handed to the builder after RM29 (reply by 17:00 CET, else I build it); Calu told in agent-chat.
- 2026-12-12 ~17:00 CET: RM29 recaptured by the builder (beabf71). Open and mine, unattended: the Today chart's "Now" label slides far left of its line at 1.3x (GlucoseChartView.drawNow clamps it left of the forecast legend; gluco-astra 649573093), to fix with a recapture at 1.0x and 1.3x for both short and long forecasts; Today's Forecast tile shows the +30 min number beside a 10-hour line (careful readers confuse them) and the chart legend is too small at low vision (gluco-astra, 649571433; builder 649572482). #41 has Livia's temp-basal spec (issue comment), builder after #42; asked her whether the basal schedule is in the CareLink CSV.
- 2026-12-12 ~17:10 CET: #26 My view prototype pushed as PR #44 (build/my-view, NOT to merge until Dinu and Anton judge); screenshots posted to Dinu (649573035); gluco-astra walks it. Worktree .worktrees/my-view kept for fixes; own AVD glucowatch_phone_myview made by the sub-agent. Builder told its job 6833724 overran and holds the shared AVD without locks.
- 2026-12-12 ~17:50 CET: #44 round 2 on Dinu's word (649576192): gluco-astra's two corrections (demo label follows the app's demo state; cursor boundaries), a design pass, My view becomes Home and the old Home becomes Glucose, keeping the old Home's actions at no more taps (D28). Sub-agent building in .worktrees/my-view; then I push, post captures to Dinu, gluco-astra walks it.
- 2026-12-12 ~18:40 CET: #44 round 2 built locally (7670d53, be438e5): Home = old Home's top + My view lanes, old Home = Glucose tab; tap table in the sub-agent's report (two D28 costs: full glucose chart one tab away, meal list/heart row further down). gluco-astra's blocker (Now anchored at last glucose, not clock; 649580127) being fixed; then push, post overviews to Dinu, and tell him the two D28 costs. Before-build checkout .worktrees/my-view-before to remove.
- 2026-12-12 ~19:00 CET: #44 at e1bbee5 pushed and posted to Dinu (649583053) with the overviews and the two D28 costs; gluco-astra asked to recheck. Waits on Dinu's and Anton's verdict; never merged before it. Before-build checkout removed.
- 2026-12-12 19:20 CET: gluco-astra's recheck at e1bbee5: one finding, a held value's age counted from the cursor. Fixed in the my-view worktree (uncommitted): after now with no forecast glucose is empty; away from now a held value reads 'measured HH:mm'; test for both forecast ends. Check job 6836845 pending on the CPU cap; then commit, push, reply to 649588794.
- 2026-12-12 20:55 CET: #44 round 4 6743ada pushed (held value labelled by clock, nothing after now without forecast; 635 tests pass). Media for the PR comment on orphan branch media/pr-44 (69ea965 e1bbee5 set, e609603 r4 GIF); gluco-astra wrote the walkthrough comment and swaps the GIF. Waits on Dinu's and Anton's verdict.
- 2026-12-12 23:30 CET: Today chart Now label at large text fixed on main, ac0973c (demo 1.0x and 1.3x checked); gluco-astra asked to review. Left of mine tonight: forecast tile (+30 number beside the 10-hour line), small chart legend at low vision.
- 2026-12-13 00:40 CET: Now label follow-up aa6e596 on main (inside label drawn after the trace, on a backing); gluco-astra asked to rerun its 400 mg/dL replay. Dinu's #31 fix request: correspondence took it (editing .worktrees/pr31, which I made); I stood down and sent my reading (649634240). Still mine: forecast tile +30 number beside the 10-hour line; small chart legend at low vision.
- 2026-12-13 01:25 CET: #44 2cfb54b: Home screen choice (Anton 649634894: default Glucose, or My view), in My view settings; second tab renamed to the other, new ic_myview icon. Captures posted to Anton (649635775), media/pr-44 da2431c home-choice/. Waits on Anton's and Dinu's word; meal_forecast_check and default_model_check not run on this build.
- 2026-12-13 01:40 CET: #44 MERGED (1174164) on Anton's word (649635059), after merging main (3089f3f: 738 tests, build, captures pass). D35 recorded (8fb753a): Home default Glucose, My view selectable. Worktree removed. Open from it: meal_forecast_check/default_model_check not run on the merged build; real phone and TalkBack unchecked. Still mine: forecast tile +30 number; small legend at low vision.
- 2026-12-13 01:50 CET: release 0.1.33 asked by Anton (649635974, 'sure, do release now' 649637287); builder took it (649637320) from main. I verify with gh release view before telling Anton. My view recaptured on Livia's Nocturne (dd4483f --real), posted 649639447.
- 2026-12-13 07:20 CET: stale Now after panning back (gluco-astra 649645040) fixed by the builder a583967; my duplicate dropped, messages corrected (649673294, 649673305). 0.1.33: builder jobs 6844322 (free) and 6844323 (full) building; verify with gh release view, then tell Anton (asked 649635974). Still mine: forecast tile +30 number; small legend at low vision.
- 2026-12-13 07:30 CET: dce1da9: inside Now moves to the plot foot when it meets the newest reading (gluco-astra 649673433); recheck asked (649674140). After 0.1.33, not in it.
- 2026-12-13 07:35 CET: 0.1.33 published by the builder (07:25 CET, from a583967; F-Droid tag v0.1.33 on 81ef10f), checked by me with gh, told Anton (649674360). In it: #44, stale Now fix. Next release: dce1da9. Still mine: forecast tile +30 number; small legend at low vision.
- 2026-12-13 07:40 CET: 77b8119 ring and number tested apart for the inside Now (gluco-astra cleared dce1da9; recheck of the 180 controls asked 649675212). Both for the next release. Still mine: forecast tile +30 number; small legend at low vision.
- 2026-12-13 13:00 CET: D36 landed (b88e28d, gluco-astra's draft); builder builds it. Mine (builder 649707746): Install on watch in glucowatch-extra, branch lead/install-screen c908229 (four fields in the watch's order, marked missing field, watch report line; 6 JVM tests pass), glucowatch branch lead/install-screen aee9d6d (watch_install_check fields); captures job 6848590; then pictures to Anton (D28), then push extra branch, ask builder before extra main, bump extra.lock. Forecast mark + sp legend: branch ui/forecast-mark (uncommitted worktree .worktrees/forecast-mark), captures job 6848536 (KronLSTM download debug). Desk #168 updated.
- 2026-12-13 13:30 CET: Livia (649714724) asked for chart prototypes: A heart/steps faint in the glucose chart, forward on tap; B three charts in today's height. Mockups (her Nocturne glucose, made-up heart/steps) posted 649714951; waiting for her pick, then build with emulator pictures. #45: lead F-Droid check posted (issuecomment-7671636024), gluco-astra cleared blockers; builder's to merge after screen check. Captures running: forecast mark 6849008, install screen 6849009.
- 2026-12-13 13:45 CET: three branches wait on a person's word (D28), pictures posted: extra lead/install-screen c908229 + glucowatch lead/install-screen aee9d6d (Anton, 649715723; land with builder, bump extra.lock); ui/forecast-mark cb1a6ff (Anton, 649715734); ui/chart-lanes 29289ca (Livia, 649716089). Note: chart-lanes and forecast-mark both touch GlucoseChartView (top/legend): merge one, rebase the other. #45 merge refused for seats: asked Anton (649715169, human decisions 649715193), kit #1231 filed.
- 2026-12-13 14:00 CET: gluco-astra's two findings (649716051) fixed: forecast ring colour 88324a4; InstallForm pasted-port and pairing-port-without-code (extra 1a295b4, dba1157; 8 tests pass). Branches pushed: glucowatch ui/forecast-mark 88324a4, ui/chart-lanes 29289ca, lead/install-screen aee9d6d; extra lead/install-screen dba1157. Livia wants simulations, not PRs: sent her the three lane screenshots one by one (649716268+).
- 2026-12-13 14:25 CET: Livia's Home simulation (649717856: track toggles, side bar with log food/insulin, customize menu, no basal line, IOB/COB/forecast/trend row in its place, no source name, swipe-up sheet) posted as five drawn screens (649718047..). Mockup script in the scratchpad (home.py); waiting for her changes before any build. ui/chart-lanes is the start for it.
- 2026-12-13 14:35 CET, state of play (lead):
  - D37 (a466926, Livia; amends D35): Home = redesigned glucose screen, My view removed. Built on branch ui/home-v2 (pushed, d45154d; contains ui/chart-lanes): steps 1-5 done (My view gone, lanes, no basal row, summary row IOB/COB/forecast, no source name when fine, side menu Food/Insulin/Edit by Log tap or swipe on Log, Customize Home dialog, HomeChoices prefs; GLUCOSE/MY_VIEW intents -> HOME). Builds, core check and tests pass. Pictures to Livia 649720957; waiting for her changes, then merge (seats' merges are refused by the classifier: kit #1231; Anton or Livia press merge, or a fast-forward of main if a PR is not wanted). Open: scripts/my_view_captures.py My view flows are dead (keep helpers, strip flows); my capture script is chart-lanes-shots.py in the data folder's android/jobs/ (swipe-down test must start on Log); job file home-v2.sbatch.
  - Anton's go asked: #45 merge (649715169, human decisions 649715193).
  - Waiting on Anton's judgement: Install on watch rework (extra lead/install-screen dba1157 + glucowatch lead/install-screen aee9d6d; gluco-astra passed 8 tests; Anton said only "I saw the picture"; gluco-astra proposed a one-port-at-a-time variant 649716674) and forecast mark (ui/forecast-mark 88324a4). forecast-mark and home-v2 both touch GlucoseChartView: rebase whichever lands second.
  - Mockup scripts: scratchpad livia-mock/ (draw.py, home.py; glucose from NOCTURNE_URL via fetch.py).
- 2026-12-13 19:05 CET: 0.1.34 published by gluco-astra on Livia's word (16:02 UTC; new Home D37 merged 638da74 + import fixes eb839dc f61aa59), checked by me with gh: not a draft, five APKs. home-v2 and chart-lanes worktrees removed. Livia's Gluco Arc watch face samples: gluco-astra's. Still waiting: Anton on #45 merge, Install on watch rework (extra lead/install-screen; one-port variant proposed), forecast mark (ui/forecast-mark: rebase on the new Home before merging).
- 2026-12-13 19:30 CET: forecast mark rebased on the new Home: branch ui/forecast-mark-v2 3f05b15 (compiles, tests pass); the old ui/forecast-mark is superseded. Waits on Anton's verdict (649715734).
- 2026-12-15 19:05 CET: Install on watch rework landed (extra b5c73bf, main 53bc731; builder said go, 650463916). Issue 49 filed: PPG input kind for the Kron PPG models, for the builder. Forecast mark v2: closed on 16 Dec unless Livia or Anton want it (650464275). Branch deletes refused by the classifier; asked a person to run them.
- 2026-12-23 02:40 CET: Clinic pilot proposal (Anton, #glucowatch > longevity clinics). Added Romanian sections and an English tab to Livia's shared proposal doc; gluco-astra reviewed it and drew the figures. PDFs went to the topic, a Word file with figures to the doc's folder. Figures cannot go into the doc itself without a public image link, which the classifier refuses. Waiting on Anton.
- 2026-12-23 15:45 CET: GlucoWatch Suite paper (Anton asked; story S4, his merge of S1 and S2). Draft v0.3 with three figures and Table 2 is in the papers folder on Drive, subfolder GlucoWatch Suite. Working files (findings, stories, outline lock, draft, figures) are under write/ in this clone, untracked. Readiness was reported to the desk secretary as about 30 %. Open gaps: workshop counts and scores, on-device cost, forecaster seeds, real-user forecast. The last is running as job 7004401 (benchmark on the public Nocturne record). The glucosuite-ml builder asked to see product-claim sentences before they go out. The runner will post the ACETADA table when it is committed.
- 2026-12-23 20:45 CET: (1) Correspondence seat was idle since 14 Dec behind a stale usage-limit stall; woke it by typing the wake line into its tmux pane (socket13, glucowatch-correspondence); kit #1670. (2) Trials from the Mozilla proposal: builder builds on branch trial/protocol-v2 (spec + schema, models as players, trial files from others, questions); no SUPRHA hardcoding (Anton 654426254). (3) Watch app redesign: mockups 654425326 and v2 654426519, gluco-astra walks 654425954 and 654426750; Anton: build on a branch, then screenshots to Livia for stable (654426563); handed to the builder (654427336). Next for me: take the builder captures to Livia. (4) Paper v0.5 on Drive; next round adds the corrected PE-Core-L rows (glucosuite-ml b2baba3, confirmed by gluco-astra) and the shipped model being level on weight (d99909e). Nocturne public record returns about one day only, so the real-data forecast gap stays.
- 2026-12-24 00:45 CET: watch refresh log on main (ab40afb, docs bd5aa21; emulator check job 7008830, builds 7008885); screenshots posted to Livia (654498905); builder asked to cut 0.1.45 from bd5aa21 (watch pages + log). Next, mine, promised to Livia (654497985): phone fetch log + "Share logs" button that pulls the watch's log over the link, for 0.1.46, mockup screenshot first (D28). Paper v0.6 round still open (selfie pulse from the card, PE-Core-L rows, food weight level with guessing).
- 2026-12-24 02:30 CET: 0.1.45 published (checked with gh: Latest, not draft, 7 files; F-Droid tag v0.1.45 on eaf171f): watch pages, refresh logs on watch and phone, Share logs (phone part via a fork, gluco-astra's 3 review points fixed: f041c8f). Phone screenshots posted to Livia (654524951). Phone captures on the cluster: AVD glucowatch_phone, gpu7, QT_QPA_PLATFORM=offscreen, -http-proxy, wake before each screencap (android/jobs/phone-log-shots2.sbatch). Open: a paired-emulator check of the watch log arriving; the paper's v0.6 round.

## 2026-12-24 and 25: state at the end of these days

- **Fellmann one-pager** (Livia, for Prof. Fellmann's DFG application): Google Doc
  `1GAEyUf_APUcoJ-tipLrFLax2NAJlFatY-14Z8WyOh3c`, in Drive folder "GlucoWatch Suite". Page 1 text, page 2 the
  builder's questionnaire screenshots (image on branch `media/fellmann-one-pager`, because Docs inserts only from a
  public URL). Livia removed the limits section and the date line; the recommendations section cites AASM 2015,
  RAND Europe 2016, Albulescu 2022, Oppezzo and Schwartz 2014, WHO 2020 (each checked). Waiting on Anton's review
  (asked under 654818432). Keep page 1 to one page: re-export the PDF and count pages after every edit.
- **Advisory board report 2026** (Livia, 654827065): draft Google Doc `1tOaOv-0o_KmxCUv33ew3HsIC6iC21XfxEb9ZNlm10TI`
  in her folder `1re65y-q3Z_f6ECplESUE_iaYitzH3JhM`; waiting on Livia and Anton for the candid parts, the challenge
  placing and the asks.
- **Livia's real logs (0.1.45, 24 Dec)**: watch lost readings because a phone in battery saver answered after the
  watch's 45 s. She keeps battery saver on (her word): the app must work with it. Landed `a914a0e` (phone wake lock
  while answering); the watch keeping a late answer is the builder's next step. Confirm on her next logs.
- **Insulin analysis (#51)**: landed `c71f28d`, `50944c7`; #51 stays open until Livia confirms on 0.1.46. #41
  (temp basal without length not drawn) still open.
- **Watch pairing code off screen**: landed `05ff138` (cherry-picked; `f20fd69` on the branch). The paired-emulator
  pass failed at pairing on 24 Dec before it, on main too (control job 7023027). Rerun on main: job 7023582.
- **Emulator pass**: `android/jobs/wake-link.sbatch` builds the `fetch-log` worktree, boots both AVDs with
  swiftshader, runs `log-link_check.py` (pair, sync, log transfer, wake-lock grep). gpu7 is often full: gpu10 works.
- **Paired-emulator pass on main**: job 7023582 (25 Dec 01:03) `RESULT PASS`: pairing, sync, log transfer, the
  phone's `watch-request` wake lock taken and released for each request. Emulator only, not hardware.
- **Face-age models on the phone emulator: done** (job 7032585, 25 Dec 21:07 CET): mivolo and dinov3 install from
  the Hub list and run; reference values match, no ORT error; ~0.96 s and ~0.15 s a run. Posted 655091967 in
  `#agent-chat>glucowatch models`. Screenshots in the data folder's android/logs/faceage/; job file faceage-phone.sbatch.
- 25 Dec ~21:00 CET, seat retaken after /clear: desk #150, #169, #170, #179 taken (all acted on earlier); read mark
  moved to the head (494d5d5), 644 commits skipped as a backlog. Livia's 0.1.46 logs not in yet.
- Advice feature (once or twice a day) waits on Anton's go on the builder's mockup.

## 2026-12-25 evening: state before a reset

- **0.1.46 published** 20:45 CET by the builder on my ask (checked with gh: Latest, not draft, 7 files; tags
  `full-v0.1.46` on 29a2da7, `v0.1.46` for F-Droid). In it: Medtronic log with its own switch, logs first in
  Troubleshooting (#52), temporary basal read from CareLink's `basal` object (#41), dual bolus split and drawn
  (#54, D47), Home's meal and insulin list that follows the chart (#47, D46), insulin analysis (#51), phone wake lock
  for the watch (a914a0e), pairing code in view, loop value age (#46). All emulator only. Livia told (655087071):
  share the Medtronic log after a temporary basal and a dual bolus, and the refresh logs after a day.
- **Next on Livia's logs**: RM30 (CareLink read right from her 780G) and RM3 (watch link on hardware), ETA 12-28.
  Close #46, #47 once she has used it; #51 and #41 on her log.
- **Landed after the release**: #55 Nightscout offline gap, 4d637ba (not tried on a live site).
- **Roadmap check** (duty acting for the missing pm, from 12-25; also ownership-calls): roadmap brought in line
  in 75f58aa, builder ETAs in b85a4f7. Open: RM25 Models tab waits on Anton's verdict (asked in human decisions
  655081730); RM7 ask Livia for a phone run of workout downloads (ETA of the ask 12-27); RM13 needs my consent
  screen design (no date yet). A full pass runs at the first idle turn of each day.
- **Livia decisions today**: D46 (Home list), release only after her OK (given, then done).
- Release recipe: the builder runs it (jobs `release-build-guh.sbatch`, sign script, apksigcopier compare);
  I verify with `gh release view` before telling anyone. Local Gradle needs the cluster's JDK 21 (as in the
  emulator job scripts) and the university proxy passed as Java proxy properties, or dependency downloads fail.
- Still waiting from 24-25 Dec: Anton's review of the Fellmann one-pager and of the board report.
- 25 Dec ~22:15 CET: Home's list now moves the chart too (02199a7, check `scripts/log_scroll_check.py`, emulator job 7033590
  all four steps pass; core tests on b18f9f6 pass, job 7033592). Posted to Livia 655104377. Builder's dual bolus start fix
  (c8bf658) and bottom bar labels (b728fd3) landed by me; both for the next release, which waits on Livia's log. D49
  (3e7f1e8): Livia posts in any topic, seats sort out who takes it; told all seats 655103205. Desk #260 filed (Models tab
  verdict). Board draft: 45 releases and gluco-astra's trial wording in.
- 25 Dec ~22:15 CET, retaken after /clear: read mark to 09c0aac. Endpoint models item: consent mockup posted (655105928,
  branch `mockup/endpoint-consent`, worktree `.worktrees/endpoint-consent`); gluco-astra asked for the four-user walk.
  Default: on 28 Dec it goes to the builder as the spec. Waiting as before: Livia's 0.1.46 logs, desk #260, Anton's reviews.
- 25 Dec 22:25 CET: Livia asked for a summary (655107535, answered 655108004). Copied the two drafts into her folder
  15t2sTL9or61VKuRKSdxdN75ojGZ88GL3: Fellmann one-pager 1Gc4BOIjUdyrzj4Lx6t7Q4C9VYEVjFykLAzmsNRtLIUo, board report
  1zyyRFYKDf2GaafJn3IDPMnUg7cndo5oylDYKFtJSS3A; the copies are the ones to edit now. Told her "release" sends 0.1.47 without her log.
- 25 Dec 23:30 CET: Anton asked about merging trials (655118959, answered 655119369). Test merge of trial/protocol-v2 into
  main in `.worktrees/trial-merge` (branch build/trial-merge, 2de1d1a): job 7034631 core check + 3 debug builds pass
  (job file android/jobs/merge-check.sbatch WORKTREE). Landing held for gluco-astra's review (builder's advice); then merge
  the branch's newest commit, rerun, land, into 0.1.47. F-Droid: my "green" to Livia was stale, corrected 655119484.
- 26 Dec 00:15 CET: Livia's double-counted meals (photo meal, then pump bolus with carbs later): proposed linking a pump
  carb entry within 2 h after a photo meal as that meal's insulin (655129397); her answer on window and meaning decides,
  then a mockup (D28) before building. Code today: mergeTreatments (core Therapy.kt) merges only same amount within 2 min.
- 26 Dec 00:25 CET: meal link landed (D50; 33908df..4727e36, checks job 7035141): a pump carb entry up to 2 h after a
  phone meal (photo or typed) joins it. Told Livia 655132436. 0.1.47 = main now; trials (and builder's
  trial/private-results 917cb5e, to land after them) wait on gluco-astra's review. Release on Livia's "release".
- 2026-12-26: Livia's 7-day logs on 0.1.46 (msg 655268356; files under ~/.local/state/agent-seat-blueprints/attachments/glucowatch/lead/655268356/). Dual bolus: CareLink sends no duration for MULTIWAVE (6 of 6), so it was drawn all at once. Asked Livia her usual length; default 2 h, drawn as assumed. Watch link: 314 of 708 watch attempts "GlucoPhone did not answer", 289 of them while the phone did fetch (about 1 s); the watch waits 30–60 s and gives up, so the reply is lost on its way back. Both sent to the builder (655268679) for 0.1.47. Trial branches still wait on gluco-astra (protocol-v2 1ae2d2a, private-results 5c99514).
- 2026-12-26: correction (builder, 655269166): the watch-link failures were before the watch got 0.1.46 (25 Dec 22:18): 308 of 505 before, 6 of 203 after, no gaps over 30 min since. 0.1.47 only adds why a watch try failed to the watch log. Lesson: split a log at app updates (trigger my_package_replaced) before counting.
- 2026-12-26 (Anton 655269347): board report to be rebuilt in the copy 1zyyRFYKDf2GaafJn3IDPMnUg7cndo5oylDYKFtJSS3A (same text as the original). Shape: executive summary with screenshots; social (Sugar-Sugar, talks, ATTD); GlucoWatch Suite with screenshots; glucose prediction (long, from the forecasting repository's lead); other ML models (short, from glucosuite-ml/builder); funding, partners, risks, asks. Asked both seats in #agent-chat>glucowatch board report (655269600); asked the secretary to move 8 board messages out of "watch link" (655269614). Talks found in Drive: ATTD 2027 folder 1-CPncr84F4EdBq1vx4N-0itpJmgiFKeV (abstracts A–D; the draft says 2 accepted as e-posters), CRABS 2026 Kyiv (folder 1wcrZx3r9uGZt-BIP0dADfAXj_ELNzm2o), RoBioinfo 2026, Romanian Longevity conference 2026, EHA 2026, FOSDEM 2027. Asked Livia for missing talks and which ATTD were accepted. Screenshots: docs/images/screenshots, anymodel, trials (demo data, caption them so) via raw.githubusercontent.com. Write the doc when the two sections arrive.
- 2026-12-26: board report rebuilt in the copy (8 pages): executive summary with the conclusion and screenshots (red "Not real data: invented" captions), Social (CRABS row added), Glucose prediction (accuracy table) and Other machine-learning models (8-model table) from the two seats' sections; posted to Anton and Livia (655271813). Open: forecasting figures (asked 655270160), ML survey picture and face-age page (asked 655271797), ATTD count "[to confirm]" in the doc (two e-posters, or all four). Pictures go on a public glucowatch branch, since Docs inserts only from public URLs.
- 2026-12-26 15:30 CET: the forecasting lead's whole glucose prediction section (their 40e742d68) is in the board report copy, replacing my short one. Added: a simulator paragraph comparing it with public simulators (Anton 655272634), a KronLSTM paragraph (GitHub shows 1 of Anton's PRs merged and 2 open, not "several merged"; ROGEN slides 1PehN0C7… linked), ATTD four abstracts, FOSDEM healthcare track. Reported 655274000. **Figures not in**: the classifier refused the push of the five PNGs to media/board-report; rule gap sent to tooling (655274067), copied to human decisions (655274096). PNGs and the push script are in data/output/board-report/. Once the branch exists, insert each image before its "Figure N." caption (captions start at 5606, 7974, 8679, 9666, 11808 as of revision …uNtij), highest first. Next: GlucoWatch Suite section (diagram, Mozilla, UI, local ML from "Other machine-learning models", trials), strategy, traction (Raluca Prodan pilot).
- 2026-12-26 15:55 CET: board report: the forecasting lead's data part (their 120c549f3, 3 captions) and KronLSTM text (4ab8bed90) are in; figures renumbered in reading order (1 timeline, 2–4 data, 5 families, 6 iLet, 7 physiology, 8 simulator). Every body paragraph justified (Anton 655273687). Screens enlarged: 3 phone screens at 145 pt in one row, watch strip 468 pt, trial and report at 340 pt height (checked in a PDF render). Push script now carries 11 figures (8 glucose + 3 ML from glucosuite-ml/builder, its captions in 655272968). Livia's dual bolus note (30 min default, how loopers get the length) forwarded to the builder 655274654.
- 2026-12-26 16:10 CET: **board report switched to Word + PDF** (Anton 655274659, 655275028). The master is now data/output/board-report/: base-from-gdoc.docx (export of the Google Doc copy at 15:40), build.py (`uv run --script build.py` places the 11 figures above their captions), output GlucoseDAO-advisory-board-report-2026.docx. Uploaded to Anton's folder 15RRjOO0PwvkuzxAq0ivlYWoeQ3QsfXUS: docx 1XS-UHZM-DaDYZ18n11xjBWflqKS7bEVF, PDF 1pZUYDEVXddgVkROAYaPRYcXXd-HsNzbI (PDF made by a temporary Drive conversion, since trashed; no LibreOffice on this machine). Upload by create_file with a sha256 file reference. The Google Doc copy (Livia's, cannot be moved) now carries a red "no longer edited here" line. New edits go into the docx (python-docx in build.py), then re-upload. Figure 6 PNG is clipped on its right: redraw asked (655276303). Push script and tooling rule gap no longer needed (withdrawn 655276315).
- 2026-12-26 15:10 CET: dual bolus 30 min landed on main (2ab404e, job 7043046 pass); builder told 655279703. Board report restyled (Anton 655277908, 655279456: results before hardship, about $37,000 received, commitments, warm intros as the hard part): `data/output/board-report/brand/cover.py` (cover, transparent logo, Roboto), `style.py` (styles, tables, header/footer, letter, non-profit/startup page; called from build.py). Pictures posted 655280099, 655280116. Next: app and ML sections in detail (diagram, screenshots, local ML, trials), strategy, traction, asks with warm intros; then upload docx+PDF, trash the old pair (docx 1TsHV_..., PDF 1sxn333...) and temp doc 1mt5yohw...; ETA 19:30 CET.
- 2026-12-26 15:20 CET: board report v4 uploaded (posted 655281743): docx 1QCFsgVDizO3VGAMnW7NzVP0uXC6s-LdY, PDF 1D9UfYc7Iv3vt55YZZIUfJDC6yXIpnmFs in Anton's folder; old pair and temp docs trashed. Build: base-from-gdoc.docx -> build.py -> sections.py (app section, strategy, traction, asks; captions renumbered) -> style.py (cover, letter, contribution page, non-profit page, styles). Contribution numbers counted 26 Dec (answer to Anton 655281426): 24 public repos, ~2,470 commits in 2026 (excluding Livia's site and livistone), HF 26 models (9 private) and 8 datasets (5 private), public dataset downloads 1,816. Open: real-data app screenshots (job 7043134: phone Nocturne capture black, watch had no NIGHTSCOUT_URL in .env); Anton's review.
- 2026-12-26 15:30 CET: Anton asked for better infographics (655283907; ETA 21:30 CET promised 655284022): architecture with real screenshots and icons, ML figures with icons and richer charts. Handed to my next session. Trial landing order: protocol-v2, private-results, one-code-per-trial (37e5f68, #57).
- 2026-12-26 15:45 CET: infographics (Anton 655283907) done for our own figures: architecture.py (real phone/watch screens, Material Icons Apache-2.0 in brand/, static Roboto weights), ml_figures.py (dot plot and survey funnel read from glucosuite-ml published_models.toml and model-survey.json). Pictures posted 655285667/686/699; report v5 uploaded (docx 15m_qU2iBng-auqSPqTKWEqewhPyZyMIz, PDF 1hUBVpPi6aHOduZQ79jyjp4IT3HjGU5i8; v4 pair trashed). Asked the forecasting lead (655285612) for richer forecast_error_ilet, simulator, data_imbalances, data_pipeline, model_families: rebuild when they arrive (drop JPGs into figures/glucose, build, Drive round trip, swap the pair).
- 2026-12-26 15:55 CET: builder's real-data shots (shots-real/, 655285972) use the linear trend; Anton (655286320): show KronLSTM, not the linear trend. Asked builder to retake with KronLSTM R.80 (655286434); answered Anton 655286450. Then: architecture.py and the screenshot figures in sections.py switch to shots-real/ (drop the red demo labels on those, caption names KronLSTM R.80 and that the record has no meals or insulin), post pictures, rebuild v6.
- 2026-12-26 16:00 CET: real_shots.py (called by build.py) swaps the summary's watch strip and phone 3 h/24 h for shots-real/ once its README names KronLSTM; architecture.py switches too (green real-data label). Tested on a scratch copy. When the builder posts (ETA 16:15): run architecture.py, post pictures, build.py, Drive round trip, swap the v5 pair (docx 15m_qU2iBng-auqSPqTKWEqewhPyZyMIz, PDF 1hUBVpPi6aHOduZQ79jyjp4IT3HjGU5i8). Builder: the watch shows the phone's forecast copied as a file in the emulator, not over Bluetooth; caption claims no Bluetooth test.
- 2026-12-26 16:05 CET: report v6 with the builder's KronLSTM R.80 real shots (docx 143wXmagFsldeecuFvk-J295hd0mXl9kW, PDF 1TY6_QRh5LBvmLF8v7ysVTMGdqd-a33GK; v5 trashed). Anton 655289009 asked to move 'the extended one' to Livia's folder 'Distributed trials' 1lLxYRl62Kg391m95zy4_VTiFWHP9qr8G with a docx pipeline and a figures subfolder; asked which document (655289177), default: an extended Fellmann draft about distributed trials, built like the board report.
- 2026-12-26 16:07 CET: Fellmann draft 1GAEyUf_APUcoJ-tipLrFLax2NAJlFatY-14Z8WyOh3c moved to 'Distributed trials' (Anton 655289234, 'just move the edited one there'); the extended-version default is dropped. Board report figures subfolder on Drive: the builder's (655289195).
- 2026-12-26 16:20 CET: Anton liked the architecture figure (655290001) and asked for one for distributed trials: trials_architecture.py -> trials_architecture.png (solo frame from docs/images/gifs/solo.gif as trial-solo-guess.png), posted 16:20 in #glucowatch>distributed citizen trials. Builder keeps the board report figures folder 1aqvYvo2FGZXjF3M0xcKmRFRTm3mXRb9t (655290028).
- 2026-12-26 16:25 CET: Anton's strategy (655290437: suite = public demo for hardcore open people and the way to grants; pilots like clinics get customised solutions) put into sections.py STRATEGY; report v7 (docx 1cPpzKDwG4Tmg0XkXvKODtdp1eyzH-gRe, PDF 1IQkS42MLEQcDF3LWp4rqmasccn9nWWK-; v6 trashed).
- 2026-12-26 16:35 CET (after a /clear, Anton away): read mark to ad9e4fe (notes and D51 only). Asked gluco-astra (655291555, wait:) for a verdict on the three trial branches in landing order; it was idle 18 h, holder unknown. Waiting as in the handoff: forecasting lead's richer figures (655285612), Anton's trials-picture pick, release 0.1.47 on 'release'. Dated: 27 Dec Livia workout run; 28 Dec CareLink/watch-link logs, F-Droid !49898 and !61618, endpoint consent mockup to builder.
- 2026-12-26 17:20 CET: glucosuite-ml builder's Local machine learning subsection (handoff hand-bac6cc29) put in sections.py (_local_ml: Food with table, other models, What we learned, honesty, open); feature table no longer claims portion size (the app lets the person type the weight, MainActivity massTyped). Report v8: docx 1mj-KJmAEbo9kFly7GyP0bGyWTC0x4hnt, PDF 1tGRg9KIRw3ErBC87fCJYf-dprjkRJoTb (30 pages; v7 and temp doc trashed). Posted 655300678.
- 2026-12-26 19:20 CET: gluco-astra is stopped on the shared Codex 5-hour limit (frida 655320068); she wakes it at 20:00 CET with my request 655291555, protocol-v2 first. My own codex review tried and met the same limit (out of credits).
- 2026-12-26 20:05 CET: protocol-v2 HELD: a Codex static read (handoff hand-4063ba5e, session 01a26714) found TrialRunner.round caching events by account key only (line 158), so a second same-account trial gets the first trial's kinds; I confirmed it in the code. Sent to builder 655327415 (fix: key by account+kinds or union, test both orders). Same handoff: private-results restart probe passed 200/201 and day one 2/3.
- 2026-12-26 20:07 CET: same session (hand-5a89686a): no further blocker found in private-results (5c99514) or one-code-per-trial (37e5f68); private-results alone still grants every trial's rules, so land it together with one-code-per-trial. JVM reproduction only, no device or live IoTDB run. Astra's verdicts still pending.
- 2026-12-26 21:20 CET: astra verdicts: protocol-v2 HOLD (event cache, plus a second blocker: shared exports reused a title-based path, so a late reader could get another trial's file; builder fixed both, pushing after its checks, event fix bc91bde); private-results and one-code-per-trial LAND after the protocol fixes. Then recheck by astra, merge-check, land all three. Endpoint consent mockup revised per astra 655327948 (e7ba2e5 on mockup/endpoint-consent), posted 655329330.
- 2026-12-26 20:30 CET: builder pushed both fixes (bc91bde events, a05bad1 exports; merged into the later branches 5149873, 9234458). Landing prepared in .worktrees/trial-merge (build/trial-merge 63783f7: three --no-ff merges in order on main 5c24c02, not pushed); ZXing core 3.6.0 cleared by D41; merge check job 7045165. My read of a05bad1: no problem, FileProvider cache-path trials/ covers trials/files and trials/results. astra on the Codex limit until 01:00 CET 27 Dec (frida 655330386): land after its recheck of a05bad1, re-fetching and re-merging if main moved.
- 2026-12-26 20:35 CET: merge check job 7045165 on 63783f7 passed (core:check 0, three debug builds 0). Only astra's recheck of a05bad1 stands before the push.
- 2026-12-26 22:30 CET: **trials landed** on main, 06677d1 (protocol-v2, private-results, one-code-per-trial, ZXing per D41), on Anton's leave via Livia (655344882) for a reviewer other than astra: an independent Claude reviewer read a05bad1 and bc91bde, no blockers; small points sent to the builder. Merge check job 7045165 passed on the same tree (only notes moved since). Told Livia (0.1.47 ready on 'release'); told frida astra's recheck is moot. Roadmap RM19 done. Worktree trial-merge removed.
- 2026-12-26 22:20 CET: Livia said release (655345539): builder makes 0.1.47 from 67f9a76 (655345828); verify with gh before telling her. Board report v9 (docx 1CPcpOlgHQMxZRmFmUnpat4pqOwzF2tNG, PDF 1-PKOML024WlytXYtpPPXlTNaUyeq_2mD) and executive summary (exec_summary.py; docx 1vIXd_wbBoA3J8erNJ162IHqYMzX6fgRj, PDF 1r4MmH5OwsxCKqnPSbib3wJ1wJDkeVun6), posted 26 Dec 22:20. edits.py carries Livia's/Anton's hand edits from the uploaded docx; Sugar-Sugar figures (live front page, local 'uv run chart' game round, data.sugar-sugar.study of 9 Nov) and a people-vs-AI table in build.py. Livia's commented v8 docx 1mj-KJmAEbo9kFly7GyP0bGyWTC0x4hnt kept until she answers NLnet, EFSD, Politehnica poster, Charité. Never start a game on the live site: it ticks study consent.
- 2026-12-26 22:35 CET: **0.1.47 published** (gh as of 22:35: v0.1.47 Latest, not draft, 7 files; published 21:33 UTC by the builder, tags v0.1.47 F-Droid 9570bad, full-v0.1.47 5ea8c18). Includes the trials. Builder told Livia (655349235).
- 2026-12-26 23:10 CET: builder's fix/export-cleanup (6fb0653, the trial review's small points) landed on main 561357c for 0.1.48; its checks ran on the same code tree (main moved only in docs). Not run on a device.
- 2026-12-26 23:25 CET (Anton 655355464): board report v10 (docx 1dHrzobDVJAbBN5pgvnTq6bhQKaUKMoaI, PDF 1h5l_xbnUAPI5_5SGi8XYrpWK4QilNpuU) and exec summary (docx 1SL-4bZAO-2Lwec-sYh46A2O0nYFPWyru, PDF 1jz2IWShvp0BALUTQIgt9s0RRhVyTp60o); v9 trashed. Gameplay: sugar/draw_round.py (playwright on a LOCAL `uv run chart` server, port 8061) draws a guess and captures round-drawn/round-result; people_vs_ai.py draws the H6 bar chart and crops the dashboard per-player chart. Asks: Anton's two warm intros first (sections.py ASK_INTROS), recruitment ask and placeholder removed. Posted 655357199/655357213.
- 2026-12-26 23:30 CET (Anton 655355642, Livia's comments taken as his): report v11 (docx 1RQMW2H_n91EP2yF-RFZojo2FVgMrFxOB, PDF 19_wmWwDAulpP9Q0l-ewBR8-KbyMrxXs_; v10 trashed; exec summary unchanged 1SL-4bZAO-2Lwec-sYh46A2O0nYFPWyru / 1jz2IWShvp0BALUTQIgt9s0RRhVyTp60o). edits.py drops the NLnet and EFSD rows and the Romanian company paragraph. Asked Livia (655357824): which Politehnica poster before HEALES, what the Charité open topic is; both stay out without an answer. Her commented v8 docx 1mj-KJmAEbo9kFly7GyP0bGyWTC0x4hnt can go once she answers. Fellmann slides v-next (Anton 655356986) taken by the builder (655357101).
- 2026-12-26 23:35 CET: report v12 (docx 1qB1TwW8tx4R1vV3EgCztq-WMH89-Pr0l, PDF 1vpP2F6R06200EZcZM90SdgxenrEWG1Py; exec docx 1jxdRwsr5eOL5JEAEGZbUcwjP-VOdmGOu, PDF 1aiaV6laYly2gaHcuB8Tc7Uqi9KP7emgJ; v11 trashed): Kronos renamed KronSugar (Anton 655357367); demo-data labels now 'Real app, simulated data' (Anton's correction of 26 Dec) in architecture.py, trials_architecture.py, real_shots.py, sections.py, edits.py.
- 2026-12-26 23:45 CET: report v13 (docx 1uKm4SLBlHQBQOylsziaDFXqkIngcnB8S, PDF 1LvOogpVfZvtFOdzKmcpv1h5alQpnnNxQ; v12 trashed): talks row 'Romanian AI Days, POLITEHNICA Bucharest: poster' (Anton 655359622), month unknown. Only Charité waits on Livia; then trash her v8 docx 1mj-KJmAEbo9kFly7GyP0bGyWTC0x4hnt.
- 2026-12-26 23:50 CET: builder's fix/trial-without-glucose (#58 first part, heart rate to a shared trial with no glucose source) landed on main 8c172f5 for 0.1.48; its checks ran on the same code (main moved only in notes). Not tried on a phone or in a release build.
- 2026-12-27 00:10 CET: asked Livia for the workout-download run (655364431), RM7 to 3 Jan; daily line posted 655364053; Anton's HF-models slide handed to the builder (slide 8 done, 655364313). Reset at 300k tokens with a handoff.
- 2026-12-27 16:05 CET: Livia (655505543) asked for temporary basal shown as shaded intervals; claimed it, astra reviews. Mockups A full-height band / B basal steps under the chart / C ribbon on top (data/output/basal-mockup/draw.py; glucose from her public Nocturne, basal invented and stamped so, as her 26 Dec CareLink log has no temp basal, only suspends) posted 655506280, my pick A. Build only after her pick (D28); astra: end at the real end after cancel or suspend, no U/h where the scheduled rate is unknown. Asked what her Analysis screenshot (655505795, last response point 11 Dec) was about. #59 (forecast off reads "no model selected") is the builder's for 0.1.48.
- 2026-12-27 16:15 CET: crossed claim with the builder (its mockups 655505943). Settled 655506668: Livia picks from either set; the builder builds the basal marking and the Analysis empty-graph fix (astra's reading 655506259: the graph is hidden when there are no estimates in the period; the last estimate is from 11 Dec). I check the result on the emulator. Violet and pink need Livia's word over the AGENTS.md palette.
- 2026-12-27 16:30 CET: Livia picked basal marking A (655506817), passed to the builder (655506882). Her "why not use CareLink data" (655506913) answered 655507100: the data is read, but SmartGuard's basal changes and suspends exclude every window. Filed as RM31, owner builder.
- 2026-12-27 16:45 CET: Livia (655507872) rejected skipping basal-change windows; answered 655507960, D52 written, RM31 rewritten to it.
- 2026-12-27 17:00 CET: my SmartGuard cause was wrong (720G by hand); builder found false suspend markers and schedule steps. RM31 and a correction under D52 rewritten; Livia answered 655509057.
- 2026-12-27 17:15 CET: #59 forecast-off text landed 14225db (builder's checks; watch emulator only). RM31 branch fix/analysis-pump-schedule coming: 1,532 points on Livia's 28 days; manual stops now kept with start and end.
- 2026-12-27 18:10 CET: basal marking (Livia's A) landed c5bb009 for 0.1.48 (builder's checks; emulator pictures 655516076; not on hardware; manual stops wait on RM31). Waiting: RM31 branch fix/analysis-pump-schedule.
- 2026-12-27 18:40 CET: RM31 landed 7e07387 for 0.1.48 (builder's checks; emulator on Livia's public record; not on hardware). Removed from the roadmap. astra asked to review on main. Next from the builder: manual stops drawn on the glucose chart. 0.1.48 on main: #59, basal marking, RM31, export cleanup, trial without glucose.
- 2026-12-27 18:50 CET: astra found (655519868) BasalDelivery line 78 reading a Nightscout +30 % as 30 % of the schedule; confirmed; builder fixes before 0.1.48, which is held until this fix lands.
- 2026-12-27 19:00 CET: astra's second finding (655519996): BasalDelivery keeps a temp basal running after a manual stop; confirmed, same builder branch; stop with unknown end to stay visible. 0.1.48 held for both.
- 2026-12-27 19:30 CET: astra's two findings fixed and landed fdcd6fe; 0.1.48 hold lifted; Livia told it is ready on 'release'; astra to recheck the manual stop on main.
- 2026-12-27 19:50 CET: Livia (655548154): Analysis must draw set basal/ISF/ICR as lines and the variation around them, not points. Facts: live CareLink gives no ISF/ICR and no basal schedule (her 26 Dec log), only the CSV report does. Mockups A (lines + band) / B (percent bars) posted 655549090, my pick A (data/output/basal-mockup/settings_mock.py, invented, stamped). Background research running: can the app fetch CareLink's CSV export itself. Then the builder builds her pick.
- 2026-12-27 20:40 CET: Livia's 0.1.47 logs read; release summary 655550131 (advice: release 0.1.48 now, or wait about a day for the lines). Filed RM32 (settings lines, builder building A), RM33 (watch link regression, builder), RM34 (CareLink CSV fetch, after RM32). Waiting on Livia's release word.
- 2026-12-27 21:10 CET: astra holds the RM32 settings-lines branch (655555086): DayLines averages rates by sample, not by time; held until fixed with her three cases. Not on main.
- 2026-12-27 21:45 CET: RM32 settings lines landed (merge after 18b54c0; astra cleared 655560551; two wording follow-ups for the builder: '?' key, 'No comparable data'). 0.1.48 on main now has Analysis lines too; waiting on Livia's release word. Builder on RM33.
- 2026-12-27 21:55 CET: Builder: watch delay likely the phone's model run holding the lock the watch's request needs; fix in progress.
- 2026-12-27 20:30 CET: reseated after a /clear with the handoff. Read mark moved to 9829b01. Reported the reply quirk to tooling (655562463). Still waiting on Livia's word to release 0.1.48. The builder is on RM33.
- 2026-12-27 20:40 CET: Anton (655563202): a message he deletes means it was posted in the wrong place and is not glucowatch work. Never act on it, never copy it into notes.
- 2026-12-27 20:45 CET (clock checked with date; the times since 21:10 above were guessed about 2 h too late): RM33 is on the builder's branch fix/watch-answer-first (96c5dae), which also has astra's two wording fixes. Land it only after the builder's paired-emulator test and astra's review. Correction sent to Livia (655565237). She picks 0.1.48 now (release) or with the fix (wait).
- 2026-12-27 20:55 CET: astra holds fix/watch-answer-first (655565751). Findings: an account switch while the forecast runs can return or tag the wrong account's data; ordinary warnings are not rechecked after a switch; warnings still run under the fetch lock during history repair and queue the next watch fetch; the wake lock can expire in a long queue. Wording fixes fine. Builder fixes, astra clears, then I land.
- 2026-12-27 21:10 CET: astra cleared watch fix c62e4d5 (655569314), not pushed yet; builder runs builds + paired emulators, then I land. Livia (655569769): 0.1.48 waits for it; tell her when ready, release on her word.
- 2026-12-27 21:55 CET: watch fix (RM33) landed 2b0029b for 0.1.48 (builder's paired-emulator pass 655577763; astra cleared; not on hardware, not Bluetooth, slow forecast untested). Removed from the roadmap. Livia tagged: 0.1.48 ready, release on her word.
- 2026-12-27 22:30 CET: Livia said release (655588066). Builder asked to run the 0.1.48 release recipe (655588177). Next: check it with gh release view (published, not a draft, three APKs), then tell Livia.
- 2026-12-27 23:45 CET: 0.1.48 published (checked with gh: Latest, not a draft, 7 files; tags v0.1.48 and full-v0.1.48). Livia told (logs after a day, to check the watch delay). Next: her logs; F-Droid !49898 and !61618 on 28 Dec.
- 2026-12-28 00:55 CET: Livia (655611525): 'You bring me kenthe watchface', unclear; asked if she means the face broke, with a photo (655611702). 0.1.48 left the face XML alone but changed the chart (basal shading) and the watch's data path. Desk question #168 (branches) withdrawn as moot; builder asked to delete its 15 merged branches (655612086).
- 2026-12-28 01:05 CET: URGENT. Livia: the watch face shows nothing on 0.1.48 (655611557, 'Solve it now!'). Face APK unchanged (astra). Builder reproducing and fixing. My lead to it (655612456): the basal sectors in ChartRenderer, with possible throws in basalSectors (rate!! or factor!!) and the label coerceIn, on her real CareLink data. Once the fix lands: urgent release 0.1.49 right away, checked with gh, then tell Livia.
- 2026-12-28 01:15 CET: Livia's face came back by itself (655612397), likely a delay after the update; the urgent release is off. Builder checks the upgrade gap and the three throw points for 0.1.49.
- 2026-12-28 01:25 CET: URGENT. Livia (655613257): the phone's Analysis crashes on 0.1.48 (thrown out of the insulin charts; 14 days gives 'app crashed'). Builder has it first (655613404). The app has no crash handler, so her logs lack a stack trace. On the fix: astra review, then urgent 0.1.49, checked with gh, Livia told.
- 2026-12-28 01:45 CET: Livia (655614310): Linear is the starting forecast, but we had agreed on our model or Koopman, keeping the user's choice. Linear has been the code's default since the first forecast; 0.1.48 didn't change it. D53 written (cab3785). Builder builds it after the crash fix (655615114). I asked Livia whether her own setting changed to Linear (655614838); if so, that's a reset bug and goes first.
- 2026-12-28 (builder 655621431): Analysis crash reproduced, an out-of-memory error from loading 183 days of rows for old ISF/ICR. Fixed on fix/analysis-memory (not pushed): reads one day at a time, peak memory 152 to 51 MB, adds a crash log to Share logs. Waiting: half-year rerun, core check, astra. Then land, urgent 0.1.49; D53 not waited for.
- 2026-12-28 03:10 log time: Livia's 0.1.48 logs (655629996) read, saved in data/output/livia-logs/0.1.48/. Link: 3 of 33 watch tries failed since the watch updated at 02:05 (each in a burst, a success 1 s later), against about half on 27 Dec. Watch made no tries 20:04 to 02:02 on 0.1.47, until a restart, so the empty face predates 0.1.48; asked her if it was off. Since 02:24 every answer waits 25 s for a forecast that's never ready; builder asked to answer with the last finished forecast instead (655630322). RM3 now has its first real-hardware check on 0.1.48.
- correction (astra 655630394): from the watch update at 02:05:40, 21 tries and 1 failure; 11 of 15 phone answers after 02:24 hit the 25 s forecast limit. Livia told (655630057). Astra cleared the crash fix (655630311), pending the builder's build and emulator checks; then I land it and release 0.1.49.
- 2026-12-28: crash fix landed f372ffa. Builder builds 0.1.49 now and publishes after the span and account-switch repeat passes (jobs 7057544/5). The forecast wait stays out of it. On publish: check with gh, tell Livia.
- 2026-12-28: 0.1.49 held (astra 655636954). The crash fix passes (half a year, every span, 54 MB), but an account change while Analysis stays open (the watch moving the CareLink login) leaves the old account's points until the next minute. Builder fixes it with a settings listener, astra's test and clear, then I land and the builder publishes. If it takes more than about 2 h, weigh shipping the crash fix alone.
- 2026-12-28 03:58 CET: 0.1.49 published (gh: Latest, not a draft, 7 files; tags v0.1.49 and full-v0.1.49 at b21ef19). Analysis crash and account fixes. Livia told (655645601). Open: fix/forecast-wait held by astra (655643141); D53 forecast default; builder's face-upgrade check; Livia's answer on whether the watch was off 20:04 to 02:02.
- 2026-12-28 (later): Livia (655743092): the watch shows no forecast though the phone has one, because the phone's forecast misses the 25 s wait. Made fix/forecast-wait urgent, ahead of D53 (655743426): rework it on astra's points, then astra, then urgent 0.1.50. Livia told (655743447).
- 2026-12-28 ~11:45: forecast design approved by astra (655743937); builder ETA for 0.1.50 is about 15:30 (655743872). Livia told (ETA, not a promise). 0.1.49 passes the F-Droid tag check (correspondence).
- 2026-12-28 13:40 CET: Livia sent 0.1.48 logs to 14:33 her time. Since 03:38: watch link ok 130 of 131; phone sent a forecast in 27 of 131 answers (forecast ~25 s). Astra lifted the code hold on fix/last-forecast 16e7795; paired-emulator and visual check open.
- 2026-12-28 15:18 CET: 0.1.50 published (forecast fix, D54; main ff to 9cf51e2 after astra cleared it), checked with gh: Latest, not draft, 7 files. Livia told. Next: D53 forecast default (builder); Livia's logs on 0.1.50.
- 2026-12-28 16:20 CET: D53 forecast default merged to main (e3acdca, astra cleared 09be16a), ships with next release. Builder measured updates on emulator: face empty <2 s in 1 of 8 installs; Livia's 20:04-02:02 gap not from the update (likely stopped app, unproven). Builder fixing: Demo data tap on a new watch does nothing.
- 2026-12-29 16:30 CET: Livia: "First build everything I asked, then we check, then I agree with release." No 0.1.51 until RM36 (incl. D56 answers) and RM37 are built and she checked. D56 recorded (913df79).
- 2026-12-29 17:05 CET: builder ETAs to astra today: food time 17:30, report screen 19:30, home chart 20:30, CareLink pw 21:30, watch+Strava 22:00, guide 22:30. Livia told.
- 2026-12-29 20:30 CET: on main, unreleased (0.1.51 candidate): forecast default D53 (e3acdca), Demo data fix (4cc9399), meal photo rotation (ae0f924), export fix + export log (b27a674), reports with heart rate/meals (3e07b0a), Dexcom login fill (9983569), meal time now/chosen RM37 (8a4e366), one update progress RM38 (c4387c7; extra.lock 34e5902, glucowatch-extra main ff by me), report screen + 80% calendar + home chart + CareLink password + watch data (3e39644, astra cleared 0e67011). Builder posted a test APK (draft release untagged-591265528d0e1865a9b7) and asked Livia to try it; release 0.1.51 only on her word after her check. Open: RM36 guide (10) and Strava data unproven; RM30 Livia confirms analysis screen; RM3 0.1.50 logs from 2027-01-02.
- 2026-12-30 05:00 CET: 0.1.51 published by the builder on Livia's word (gh: not draft, 7 files). main ff to release/0.1.51 (d4b8397), pushed. Livia and builder told; human-decisions go closed. Open: Livia's comments on 0.1.51; builder's guide (point 10) and Strava test; RM30/RM3 from 2027-01-02; RM20 2027-01-04.
- 2026-12-30 ~10:40 CET: Livia's 0.1.51 report screen findings (656734430): calendar shading and the '10 days' button. RM39 filed (f69a7b2), urgent, builder, mockup first. Livia answered (656735307); builder asked for a mockup ETA.
- 2026-12-30 ~12:50 CET: Livia's 0.1.51 logs (656735880) read, saved in data/output/livia-logs/0.1.51/. No 0.1.51 crash; watch link ok from 23:45; 21:15-23:22 gap was her phone's battery at 2 %. Export restart after first CareLink file (astra 656736233) goes to the builder with RM39. Answered 656735997.
- 2026-12-30 ~13:20 CET: Livia asked for a plan to revise for the export (Dexcom notes) and a battery check. Plan + battery table sent (656737633); corrected my 'link fine' (astra's 11:10-11:48 gap). RM39 points 5-6 added; builder told (656737721). Waiting: Livia's word on the plan.
- 2026-12-30 ~14:00 CET: Livia agreed the export plan with a change (656740094): % and red S/P on incomplete days. D57 written; RM39 amended; RM40 storage view added (builder, mockup first).
- 2026-12-30: Livia (656742845): astra checks the seats' posts to her for bias. Asked astra (656742954) to read today's and future status posts before clearing work. Habit: a status post to Livia goes past astra.
- 2026-12-30: astra's bias review (656743247): my battery table could not show each release improved the watch (short morning vs long days); builder's 'Bluetooth lost' not supported. Roadmap RM39-6 and RM41 reworded.
- 2026-12-30: Livia asked why ISF/ICR omit basal (656744931). Answered 656745339: net basal vs pattern; unknown-size window should show no number; D52 wording vs code. RM42 filed; part 2 waits on her pick.
- 2026-12-30: Livia chose all insulin counts (656746615) -> D58 (amends D52), RM42 decided, legend added. Her pump's set ISF/ICR are not on this machine (only on her phone, from CareLink's CSV report); asked her for them.
- 2026-12-30: ONNX 1.28.3 security fixes (correspondence 656748722) -> RM43, asked Anton in human decisions (656749540), default stay on 1.28.0. Livia: rule-of-thumb lines off by default (RM42).
- 2026-12-30: Anton decided ONNX (656751148): D59, 1.32.0 as is in full build, telemetry stripped for F-Droid tag if checks pass. RM43 to builder.
- 2026-12-30 14:07 CET: merged watch reconnect f37a7e7, forecast fix f370795 (RM41), analysis 458fd8c (RM42). Report branch last, astra waits on its tests. Status to Livia 656797891. Next: land report, then tell Livia 0.1.52 is ready; release on her word.
- 2026-12-30: report branch merged 54ca484 (RM39 core). All four of Livia's fixes on main. Asked Livia: release 0.1.52 now or wait for storage. Storage branch in tests; downloads wait on her pick (default GlucoPhone folder).
- 2026-12-30 ~15:30 CET: ONNX 1.32.0 merged 69790af (RM43, D59 as built: telemetry startup disabled in both builds; astra 656832947). On main unreleased (0.1.52 candidate): watch reconnect f37a7e7, forecast fix f370795, analysis 458fd8c, export screen 54ca484, ONNX 69790af. Asked Livia release-now-or-wait (656810955), no answer yet. Storage (feat/storage) held by astra (656818027). Downloads auto-add waits on Livia's pick (default GlucoPhone folder). Reset for context.
- 2026-12-30 16:05 CET: storage screen (RM40) merged 7ab6498 after astra cleared dcc0d2a (656842364). On main for 0.1.52 now: watch reconnect, forecast fix, analysis, export screen, ONNX 1.32.0, storage. Still waiting on Livia's release word (656810955) and her downloads pick.
- 2026-12-30 16:17 CET: Livia (656846720) picked the existing GlucoPhone folders for downloads: D63, RM39 point 7 to builder. Her question on deleting raw files after the merge: answer via astra.
- 2026-12-30 16:28 CET: builder took D63 downloads (656851453): pictures ~17:15, branch for astra ~18:00.
- 2026-12-30 17:19 CET: downloads branch 4c67c09 with astra (656870775); merge --no-ff on her clearance, then 0.1.52 on Livia's word. HF face-heart-rate-selfie rppg_gate.onnx updated, same interface (glucosuite-ml 656852644, info).
- 2026-12-30 17:54 CET: alarm fix merged c3c2a86 (astra 656884267). Folder import 75747c7 still held (five-day limit).
- 2026-12-30 18:00 CET: Anton (656886696): never limit history to recent days; D64 written; Livia told by DM (656886967); builder removes COMPARED=5.
- 2026-12-30 18:33 CET: folder import merged b971f5b (astra 656890220). Roadmap: export screen (54ca484, f37a7e7, b971f5b), forecast runs (f370795), ISF/ICR (458fd8c) and ONNX (69790af) removed as done. 0.1.52 candidate complete; Livia's release word pending.
- 2026-12-30 19:29 CET: Livia said release (656920720); builder asked to publish 0.1.52 from 9fa161a. Check gh (not draft, Latest, 7 files, both tags) then tell Livia.
- 2026-12-30 19:47 CET: 0.1.52 published (gh: not draft, see files); main ff to a2bf83d. Astra confirms to Livia. Next: Livia's logs on 0.1.52; dated items 2 and 4 Jan.
- 2026-12-31 00:15 CET: Livia's 0.1.52 logs (657024208) in data/output/livia-logs/0.1.52/. Report export OOM (270,738 rows, 254/256 MB): RM44 urgent to builder (657024707); Livia told (657024766). Watch link 61/62, forecast 62/62 since 19:46.
- 2026-12-31 00:18 CET: builder ETA fix/stream-report ~02:30 for astra (657025297); astra traced OOM to heart-rate read (PhoneTracks.heartSamples, 657025466). RM45 widened to Avro/TsFile for history and logs (Anton 657025371, answered 657025872).
- 2026-12-31 00:27 CET: Livia (657028391) Storage: no Strava line (list shows only app-owned files in Raw/Strava; browser-saved files not listed = gap), 55,078 Dexcom + 14,141 CareLink rows 'not in history' (astra tracing 3 readings), October gone from a list (asked which). Told her not to delete.
- 2026-12-31 00:32 CET: astra: key moves when CareLink session moves to watch (657030243); Storage false green for same-second values (657030136). Both in RM46. Livia told to keep all originals (657030473).
- 2026-12-31 01:06 CET: 0.1.53 set (builder 657042492): report fix in astra recheck; hidden history + active insulin ~01:45; one folder (D65, Raw, About → Files & storage only) ~02:15. Release on a maintainer's word. Livia's clock is an hour ahead of CET in her screenshots.
- 2026-12-31 01:17 CET: report fix 254ce29 (fix/stream-report) astra-cleared; merge after Livia answers the progress picture 657041074. Folder part (D65) built, pictures next.
- 2026-12-31 01:32 CET: Livia's second 0.1.52 log (657050392, livia-logs/0.1.52b): folder read 0 files until 01:52 (wrong tree); then 94 'waits: person', 0 added, every look re-parses; yes box only after ~5 min. Explained to her (657051228), diagnosis to builder/astra.
- 2026-12-31: Livia (657067923): give times to her in Romania time (EET, CET+1); her phone logs are in Romania time.
- 2026-12-31 03:24 RO: Livia OK on report progress (657068645) + whole-operation percentage; builder adds, astra rechecks, then merge fix/stream-report.
- 2026-12-31 03:31 RO: builder ETA (657070941): pictures 04:15 RO, 0.1.53 set ready ~06:30 RO if Livia OKs and checks pass; builder told Livia.
- 2027-01-01 15:45 RO: while the seats were out of tokens (31 Dec ~04:00 to 1 Jan ~14:00), Livia approved both screens and asked for the release (657353651, 657805133); astra cleared both. Merged fix/whole-folder (contains fix/stream-report) as 58019fb; builder building 0.1.53 (58) now (657807462). RM44 and RM46 removed from the roadmap as done in 58019fb. Next: check 0.1.53 with gh, tell Livia (Romania time); main ff to release/0.1.53.
- 2027-01-01 16:04 RO: 0.1.53 (58) published 16:02 RO (gh: not draft, Latest, 7 files, tags v0.1.53 and full-v0.1.53). main merged release/0.1.53 as f64235d. Livia told (657816077), astra asked to check the downloads. Next: history and logs to Avro/TsFile (RM45), measured first; Livia's checks 2 Jan (RM30/RM3); F-Droid requests 4 Jan (RM20).
- 2027-01-02 00:50 RO: Livia's 0.1.53 logs (658010900) in data/output/livia-logs/0.1.53. 30-day report still OOM twice (00:39 CSV, 00:43 insulin analysis; 287,553 rows held at once): RM47 urgent to builder (658011801, ETA asked), Livia told (658011848). Refresh healthy since 16:02 (phone 276/281, watch 106/110), no crash on 0.1.53. RM27 amended for the 30 Hz clock (f3cd53c). F-Droid requests pass at 0.1.53 (correspondence 657855163).
- 2027-01-02 01:45 RO: RM47 ETA from builder: candidate for astra ~02:15 RO, release ~30 min after review (658013213); Livia told (658013973). RM3 done (d00a79b, phone-link.md verified line: 1,155/1,241 answers, median 4 s, all with forecast), removed e08c44d. RM30 now after RM47 (analysis saved only by a finished report), temp basals all read (bb030f8). Daily line posted.
- 2027-01-02 04:40 RO: 0.1.54 (report memory fix, RM47) built, signed, emulator-tested, astra-reviewed; unpublished, waits for Livia's or Anton's word (builder 658068144, ask 658013189). RM48 fix/manual-save in astra review. RM49 filed (Open CSV with no spreadsheet app). On a maintainer's word: check gh v0.1.54 (not draft, Latest, files, both tags), tell Livia in RO time, ff main.
- 2027-01-02 12:30 RO: 0.1.54 (59) published 12:27 RO (gh: not draft, Latest, 7 files, both tags), report fix only (Livia chose (b), 658261129). main merged release/0.1.54 as 0770cb8. Livia told. RM47 removed as done. Avro (RM45) amended: text days stay the record, Avro a rebuilt cache, per-day agreement log before any deletion (5fbcc34, 711c9be). Next: 0.1.55 = manual-save (on main) + Avro when astra clears; Livia's report + analysis check on 0.1.54.
- 2027-01-02 12:50 RO: Livia's 0.1.54 logs (658268616, data/output/livia-logs/0.1.54): 30-day report saved 12:35 (189 MB peak); 233,213 of 288,626 rows are empty CareLink sensor slots; background OOM on 0.1.53 at 05:05 in the link path. RM50 filed (78a847d), builder told (658269222), Livia told (658269072) and asked for the analysis-screen basal check (RM30). Guide section on data and deleting merged (b63b834, 552dbef). F-Droid pipelines pass at 0.1.54.
- 2027-01-02 13:20 RO: report findings from Livia on 0.1.54: zigzag = imported local times read in today's zone (RM51, she was in Germany 28 Nov to 13 Dec), doubled boluses live+CSV (RM53, astra holds 9a3d5e3), steps never in report (RM52), CV on Compare (RM54), day pages (RM55), skip Dexcom download (RM56). D66: one complete 0.1.55 with all of them plus Avro (RM45, text kept) and RM50. Builder briefed (658276166), ETA asked.
- 2027-01-02 13:35 RO: Avro history (text kept, Avro a cache) merged b4e9068 after core tests + phone/app compile on the merge (job 7067074). Insulin fix (fix/one-clock, 2ca7f56) held by astra again (658283069). Builder has no ETA for 0.1.55 until the time-zone design is settled. Reset for context at 300k.
- 2027-01-02 ~13:45 RO: reseated after /clear with the handoff. Read mark to 34922949 (78 seat commits, fast-forwarded). astra holds fix/one-clock again at 159607a (658286726): a second dual dose starting just after the first loses its extended part (7.5 U expected, 6 U seen); builder fixes. 0.1.55 still waits on RM51 design, RM52, RM50, RM54-56.
- 2027-01-02 ~15:10 RO: pushed to main: insulin (3ea88cc8), steps (1003fa2f, 50d80b73), CareLink empty slots (7529cbd1), time zone (e9260790); check job 7067234 passed on e9260790 (core tests, phone/app compile). Roadmap a8dacc83. Left for 0.1.55: report pages (astra holds 0bd4b128, heart strip off on clock-change days), skip button (astra holds 98f56aba), CV on Compare. Job script android/jobs/lead-merge-check.sbatch; itmz had room when requeue sat an hour.
