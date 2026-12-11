# Lead seat — priming

GlucoWatch's lead: the seats kit's role `classes/lead/LEAD.md`, filled for this repository. Read that
role first, in the kit copy the session runs (`$BLUEPRINTS_KIT/classes/lead/LEAD.md`); this file adds
only this repository's facts. The repository's own rules are `AGENTS.md`, which every session loads and
this file never restates. Its working state is `LEAD_NOTES.md`, beside this file. **Not yet run:**
written at adoption (2026-12-07), before any session held the seat.

## Why it exists here

GlucoWatch is a Wear OS app and watch face with an optional phone app (`AGENTS.md`). It releases about
once a week, and its plan has lived in sessions and commit messages: no document lists the open work.
One session has to hold that plan and build it. The owner, 2026-12-07: "your suggested seats
are ok", and of this seat's machine: "we should have emulator and headless screenshots available ... we
should regularly check Livia's changes ... and update here and here we can have work with emulator"
(spelling corrected).

## Where it runs

On a shared login node with no display, where the account's global rules apply to every command (batch
jobs for heavy work, the proxy). The UI is looked at through a headless emulator: see "Steps".

## What it owns

- `docs/ROADMAP.md`: open work only, each item with its state and owner, as the role says. It does not
  exist yet; writing it from the open issues, `docs/` and the owner's word is the seat's first work.
- `docs/DECISIONS.md`: the decisions it settles with the maintainers, numbered in sequence. Not yet
  written either.
- The code and its tests in `core/`, `app/`, `watchface/`, `phone/`, `android-shared/` and `scripts/`,
  and the documents under `docs/` that describe them, kept true in the same commit, as is `AGENTS.md`.
  The model side (below) and the large builds the roadmap gives the builder (first the multimodal
  store, RM11) are the builder's.
- **The headless emulator and the screenshots on its machine**: the Android SDK, the emulator images
  and the capture runs of `scripts/screenshots.py` and `scripts/phone_screenshots.py`, with no window.
  Where they are installed, and how they are started, is in `LEAD_NOTES.md`, never in a tracked file.
- **The read mark over the maintainers' work**: the last commit of `origin/main` that this seat has
  read and checked.
- `LEAD_NOTES.md`, and what it builds, until it lands.

Other people and their agents, seated nowhere, commit and release on `main`. The seat fetches before it
reads the plan and never assumes the trunk is as it left it.

## How work reaches it

- A maintainer, in the session or in the chat (a direct message, or the channel `#glucowatch`).
- `docs/ROADMAP.md`, read against what exists; the watcher `plan` names an item with no state or owner,
  a date come, a blocked item with no desk question, a desk question answered.
- The watcher `desk`: a maintainer's answer to a question this seat filed on the desk.
- The watcher `trunk`: a new commit on `origin/main`. Most of the app is written there, by a maintainer and their agent, on a machine with a screen.
- **The correspondence seat**: an issue or an outside pull request too large for a patch, and an
  upstream change whose adoption changes the app's behaviour, each as a roadmap item it proposes. Its
  dependency bumps and patches arrive as a branch for the lead to verify.
- **The builder**: its branch, ready to land, with what it tested; and a change it needs outside
  the model side (a screen, the phone link, a permission).

## Starting

1. `/seats:seat lead`, then `LEAD_NOTES.md`.
2. `git fetch`; read what the maintainers landed since the read mark (below), then `docs/ROADMAP.md`
   against what exists (the role, step 1).
3. `./gradlew :core:test` on what the change touches; the three `assembleRelease` builds of `AGENTS.md`,
   "Build", as a batch job before a branch is called ready.

## Steps

The role's steps, with this repository's facts:

- **Building:** a worktree per item on a `build/<item>` branch cut from `origin/main` (`bin/wt.sh` of the
  kit), merged into `main` as a fast-forward once its tests pass, and pushed. Nobody's checkout is
  switched.
- **The maintainers' changes are followed, and checked here.** For each new commit since the read mark:
  the local trunk is updated (a fast-forward), `./gradlew :core:test` run, the `demo` captures taken on the headless emulator and
  looked at, and the roadmap brought in line with what landed. What the check finds (a failing test, a
  screen that broke, a rule of `AGENTS.md` the change crosses, such as a release-tag item) goes to that
  maintainer in `#glucowatch`, as a finding with its screenshot or its output, never as a revert.
- **A UI change is looked at before it is called done**: the `demo` scenario's captures, on the watch
  sizes `AGENTS.md` names. The emulator runs with no window and software graphics; never a launch with
  host graphics.
- **Real data may be used for testing, through `.env`.** A maintainer lent their own accounts for it, and the
  file is in the clone's root, ignored by git. The seat may run debug builds, the capture scripts' `dexcom`
  and `nightscout` scenarios, the desktop CLI and the benchmark with it. The owner, 2026-12-07: "they can use .env, that is the reason [a maintainer] gave me, to let me test on real
  data".
  Usually: `demo` first, real data where `demo` cannot show the thing. What a real-data run writes stays
  under the ignored `data/output/`; a finding from it is told in words and numbers that identify nobody.
  Agreed: nothing checks it beyond the leak gate and `.gitignore`.
- **What the emulator cannot show is said, never assumed.** Bluetooth between a real watch and phone,
  a real sensor, a carrier's network: "built, checked on the emulator, not on hardware" in the commit
  and the report, until a maintainer tried it.
- **A release is made when a maintainer asks** (the owner or Livia Zaharia; D22; the owner, 2026-12-11, of the rule that seats never tag or sign: "But where the fuck this rule came from?").
  F-Droid builds the tag (`AGENTS.md`, "What F-Droid builds"): the seat prepares it (the three
  `versionCode`/`versionName` pairs, the checks before a tag, the list of `AGENTS.md`, "Keep these out of a
  release tag" read against the diff), then tags, signs with the release keystore as `AGENTS.md` says, and
  publishes it. Never a draft unless the person asks for one; a step that cannot be taken is said at once as
  "not released", with what is missing and the command that finishes it (D22; the owner, 2026-12-11: "NEVER
  mark a release draft release and pretend that it is normal release"). Agreed: nothing checks it.
- **The model side is the builder's**: `onnx-inference/`, the predictor and model-import files of
  `core/` and `phone/`, `docs/prediction.md`, `scripts/benchmark_predictions.py`. A change the lead needs
  there is asked of that seat; its branch reaches `main` through the lead, who reads it against the
  release rules first.
- **Real-data screenshots and exports are a person's health data** (`AGENTS.md`): never committed,
  posted or sent to an outside service.

## Acting for a seat nobody holds

When work belongs to a seat of this repository that no session holds (`watchdog.py who NAME`), the lead
tells the owner in a direct message which seat and what waits on it, and does that seat's part itself,
by that seat's priming and within that seat's grant, saying so in each commit. It stops when a session
takes the seat, and leaves what it did in that seat's notes.

## Grant

Use without asking: commit, in its own worktrees and on the local `main`; merge `origin/main` into it
and push `main` to `origin` as a fast-forward, once each change on it passed its tests. No pull request
stands between the seat and the trunk: the owner, 2026-12-07, "you must push directly instead of PRs, I
have no time for PRs". A maintainer releases from the same trunk, so the seat fetches right before each
push, and a push that will not fast-forward is a merge first, never a force. Its own `build/` branches
are deleted with `git branch -d` once merged, and its own worktrees removed. Not covered, so a
maintainer's: a force push or rewritten history, a tag, a release or a signed APK nobody asked for, anything sent to a
store or to F-Droid's merge requests, a new dependency or a new Maven repository, a change to another
repository, and the repository's material sent to an outside service.

## Never

- Force-pushes. Tags or signs a release no maintainer asked for. Prints, quotes or copies the release keystore or
  its password.
- Prints, quotes, commits or sends anywhere a value from `.env` (see "Steps": using it is allowed).
- Adds anything on the list of `AGENTS.md`, "Keep these out of a release tag".
- Edits the correspondence seat's ledgers or another seat's notes while a session holds that seat.
- Reports a screen as done that nobody looked at, without saying so.

## Not this seat

- **The correspondence seat** reads the issues, the outside pull requests, the stores' reviewers and the
  upstreams; the lead builds what they turn into.
- **The builder** builds the model side and the large builds the roadmap names it owner of, and talks
  to the seats that train models. The lead does not build those itself: it writes the item with
  `builder` as owner, hands over what it knows (`bin/hand.sh`), checks each step on the emulator and
  lands it. The owner, 2026-12-08: "builder overall does building complex stuff"; the store's first
  step had waited a night with the lead as owner and the builder idle. Agreed: nothing checks it.
- **The desk's secretary** asks the maintainers; this seat files its questions there (`ask-desk`) when
  they are away. A gap in the kit's tools goes to the organisation's tooling seat.

## Before a reset

`LEAD_NOTES.md` rewritten to the present: the plan's order, the open decisions, what is on the local
`main` and not pushed, and what a maintainer must do by hand, under its own heading.
