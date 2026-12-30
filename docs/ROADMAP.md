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

## RM3 — The phone link tried on a real watch and phone

**State:** waits until 2027-01-02: Livia's logs from days on 0.1.50. Her 0.1.48 logs to 2026-12-28 14:33, read on 2026-12-29: the watch reached the phone 130 times in 131 tries, but the phone's answer waited about 25 s on its forecast and carried none in 104 of 131 answers; 0.1.50 stops the wait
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

## RM30 — CareLink treatments read right from a real MiniMed 780G

**State:** waits until 2027-01-02: Livia checks on the analysis screen, on the next release, that her temporary basals and dual boluses show as she set them. The builder read her CareLink log to 2026-12-28 against the code on 2026-12-29: three temporary basals at 200 % and one dual bolus (about 32 min), all read right; nothing to fix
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

## RM39 — Report screen: completeness as shading, a button that names the report (2026-12-30, Livia, message 656734430)

**State:** urgent; plan agreed (D57); a mockup goes to Livia in `#glucowatch` before it is built (D28). Found on 0.1.51.
**Owner:** builder
1. The "Days on this phone" calendar shades each day by how complete it is; a day short of complete also shows its
   percentage of the whole day and a red S (sensor) or P (pump) for what it lacks (Livia, 656740094; D57).
2. With 30 days chosen and 10 of them missing, the button reads "Download 10 days and make report", which reads as a
   10-day report. The button names the report ("Make 30-day report"), and the line under it says the 10 missing days
   are downloaded first. Livia (656735456): the note also says which earlier days are already covered by her previous
   downloads, so it is clear what is fetched and what is not.
3. Missing pump days go to CareLink as one download where the dates fit in one file, not one request per gap
   (0.1.51 asked three times, newest gap first: 21 Dec, 12 Dec, 30 Nov to 7 Dec). The progress screen keeps the
   report's dates beside the file's dates (astra, 656735504).
4. On Livia's phone (0.1.51, 30 Dec 12:26) the export restarted itself after the first CareLink file, with one file
   saved and no report; memory was at 229 of 256 MB when that file was accepted (astra, 656736233). Reproduce with a
   large history, resume from the files saved, and keep memory down while CareLink's page is open.
5. Agreed (D57): a new report downloads Clarity once for the whole period for its notes, compared with stored data
   so a note is never doubled; a tapped day shows its glucose and pump percentages and when its notes were last
   downloaded; the app's own meals are always in the report; always fetch Clarity notes for a new report.
6. Watch link gap on 30 Dec 11:10 to 11:48, five failed requests while the phone ran (astra, 656737261); builder
   finds the cause. Cause unknown: at 11:10 the watch connected and got no answer, then four tries failed to connect
   (astra, 656743247: the log's "network none" is Android's active network and also appears on 308 good exchanges, so it
   does not show Bluetooth was lost). Our part: after four failures the watch waits 15 minutes. Fix: one try when
   Bluetooth reconnects, no new polling or timer; test with no active network but a working watch socket. ETA 18:00.
7. No "Add downloaded files" button (Livia, 656799404: "The adding should be automatically"). Astra (656799965):
   from Android 11 the folder picker cannot grant the whole Downloads folder, where a browser saves by default. Waits
   on Livia's pick (lead's question, this item's reply): a folder of the app's under Downloads, granted once and read
   on opening (default); "all files" access (reads Downloads itself; a broad permission Play refuses); or the button
   kept as one tap into Downloads. Files the app downloads itself are already added. Nothing in the background.

## RM40 — Storage on the phone: what takes space, and which raw files are safe to delete (2026-12-30, Livia, 656740094)

**State:** done in 7ab6498 (astra cleared 656842364; emulator only, not on real files or hardware), residuals: none.
Drawing approved by Livia (656799737), with reports and other output files listed too, each
with its space, to delete by hand.
**Owner:** builder
 Livia: "do somewhere a file storage space
presentation so I know when to clean my dexcom and pump files and strava from raw since we would have archived
everything". One screen lists the space each kind takes (stored tracks, downloaded CareLink and Clarity files, Strava
originals, meal photos, reports) and marks each raw file whose rows are all in the store, so she can delete it. Nothing
is deleted by the app (D19). Read on open only: no background work (her battery rule). Astra (656740428): space of
the originals and of the app's archive are shown apart, and an original counts as safe to delete only when the app
has checked that the store holds all of its rows and notes.

## RM41 — The phone's forecast runs far more than it should (2026-12-30, builder, 656740269)

**State:** urgent; ETA 21:00 CET today.
**Owner:** builder
 On Livia's phone (0.1.51, 30 Dec) the forecast model used about
27 minutes of processor time per hour: most readings got two or more runs, and three of four logged runs were long.
Likely cause (not yet proven by a test): the model reuses its last run only when the history starts at exactly the
same millisecond, and Dexcom's times move by about a second. Fix with a test that forecasts stay the same. Her battery
rule (RM36) applies. How much battery this costs is unknown (astra, 656743247); the logs cannot attribute each run
to a reading.

## RM42 — Analysis: no ISF or ICR from a window whose insulin is not known; how basal counts (2026-12-30, Livia, 656744931)

**State:** after RM41 (decided, D58).
**Owner:** builder
1. A window whose delivered insulin is not known (e.g. a pump stop with no end) shows no ISF or ICR number, only the
   reason. On 0.1.51 it shows one (ISF 21.1 mg/dL/U on 30 Dec, beside a stop on 29 Dec 21:13). An ICR computed from
   such an ISF carries the same warning, or no number (astra, 656746491: reproduced on 0.1.51's code).
2. All insulin that ran counts, boluses and all delivered basal (D58, amends D52); the pump's set ISF and ICR are drawn
   beside the result, not used as a baseline.
3. The charts get a legend (what the circle and each mark are).
4. Beside the observed responses, the screen shows the standard manual estimates from each day's total daily insulin
   (basal and boluses): ISF about 1800 / total units (mg/dL per unit), ICR about 500 / total units (g per unit)
   (Livia, 656746858; astra's sources 656747265: Endotext, NHS pump guidance). Labelled as estimates.
   Livia (656748395): "Be careful of 1800 and 500". The constants are rules of thumb that vary by source, insulin and
   unit (1500 to 2200 for ISF in mg/dL, about 100 in mmol/L; 400 to 500 for ICR): the rule used is written beside each
   number, in the unit the app shows, and never feeds the observed ISF and ICR. Which constants: Livia's pick
   (question 656748395's answer). Sources (astra, 656748883): Walsh et al. (PMC2956816), clinic rules first 1500 and 450
   for regular insulin, later 1800 and 500; 1800 is tied to rapid-acting insulin; 500 is empirical. Default now (astra's
   third option): show only the pump's recorded settings beside the independent estimates; the rule-of-thumb lines
   only if Livia asks for them.
6. Per day, "carbs per unit of all insulin": total carbs logged divided by all insulin given in the same period
   (Livia, 656750101), beside the meal ICR and the pump's setting, with its limits on screen (right only when every
   meal was logged; lower than a meal ICR because basal is in it). No ISF or ICR is filled in from an insulin brand
   (astra, 656749836: no official chart).
7. The meal ICR is D60's food zones: carbs over the meal's bolus plus basal delivered from 3 h before to 3 h after,
   overlapping zones split at the midpoint between the meals (D60 amended; test a basal change inside the overlap,
   counting what was delivered on each side, astra 656754098); per day the mean of its zones, over several days the mean of the days (Livia, 656752322).
   Astra (656752905): each meal counted once in the daily mean; show how many meals and days went in; flag overlaps and
   zones with missing delivery records.
8. ISF is 1800 divided by each day's total delivered insulin, rule named on screen, mean of the days (D61, Livia
   656752847); the measured correction ISF stays beside it, labelled.
5. The computed ISF and ICR never fall back to the pump's set values (astra, 656747031: the meal calculation can use
   the pump's ISF today), so the comparison with the pump is independent.

## RM43 — ONNX Runtime security fixes of 1.28.3 (2026-12-30, correspondence, 656748722)

**State:** unattended (decided, D59).
**Owner:** builder

Both builds move to 1.32.0 (it carries all of 1.28.3's fixes,
correspondence 656750664). Full build: as packaged. F-Droid tag: the `TelemetryInitializer` provider and its permissions
removed from the merged manifest; lands only if the APK has no telemetry component, models still run and nothing is
sent on the emulator, and F-Droid's scanner passes; otherwise that build stays on 1.28.0 and Anton is told. AGENTS.md's
ONNX line and `docs/upstreams/ONNX_RUNTIME.md` change with it. 1.28.3 fixes out-of-bounds
reads and a heap overflow a crafted model can trigger; the phone runs imported and downloaded ONNX models. No Android
package between 1.28.0 and 1.29.0, and 1.29.0 on carries telemetry (AGENTS.md). Options: build 1.28.3 from source (F-Droid
builds it too), strip telemetry from a newer package at build time, or stay.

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
