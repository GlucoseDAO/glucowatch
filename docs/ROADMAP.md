# Roadmap

Open work only. Each item has its state and its owner; a finished item leaves in the commit that lands
it. Kept by the lead seat (`docs/seats/LEAD.md`). The states are the seats kit's: `unattended` (decided,
built when a seat is free), `urgent`, `building`, `waits until <date>`, `after <item>`, `blocked: desk #N`.

ML and data-processing code moved to [glucosuite-ml](https://github.com/GlucoseDAO/glucosuite-ml) on 2026-12-08 (`docs/DECISIONS.md`, D15): where an
item below names `scripts/food_*.py`, `scripts/workshop_*.py`, the benchmark builders or
`docs/model-survey.json`, read that repository.

Written on 2026-12-07 from the open issues and the documents, and shown to the owner that day. Brought in line with
what landed on 2026-12-25 (the roadmap check). A
maintainer may reorder, change or strike any item.

## RM4 — Read glucose from the Dexcom G7 app's notification (issue #5)

**State:** blocked: desk #151
**Owner:** lead

A user asks for the G7 notification as a source, as the G6 one already is, to see glucose without
reception. The reporter attached what the notification looks like. Needs a G7 user to confirm the
parsed value on a real phone; the emulator can only replay a recorded notification. Today the reader
takes only the G6 packages and a test refuses `com.dexcom.g7` (the correspondence seat's reading). On
silence the default is to ask the reporter for recorded notifications and build nothing.

## RM5 — F-Droid: the watch face's open request, and the question in issue #6

**State:** blocked: desk #283 (refiled from #146 on 2026-12-28)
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

**State:** waits until 2027-01-03: asked Livia on 2026-12-27 for a run on her phone with 0.1.47 (`#glucowatch > general`); the lead asks again on that date if no result came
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

## RM13 — Models run on an endpoint the user names, beside models run on the phone

**State:** unattended (RM11, its blocker, is done); ETA 2027-01-23 (the builder's estimate, 2026-12-25), after correspondence's answer on F-Droid; the lead's consent screen mockup is posted (message 655105928, branch `mockup/endpoint-consent`) and becomes the builder's spec on 2026-12-28 unless Anton or Livia say otherwise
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

**State:** unattended: the live stream and background trials are done; left are the host's track file upload and the hour-long screen-off check. ETA 2027-01-05 (the builder's estimate, 2026-12-25); the research trials landed 2026-12-26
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

## RM18 — Following someone: a tab with another person's glucose and heart rate, on their word

**State:** unattended: the research trials it builds on landed 2026-12-26 (06677d1); the tab it was to hang on (RM17, My view) was removed by D37, so the lead first draws where the follower tab goes now (a mockup to the owner, D28), then the builder builds it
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

## RM20 — The full build: closed SDKs and a phone that updates the watch, beside the F-Droid build

**State:** waits until 2027-01-04: F-Droid's review of !49898 and !61618 (both pass their checks at 0.1.48, 2026-12-27; waiting on reviewers), and on a real Garmin watch. Done: two builds every release since 0.1.27, the watch updated from the phone (D36), Garmin both ways in the simulator. The lead checks both requests each Monday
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

**State:** unattended (the 2026-12-12 urgent was never acted on; the related `ppg` kind landed in 161a257). ETA 2027-01-09 (the builder's estimate, 2026-12-25), after glucosuite-ml's reference data for both models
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

## RM23 — The watch streams heart rate to the phone: live while watched, in batches otherwise

**State:** unattended: night beat batches landed (D43, D44); live streaming while watched is not started. ETA 2027-01-14 (the builder's estimate, 2026-12-25); the battery cost needs a real watch worn by a person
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

## RM25 — One model library: every model by what it reads and what it gives, active or only downloaded

**State:** blocked: desk #260 (the owner's verdict on gluco-astra's Models mockup, message 650437308, asked 2026-12-15; again in `human decisions` 2026-12-25)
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

**State:** unattended (its gate, the Garmin test, passed 2026-12-13); needs a reference recording. build ETA 2027-01-19 (the builder's estimate, 2026-12-25); done waits on a reference recording, not yet made
**Owner:** builder (the build), lead (this item)

Today's `camera` input gives a model one mean colour per frame, which is enough for the fingertip model. A
face-based pulse model needs the face itself. The manifest gains an input kind `face_video`, shaped as glucosuite-ml
proposed:
- `crop_px` (36), `rate_hz` (about 30) and `seconds` (about 30) from the front camera. The face crop is resized by
  area averaging to RGB floats in 0..1, and the last face box is kept when a frame finds none.
- `time_step_tensor`: always 1/30 s. The model runs once per due tick of an even 30 Hz clock (`input.clock` in
  `anymodel.json`): a slow camera's frame is run twice, a fast camera's is dropped (amended 2027-01-01, below).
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
**2027-01-01:** the model now wants its frames on an even 30 Hz clock: run it once for every tick that is due, with
a time step of 1/30, and hand 900 ticks in a row to `rppg_gate.onnx` unresampled. The rule is `input.clock` in
`anymodel.json`. File names, tensors and the 0.7 cut are unchanged; the average miss falls from 8.5 to 6.7 bpm
(glucosuite-ml's builder, 657864074).

## RM30 — CareLink treatments read right from a real MiniMed 780G

**State:** waits until 2027-01-03: the analysis is saved only by a report that finishes, and on 0.1.53 her 30-day report runs out of memory, so Livia checks the analysis screen on the release that fixes it. Her CareLink log to 2027-01-02 00:43 RO, read on 2027-01-02: all 176 temporary-basal lines were read (200 % and absolute 2 U/h, with their remaining minutes); no dual or square bolus in those days
**Owner:** builder (the reading), lead (reading the log with Livia)

Livia, 2026-12-25: the temporary basal still did not reach the analysis after many releases, because every fix was
built from documentation and never from a real CareLink answer. Covers [#41](https://github.com/GlucoseDAO/glucowatch/issues/41)
(temporary basal), [#54](https://github.com/GlucoseDAO/glucowatch/issues/54) (dual bolus, in 0.1.46 on her word),
[#48](https://github.com/GlucoseDAO/glucowatch/issues/48) (basal, ISF and ICR analysis) and
[#51](https://github.com/GlucoseDAO/glucowatch/issues/51) (insulin analysis, fixed on `main`, to be confirmed on her data).
Done when her log shows every temporary basal and dual bolus she set read as she set it.

## RM34 — Fetch the CareLink CSV report by itself, with the patient's own login

**State:** unattended (RM32 landed 2026-12-27; watch-link fix landed 2b0029b); research done 2026-12-27
**Owner:** builder

Undocumented CareLink routes on the account's host, Bearer token of the existing session (never a second sign-in,
which ends the phone's session): `GET /patient/users/me` (id), `POST /patient/reports/generateReport`
(reportFileFormat CSV), poll `reportStatus`, `GET reportCsv`. Patient accounts only. Shown working by the open Android
app Sukrara on an EU account on 13 Dec 2026 (its docs/52-carelink-history.md). Gives the ISF and ICR in force at each
bolus wizard use and basal rate changes; the full schedules seem to be only in the Device Settings report (PDF).
EU files use `;`, decimal commas and mmol/L.

## RM36 — Reports and exports as Livia asked (2026-12-28, message 655900641)

**State:** urgent (all points; Livia accepted the report screen drawing on 2026-12-29, D56; "build things according
to plan, don't let them in some unknown status"). Deadline 2026-12-31. Done on main: 6, 7, 8, 9 (Dexcom), 11. Open:
1-5 (report screen, merge of downloads into the store and the home chart, complete-day calendar at 80 %), 9 (CareLink
password, D56), 10 (field guide), 12 (watch and Strava data in the store). 0.1.51 after Livia checks all of it.
Constraint (Livia, 2026-12-29, 656267519): "while doing these changes, don't ruin my battery consumption plan": no new
background work, polling or wake-ups; merging and coverage run when the person opens or exports, never on a timer.
**Owner:** builder

Livia's six points, in her words where they decide:
1. **Dates.** A report starts from now: the end date defaults to yesterday (or today), and she picks the number of
   days. Start, end and duration can each be edited; the other two follow, with an error where they conflict.
2. **No second download** of what was downloaded before.
3. **Pump and sensor both selected:** when one is done, open the other directly.
4. **Two sources, explained on screen:** "stored data" (what the phone has for those dates) and "downloaded data"
   (the phone's data merged with what was downloaded).
5. **Merge downloads into the stored data** ("defragmentation, or whatever you call it"), keeping the format, when
   exporting or when new data arrives; a button for it is fine. Reuse the exercise tab's calendar to mark which days
   are complete and which miss data. Repeated downloads then make no duplicates, and the store is ready for export.
   Livia, 2026-12-29 (656266401): the merged data also shows in the app's charts, filling the gaps it closes.
6. **Bug:** the phone failed to produce a PDF and a CSV export. Find why ("I simply have no result and the screen disappears").
7. **A log of export failures in the release build** ("do a log to check for such failures, since I can't give you
   a screenshot"): the last step done, the step that failed and the error type, with no health values, file names or
   logins, shared by Share logs.
8. **Samples** of the reports with the new data: heart rate, the meal photo and food details, bolus, basal, ICR and
   ISF; the same day as PDF and CSV, checked by astra for missing or doubled entries.
9. **Login filled in** (D55): the export portal fills the username and password the phone already holds for that
   service, and allows Android's autofill; the person still signs in and solves the captcha.
10. **Documented for users** (Livia: "log all the data in the documentation, we want users to know what is what"):
   every field and column of the PDF and CSV reports (heart rate, meal photo and food, bolus, basal, ICR, ISF and the
   rest) explained in `docs/export.md`, in plain words, with its unit and source.
11. **Before the release with the report work** (astra, 655964102): export sensor only and pump only through the
    screen, and check the saved files hold no phone notes, photos or heart rows. Open: the first stored-data check
    took 129 s on the emulator after 360 meals were added at once (the test waits 120 s); cause unconfirmed.
12. **Livia's answers of 2026-12-29 (D56):** the phone keeps the CareLink password and fills it in; the second report
    screen drawing is accepted, a day counting complete at 80 % of 24 h, its coverage shown; the merged store and its
    exports carry the watch's and Strava's data too.

## RM45 — Internal data in Avro/TsFile, not text: the history and the logs (2026-12-31, Anton, 657024691, 657025371)

**State:** planned in v0.1.55: history part merged in b4e9068 (astra cleared 2e7c897); the logs part is still to come
**Owner:** builder
Anton: "can we rewrite stuff to iot or avro formats and dispose shitty txt/csv?" The track store is already Avro and
TsFile (docs/multimodal-storage.md). Still text: the glucose and pump history (one gzipped JSON file per day) and the
logs (CSV). Move the history into the track store, measured first on a history of Livia's size (size on disk, time and
peak memory for 30 and 180 days) and migrated losslessly; write the logs in Avro, with Share logs converting to CSV only
when sent, so the person can open them. CSV stays only for the person: the report's CSV and the provider downloads read.

**2027-01-02, measured** (the builder, 658105691; branch `measure/history-avro`; 180 days, 1.7 million invented rows, on the cluster): compressed JSON 11.8 MB, 5.3 s, 48 MB heap; column-per-field Avro with repeated words kept once 11.9 MB, 2.6 s, 32 MB; every row round-tripped. **Lead's call:** the history stays one file per day, in that column layout, not in the track store (a pump row has up to 28 fields, the track store one value per row). Moved a day at a time: write, read back, compare every row. **Amended 2027-01-02 (Livia, 658261129, asked where the deletion was): the text day files are kept; the move never deletes them**, so an older version still reads the history and no read or save can lose a row. Removing them is a later step, on a maintainer's word. The text stays the record: new and changed days are still written as text, and the Avro day is a cache rebuilt when its text changes (gluco-astra, 658261666), at about 12 MB more disk for 180 days. Tested by adding a reading to an old day and a whole new day, each read by the 0.1.53 reader, and by an old-version write followed by an upgrade. Before any deletion (Livia, 658262124): the merging fault astra found (a day with both a .json.gz and a .json, 658259735) is fixed and explained, and the app logs on a real phone, per day, whether its Avro copy and its text files agree (rows in each, and which differ), so her logs show how it behaves first. The logs part of this item is still to come.
**2027-01-02, in review:** `feat/history-avro` (288a325) held by gluco-astra (658132505): a damaged Avro day must stay and show as incomplete, never be replaced by a smaller text day; a text row the Avro lacks must be kept and reported, not moved aside.

## RM48 — A file saved through the manual picker survives the screen being recreated (2027-01-02, gluco-astra, 658050174)

**State:** planned in v0.1.55: merged in 0058f6b (astra cleared c9f6f87, 658097429); ships in the release after 0.1.54. Open CSV in these cases is not yet checked.
**Owner:** builder
When Downloads refuses a report file, the fallback picker (`REQUEST_EXPORT` in `MainActivity`) copies it in the
activity's scope and clears `pendingExport` before the copy, so a screen recreated during that copy can lose the file.
Done when a recreate during that copy, on the emulator, still ends with the file saved or offered again, as the
automatic Downloads path already does after RM47.

## RM49 — "Open CSV" on a phone with no spreadsheet app (2027-01-02, the builder, 658057394)

**State:** unattended
**Owner:** builder
With no app that opens CSV, "Open CSV" hands the report's CSV back to GlucoPhone, which answers "Start an export
before opening or sharing a portal CSV". The file is fine; 0.1.53 does the same. Done when, with no spreadsheet app,
the button says plainly that no app can open the file and offers Share or Save instead, checked on the emulator.

## RM50 — Stop storing empty CareLink sensor slots; the phone link ran out of memory in the background (2027-01-02, Livia's 0.1.54 logs, 658268616)

**State:** planned in v0.1.55: merged in 7529cbd1 (astra cleared 161ea595); space saved on a phone not yet measured
**Owner:** builder
Her first 0.1.54 report worked (12:35 RO, 30 days, PDF 6.5 MB, CSV 58 MB, at most 189 of 256 MB, while writing the CSV).
Its new row count shows where the rows come from: of 288,626 rows, 233,213 are empty CareLink sensor-glucose slots,
stored again at each CareLink read. Separately, on 0.1.53 at 05:05 RO the phone ran out of memory in the background
(255 of 256 MB) while answering the watch: `LinkService` → `PhoneLinkServer` → `PhoneRepository`, ending in a
`toLowerCase`. Fix: do not store a CareLink sensor slot with no glucose (or store it once), clean up the ones already
stored without losing a real reading, and check the link's answer on a history of her size under 256 MB. The 0.1.53
mapping is kept beside that release's build on the lead's machine.

## RM51 — The report's glucose line zigzags: two sensor series drawn as one (2027-01-02, Livia, 658269136)

**State:** planned in v0.1.55: merged in e9260790 (astra cleared 9d32a57e); not yet checked on Livia's phone
**Owner:** builder
In her first 0.1.54 report (30 days, 3 Dec to 1 Jan) the glucose charts of some December days only (Livia, 658270258, 658270291: "not every line, only some from December"; daily, overlay, heart rate and meals pages) show a
dense vertical zigzag, as if two glucose series a few mg/dL apart, at offset times, are joined into one line: a day
page says "677 sensor samples", more than twice one sensor's 288. Her screenshots are in
data/output/livia-logs/0.1.54/report-screens (gitignored). Fix: one glucose line per source, or the primary source
alone with the others left out of the line, as before the 0.1.54 memory change; checked by a capture of a report made
from a history of her size with both Dexcom and CareLink sensor rows, compared with a 0.1.52 report of the same data.
Then a release. This is not her data alone (Livia, 658270709: "a case that can recur"): anyone who imports a Clarity or CareLink file over collected readings gets overlapping sources, so the rule is general and tested on invented overlapping days.

**2027-01-02, cause found:** one curve stored twice, one hour apart (the builder, 658271609): `HistoricalCsv.parse` reads Clarity (and CareLink) local times in the phone's zone at import. Livia was in Germany from 28 Nov to 13 Dec (658271957) and imported in Romania, so those days' Clarity rows landed an hour off the readings collected there in UTC. Older than 0.1.54. The fix must place an imported local time in the zone the person was in at that time (from the overlap with collected readings, or the file's own offsets), re-place the rows already stored without losing any, and the same for CareLink. The builder checks the 5 and 6 December bolus totals first, which look too high for their bars.
Livia's spec (658272937): use the phone's own time-zone record for those days to place the imported times, and say in the report where it did, e.g. "3 to 13 Dec: the phone was on German time; imported times moved by 1 hour to match".
gluco-astra (658273309): the saved glucose rows keep the instant but not the phone's zone, and notifications can arrive late, so the report tells a recorded zone apart from an offset inferred by matching readings; where neither is sure it says "Time difference unconfirmed. No adjustment made." Test the travel day itself, when the zone changes mid-day.

## RM52 — The report never has steps, though the home screen shows them (2027-01-02, Livia, 658270494)

**State:** planned in v0.1.55: merged in 1003fa2f (astra cleared 567d21b8); why her phone refused the month is still unknown
**Owner:** builder
Each of her report runs logs "steps unread" with a `HealthConnectException` from `aggregateGroupByDuration`
(`StepsSource.report`: 15-minute groups over the whole 30 days, about 2,880 groups in one request), while the home
screen shows her steps on the same phone (658270805: "Steps · 612", "436", "23" under the chart, with step bars; screenshots beside the report ones), so the permission works and the report's request is what fails. Find which Health Connect limit the request breaks (group count, range, or a
permission for older data), read in pieces that fit, and say in the report when steps could not be read. Checked on
the emulator with Health Connect and 30 and 90 days of invented steps.

## RM53 — A bolus stored from the live reading and from a CareLink CSV is counted twice (2027-01-02, the builder, 658273083)

**State:** planned in v0.1.55: merged in 3ea88cc8 (astra cleared e15a7804)
**Owner:** builder
`BolusLedger.records` counts one dose twice when it arrives both live and from an imported CareLink CSV, even at the
same second (2.8 U became 5.6 U in a core test). Totals, charts and the ISF/ICR estimates read that list, so anyone who
imports a CareLink CSV over collected days sees doubled insulin there. Seen in Livia's 5 and 6 December bolus totals.
Not new in 0.1.54. Fix with a test of live plus CSV and of a repeated import, then in 0.1.55 with the rest of the set
(D66, Livia: one complete release; amends the lead's call to ship it alone).

## RM54 — The report's Compare page shows the coefficient of variation beside time in range (2027-01-02, Livia, 658273544)

**State:** unattended (after RM53 and RM51)
**Owner:** builder
Livia: "I also need CV to be compared, not only TIR." The Compare page gives each half's mean glucose, readings and
time in range, and the change in mean and in range. Add each half's CV (standard deviation over mean, in %, with the
usual 36 % line) and its change. A picture of the page goes to Livia before it is built (D28). Its numbers are
checked only once the time-zone duplicates (RM51) are gone, since they inflate the readings count of the earlier half.

## RM55 — Report day pages: the day on every page, a narrow heart-rate strip, meals in two columns (2027-01-02, Livia, 658275096)

**State:** unattended (after RM53 and RM51)
**Owner:** builder
Livia's points on the day pages of her 0.1.54 report (screenshots in data/output/livia-logs/0.1.54/report-screens):
1. Drop the "Daily" title; put on every page the day it is about.
2. Each day already has a line colour and dash pattern in the overlay; use it on that day's pages too, as a faint
   wide strip at the top that marks the page as that day's.
3. The heart-rate chart is too tall: make it much narrower, drawn like the glucose chart it is paired with, and put it
   as a narrow strip on the day's first page too.
4. The glucose chart paired with heart rate clips at 300 mg/dL (1 Jan flattens at the top); it must not.
5. Meals take too much room: photos at half size, and the meal list in two columns.
Pictures of the changed pages go to Livia before they are built (D28), made from her public Nocturne record or
marked invented.
Livia on the builder's pictures (658302417): drop the glucose and heart-rate charts from a day's second page, since
the first page has them; keep the colour band, drawn as transparency only, not a doubled line.

## RM56 — A button to skip the Dexcom download before a report when the data is already there (2027-01-02, Livia, 658275795)

**State:** unattended (in 0.1.55, D66)
**Owner:** builder
Making a report first requires downloading the selected sources ("Download the selected sources before exporting"),
even when the stored history already covers the window. Offer a way past it, folded away on the simple path (D28):
when stored data covers the chosen days, a "Use the data I have" choice makes the report from storage, and the
report's coverage line says the download was skipped. Picture to Livia first.
Livia on where (658308083): the button sits on the download page itself; she taps export, the download page opens, and
the button there jumps to the next step without downloading.
