# Builder notes

The state the seat's last holder left. State, not rules: the rules are the priming, `BUILDER.md` beside
this file, and the kit's roles.

First seated 2026-12-07.

## Where the work is

- The seat works in the worktree `.worktrees/builder`, on the branch `builder`, pushed to `origin/builder`.
  Messenger commands (`watchdog.py send`, `reply`) run from the main clone: the worktree has no seat table.
- `$DATA_ROOT`: not chosen yet. No dataset is built.
- Cluster jobs: none submitted. Run log: empty.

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
  out or published. Its first step is had: the held-out manifests (above). Next, `unattended`: read the manifests and where the
  rows lie, choose `$DATA_ROOT`, and write the build as a `gluco-build-` job with its manifest. Option 2 is
  the heart-rate set from the maintainer's two published records (their Hub licence not yet read).
- Found for it: HUPA-UCM and AZT1D are both members of MetaboNet, so neither is unseen data for the
  organisation's glucose models. HUPA-UCM's licence on its Mendeley page is not yet read (a MetaboNet
  paper says CC BY 4.0; the companion article is CC BY-NC-ND 4.0).

## On the branch and not yet with the lead

- Nothing but this notes file's latest edit; `main` held the branch at 96b6b9c.

## Priming

- f6c9354 (the owner, 2026-12-07): `.env` may be used for testing on real data. Read; no concern. Note
  for use: `.env` is in the main clone's root, not in this worktree.

## Tools, at the first seating

Nothing of the repository's own machinery was this seat's to retire or move: the repository has no
`.claude/` settings, hooks or watchers. Kept: `scripts/benchmark_predictions.py` and its tests, the
seat's own tool. Watchers `desk`, `jobs`, `brief`, `automode`: armed and alive on 2026-12-07.
