# Roadmap

Open work only. Each item has its state and its owner; a finished item leaves in the commit that lands
it. Kept by the lead seat (`docs/seats/LEAD.md`). The states are the seats kit's: `unattended` (decided,
built when a seat is free), `urgent`, `building`, `waits until <date>`, `after <item>`, `blocked: desk #N`.

ML and data-processing code moved to [glucosuite-ml](https://github.com/GlucoseDAO/glucosuite-ml) on 2026-12-08 (`docs/DECISIONS.md`, D15): where an
item below names `scripts/food_*.py`, `scripts/workshop_*.py`, the benchmark builders or
`docs/model-survey.json`, read that repository.

Written on 2026-12-07 from the open issues and the documents, and shown to the owner that day. A
maintainer may reorder, change or strike any item.

## RM3 — The phone link tried on a real watch and phone

**State:** waits until 2026-12-21: look whether a maintainer has tried the link on hardware, and ask if not
**Owner:** a maintainer (the hardware), the lead (checklist and logs)

`docs/phone-link.md` lists what only hardware shows: collection across real G6 app versions, with the
screen off and under battery restrictions, and the Bluetooth relay between a physical watch and phone
(one owner-reported check so far). The phone app's F-Droid request no longer waits for it: opened on the
owner's word on 2026-12-10, [!61618](https://gitlab.com/fdroid/fdroiddata/-/merge_requests/61618). The
lead prepares the checklist and reads the logs; it cannot run the check.

## RM4 — Read glucose from the Dexcom G7 app's notification (issue #5)

**State:** blocked: desk #151
**Owner:** lead

A user asks for the G7 notification as a source, as the G6 one already is, to see glucose without
reception. The reporter attached what the notification looks like. Needs a G7 user to confirm the
parsed value on a real phone; the emulator can only replay a recorded notification. Today the reader
takes only the G6 packages and a test refuses `com.dexcom.g7` (the correspondence seat's reading). On
silence the default is to ask the reporter for recorded notifications and build nothing.

## RM5 — F-Droid: the watch face's open request, and the question in issue #6

**State:** blocked: desk #146
**Owner:** correspondence

F-Droid merged the app's request (`fdroiddata` !49882) on 2026-10-31. The watch face's (!49898) is open
and has not moved since 2026-10-08; reading its reviewers' comments needs a login, asked on desk #147.
Issue #6 asks whether the Wear OS app is on F-Droid on purpose and how to install it on a watch without
adb; the answer's text waits on a maintainer's word, desk #146.

## RM6 — Give the watch face its own store page text and images

**State:** after RM5
**Owner:** lead

Both packages read the root `fastlane/` directory, so the face's page shows the app's screenshots.
`docs/store-publishing.md` has the fix (each package's text in its own module, nothing at the root) and
the condition: the index publisher's support for images in a subdirectory, confirmed in !49898 first.

## RM7 — Workout downloads tried on a real phone

**State:** waits until 2026-12-21: look whether a maintainer has tried the downloads on a phone, and ask if not
**Owner:** a maintainer

`docs/workouts.md`: the live Strava and Google login, the browser's download completing, and the
automatic collection of the downloaded sensor, pump and FIT files "still need debugging on hardware".

## RM10 — A way to move ONNX Runtime past 1.28.0 without its telemetry

**State:** waits until 2027-01-11: look whether a model or a fix needs a newer runtime; until then 1.28.0 stays
**Owner:** lead (the build), with correspondence (the upstream) and builder (what the models need)

The correspondence seat read the Android packages 1.29.0 to 1.32.0 (2026-12-07, `docs/upstreams/ONNX_RUNTIME.md`;
read, not run): each adds a telemetry content provider that starts with the app, two network permissions
and a Microsoft collector address in the native library. `AGENTS.md` keeps a tracking library out of a
release tag, so the pin stays at 1.28.0. When a bump is needed, three ways are to be tried and the APK
inspected after each: removing the provider and the permissions in the manifest merge, the
`ORT_DISABLE_TELEMETRY` switch, or a source build with `--no_telemetry` (which F-Droid would have to
build too). Whether anything is sent at all has not been established.

## RM11 — Multimodal storage on the phone, with tracks that can be combined

**State:** building
**Owner:** builder (every build step below, and the model contract), with lead (the plan, the check on
the emulator, the landing on `main`). Changed on the owner's word, 2026-12-08.

The owner, 2026-12-07: the app is glucose-focused and keeps only temporary data; "design good multimodal
storage on phone with possibility to combine tracks". The plan is `docs/multimodal-storage.md` and the
owner's public page "GlucoWatch Track Storage"; he accepted it that evening with the changes of an
adversarial review ("Accept where you agree"). In short: every arrival is a finished segment made
visible by a commit; Avro for everything sparse and all records, TsFile for dense signals only, Parquet
for the export; a grid computed on read at the step and fill each reader names. Measured on a desktop
and inside the Android emulator on the trial branch `build/format-trial`. Its order of work:

1. The commit layer in `core/` on Avro (segments, commit chain, start-up check, store lock), tested by
   killing the process between writing a segment and committing it, and during a commit. **Landed
   2026-12-08, `d412f93`.**
2. The signal registry, coverage intervals and the grid. **Landed, `cf95ae2`.**
3. An adapter over the existing glucose history and workout files. **Landed, `2b1478f`.**
4. Imports by batch, resumable; deletion with what was derived. **Landed, `035b5ff`.** Its deletion
   reaches only what is in the store: not yet the older history files, imported originals, photos or a
   model's state.
5. Heart rate, steps, sleep and exercise from Health Connect. **Next; waits on the owner's go** (the
   first step that touches `phone/` and a permission; asked by the builder in `human decisions`).
6. Forecast tracks, model manifests, the grid as a model's input. **Landed 2026-12-08, `9850722` and
   `c7d807d`**, as library code: nothing runs a model from a manifest yet, and the ported gap rule of
   the two forecasters is not yet compared value for value with the code the app runs.
7. Dense signals in TsFile. **Landed 2026-12-08, `9923e36`**: raw pulse signal and accelerometer recorded in
   ten-minute chunks, merged by the hour, read by window; every 64th commit is a snapshot and older commits
   are removed at start-up. Passes on the Android 16 and Android 10 emulators with simulated data (two hours
   at 25 Hz: 0.63 bytes a sample, a 5-second window in 6 to 14 ms). No sensor feeds it yet, and no release
   screen uses it.
8. The Parquet export. **Landed 2026-12-08, `e290fef`**: our own writer in `core/`, no dependency. pyarrow,
   DuckDB and polars read every file the desktop test writes and agree on every value; the export runs on the
   Android 16 and Android 10 emulators (24 files, 736,344 rows in about a second). The files written on
   Android were not themselves opened by a desktop reader. No screen offers the export yet.

Steps 1 to 4 and 6 are library code in `core/` with desktop tests; no screen a user sees calls them
yet. **On Android since 2026-12-08:** a debug-only screen in `phone/` (`StoreCheckActivity`) writes,
re-imports, deletes and reads a simulated week through the store, and all 14 of its checks pass on the
Android 16 and the Android 10 emulator (`f96ee87`, after a call newer than Android 10 was found by that
run and fixed). A guard against such calls in `core/` is the builder's next small step. Each step that adds a dependency or app code is checked on the emulator before it reaches `main`.
Waiting on the owner (the channel's topic `human decisions`): where the extended build lives, and how
long raw dense signals are kept.

## RM12 — Ready for the workshop of 12 December 2026

**State:** building
**Owner:** lead, with builder (the forecasting kit) and correspondence (the newcomers' questions)

The owner, 2026-12-07, in `planning`: a full-day hands-on workshop (20 places, Bucharest, 10:00 to 18:00
EET) where a maintainer streams her glucose live and participants forecast it against our models.
What the seats proposed is in the channel's topic `planning`; each accepted point becomes its own item
here. Ends on the day.

## RM13 — Models run on an endpoint the user names, beside models run on the phone

**State:** after RM11
**Owner:** builder (the manifest and the run), with lead (the consent screen, the check) and correspondence (what F-Droid says)

The owner, 2026-12-08: "we should also allow running hf endpoints for models even though we prefer
onphone some people are ok to use openai and hf endpoint". A model's manifest may say it runs remotely:
a Hugging Face endpoint or an OpenAI-compatible one the user enters, with the user's own key kept in
the app's private storage. Off by default, per model. Before the first run the app shows exactly which
channels and how much history that model is sent, and where; nothing else leaves the phone. Plain
HTTPS, no vendor SDK. The output is stored like any model's, tagged with the endpoint. To settle first:
how the stores see it (the app already declares a non-free network service for Dexcom Share), and that
no endpoint is ever a default.

**Moved to glucosuite-ml.**

Carbs from a photo and from ingredients (was RM14, RM15), the list of our best datasets and models per
signal (was RM9; the survey carries it), the held-out benchmark and the model survey are
planned and run in [glucosuite-ml](https://github.com/GlucoseDAO/glucosuite-ml/blob/main/docs/ROADMAP.md)
as its RM2 to RM7, by its builder and runner seats (the owner, 2026-12-09: "move the food research to
glucosuite-ml/builder"; D15). Their history up to the move is in this file's git log. The app takes
published models only.

## RM16 — A trial where participants predict the host's streamed track

**State:** urgent (the workshop is 2026-12-12, RM12): the live stream is done ([4207a2a](https://github.com/GlucoseDAO/glucowatch/commit/4207a2a), passed on iotdb.glucosedao.org with 4 emulated phones); the file upload is next
**Owner:** builder

The owner, 2026-12-11, in `general chat`, when the builder said a participant can only guess their own
readings: "there should be ways to stream the track you want to predict as a host either directly form you
or to upload the file. First do direct from you". The host's live glucose (or another track) is what every
participant of the trial predicts; the host's data reaches them through the trial's server, as the shared
trials already send scores. First the live stream from the host's phone; then a file the host uploads.
Done when a participant on a second emulator guesses the host's readings and is scored against them.

Then streaming and sharing with the screen off. The owner, 2026-12-11, in `#glucowatch > ui`: "For streaming can
we have an option to stream all the time with warning about bettery or stream with period? I mean if we make a
trial pushign people to costantly ahve screen open is idiotic and terrible and against usability". Today both stop
when the Trials screen closes. The person picks one of two modes: all the time (a foreground service, with a
battery warning) or at an interval the person sets in seconds, minutes or hours; readings taken between sends
(heart rate comes far more often than glucose) wait in the phone's cache and go with the next send (the owner:
"Actually we have to have a choice between streamins in minutes, seconds or hours"). The mechanism follows
Astra's architecture review (RM18): a `dataSync` foreground service started from the screen, falling back to
periodic work at Android 15's six-hour cap.
Then three things the D24 user reviews of background trials found (the builder, 2026-12-11, `#glucowatch > ui`),
state unattended: trial charts in the person's own units (mmol/L where they chose it); a wider drawing area on a
phone; after scoring, the person's own curve drawn against what happened. And the owner, 2026-12-12: "the problems with glucose charts in
trials, they do not have proper colors and low/high zones like main lucose chart. Can trial-based prediction
sharing just reuse similar stuff from major glucose chart": the trial charts draw glucose with the main chart's
code (`GlucosePalette`, the low and high bands, the person's units), not a chart of their own; state urgent. Done when an
emulator with its screen off keeps streaming in either mode for an hour, and a second one sees the readings.

## RM17 — "My view": a phone tab that shows the tracks the person picks, on one time axis

**State:** after RM12 (the workshop, 2026-12-12)
**Owner:** builder (the tab), with lead (its place in the bar)

The owner, 2026-12-11, in `general chat`: "should we have an option on the phone app to create a custom tab
and select all time series to be shown together in setting?" In Settings the person ticks the tracks
(glucose, heart rate, steps, meals, doses, a model's forecast); the tab draws them stacked on one shared time
axis. One custom tab first. It goes first in the bar, which also answers whether the bar becomes five tabs
plus "More". Done when a phone with glucose and heart rate connected shows both, aligned, on the emulator.

## RM18 — Following someone: a tab with another person's glucose and heart rate, on their word

**State:** after RM17
**Owner:** builder, with lead (the design and its place in Settings)

The owner, 2026-12-11, in `#glucowatch > ui`: "do we have any options to create follower tabs, like following
somebody else glucose or heart-rate? I think for deabetics it can be useful but it should be in settings together
with creation of custom tabs. And you have to brainstorm with astra how to make it, should we use IOT database as we
already use it for trials?" The owner decided the same day, after Astra's first review suggested Nightscout first: "actually the streamed
trial is ok, meaning we can just reuse stuff already done. Just let astra review arhictecture to avoid any
conflicting issues between usecases for making trials and streaming as if you are a doctor". So following reuses
the streamed trial (RM16): the followed person streams to a trial server and invites each follower, a doctor
following several patients among them. The follower adds a "Following X" tab in Settings, where the custom tab
(RM17) is made. Glucose and heart rate, read-only. Before it is built, Astra reviews the architecture for
conflicts between the two uses (a trial that ends against a stream with no end, per-follower access and revoking
it, the source account a share is pinned to, background streaming). Her review, 2026-12-11 (posted in
`#glucowatch > ui`): a share is its own type, `FollowShare`, reusing the trial's IoTDB transport, with its own id,
consent, store and invitation; its data under `root.follows.<id>`, outside the leaderboard's and Grafana's reach;
one read-only login per follower per share, revoked alone; pinned to the glucose account and heart-rate source
consented to; followers read only what is new; another person's readings never feed one's own alarms. Build
order: the shared transport and the share's store and grants; consent, Stop and Revoke; incremental reads in the
RM17 tab and background publishing; checks that one share cannot read another and old trials still work. The
doctor in the D24 user reviews of background trials asked for a list of patients, one row each with the last
reading and its age, opening that patient's tab: part of this item. Done when a second emulator shows the first
one's glucose and heart rate in its own tab, and a follower removed by the shared person stops getting new
readings.

## RM19 — Trials for research: a study a scientist can run and hand in

**State:** after RM12 (the workshop, 2026-12-12)
**Owner:** builder, with lead (what a study needs)

The scientist in the D24 user reviews of background trials (the builder, 2026-12-11, `#glucowatch > ui`) could
not run a study with today's trials. What they asked for: "everyone predicts their own readings" made obvious when
hosting; a research consent preset with a retention period; CSV export of the trial; a host's view of which
participant has done how much; rankings that can be switched off. Done when a host on an emulator makes a study
trial from the preset, three participants complete it on the real server, and the host exports one CSV with
everyone's guesses and scores and no leaderboard shown to them.

## RM20 — The full build: closed SDKs and a phone that updates the watch, beside the F-Droid build

**State:** urgent (the owner, 2026-12-12: "I fuckign asked about it long ago and I am pissed that no progress"): the lead posts the design tonight; the builder starts once `trials-background` and `camera-input` have landed
**Owner:** lead (the design), builder (the build and the release)

D17 (2026-12-10) decided on two builds, the F-Droid one and a full one that may carry closed SDKs (Garmin's Connect
IQ Mobile SDK first), and left its placing to the lead, who did not place it until the owner asked on 2026-12-12:
"do not we always release two builds: one f-droid only and one with all features?" Until now every release has
been the F-Droid build alone. The owner's updater question of the same night ("can I add some autoupdate feature
for the phone to also update watch?") belongs here too: an updater that downloads APKs fails F-Droid inclusion
(`AGENTS.md`), the full build may have one. The F-Droid scanner reads every Gradle line of a tagged commit and
flags a dependency even inside an `if` that never runs, and a product flavor breaks its one-APK build, so the
full build cannot be a flavor or a flag on `main`. The design is D17 as amended on 2026-12-12: `main` is the full build and depends on
`glucowatch-extra`; the `fdroid` branch is generated from each release with the `// full-only` lines removed.
The owner, the same night: "What is also super important that we have to keep sync between watch and phone
versions. @**Livia Zaharia** had cases where watch lost connection to phone after phone app updates and did not get
lates dexcom values", asking gluco-astra how to keep the watch updated without draining its battery. So the watch
update is not a nicety: the phone notices a watch on another version over the link and updates it (the watch app and the face, which Wear OS installs separately: the owner, "watch face and watch are often distributed separately"), the watch packages first and the phone last (installing its own update ends the phone app's process), and the link
survives a phone update (it reconnects by itself, and a version mismatch is said on both screens, never a silent
loss of readings). gluco-astra designs it; the builder builds it, the watch-link spec first.
Order: the extra repository, the interfaces in `main` and the generator script with its scanner check; the updater
(phone); the watch update over our own link (`docs/watch-link.md` first); Garmin's phone side. The first two
shipped in 0.1.27 without Garmin; the owner, 2026-12-12: "I wanted many times to have stuff released and I asked
bulder to include stuff to full release, what the fuck is hapnging". So Garmin's phone side is now: a module in
`glucowatch-extra` with Garmin's Connect IQ Mobile SDK, wired to the phone's watch session, tested against
gluco-garmin's simulator build (its lead runs the simulator on this machine), in the next full release. The correspondence
seat moves both F-Droid recipes to the `fdroid` tags. Garmin's phone side shipped in 0.1.30 untested against the
watch app; the owner, 2026-12-12: "after release do fucking Garmin test with simulator i am pissed that garmin has
not been tested with glukophone yet despite me asking for it kany times". So right after 0.1.31 the builder runs the
full phone app on an emulator against gluco-garmin's app in Garmin's simulator (Connect IQ's tethered route), in one
job. It passes when the simulator shows the reading the phone sent and the phone sees the watch's ack, with
screenshots of both posted in the chat. Done when a release carries both sets of APKs, the full phone
app updates itself and the watch app on an emulator pair, and F-Droid's build of the `fdroid` tag passes.

## RM21 — The `window` input kind: watch-sensor models (activity, gym exercise) run in the app

**State:** urgent (the owner, 2026-12-12, in `#glucosuite-ml > general chat`: "so if app is the blocker why the fuck
you do not send a message to @**glucowatch/lead** to fix it?")
**Owner:** builder

glucosuite-ml publishes models fed a window of the watch's motion sensors (`GlucoseDao/watch-activity-wisdm`,
`GlucoseDao/watch-exercise-mmfit`), and the app cannot run them: `docs/any-model.md` has `image`, `sensors` and
`series` inputs but no `window` (the builder, 2026-12-11, 649415749, with the spec glucosuite-ml's builder said both
models match). Add the kind to the contract and the app: the phone takes the watch's accelerometer and gyroscope
over the link (or the phone's own while testing), cuts the windows the model's card asks for, and shows its labels
over time. Done when both models run in the app on an emulator pair against their reference data, within the
cards' tolerances, with D24's reviews.

In the same item, glucosuite-ml's other models waiting on the app (its builder, 2026-12-12, 649440269), in this
order after the `window` kind: the face-expression screen showing percentages, not raw numbers such as
`9.680309E-7`, with a fresh screenshot for `face-expression-emotiefflib`; emulator checks with a screenshot for
`food-photo-nutrition-finetuned` (job 6823997), `food-photo-nutrition-dinov2` and `kron-ppg-age` (or what the app
lacks to run it). Each result goes to glucosuite-ml's builder for the model's card.

## RM22 — A stress track, from heart-rate variability, for the custom tab

**State:** after RM23 (the beat intervals) and RM17 (the tab)
**Owner:** builder, with lead (how it is labelled)

The owner, 2026-12-12, in `general chat`: "I remember that on samsung watch we also had stress indicator. In
glucophone can we comptue it in case if user want sot display it in optional tab?" Samsung's stress score is its own
and closed; what the phone can compute openly is heart-rate variability (RMSSD), lower under stress, from Health
Connect's HRV records where the watch writes them, or from beat-to-beat intervals the app already has (the camera
model's beats; the watch's raw pulse signal where recorded). The store already names `hrv_rmssd` and `hrv_sdnn`
(`core/.../store/Signals.kt`). The track is offered among RM17's tracks, off by default, labelled as variability with
a plain reading of it ("lower than your usual"), never as a diagnosis or as Samsung's score. Done when a phone
with HRV in Health Connect shows the track beside glucose on the emulator, and one without says what it needs.

## RM23 — The watch streams heart rate to the phone: live while watched, in batches otherwise

**State:** urgent (the owner, 2026-12-12: "when I use for example strave it streams heart-rate live, why the fuck
phone does not do it? I mean if we are watching heart-rate it streams live, when we close the app we can stream in
batches and watch can prepare batches")
**Owner:** builder

Today the phone gets heart rate only from Health Connect, a value a minute written late by the watch's own health
app, and our watch app reads no heart-rate sensor. Strava is live because its watch app reads the sensor during an
activity and sends it. So does ours, by the link's existing messages (`docs/watch-link.md`: `heart_rate` and
`beat_intervals`, each `stream`, `batch` or `both`): while a heart-rate chart is open on the phone, the watch streams
each reading; otherwise it gathers batches and sends them with the next sync, at the cost the person chooses (the
interval setting of RM16). Wear OS's Health Services (`androidx.health:health-services-client`, open source) give
heart rate in both builds, passive monitoring in batches costing little battery; beat-to-beat intervals, which RM22's
stress track needs, come from Samsung's closed Health Sensor SDK and go in the full build only (RM20). Done when the
phone's heart-rate chart moves within seconds of the watch emulator's simulated heart rate, and with the chart closed
an hour of batched readings arrives complete; the battery cost of each mode measured on a real watch.

## RM24 — The phone installs the watch app and the face for the first time (full build)

**State:** urgent (the owner, 2026-12-12, on 0.1.30: "It must be able to install its watch companion app and/or update it", "So release it asap", then "I need watch install"): first the install below, in 0.1.31, with an **Update watch** entry riding along if ready (the paired watch on an older version or the free build gets that release's full watch app and face over the link, without the phone updating itself); earlier the same day: "if I got it on a phone do i get s button to install watch, at some point from full build i wanted to be able to install watch"
**Owner:** builder (the build), lead (this item)

The full build's watch update (RM20) reaches a watch only through our own link, so the watch app must already be
installed and paired. A first install has no such path: Wear OS takes an APK from outside a store only over ADB.
Apps such as Wear Installer do it from the phone through the watch's Wireless debugging (pair with the six-digit
code, then install). The full build may carry an ADB client for the same: an open library, its licence checked
against Apache-2.0, or our own client of the ADB pairing and install protocol. The phone shows "Install on watch"
when no paired watch app answers. It walks the person through turning on Wireless debugging and entering the
code, installs the watch app and the face from the same release as the phone, then opens the app's pairing.
Done when, on an emulator pair with no watch app installed, the button installs both packages and the link pairs,
and once on a real Galaxy watch.

## RM25 — One model library: every model by what it reads and what it gives, active or only downloaded

**State:** urgent, after RM28 (the owner's question of 2026-12-12 above answers desk #179: build gluco-astra's Models design) (the owner, 2026-12-12, with a screenshot of the Any model tab: "we should have a model library and being able to select on which inputs and outputs which models work and which models are on device and active and which models are just downloaded but not active ... Current anymodel ui is unnecessary mess")
**Owner:** lead (the design and the tab bar), builder (the build), gluco-astra (the review and the user reviews, D24)

The phone keeps models in two places that do not know of each other. The **Model** tab picks the glucose forecast,
from the bundled models or Hugging Face. The **Any model** tab mixes OpenRouter chats, ready-made food examples and
"Add a model". The glucose picker also listed models that do not forecast glucose (fixed for 0.1.30 by the
`glucose-forecasting` tag). The two tabs become one **Models** tab:

- **By what a model gives.** One section per output: glucose forecast, food from a photo, age from a face, heart rate,
  activity, text answers. Each section shows the **active** model, the one the app uses for that output, first. Below
  it come the other models in the library that give the same output.
- **Each model's row** shows what it reads (glucose history, a photo, the camera, watch sensors, text), where it runs
  (on this phone, or a named endpoint: OpenRouter, the person's own), its state (active, downloaded but not active,
  or not downloaded), and its size. Tapping a row makes it active for that output, removes its download, or opens its
  card.
- **Adding** goes through one button per section, "Add a model for <output>". It searches GlucoseDao's models on
  Hugging Face with that output's tag (`glucose-forecasting` first; glucosuite-ml tags the rest the same way, D26),
  or takes any Hugging Face address or endpoint. A model whose manifest gives a different output is refused with
  the reason.
- **Nothing hard-coded** (the owner, 2026-12-12: "i do not like that you hardcoded some, maybe in model library we
  should be able to browse by name and read short and full description? But think with gluco-astra how to arrange it
  to avoid clutter"). The ready-made food examples and the OpenRouter chats leave the code and become library
  entries. The library can be browsed and searched by name. Each model has a short description (one line, from its
  card's summary) and a full one (its model card), read in the app. gluco-astra designs how the screen is arranged
  so it stays uncluttered, and the lead takes that design into this item.
- **A default per use and passive models** (the owner, 2026-12-12: "allow default model per use-case (i.e. food
  photos) if several are active ... users will try to save their power ... maybe they keep them passive until we send
  a photo"). Each section has one default, which the app uses without asking. The other active models of that
  section are a dropdown away where the use happens (the meal dialog's model line, shown only with two or more). A
  photo, camera or sensor model stays passive: its ONNX session is opened when a photo or recording arrives and closed
  after it, as `AnyPhoneModel.useSession` already does, so an active model costs disk and no power while idle. It may
  stay open up to a minute after a run, for a second photo or a side-by-side comparison. Measured on a host CPU
  (4 threads, 2026-12-12), the 88 MB food DINOv2-small model loads in 0.34 s, runs cold in 0.83 s and warm in 0.50 s.
  The phone figures come from a real phone before the minute is fixed.
- **Comparing food models** (the owner, 2026-12-12, on the meal mockups: "I like comparison. I think we can even
  choose which of them to report or have average estimate that we can further edit by hand"). In the meal dialog the
  model line's last choice runs every active food model on the same photo(s) and lists their carbs, fat, protein and
  time. The person ticks which answers count, and the fields take their average (all ticked by default), still
  editable by hand. Every answer is kept with the meal, so each model can later be scored against the glucose that
  followed.
- **A meal logged now as an announced meal** (from the meal-forecast bug, 2026-12-12): R.80 was trained with meals
  announced in `future`; the app passes a just-logged meal as history at the last reading (3b3e45a), which moves R.80
  almost as much on glucosuite-ml's runs (+57/+53 against +61/+62 mg/dL at 1/2 h for 60 g). **Built 2026-12-12,
  not released:** a meal logged since the latest reading goes to a model that takes announced meals as a
  `ForecastAnnouncement` (`LoggedTreatments.forForecast`); other models get it at the latest reading as before. On
  the emulator (`scripts/meal_forecast_check.py`, demo, R.80, a 110 g estimate) the forecast moved by +26, +56 and
  +62 mg/dL at 30, 60 and 120 min; the same evening's run with the meal as history gave +5, +26 and +27, on another
  stretch of demo glucose, so the two are not a like-for-like comparison. Not run on a phone.
- **Other sources** (the owner, 2026-12-12: "ways to add other hf orgs and sources to model library ... random one may
  not [have our description format] and we require onnx, maybe we can allow editing those things manually?"). The
  library has a list of sources: GlucoseDao first, then any Hugging Face organisation or collection, and any endpoint
  the person adds. A repository with our manifest is listed as it is. One with an `.onnx` file but no manifest is
  listed as "needs setup": the app reads the ONNX file's input and output shapes and offers a short form (what it
  gives, what it reads, the preprocessing our input kinds know). The person's answers are saved on the phone as that
  model's manifest, can be edited later, and can be exported as an `anymodel.json` to send back to the model's
  authors. A repository with no `.onnx` file is shown as not runnable on the phone, with the reason. It can still be
  run on an endpoint (RM13).
- **The card contract with glucosuite-ml** (agreed 2026-12-12, D26): one output tag per section
  (`glucose-forecasting`, `food-from-photo`, `age-from-face`, `expression-from-face`, `heart-rate`,
  `activity-recognition`, `gait`, `age-from-heart`) and one input tag (`input-glucose-history`, `input-photo`,
  `input-camera`, `input-watch-sensors`, `input-phone-sensors`, `input-watch-ppg`), plus `glucosuite`, `glucosedao`
  and a valid `pipeline_tag`. The row's title is the card's first `# ` heading. Its short line is the card's front-matter field
  `summary:` (at most 100 characters, read from the Hub's `cardData`). The size comes from the `.onnx` file.
- **Tags and manifests are the contract:** the output comes from the Hugging Face tag and from `anymodel.json`'s
  `task`, the inputs from its `input.kind`. The bundled forecast models carry the same fields in code.

The tab bar loses one tab. Done when the emulator shows every model the phone has, in the right section, with its
state; switching the active glucose model changes the forecast on Today; a food model cannot be made the glucose
forecast; and gluco-astra's user reviews pass on screenshots (D24).

## RM26 — Update settings in the full build: checks on or off, what updates by itself, and which build

**State:** unattended, after RM25 (desk #179 answered: build as drawn) (the owner, 2026-12-12: "options to configure auto update: if checks for new ones on or off, if we want to manually update watch or app and if we want to switch to F-Droid or full, by default if we are on full we install full everywhere")
**Owner:** builder (the build), lead (this item)

The full build's updater (RM20) checks GitHub and offers the phone app, the watch app and the face. It has no settings.
An **Updates** section in the full phone app's settings adds:
- **Check for new releases:** on (the default) or off. Off means the app never contacts GitHub for updates.
- **Phone app** and **Watch app and face:** each either "update when I tap" (the default) or "only tell me". The
  watch keeps the order of RM20: the watch packages first, then the phone.
- **Build:** full (the default on a full install, for the phone, the watch and the face alike) or free. Choosing free
  installs the free APKs of the same version over the full ones. Both are signed with the same key, so the data
  stays. It then says that the free build has no updater, so updates come from F-Droid or Obtainium from then on.
  Choosing full again is only possible from a full install, so the free build never gains a link to the full one.
Done when each setting holds across a restart, an emulator pair follows them (checks off: no request to GitHub;
"only tell me": a notice and no install; free: the free APKs installed and the data kept), and gluco-astra's user
reviews pass (D24).

## RM27 — The `face_video` input kind: a selfie heart rate from the front camera

**State:** unattended, after the Garmin test (RM20). glucosuite-ml's selfie heart-rate model waits on it (D26; its builder, 2026-12-12: ME-rPPG with a quality check, 3.8 bpm off on 91 % of readings across 200 people).
**Owner:** builder (the build), lead (this item)

Today's `camera` input gives a model one mean colour per frame, which is enough for the fingertip model. A
face-based pulse model needs the face itself. The manifest gains an input kind `face_video`, shaped as glucosuite-ml
proposed:
- `crop_px` (36), `rate_hz` (about 30) and `seconds` (about 30) from the front camera. The face crop is resized by
  area averaging to RGB floats in 0..1, and the last face box is kept when a frame finds none.
- `time_step_tensor`: seconds since the previous frame, because phone frame rates wobble.
- `state`: outputs 1..n fed back as inputs 1..n on the next frame, starting from a file the manifest names
  (`state.json`). That file counts against the model's size limit like any other file.
- Then a second, small ONNX file the manifest names turns the pulse series into heart rate and a quality score.
  The reading is shown only above `quality.min`, as for the fingertip model.

Face detection must not take a closed library into the F-Droid build: ML Kit is Google's closed SDK, and MediaPipe
ships prebuilt binaries. So the detector is an ONNX face detector that the manifest names, run by the same ONNX
Runtime, in both builds. glucosuite-ml supplies it with the model.
Done when glucosuite-ml's reference recording, played into the emulator's front camera, gives its recorded heart
rate within the model's error, a covered face gives no reading, and gluco-astra's user reviews pass (D24).
**2026-12-12:** the model is on the Hub, https://huggingface.co/GlucoseDao/face-heart-rate-selfie (12.5 MB, MIT;
ME-rPPG with UltraFace RFB-320 as the ONNX face finder and the quality gate), its `anymodel.json` in the shape above
(glucosuite-ml's builder, 649570161). Its reference recording is still missing (`"reference": null`): glucosuite-ml
is asking its members for a consenting selfie with a measured heart rate. The build can start without it, but the
item is not done until it arrives.

## RM28 — Logging a meal: the fast path kept, more photos and a hint when wanted, the meal's rise afterwards

**State:** urgent (the owner, 2026-12-12, on 0.1.32: "Where is the feature to compare multiple models, multiple photos and to add onxx models for food that you said you developed"; desk #179 answered by it): built as v3 with gluco-astra's corrections
**Owner:** lead (the design), builder (the build), gluco-astra (reviews)

The owner, 2026-12-12: "Do we have an option to add more photos, to give users estimates of weight or to give
comments (for example: this food raises me a lot, probably sweet sauce). Please think how this things can be
implemented without clutter and without making default use (fast add by photo without feeling extra stuff) harder";
then "I like comparison. I think we can even choose which of them to report or have average estimate that we can
further edit by hand". The v3 design, after a four-user walk by gluco-astra:
1. **Before the estimate:** the photo (+ up to two more), one **Note** field the model also reads, and
   **Estimate carbs**. Weight eaten (g), fat, protein and the model choice sit behind one short link.
2. **After:** the editable carbs with the model's range beside them, then **Save meal** as the main button, with
   *Estimate again* smaller. Changing a photo, the note or the weight after estimating marks the result as stale and
   keeps any number typed by hand.
3. **Several food models:** a screen of their own. Before anything is sent, it names where each photo and note go.
   The person ticks which answers count; **Use average** applies the average, which is shown again when the meal is
   reopened. Every raw answer is kept.
4. **Afterwards:** the meal is labelled on the chart (*Cake 13:05*). Tapping it shows the rise, the last similar
   meals and a private comment, which is separate from the hint the model reads.
GlucoseDao's food models by default (the owner, 2026-12-12: "Can we provide glucosedao organization models (with
icons downloaded or not) with food detection by default as alternatives to openrouter?"): the meal dialog's model
line, and Connect → Food photos, list GlucoseDao's food models (by the `food-from-photo` tag) beside the online
service, each marked downloaded or not. Tapping one that isn't downloaded downloads it with a progress bar and makes it
available at once, with no trip to Any model. With no online key set, a downloaded GlucoseDao model is the default.
What each model can read (gluco-astra, 2026-12-12): the on-phone food models (DINOv2 small, the fine-tuned one)
take one photo and nothing else. So the Note reaches only an online model (OpenRouter or the person's own), and the
field says so (*read by Qwen*; with a phone model, *for you only*). Extra photos are offered only for a model that
takes several. A weight the person types scales a phone model's carbs by their weight against the model's
estimated weight, in the app, and the result says that it was scaled.
Accessibility: Save and the link are checked with 200 % text and the keyboard open. Done when the emulator run of
`scripts/meal_forecast_check.py` covers both paths, and the tap count of the fast path is no higher than today.

## RM29 — Kron LSTM is the suggested glucose forecast, set up in one tap

**State:** urgent, before RM28 (the owner, 2026-12-12: "for the glucose prediction i think we should suggest our best model (KronLSTM) by default and if user clicks it will do both download and setup with corresponding progress bar. Having linear trend by default just confuses users and they say our model is shit without understanding they forgot to switch from linear to ours")
**Owner:** builder (the build), lead (this item)

A new install, or one still on Linear trend, shows on Today and on the Model tab one card: *Use our forecast model,
Kron LSTM R.80 (n MB)*, with **Download and use**. One tap downloads the bundle (history and decode) with a progress
bar, checks it, and makes it the forecast. Linear trend stays as a fallback, used only while the model is missing or
can't run, and the chart's label says *Linear trend (simple)* so it's never mistaken for ours. Done when, on a fresh
emulator with demo data, one tap leads to a Kron LSTM forecast on Today with a visible progress bar, and the download
can be cancelled and resumed.
