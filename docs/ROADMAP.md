# Roadmap

Open work only. Each item has its state and its owner; a finished item leaves in the commit that lands
it. Kept by the lead seat (`docs/seats/LEAD.md`). The states are the seats kit's: `unattended` (decided,
built when a seat is free), `urgent`, `building`, `waits until <date>`, `after <item>`, `blocked: desk #N`.

Written on 2026-12-07 from the open issues and the documents, and shown to the owner that day. A
maintainer may reorder, change or strike any item.

## RM1 — A headless emulator on the cluster, for the demo screenshots

**State:** building
**Owner:** lead

`uv run scripts/screenshots.py demo` and `uv run scripts/phone_screenshots.py demo` run with no window
on the cluster, as a batch job. The login node and the CPU nodes have no `/dev/kvm`; the GPU nodes do
(checked 2026-12-07 on one node of each kind), so the emulator runs there on a few CPU cores and no GPU.
JDK 21 and the SDK's command-line tools are downloaded; the install of the emulator and the two images
was stopped by the session's permission check until the owner confirmed it on 2026-12-07; the SDK, the
emulator and both images are installed and the first test-and-capture job is running. Done when both commands leave
their captures and `LEAD_NOTES.md` says where it lives and how it starts.

## RM2 — Check the releases 0.1.19 to 0.1.20.02 as the seat checks every change

**State:** after RM1
**Owner:** lead

`./gradlew :core:test` and the `demo` captures on the trunk, looked at, with the findings posted in the
channel. Read without building so far: the three modules agree on `versionCode` 23 and `0.1.20.02`, the
month added no dependency, repository or binary, and the commit "Release 0.1.20.02" (`1659fa8`) had no
tag at 16:30 CET on 2026-12-07; the tag `v0.1.20.02` was pushed later that day.

## RM3 — The phone link tried on a real watch and phone, then the phone app's F-Droid request

**State:** waits until 2026-12-21: look whether a maintainer has tried the link on hardware, and ask if not
**Owner:** a maintainer (the hardware), then correspondence (the merge request)

`docs/phone-link.md` lists what only hardware shows: collection across real G6 app versions, with the
screen off and under battery restrictions, and the Bluetooth relay between a physical watch and phone
(one owner-reported check so far). `AGENTS.md` holds the phone app's `fdroiddata` merge request until
this is done. The lead prepares the checklist and reads the logs; it cannot run the check.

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

## RM8 — One palette on the watch app

**State:** after RM1
**Owner:** lead

`docs/phone-link.md` says the watch app's `ui/Brand.kt` still holds the older teal, while `AGENTS.md`
says no teal. The file is no longer at the path the document names: find where the watch app's colours
live now, bring them to `GlucosePalette`, and correct the document. Checked on the demo captures.

## RM9 — A list of our best datasets and models for wearable data, grouped by data type

**State:** building
**Owner:** lead (collecting), then builder (the catalogue keeps it)

The owner, 2026-12-07, in the channel's topic `ml`: collect from the seat that trains the PPG models and
from the glucose-forecasting lead what was trained that the suite can use, "a list of all relevant
datasets and models grouped by datatype (give only best, not experimental old ones)"; the suite is to
take user-added models for every wearable signal (heart rate and others), not glucose only. Also the
multi-modality tracks recorded by a maintainer. The desk's secretary looks for the food-model
experiments. Asked of both seats on 2026-12-07; done when the list is posted in `ml` and handed to the
builder for its catalogue.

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
7. Dense signals in TsFile. The measurement it waited on is done (2026-12-08, emulator: 2.8 MB a
   day as counts, a 5-second window in 2 ms); the builder may start. It adds TsFile as a dependency.
8. The Parquet export. Needs a Parquet writer that runs on Android first (the lead's; the trial
   stopped on Snappy).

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
