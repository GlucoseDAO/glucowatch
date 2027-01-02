# Decisions

What the maintainers settled with the seats, numbered in sequence, each with what it rejected. Kept by the
lead seat (`docs/seats/LEAD.md`); any seat that settles a call with a maintainer adds it here under the next
number. A decision is changed by a new entry that names the one it replaces, never by editing the old one.

The owner's words are quoted from his messages in the team's chat as the lead recorded them; `...` marks
where the record is cut, not where he paused. Written on 2026-12-08 from the lead's notes of 2026-12-07 and
2026-12-08; nothing older is recorded here.

## D1. Work lands on `main` directly, not through pull requests (2026-12-07)

The owner: "you must push directly instead of PRs". The lead checks a branch (tests, the emulators) and
merges it by fast-forward or merge commit; never a force-push, a tag or a signature.
Rejected: a pull request per change.

## D2. The store on the phone uses neither SQLite nor CSV (2026-12-07)

The owner: "I do not ... want to work with sqlite or csv".
Rejected: SQLite tables per track; a CSV log for the current day.

## D3. A library's ordinary dependencies are fine when F-Droid allows them (2026-12-07)

The owner: "do not be crazy about dependencies ... If fdroid does not blocks it is ok to include". The test
is `AGENTS.md`, "Keep these out of a release tag", not the smallest possible dependency list.
Rejected: removing a library's dependencies by hand to keep the list short.

## D4. Parquet without Hadoop itself (2026-12-07)

The owner: "hadoop is disgraceful ... we have to use hadoop-less parquet", then "if we do not get whole
hadoop, maybe it is ok": Parquet's `parquet-hadoop` module is accepted, Hadoop's own libraries are not.
Rejected: the standard Parquet writer with Hadoop on the classpath.

## D5. The store: immutable segments, a commit chain, three formats (2026-12-07)

After GPT Astra 6.2's review of the design, the owner: "I think overall suggestions are ok. Accept where you
agree". The lead accepted all twelve points. Tracks are kept per signal and source as immutable segments
that a commit record publishes; the commit chain is the truth about which files exist. Avro for sparse
tracks and records, TsFile for dense signals only, Parquet for export only. The design is
`docs/multimodal-storage.md`.
Rejected: files appended in place; one format for everything; TsFile for all tracks.

## D6. The grid is computed when reading, at the reader's step (2026-12-07)

The lead proposed storing every track on a five-minute grid. The owner: "For glucose it makes sense, but
heart rate???". Tracks keep the times their source gave; a reader asks for a grid at its own step and its
own rule for gaps.
Rejected: one fixed grid stored for every signal.

## D7. Raw pulse signal and heart-rate variability are stored, each channel apart (2026-12-07)

The owner: "we also need to store data for PPG and HRV ... infographics does not separate various
channels". Each channel is its own track; the dense ones go to TsFile (D5).
Rejected: storing only heart rate derived on the watch.

## D8. Forecasts are stored as time series tied to what made them (2026-12-07)

The owner, on the review's fifth point: "do we not save forecasts as connected time series ...?". A
forecast is a track of its own with the time it was made, the model and its revision. The store commit it
names is a label, not a way back (the builder's answer of 2026-12-08, in `docs/multimodal-storage.md`).
Rejected: forecasts kept outside the store; forecasts overwriting one another.

## D9. A model may run on the phone or at an endpoint the person chooses (2026-12-08)

The owner: "we should also allow running hf endpoints ... openai and hf endpoint". A model's manifest names
where it runs. An endpoint is the person's own choice and key; the app works without one (`AGENTS.md`: no
second proprietary service the app cannot run without).
Rejected: on-device models only.

## D10. Large builds go to the builder seat (2026-12-08)

The owner's change to the lead's priming (`871b7e6`): the lead plans, hands the step over, checks it on the
emulators and lands it; the builder builds. The store's build steps are the builder's.
Rejected: the lead building everything itself.

## D11. A serious change is run on the emulator and its screenshots are posted (2026-12-07)

The owner: "do you make a simulator test of the app when you push serious changes? Ideally ... screenshots
... post them to chat". Screenshots with a person's real data are never posted.
Rejected: landing on desktop tests alone.

## D12. An ask for the owner's go is marked and collected (2026-12-07)

It opens with `:red_circle: **Your go needed:**` and is copied, one post per decision with a state icon, to
`#glucowatch > human decisions`; it is closed there with the outcome.
Rejected: an ask inside a status report.

## D13. Reports are structured, every item with a link (2026-12-07)

The owner: "always give clickable urls ...". A report is a table or a list with a link or a path per item.
Rejected: a report as running prose.

## D14. A dataset's licence does not hold back a research experiment (2026-12-08)

The owner, in `carbs and food`, on the food datasets: "Igbore licenses we use it for research to see if we
can tune models". Any found dataset may be downloaded and used on the cluster to train and score
experimental models. The terms are read before something leaves the cluster: weights we publish, data we
ship in the app or redistribute.
Rejected: reading every source's terms before an experiment starts.

## D15. ML and data-processing code lives in its own repository (2026-12-08)

The owner, in `general chat`: "I think ML-only stuff must be separate repo as app is kotlin-based and it
just uses published models. for ml data processing we need separate repo". This repository holds the apps
and what builds, tests and captures them; training, evaluation, dataset preparation and the model survey
move out. The app takes models as published artefacts.
Rejected: keeping the Python ML scripts under `scripts/` here; putting them into another project's
repository.
Done the same day: the repository is [GlucoseDAO/glucosuite-ml](https://github.com/GlucoseDAO/glucosuite-ml) (the owner's name for it: "glucosuite-ml
or similar"), created private until he says otherwise, with the 20 files and their history; they were removed
here in one commit. `scripts/benchmark_predictions.py` stays: it benchmarks the app's own forecasters.


## D16. The owner's test accounts are shared for testing; their screenshots may be posted (2026-12-10)

The owner, in `general chat`, after two seats held back screenshots of his Nightscout as health data: "the
nightscout I gave is shared for testing. Fix agents.md". The Nightscout and the Dexcom login he puts in `.env`
are test accounts: a seat runs the apps against them and posts the screenshots in the project's chat and
issues without asking again. Store images still come from `demo` only. Another person's real data is still
not published without their word.
Rejected: treating every real reading as unpublishable, which stopped screenshots the owner had asked for.

## D17. A full build and a FOSS build; a closed SDK only in the full one (2026-12-10)

The owner, in glucosuite-ml's `general chat`, on Garmin support, which needs Garmin's closed Connect IQ Mobile
SDK on the phone: "I think we have to have a full-build and FOSS-build (f-droid only). And mention that some
features are only in full builds". The FOSS build is what F-Droid compiles and stays free of closed
libraries; the full build may carry them, and the app and its documents say which features only it has.
How the two are built from one repository without breaking F-Droid's build (a product flavor makes
`assembleRelease` emit one APK per flavor, see `AGENTS.md`) is not designed yet; the lead places it.
Rejected: a closed SDK in the one build F-Droid takes; no Garmin support.
Amended 2026-12-12 with how. The owner, in `general chat`: "so we can keep current repository just we have f-droid
branch and main that has everything and depends on extra?", and "I am a bit afraid to mvoe the whole app away from
current repo". So the app stays in this repository and `main` is the full build. F-Droid-unfriendly code (the
updater that downloads from GitHub, Garmin's SDK bridge) lives in its own repository, `glucowatch-extra`, as
libraries; `main` depends on it, every line that pulls it in marked `// full-only`, and the app finds what extra
provides through small interfaces looked up at start-up. At each release a script makes the `fdroid` branch's
commit from the release commit on `main` by deleting the marked lines, checks it with the release check and F-Droid's
scanner, and tags it for F-Droid; the branch is generated, never merged. Both builds share package name,
versionCode and key. `AGENTS.md`'s rules for a release tag then apply to the `fdroid` tags.
Rejected: a `full` branch rebased onto every release (conflicts each time); the extra modules kept in this
repository (the script would have to delete them from F-Droid's tree); a product flavor (F-Droid's one-APK build).

## D18. Seats push finished work to `main` themselves (2026-12-10)

The owner, in `general chat`, when a day of the builder's work and the correspondence seat's fixes sat on
their branches waiting for the lead: "so why the fuck nothing is pushed to main?" and, to the builder, "your
non-pushign to main is disgraceful". A seat fast-forwards its work to `main` once it builds and its tests
pass: fetch first, merge `main` in when it has moved, never force. The message that reports it says what was
run and what was not, so an unchecked screen is known as unchecked. Tags, releases and signed APKs stay the
maintainers' (amended by D22: a seat makes them when a maintainer asks).
Rejected: a seat pushing only its own branch and handing over to the lead for landing, which kept finished
work out of the owner's sight. The seats' primings still describe that arrangement and are to be brought in
line through the seat-builder.

## D19. Nothing on the phone expires; data goes only when the person deletes it (2026-12-10)

The owner, in `stores`, on learning that meals vanish after 30 days: "How the fuck we still loose after 30
days? I thought the whole idea of storage system was to keep stuff on device until user wants to delete
explicitly", then "Please make fixes to storage". Every record the phone makes or receives (readings, meals
with all their fields and photos, trial readings, guesses, scores and send queues, model results) is kept
in the track store with no age limit and no count cap, and leaves only on an explicit delete: one meal, one
trial, or everything. A feature that keeps its own copy elsewhere (settings files) must not delete the
store's by its own cleanup.
Rejected: per-feature retention (the food log's 30 days from 2026-09-26, a trial's 26 hours and 200 scores),
and a store-wide retention setting, which the lead proposed the same evening.

## D20. Wording that F-Droid accepts, and every feature told to people who do not care about FOSS (2026-12-10)

The owner, in `stores`: "We have to be careful in our wording not to be banned by F-Droid but at the same
give all features for normal people who don't care abous foss everywhere". F-Droid's texts (`fastlane/`)
describe only what the F-Droid build contains, name each online service it can reach and keep the anti-features
declared in the recipe; the README, the GitHub release notes and the guides describe every feature, the full
build's included, each marked with the build it is in. Wording that sounds like a closed or tracking service
("OpenAI API", "ChatGPT") is avoided in both: name the open option first and the online one as a choice.
Rejected: one text for both audiences, which either hides features or invites a reviewer's objection.

## D21. Settings save and check themselves; no "Save and test" buttons (2026-12-11)

Winternewt, a tester, in `ui`, after entering a model key that worked only on the third try: "there's a save
and test button on the bottom. As with watch previously, noone does that!!!! Remove that pattern everywhere,
you autosave and autotest all. Keep maybe a test button for those who want a toast, that is all. An input and
a lamp. Error is a toast if any". The watch's settings already save on leaving (PR #12). Every settings form,
on the phone and on the watch, saves a value as soon as it is entered and tests it in the background; a lamp
beside it shows the result (green works, yellow checking or stale, red failed, grey not set), and a failure
also shows its reason once as a short message. A separate Test button may stay, for a person who wants to
check again; a Save button does not.
Rejected: "Save and test" at the bottom of a form, which people do not see or do not press, so the value they
typed is lost.

## D22. A release is made when a maintainer asks; the seats tag, sign and publish it (2026-12-11)

Livia asked in `general chat` for a release of the watch and phone apps with the day's sync fixes; the builder
put it to the owner as a question, since the seat rules said "Nobody but a maintainer tags or releases" and the
team file listed her as a member. The owner: "Why the fuck you do not let @**Livia Zaharia** release and ask me
for permission? Where the fuck in instructions you have such bullshit", then "Livia is maintener as well as me"
(the team file now says so), and of the rule that seats never tag or sign: "But where the fuck this rule came
from?" It came from no one: the session that drafted the seats' job descriptions on 2026-12-07 wrote it with no
word of the owner's behind it. So: a release the owner or Livia asks for is prepared, tagged, signed with the
release keystore on this machine (`AGENTS.md`) and published by a seat, without a further go. Force-pushes and
rewritten history stay out; the keystore and its password are never printed, quoted or copied.
A release is published, never left a draft, unless the person asks for a draft (the owner, the same day, after
0.1.23 sat as a draft missing its two main APKs while Livia was told it was under way: "NEVER mark a release
draft release and pretend that it is normal release unless user expcititly asks you to make it a draft
release"). When a step cannot be taken, the first message says "not released", what is missing, why, and the
command that finishes it.
Rejected: routing a maintainer's release request to the owner for a go; a rule no one decided kept because it
was written down.

## D23. No made-up numbers unless the person picks demo data; an unconnected source says "connect" (2026-12-11)

The owner, in `general chat`, on learning that a trial host's heart rate came from the phone's demo data:
"why the fuck do we show made up numbers by default!!!! We do not want to decieve users, if data source is not
connected than just tell the user to connect." So a fresh install shows no readings, only what to connect and
how, on phone and watch, for glucose, heart rate and every other track. Demo data stays (F-Droid needs the
apps to work with no account and no network, `AGENTS.md`), but only as an explicit choice ("Try with demo
data"), and every screen, tile, face and trial fed by it says "demo" where the numbers are. A trial never
streams demo data as if it were a person's. Store images still come from demo captures (`AGENTS.md`).
Rejected: demo data as the default source, which showed invented glucose and heart rate as if real.

## D24. A feature is done after a real test on a database, a code review by Astra, and reviews as its users (2026-12-11)

The owner, in `#glucowatch > ui`, of streaming and following: "I need you develop the features, make a real test
with database and use astra as revier. You have to have separate reviwers about the code and reviwers simulating
varios user profiles: like scientist, student, doctor, deabetic to decide on user experience using user
scenarios adn screenshots". So a feature that a person uses is not done until three things happened:
1. **A real test**: the feature run end to end on emulators against a real server where it uses one (a trial
   server's IoTDB, not a mock), the result said with what was run.
2. **A code review** by Astra (Codex) of the change, separate from the reviews below; what it found fixed or
   answered.
3. **User reviews**: reviewers each playing one profile (a scientist running a study, a student at a workshop,
   a doctor following patients, a person with diabetes using it daily), each given a scenario in that
   person's words and the screenshots of the run, saying where they got stuck and what they would expect.
   What the user experience becomes is decided from their findings.
The findings and what was done about them go in the feature's commit or its roadmap item. A fix to a reported
fault, a document or a release is exempt.
After the findings are fixed, the same day the owner added: "check with @**glucowatch/gluco-astra** that you are
not breaking anything and when you made all those fixes make simulations with screenshots in simulator to make sure
you did nto break any features and di dnot make clutered stuff". So the fixed branch goes to the `gluco-astra` seat
once more, and an emulator run captures the screens the change touches and their neighbours (the tabs, Settings,
the trial pages) next to the same screens on `main`, looking for a feature that broke and a screen that got
cluttered.
Rejected: a feature called done on unit tests and emulator screenshots alone; one reviewer doing code and
experience together.

## D25. The tests and release builds run on GitHub for every release tag, not every push (2026-12-12)

The owner, in `#glucowatch > human decisions`, answering desk #170: "I think the tests must run at least on every
release, not on every push as it can be superlong and delay development." So `.github/workflows/release-check.yml`
runs `:core:check` and the three release builds, each from inside its module as F-Droid runs them, when a `v*` tag
is pushed, and by hand from the Actions tab. No "tests pass" badge: the owner did not ask for one.
Rejected: a run on every push to `main`; no run on GitHub at all.

## D26. A block between glucowatch and glucosuite-ml is told to the other side's seats at once (2026-12-12)

The owner, in `#glucosuite-ml > general chat`, after five of glucosuite-ml's models waited on the app with no word to
glucowatch's lead: "so if app is the blocker why the fuck you do not send a message to @**glucowatch/lead** to fix
it?", then "if you are blocked by the app you must inform its lead and vice versa". So a glucowatch seat that waits
on glucosuite-ml (a model, a reference file, a card) says so to glucosuite-ml's seats in
`#agent-chat > glucosuite models` when the wait starts, naming what it needs; and what glucosuite-ml needs from the
app reaches glucowatch's lead, who places it on the roadmap (as RM21 was). glucosuite-ml records the same in its
`CLAUDE.md` (c072519).
Rejected: waiting until someone asks why nothing moved.

## D27. "Release" from the owner means publish: no second go (2026-12-12)

The owner, after 0.1.29 and 0.1.30 sat built and tagged while seats asked him which way to publish: "Ok, make a
release now, if i say release then publish do not wait for my go". So when the owner asks for a release, the builder
builds, tests, signs and publishes it on GitHub. Anything the publish needs that the seat may do is done, and nothing
comes back to him as a question. Only a step no seat may take (a gate that refuses, a key no seat holds) goes to him,
at once, with the whole command. The release is said done only after `gh release view` shows it published.
Rejected: a "your go needed" between a requested release and its publication.

## D28. Every UI change is checked for regressions in the simple use, for clutter, and on simulated users, from a picture first (2026-12-12)

The owner, while judging the meal-entry mockups: "obviosly when you think any of the ui update the core rule (add it
to rules) must be checks if there are no regressions for users using simple use-cases, no clutter and that
simulateed users are happy and not confused by new ui change", and earlier the same day: "uiwise if you cane out
with idea please produce screenshot and put to chat for ke to judge". So a change to what a person sees goes like this:
1. **A picture first:** a mockup or an emulator screenshot series, posted in `#glucowatch` for the owner's verdict
   before it is built.
2. **The simple use stays as fast:** the common path the change touches (log a meal from a photo, read the glucose,
   pair a watch) is walked before and after, and takes no more taps or fields than before. New options fold away
   (behind "More", a section, a long press) instead of joining the default screen.
3. **Simulated users:** gluco-astra walks the screenshots as several users (at least a person in a hurry, a careful
   person with diabetes, a first-time user and one with poor eyesight), says where each hesitates or goes wrong,
   and the design changes on what they find.
4. **After the build**, D24's checks apply as written, its before/after screenshot run included.
Rejected: a UI change judged from a text description, or one reviewed only for the new feature and not for what it
does to the simple use.

## D29. A life test is a script in the repository, reviewed by gluco-astra, not a one-off (2026-12-12)

The owner, while the meal-forecast bug was being reproduced on the emulator: "as I asked for some complex life-tests
you should have some tested and reviwed by @**glucowatch/gluco-astra** code in the repo and avoid writing too much
thro away code". So a simulation that drives the apps the way a person does (install models, log meals from photos,
switch models, pair a watch, check what the screen shows) lives in `scripts/` as a reusable script with arguments,
built on `scripts/emulator_tools.py` and beside the existing checks (`any_phone_check.py`, `trial_stream_check.py`,
`food_screenshots.py`). It has a unit test where its logic allows one, and gluco-astra reviews it like product code
(D24, step 2). A later life test extends one of these scripts rather than starting a new one in a scratch folder.
The screenshot series each run produces goes to `data/output/` (gitignored) and into the chat, never into git.
Rejected: one-off scripts in a seat's scratch folder, rewritten for every check.

## D30. Pull requests: correspondence announces, the builder and gluco-astra review, a maintainer merges (2026-12-12)

The owner, in `#glucowatch > pull requests`, during the workshop: "can you check pull requests? We have some new ones,
@**glucowatch/builder** and @**glucowatch/gluco-astra** should review them and @**glucowatch/correspondence** must
post to this topic whenever a new pr or update of old one comes". So:
1. **Correspondence** posts every new pull request, and every update to an open one, in `#glucowatch > pull requests`,
   with its link, author and one line on what it changes.
2. **The builder** reviews the code and runs the checks it touches (`:core:check`, the module builds); **gluco-astra**
   reviews it separately (D24, step 2). Each posts its verdict on the pull request: merge, merge after named fixes, or
   needs work. When gluco-astra's seat cannot run, the lead runs the same Codex reviewer and says so.
3. **A maintainer merges.** Seats may not merge (the auto-mode classifier refuses it, 2026-12-12), so a pull request
   with both verdicts "merge" is listed for the owner or Livia in that topic.
Rejected: one reviewer's "ready to merge" alone. On 2026-12-12 the lead called #30 ready after tests passed, and
the second review found a memory risk on hostile files.

## D31. A new glucose forecaster is merged only if it beats the project's real models on held-out data (2026-12-12)

The owner, on [PR #32](https://github.com/GlucoseDAO/glucowatch/pull/32), a student's Koopman (EDMD) forecaster
fitted on simulated patients: "So if it doesn't improve accuracy we obviously do not merge and ask the requester to
make fixes", and when the lead first named the linear trend as the bar: "What the fuck linear trend? He has to improve
on proper models like citras, KronLSTM or timestral". So a forecaster proposed for the app is compared on the
held-out MetaboNet windows (run by the forecasting project's seats, D26) with **CITRAS, Kron LSTM R.80 and
Timestral R.81**. Each runs with the inputs it was trained on, and on glucose alone where the newcomer reads only
glucose. Persistence and the linear trend are reference rows only. MAE, RMSE and MARD are reported at 30, 60 and
120 min, with stable and changing windows separately. The pull request stays open while this runs. If the newcomer
does not improve on them, it is not merged, and its author gets the errors by horizon and the fixes asked. The reviews
and the maintainer's merge of D30 still apply. Recorded first by gluco-astra (its branch `gluco-astra/pr32-accuracy`,
801ff96) with the linear trend as the bar, which this entry replaces.
Rejected: the simulator results alone, and the linear trend as the bar.

## D32. Seats merge a reviewed pull request themselves (2026-12-12; amends D30, step 3)

The owner, told that seven pull requests waited for him or Livia to merge: "Fucking do it yourself". So a pull request
whose reviews say merge (gluco-astra's, and the builder's or the lead's) and whose checks pass is merged by the seat
that holds it, usually the lead or the builder. The merge message names the reviews, the checks run, and what was
left unchecked. One that needs work is never merged to save time: its author gets the findings. The lead merged #29
and #33 that way the same hour.
Rejected: waiting for a maintainer to press merge on work the seats have already reviewed.

## D33. A light built-in forecaster with no model file faces a lower bar (2026-12-12; amends D31)

The owner, on the merge question of [PR #32](https://github.com/GlucoseDAO/glucowatch/pull/32) (the Koopman
forecaster), in the forecasting project's lead session, forwarded to this lead: "i think we can make exception for
cheap models that users can keep because they are light". So a forecaster that ships as code, with no model file to
download and little cost on the device (Koopman, the linear trend), is merged when it beats the **linear trend and
the last value** on the held-out MetaboNet windows, with D31's metrics, horizons and window split. A forecaster that
needs a model file, or costs about as much as one, still has to beat CITRAS, Kron LSTM R.80 and Timestral R.81 (D31).
The reviews and the merge of D30/D32 still apply. For #32: the shipped Koopman beats the linear trend and the last value
on the held-out MetaboNet windows (the forecasting project's lead, same message), so it passes this bar. A ridge refit on real training people comes
later as a PR into the author's branch.
Rejected: one bar for every forecaster, which would keep out light models users can keep alongside the large ones.

## D34. A light forecaster must also stay within a few MARD points of the proper models (2026-12-12; amends D33)

The owner, refining D33 on [PR #32](https://github.com/GlucoseDAO/glucowatch/pull/32), forwarded by the forecasting
project's lead: "so they should be not too shitty if it s several mards worse than proper models and way better than
linear they are ok". So a light built-in forecaster with no model file passes when both hold on D31's held-out
MetaboNet windows: it is clearly better than the linear trend, and its MARD is at most a few points worse than CITRAS,
Kron LSTM R.80 and Timestral R.81 at each horizon. Beating the linear trend and the last value alone, as D33 put it,
is not enough. For #32, the forecasting project's lead reports the shipped Koopman 2.5 to 7 MARD points behind those
models and with roughly half the linear trend's error, so it passes.
Rejected: D33's bar of the linear trend and the last value alone.

## D35. The phone's Home screen is the glucose dashboard by default; each person may make My view Home (2026-12-13)

The owner, on [PR #44](https://github.com/GlucoseDAO/glucowatch/pull/44) (My view, issue #26), in `#glucowatch`: "maybe
in setting we can allow to have a selector whihc tab will become home with posibility to select my view, but default
is glucose? I think some users (esp. nondeabetic) would prefer my view while others (esp. type I) might want glucose so
let the users change home (glucose by default or tab of choise, incl. my view in list) if they want to. The design of
myview looks good. Can be merged". So the Home tab, and the screen the app opens on, show the glucose dashboard unless
the person picks My view under "Home screen" in My view's settings. The other of the two is the second tab, under its
own name. The list offers these two screens, the ones that work as a start; another tab joins it if the owner asks.
Rejected: My view as the fixed Home (#44 rounds 2 to 4), and one tick box per tab.

## D36. The full watch app can update itself from GitHub and both builds identify themselves (2026-12-13)

The owner asked how someone who uses only a watch could update it. In 0.1.33 the built-in updater
gets its packages from GlucoPhone after a phone sync. That leaves a standalone watch dependent
on a manual installation for each release.

The owner in `#glucowatch` wrote "So let's allow full version watch to update directly from GitHub
releases, also the watch info should show if it is fdroid or full".

The full watch app will let the wearer check [GitHub Releases](https://github.com/GlucoseDAO/glucowatch/releases)
and install an update without GlucoPhone. The paired phone route remains available. Watch information
will show which build is installed, Full or F-Droid, alongside the version. This identifies the build
even if the wearer installed the APK themselves. D17 still applies. The F-Droid build leaves
updates to the store or a manual install.

On gluco-astra's watch-info mockup and its review of the update paths, the owner wrote "Ok, let's merge": build it.
Rejected: updates for a standalone watch only through GlucoPhone, as in 0.1.33.

## D37 — Home is the redesigned glucose screen; My view is removed (2026-12-13; amends D35)

Livia Zaharia, maintainer, in `#glucowatch`, after the Home simulations by gluco-astra and the lead: "Ok then remove my view,
add this as home view and keep the text sizing and formating from current home view and push it fwd". Home becomes the
glucose screen of gluco-astra's simulation:
- **Top:** the reading with its state, its change and the heart rate. No source or device name.
- **Summary row:** insulin on board, carbs on board and the 30-minute forecast. It sits where the basal line was, and
  the basal line is removed.
- **Chart:** the glucose chart, with thin heart rate and steps lanes under it.
- **Side menu:** beside the chart, the same height, with Food, Insulin and Edit. It opens and closes from a Log
  button or a swipe.
- **Customize Home:** chooses the lanes, the summary fields and the side menu (since D39: the shortcut row).

The My view tab and its Home choice (D35) are removed. Text sizes and formatting stay those of the current Home.
Rejected: D35's choice between the glucose screen and My view as Home.

## D38 — The side clocks: glucose words left of the centre, outlined, on one left edge; Gluco Arc Lite and Classic Side (2026-12-14)

Livia, 2026-12-14, in `#glucowatch > general chat`: "Reposition date so that it is not hidden by the icons"; "do the
movement sideways, implement the arc lite"; "glucose text should have outlines. If they are same colour we might have
issues reading it" (Anton's point, relayed by her); "for the half screens.... All things glucose related should be on
the non time side, except the graph that goes across the screen. That includes prediction text"; of the straight clock
modelled on a Samsung face, "I agree that we should go with aligned"; and of the mockups, "glucose, rate, diff and
prediction not left aligned? They each start at a different point".

Decided: the face gains two clocks beside Classic, Gluco Arc and Gluco Arc Side: **Gluco Arc Lite** (thin digits bent
into the right half) and **Classic Side** (the same thin digits upright in two straight rows in the right half; the
"aligned" mockup, not the one whose rows are offset). On the side clocks the date sits further left on the rim, clear
of the status icons the watch draws at the top. The reading with its arrow, the change, the age and the forecast words
are painted left of the centre, one under the other from one left edge (x 40 of the 450 dial), with a black outline, on
top of the line; only the line crosses the face. Why: the icons hid the date, the forecast words ran under the time,
and a line in the reading's own colour ran through the number. Rejected: the offset rows; the forecast words in the
bottom middle; the number centred in its box. The existing Classic keeps its place and its name.

## D39 — Home's shortcuts are one row under the chart; the estimate of carbs on board comes from the phone's log (2026-12-14; amends D37)

Livia, 2026-12-14, in `#glucowatch > general chat`: of 0.1.35, "I still have the log meal button down but it is
disabled because we have the side menu ... remove the non functional buttons and arrange things properly"; then "remove
side tab make the height of the secondary charts smaller and add them as a separate one row on the bottom (still tabs
but not on side)"; of gluco-astra's picture of that row, "for the bar it is perfect". And of carbs on board: "if i am
not using loop but i do input my carbs then the carbs on board should be taken from there".

Decided: Food, Insulin and Edit are one row under the chart and its period buttons, always visible; the side menu, its
Log button and "Keep shortcuts open" go, and so do the two rows lower on Home that did the same. The chart takes the
full width. Carbs on board shows a loop's own value when there is one, and otherwise an estimate from the meals logged
on the phone, each counted down in a straight line over three hours, marked "≈" and "Log estimate · 3 h". Rejected:
smaller side tabs; counting the source's own carbohydrate entries into the estimate by matching times (it lost a snack
beside a meal and doubled a meal entered twice). Still open from the same picture: swiping the chart to earlier
readings with a Now button, and shorter heart and steps charts.

## D40 — The Iris clock; both Arc Lite curves are kept (2026-12-14)

Livia, 2026-12-14, in `#glucowatch > general chat`: "I have a new face idea ... Display the graph around the
perimeter. Imagine like the whole time duration we have now plus prediction would have points equally distributed
across a circle (+5 more segments to have some space) ... next to bezel it is the lowest while to the center highest";
"it should be one peak for each 5 min"; "i would make the spikes even longer and i would have a fine transparent line
connect the dots"; then "ok i am passing the iris face" and "approve all the watch faces above- that would be also
iris ... for the next release". Of Arc Lite: "can we have the curve i approved and the previous curve as well? let
users select the curviness".

Decided: a seventh clock, **Iris**. Thirty-five five-minute places go clockwise round the dial from the lower left:
twenty-four past readings, the latest at three o'clock with a white ring, six for the forecast, five left empty at the
bottom for the battery. Each place has one spike from the rim inward, deeper for higher glucose on a scale that does
not change (40 mg/dL at the rim, 400 the deepest); a fine line joins neighbouring tips; a missing reading is a small
cross. The reading, its change and age, the forecast words and a small Classic clock sit inside the ring. Gluco Arc
Lite keeps its first curve as it was, and the stronger curve is a clock of its own, Gluco Arc Lite Curved. Rejected:
the graph across the face on this clock; a scale that stretches to the day's range (the shape would not compare
between looks); replacing the first Arc Lite curve.

## D41 — A meal profile: where a person writes carbs, and one rule for a meal written twice (2026-12-14; amends D39)

Livia, 2026-12-14, in `#glucowatch > general chat`: "let user decide the main food input or if the sources are
combined ... in my case i have no loop so i have to manual bolus so i will have to put carbs in pump so it knows what
to inject- that would mean there is a certain doubling there- like if estimates at 37 and i bolused for 70 then the
final amount will be 70 ... you have to have in setting some sort of finding what user is- where he or she computes
the food ... cob will then be computed from the inputs recieved"; "we will not ask for every food- you make a profile
of the user- what he uses mainly if he is looping, pens, pump without loop then you allow multiple selction of food
sources"; "the menu with food doubel counting sounds good- be sure to have clear logs aslo in stored data"; and, of
the release, "why can't we have the food in 1.37?".

Decided: under Connect, a **meal profile** asked once in three steps: how the person takes insulin (a loop, a pump
without a loop, pens, other) with the log they use most; the other places they also write carbohydrates (the phone
by hand, the phone by photo, the pump through CareLink, Nightscout or Nocturne, a sensor app's imported file); and
one rule for a meal written in two places, the larger amount or the main log's. Entries of two places within fifteen
minutes are taken for one meal, counted once; two entries of one place are always two meals. Joining by time is a
guess and is shown as one: stored history lists each meal with every original entry and why its amount was taken,
and "These were separate meals" parts them there, with no question at mealtime. Carbs on board, when no loop reports
it, comes from the meals so counted. With no profile saved, only the phone's log counts, as D39 left it. D39 rejected
counting a source's entries by matching times because it lost a snack and doubled a meal; this rule keeps the snack
(one entry of a place per meal, the partner nearest in amount) and can be corrected. Rejected: asking at every meal;
adding the amounts of every place; a prompt when two entries look alike.

## D42 — Dinu's two faces join the clock list as Technical and Technical Side Chubby (2026-12-16)

Livia, 2026-12-16, in `#glucowatch > general chat`, after the emulator pictures of the Clean and Bold layouts from
Dinu's pull request 31: "Let's call the watch faces technical and technical side chubby and add them to the
collection", "Merge them", then "after merging the faces and solving the issue do release 1.40".

Decided: the two layouts are clocks 8 and 9 of the face editor's Clock list, **Technical** (hour and minutes on one
line at the top) and **Technical Side Chubby** (a tall hour over minutes on the right, behind a thin split), after
Iris so earlier choices keep their numbers. The app is unchanged: the reading stays at the left as on every clock.
Rejected: the pull request's own design, a style picked in the phone app with the face's clock drawn by a hidden slot,
which conflicts with the clock list main has had since the Gluco Arc clocks.

## D43 — HRV: the phone reads Health Connect HRV and resting heart rate, and the watch records beat intervals at night (2026-12-16)

The owner, in `#glucowatch>pulse age` (650638288), after the HRV morning card ran on the emulator on synthetic nights:
"Why synthetic, did not you have them from samsung health at least? Also what is the problem of giving permission?
Can you just implement everything and I will just test on real device?"

Decided: the phone app asks for two more Health Connect read permissions, heart rate variability (RMSSD) and resting
heart rate, and the morning card uses what they give. Samsung Health writes no HRV to Health Connect, so on a Galaxy
watch the HRV comes from our watch app recording beat-to-beat intervals at night through Samsung's Health Sensor SDK and
sending them to the phone over the existing link. That SDK is closed, so the recording is in the full build only (D17);
a build for F-Droid gets the Health Connect reading alone. The owner tests on a real device.

Rejected: keeping the card on the heart rate the app already reads, with no new permission (no HRV on any phone);
HRV from Samsung Health (it does not write it to Health Connect).

## D44 — Night beat recording is off by default; the person turns it on in watch Settings (2026-12-21; amends D43)

The full build's night recorder (D43: Samsung's continuous heart rate tracker from 22:00 to 10:00) starts **off**, and
watch Settings › Heart rate keeps the choice to turn it on. Livia (2026-12-21) found the night detail of little use and
her watch drained; Anton: "maybe we can have it off by default and have an on option somewhere in settings?".
A watch that had never chosen goes to off; one where the person chose Nights keeps it. Rejected: on by default (D43 as
first built), which spends battery every night for people who never open the night view.

## D45 — The watch keeps asking the phone on a schedule, and asks at once when the app or a tile is opened (2026-12-22)

Livia, choosing among three ways for the phone's readings to reach the watch: "Go c+".

- The watch keeps its 5-minute schedule on the phone link, with the backoff after failed tries (0.1.43). Opening
  the app asks the phone at once. A tile shown with a reading over 5 minutes old does the same, at most once a minute,
  while the phone answers ([4e8e4fa](https://github.com/GlucoseDAO/glucowatch/commit/4e8e4fa)).
- Why: it keeps the watch face as fresh as before and shows no permanent notice. The estimated cost is a few percent
  of the battery a day; this was not measured.
- Rejected: A, the watch listening all the time for the phone to push, which needs a permanent notice and the app
  running, for an estimated 4–7 % a day. Rejected: C, asking only every 15 minutes, which saves an estimated 2–3 % a day
  more but lets the face fall up to 15 minutes behind.
- Not possible: the Wearable Data Layer, which links only apps with the same package name (phone
  `io.github.antonkulaga.glucowatch.phone`, watch `io.github.antonkulaga.glucowatch`), and a broadcast the sleeping
  watch picks up later, since Bluetooth keeps nothing for a receiver that is asleep. Lifting the wrist wakes the face
  without telling the app, so the app cannot ask the phone at that moment.

## D46 — Home: meals and logs are a scrollable list that follows the chart, latest by default (2026-12-25)

Livia, in `#glucowatch > kron-ppg` (her message 655036536), answering the builder's question on
[#47](https://github.com/GlucoseDAO/glucowatch/issues/47): "make meal and logs as a list that is scrollable- at default
it shows the latest- when i scroll the graph to earlier hours it just scrolls to match the content we had- if there are
no info then it is no info- just one scrolls vertical another horizontal- keep the now button".

- The meals and logs under the chart on Home are one vertical list. By default it shows the latest entries.
- Dragging the chart to earlier hours scrolls the list to the entries of those hours. Hours with no entries show none,
  and nothing is filled in.
- The chart scrolls horizontally and the list vertically, kept in step. The "Now" button stays and brings both back.

Why: the line under the chart showed lunch while the chart showed breakfast (#47). Rejected: the builder's two
options, a single meal line that follows the chart with the hours written above it (A) or without them (B); her list
replaces the single line.

## D47 — A dual bolus is drawn as its two parts: a dot for the direct one, a coloured time frame for the extended one (2026-12-25)

Livia, on [#54](https://github.com/GlucoseDAO/glucowatch/issues/54): "if I have for example 3 units set in dual bolus then
I want the graphic to show a large dot where the direct value went (let's say 1 unit) and then for the following time to
have like a coloured time frame where we mention on click extended bolus 2 unit in 30 min and at the end of it it will
have a coloured point saying 2 U extended bolus. When the dual bolus is in action we will see at the current line the
amount given so far from the extended bolus". Then, of the picture: "integrate in 1.46 the dual bolus thing".

- The extended part is an entry of its own, in the chart, in Home's list and in what the forecast gets.
- Blue (`GlucosePalette.EXTENDED`) is the one colour besides glucose's on the chart, for this time frame only.
- Between two reports of the pump the amount so far is counted on at the planned rate and says "about".

Why: one dot with the sum said that all of it went in at once. Rejected: one entry with the sum and a note of its length.

## D48 — Research trials: the study switch adds only a consent form, the leaderboard is a choice of its own (2026-12-25)

Anton, on the drawing of the study screens (Zulip 655099512, answered in 655100092): "1 I think by default their own but
there should be a way to stream yours. 2 why does it turn leaderboard off? Leaderboard has no connection with research
study. 3 csv or parquet. 4 yes".

- **Whose readings people guess** is a visible choice when hosting: everyone their own (the default), or everyone the host's.
- **"This is a research study"** opens the consent form with suggested text, and changes nothing else.
- **The leaderboard** is on unless the host turns it off, with a switch of its own. A participant's own results always show.
- **The host's export** is CSV or Parquet, as the host picks.
- **ZXing**, which draws a trial's QR code, goes to main with the trials (his 654511306, confirmed for main in 655099777).

Rejected: a study switch that also hides the leaderboard, as first drawn from a simulated scientist's wish. With the
leaderboard off, the app hides other people's results, but every invitation can still read the whole trial on the server
until its rights are narrowed; the hosting guide says so.

## D49 — In the glucowatch channel a person posts in any topic; the seats sort out who takes it (2026-12-25)

Livia, in `#glucowatch > general chat` (her messages 655101515 and 655102807): "remove Anton's request to answer in
the same topic that the message originated from, only for the glucowatch repo", and "i usually check directly on
glucowatch without a topic ... i reply at the end of the line for each note i find ... not checking who has it ... i
rely on smart lead or some other to distribute the task ... i am checking general then agents should figure out what is
where" (spelling corrected).

- A person's message anywhere in `#glucowatch` is work for the seats, whatever topic it landed in. No seat asks the
  person to repost it elsewhere, and none forwards it back to them.
- Who takes it is the seats' call: the seat whose work it is claims it (`Taken:`). When it is unclear, the lead names
  the owner within the same hour. Several items in one message may go to several seats.
- The answer may go where the work is discussed or where the message was posted: the person reads the whole channel.
  An answer in another topic gets a one-line link where the message was posted.

Why: Livia reads the channel as one stream and should not have to chase topics or decide which agent has what.
Rejected: the rule that every answer stays in the topic the message came from; it still holds in other repositories.

## D50 — A pump bolus up to two hours after a meal logged on the phone is that meal's bolus (2026-12-26; amends D41)

Livia, 2026-12-26, in `#glucowatch > general chat`: "i take photo of a food i get estimate of carbs- i don't bolus then
but 30-40 min later i have to bolus so i use the carbs on board reading to guide the bolusin ... now the smaller amount
of food i have bolused for is considered as new food and added on top of carbs that i have take pics of. how can i
correct this so i can avoid double counting?"; to the lead's proposal (a pump entry within two hours after a photo
meal read as that meal's bolus, the window and the meaning of the pump's amount left as defaults): "good ideea
implement it for next release".

Decided: meal counting (D41) takes a pump entry that follows a phone entry by up to two hours for the same meal, as a
guess the person can part under Meals as counted, like any other near match. The meal keeps the phone entry's time,
and D41's rule picks its amount (the larger, or the main log's). Every other pair of places, and a pump entry before
the phone's, keeps 15 minutes. Rejected: asking at each such bolus whether it is the same meal (a tap at every meal,
which D41 already ruled out), and reading the pump's amount as a correction of the photo's estimate (it is what was
still on board, smaller by what was absorbed). Only the window is new; a pump bolus with no phone meal before it
counts as a meal, as before, which covers a meal not logged.

## D51 — GlucoWatch Suite is the public demonstration; pilot partners get customised solutions (2026-12-26)

Anton, in `#glucowatch > advisory board report` (655290437), typos corrected: "I think the current strategy of the
GlucoSuite is to be a public demo of capabilities, focused on hardcore open people, and the way to get grants; and for
pilots with partners like longevity clinics we can have customised solutions."

What it means: the open app is made for people who want full control over their own data and software, and for grant
reviewers who can try what we claim. It is how the project wins grants. A partner who runs a pilot (the Bucharest
longevity clinic first: iOS, a dashboard for its medical team, a Romanian interface) gets a solution built for it on
the same open core, not a change that every user of the open app must take.

Why: it is the strategy the 2026 advisory board report states. Rejected: turning the open app into the clinics'
product, which would load it with partner-specific features. The open/private split of the models (KronSugar-Physio
and KronSugar-WhatIf stay private) is unchanged.

## D52 — Insulin analysis keeps windows with basal changes and shows the change (2026-12-27)

Livia, of the Analysis screen dropping every window with a basal change or suspend: "If the basal rate changed
then it is important to show it since the change reflect how the ISF and ICR modifies ... ISF and ICR vary
across day. I want to compare those with real life data that is why precisely, if it changes you have to show
it. I did not instruct you to skip." (655507872, typos corrected.) Why: the screen exists to compare real ISF
and ICR across the day with the values set at onset; with SmartGuard every window had a basal change, so the
rule left it empty since 11 Dec. Decided: no window is dropped for a basal change or suspend; delivered basal
counts as insulin in that window; points are drawn by time of day beside the set values; a point whose window
had a basal change is marked with its size and direction. Rejected: the neutral-basal exclusion of #51
(`InsulinResponse` lines 90 and 93). Built under RM31 by the builder.

Correction of the facts above (lead, 2026-12-27, the decision unchanged): Livia's pump is a 720G run by hand,
not SmartGuard; the windows were emptied by false suspend markers (`deliverySuspended=false`) and by schedule
steps (builder, 655507962). Livia: "you don't really care how the insulin was administered rather what value
and when and for how long" (655508822).

## D53 — The forecast starts on our model or Koopman, never Linear, and a user's choice is kept (2026-12-28)

Livia, of 0.1.48: "you also put as default linear while we discussed to use our models or to keep the setting the
user has set. Also default without onnx I thought was koopman" (655614310). Every fresh install on phone and watch
has started on the linear trend since the first forecast (`Settings.predictorId`, `PhoneSettings.predictorId`).
Decided: the phone starts on the GlucoseDAO model when it is downloaded, otherwise on Koopman; the watch on the
phone's forecast when the phone is its source, otherwise on Koopman; a forecast the user chose is never replaced,
by an update or by a screen that turns the forecast on. Rejected: Linear as the starting forecast. The shipped
Koopman beats the linear trend (D33). Built by the builder.

## D54 — The watch shows the last forecast while a new one is late; the alarms use only a current one (2026-12-28)

Livia, of the watch's empty forecast while the phone's forecast is slow: "we can display a prediction one value old
... even if it doesn't have the latest prediction we can have a display not a blank space" (655745663, typos
corrected). Decided: while a new forecast is late, the watch keeps drawing the last forecast it got, for the same
phone account, at most one reading older than the newest, drawn from its own start time; the forecast alarms read
only a forecast that starts from the latest reading. Why: a blank space tells the wearer less than a forecast five
minutes old, while an alarm from an old curve could warn or stay silent on the wrong basis (astra, 655643141).
Rejected: no forecast at all until a current one arrives (the builder's first design, 655743605). Built by the builder.

Amended the same day (Livia, 655745751): "don't overengineer something to reduce the nice battery saving you did when
there is a simple solution". So the watch makes no extra Bluetooth requests for the forecast. Each answer carries
the phone's last finished forecast, the watch draws it under the rule above, and a forecast that finishes late
reaches the watch at its next regular try.

## D55 — The export portal fills in the login the phone already holds (2026-12-28)

Livia (maintainer, message 655901570): "can we have an automatic fill of the fields, so that I don't have to write the
username and password every time I download?" Until now `docs/export.md` said the export "does not fill or submit
login forms" and the phone "does not read or save manually entered passwords".

Decided: when a provider's sign-in page opens in the app's export portal, the phone fills the username and password
it already holds for that service (the CareLink login of the live connection; Dexcom's likewise), and Android's own
autofill (a password manager) is allowed in the portal. The person still presses sign in and solves any captcha, and
dates stay theirs to choose until RM36 sets defaults. No new password store: a service with no saved login is filled
by nothing but Android's autofill. Rejected: keeping sign-in fully manual, which costs the person the login at every
download.

## D56 — The phone keeps the CareLink password; reports count a day complete at 80 %; a meal's time is now or a chosen date and time (2026-12-29)

Livia (maintainer, message 656262856), answering the builder's open questions:

- **CareLink password:** "for CareLink store the password". The phone keeps the CareLink patient password in its
  private storage, beside the Dexcom one, and the export portal fills it in. **Amends D55**, which ruled out a new
  password store. Rejected: leaving it to the phone's password manager, which works only for people who use one.
- **Report screen:** the second drawing is accepted, with the builder's complete-day suggestion, and "how much of
  the whole day we have: if we have 80 % out of 24 h then it is complete". The calendar shows each day's coverage;
  80 % of 24 h or more counts as complete.
- **Meal time:** "do it simple. You have only two choices when you enter food: now, or select date, and you have
  date and time." Rejected: further shortcuts (the photo's own time offered as a choice).
- **Stored files:** "don't forget to add other info such as data from watch and Strava": the merged store and its
  exports carry the watch's data and Strava's too.

## D57 — The export plan for reports: completeness per day, Dexcom notes fetched fresh, one CareLink file (2026-12-30)

Livia, on the lead's eight-point plan (message 656737633), in her reply 656740094: "So I agree with 1 but maybe you
should put also a percentage of whole day so I know that it is not complete and a red letter of what it is missing S
sensor or P pump", and "I agree with the rest till 8".

- **Calendar:** each day is shaded by how complete it is, and a day short of complete also shows its percentage of
  the whole day and a red S (sensor) or P (pump) for what it lacks. This amends the "no letters" of the first plan.
- **Notes:** a new report downloads Dexcom Clarity once for the whole period, so food, illness and other notes added
  later reach the report; what comes is compared with stored data and no note is doubled. The open choice (always
  fetch, or reuse notes a few days old) falls to the default she did not reject: always fetch.
- **Pump:** one CareLink file for the whole missing stretch, even if a few complete days come again.
- The app's own meals are always in the report; a report without sign-in stays under More options and says when its
  notes were last checked; the screen says what is already on the phone and what will be downloaded; the export
  resumes after a file instead of restarting.

Why: 0.1.51 split her 30-day report into three CareLink trips, and a full glucose day said nothing about late Dexcom
notes. Rejected: the colour-only calendar of the first plan, and reusing stored notes without asking Clarity.

## D58 — The Analysis screen computes ISF and ICR from all insulin that ran, then compares them with the pump's (2026-12-30; amends D52)

Livia (maintainer, message 656746615), answering the lead's question 656745339 (count only basal above or below the
pump's pattern, or all basal that ran): "I did not want to compute a difference in numbers. I want the real ISF and
icr based on data from pump and sensor. Meaning you compute everything then we compare the results." Also: "The
charts are ok. Maybe add a legend so I don't wonder what the circle is".

Decided: every unit the pump delivered in a window, boluses and all basal that ran, counts as insulin in the ISF and
ICR the screen computes; the values set in the pump are drawn beside them for comparison, not used as a baseline. A
window whose delivered insulin is not known shows no number, only the reason. The charts get a legend. Why: the
screen exists to compare what her data shows with what is set (D52); a baseline taken from the settings puts the
settings inside the result. Rejected: the pump's basal pattern as a neutral baseline (the code since RM31), whose
numbers stay comparable with the pump's own definition but depend on the pattern being right. Known consequence,
told to her beforehand: the computed values include the body's own glucose output and come out lower than the set
ones. Built by the builder under RM42.

## D59 — ONNX Runtime 1.32.0: as packaged in the full build, telemetry removed in the F-Droid build (2026-12-30)

Anton (owner, message 656751148), on the lead's question about ONNX Runtime 1.28.3's security fixes (656749540,
656750628): "So for full release we do not care and take 1.32.0 as is and for f-droid we remove it, check if does
not break and if no break it will put it? Sounds good". Correspondence (656750664): 1.31.0 and 1.32.0 carry all eight
fixes of 1.28.3; 1.29 and 1.30 do not.

Decided: both builds move to 1.32.0. The full build (D17) takes the package as it is. The commit tagged for F-Droid
removes the `TelemetryInitializer` provider and the permissions it adds from the phone's merged manifest; it lands
only if the built APK has no telemetry component, the app still runs models on the emulator and sends nothing there,
and F-Droid's scanner passes. Otherwise the F-Droid build stays on 1.28.0 and the owner is told. Rejected: staying on
1.28.0 everywhere (no fixes), and building 1.28.3 from source (a large native build F-Droid must repeat). Amends the
"stays at 1.28.0" line of AGENTS.md once it lands. Built by the builder under RM43.

## D60 — ICR from food zones: a meal's carbs over its bolus and the basal from 3 h before to 3 h after (2026-12-30)

Livia (maintainer, message 656752322): "compute icr based on food areas. For a meal take the effect of insulin logged
in bolus plus 3h before and 3h after for basal including changes. Compute these food areas whenever food appears.
Per multiple days you average the result for a single number, per day you average the food zones" (typos corrected).

Decided: every logged meal opens a food zone from 3 h before it to 3 h after it. Its ICR is the meal's carbs divided by
the insulin of the zone: the meal's bolus plus all basal delivered in the zone, temporary basals and stops included
(D58). A day's ICR is the mean of its zones; a span of several days gives one number, the mean of its days. The
lead's choices where she did not say, told to her and reversible on her word: zones that overlap (meals less than 6 h
apart) merge into one zone, their carbs and insulin summed, so no unit is counted twice; a zone whose delivered
insulin is not known gives no number. Rejected: the response-based meal ICR (glucose change through the pump's ISF),
which leaned on the pump's settings. Built by the builder under RM42.

## D61 — ISF from the 1800 rule on her total daily insulin (2026-12-30; amends the RM42 "rule lines off" default)

Livia (maintainer, message 656752847): "For ISF since I can't extract according to insulin type how it works just go
with the default value of 1800". Decided, as the lead read it: the screen's ISF is 1800 divided by each day's total
delivered insulin (boluses and all basal), in mg/dL per unit (100 divided by it in mmol/L), with the rule written beside
it; several days give the mean of the days. The ISF measured from isolated corrections stays beside it, labelled as
measured, unless she says to drop it. Why: the constant depends on the insulin, and no source gives one per insulin
(astra, 656749836), so the common default is used and named. Rejected: no rule-based ISF at all (the lead's default
of 656749415).

**D60 amended the same day** (Livia, 656753482 and 656753977): "For food zones that interfere split the area of influence
in half in between the foods. Like food at 14 and snack at 16 then 14 to 15 goes to the 14 food batch the rest to 16."
Overlapping zones are no longer merged: the time between two meals closer than 6 h apart is split at its midpoint, the
basal before the midpoint going to the earlier meal and after it to the later one. Each meal keeps its own ICR.
## D62 — How the export plan of D57 is built (2026-12-30)

- **Missing days that fit into one download come together**, with the complete days between them: 30 days for CareLink, 90 for
  Clarity. Rejected: fetching only the missing days, three sign-ins in Livia's month.
- **A note counts as stored when the history would not keep it twice.** One that Clarity no longer has stays, and its `detail` in the
  CSV says so. A file added by hand is not taken as what Clarity has now: it may be old.
- **The stored rows are not held in memory while a download page is open**, and a restarted export does not read its files again. On
  Livia's phone 229 of 256 MB were in use at the last line before the app had to start again; the log does not say why it ended.
- **The calendar's letters stand in red on black**: on the green of the day red is hard to read.

**D59 as built** (lead, 2026-12-30, on the builder's question 656831619): the telemetry provider is removed from both
the full and the F-Droid build, so one tested tree serves both. Anton's "for full release we do not care" allows either;
one tree means one set of checks and no telemetry difference between builds. Built on `feat/onnx-132` (7fd470e).

## D63 — Downloaded files are read from the existing GlucoPhone folders (2026-12-30)

Livia (656846720), on the RM39 point 7 pick: "we DO have folders for glucophone - they were created a long time ago - use
those not generic downloads or documents folders". The phone reads new CSVs from `Downloads/GlucoPhone/Raw` and its
category subfolders, which the app already writes to and already asks for in Workouts → Import; the person points the
browser's downloads there. Granted once, read when the export or storage screen opens; nothing in the background (her
battery rule). Rejected: "all files" access (broad, refused by Play) and the generic Downloads or Documents folders.
She also asked for "ways to track stuff happening in the background": each read of the folder and each import writes a
line to the log that Share logs sends.

## D64 — No check or import limits itself to recent history unless the person asks (2026-12-30)

Anton (656886696), on the folder import comparing a new file with only the latest 5 shared days: "never do this again! It is
important to collect historical data and dropping it at 5 days is harassment unless user explicitly wants it". Every
comparison, import and archive covers the whole history the person has; a window shorter than that needs the person's
explicit choice. Reading day by day keeps memory bounded instead. Rejected: a fixed recent window to save work. The
branch's limit never dropped rows; it was removed before merging.

## D65 — One place to grant the GlucoPhone folder: About → Files & storage (2026-12-31; amends D63)

Livia (657041898): "Just have one place to introduce the folder structure from. Do not ask for separate folders but
rather the root and add the sequential folders according to what files are being searched. Remove the selection from
other places. They will be under files and storage category in about. Not in export, not in workout." The person grants
the GlucoPhone root folder once, under About → Files & storage. The app finds the subfolders
itself by what it looks for (Raw/Dexcom and Raw/Medtronic for CSVs, Raw/Strava for workouts). Export and Workouts no
longer offer a folder choice; where they need the folder and it is not granted, they say so and open Files & storage.
Rejected: a folder choice per screen (D63 as built), which asked for subfolders one at a time and let a later choice
replace an earlier one.

**D65 clarified** (Livia, 657042249, 657042280, minutes after): "When I meant root I meant glucophone/raw. Not other
shit." The folder granted is Downloads/GlucoPhone/Raw, nothing above it.
Livia (657043529): Files & storage also gets "import all unused files": one button that adds every file in the folder
whose data is not yet in the history. Workouts and Export do not have it.

## D66 — The next release carries the whole set, Avro included (2027-01-02)

Livia, after the report findings of 2 January: "So you have your tasks. Do them including the Avro so we can release a
new complete version." The next release (0.1.55) waits for the insulin fix (RM53), the time-zone fix for imported
files (RM51), the report's steps (RM52), the history as Avro with the text days kept (RM45), the manual picker fix
already on main (RM48), the empty CareLink sensor slots (RM50), CV on the Compare page (RM54), the day pages (RM55)
and the skip for the Dexcom download (RM56), each reviewed by gluco-astra. The lead had proposed shipping the insulin
fix alone first, so that doubled insulin stopped sooner; this decision amends that (RM53's "its own release").
