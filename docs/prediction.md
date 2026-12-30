# Prediction models

The phone’s Model tab keeps **Imported ONNX** selected once you choose it. That opens two
paths you can switch between at any time, including after a repository’s files are listed:
**GlucoseDao models** (KronLSTM first; tap a name, then tap its file) and
**My own model** (the full `owner/repo` or link, plus the access token). KronLSTM R.80,
Timestral R.81 and CITRAS-FM W34.2 are public, so they import with a blank token. The other
GlucoseDao repos are private; their access token is saved once on that screen and sent only to
huggingface.co. The written list below
is what each short name is. Imports pin the graph and its adjacent
`onnx_meta.json` / `scalers.json` to the same Hub commit. Validation runs before replacing
the previous model. Tokens authenticate HTTPS requests to huggingface.co only; they never
follow a storage redirect, enter the phone link, or accompany glucose uploads. There are no
glucose uploads for inference. `.env` supplies debug defaults; release defaults are empty.

The phone's Connect tab can also [import a filled `.env` or YAML configuration](configuration-import.md)
from a file or URL, save credentials and automatically download/select the supplied model.

## Phone and watch runtimes

The normal GlucoPhone release APK includes ONNX Runtime Android 1.32.0 (MIT licensed)
from Maven Central. It runs the GlucoseDao exports below locally, including on x86_64
emulators. Import your private configuration on Connect; no separate development APK
is needed. A glucose model's graph has no size limit: above 50 MB (a streamed model's two graphs counted
together) the phone asks first, since a large model may be slow and use much memory, and Cancel leaves the model
in use as it was. Running out of memory while a model loads is reported, not a crash. Imports fetch
preprocessing sidecars automatically.
Graphs stream into private temporary files using a small buffer, including the 114 MB
Timestral graph, rather than being duplicated in the Java heap during download.
The shared adapter is in `onnx-inference/`; feature preparation and predictors are
Kotlin source in core. No runtime or model binary is committed. Model weights are
downloaded after the user chooses a model or supplies a key for the default KronLSTM. The phone APK includes the runtime's
MIT licence and third-party notices under `assets/licenses/`.

The first import can take time to resolve KronLSTM's large unrolled decoder. Validation runs
outside the model-store lock so the existing model remains usable. The validated sessions
stay independent of source refreshes: automatic setup runs in the background, allowing
glucose fetching, warnings and watch syncs to continue with the current predictor. The sessions
stay open after installation. The runtime saves a prepared ORT graph in the same private
import directory for subsequent launches, keyed by model size, timestamp and runtime version;
a missing or unreadable cache is regenerated from the imported ONNX file. These generated
files are never part of the repository, APK or phone link.
Startup loading also runs in the background: a labelled 30-minute glucose trend is available
while an imported graph is being prepared. Even a cached graph may take time to initialize.

Version 1.32's Android package starts a telemetry sender with the app; our build leaves that component out. The
adapter also disables telemetry before creating sessions. Later runtime versions must
be checked again for telemetry before upgrading. Release minification keeps the JNI
classes and members by their Java names, as required by the runtime.

Watch release APKs retain the source-only small dense ONNX interpreter with a 10 MiB
limit. Watch development builds include the same native adapter for emulator tests.
For the transformer models in normal use, the phone computes the forecast and relays
all points to the watch; neither the model nor the Hub token crosses that link.
A compatible standalone small model takes float32 `[1,12]` or `[1,24]` glucose and
returns `[1,1..24]` future glucose.

F-Droid has [no blanket ban on prebuilt free-software Maven dependencies](https://f-droid.org/en/docs/Inclusion_Policy/).
Its acceptance still requires a dependency, scanner and manual review. The existing
watch and face merge requests do not evaluate the phone runtime; no phone submission
has been made. Developer screenshot/configuration extras stay out of release builds.

| Export | Past context | Inputs |
|---|---|---|
| Linear trend | 20 min | Glucose only. Built in; no download |
| Koopman (EDMD) | 60 min | Glucose only. Built in; no download; up to 120 minutes |
| KronLSTM R.80 (default with a key) | Current stretch, up to retained history | Glucose, basal, bolus and carbs in physical units; recurrent memory; 10 h forecast |
| Timestral R.81 | 72 h | Glucose, basal, bolus and carbs in physical units; 2 h forecast |
| CITRAS upper bound | 72 h | Glucose, basal, bolus, carbs, persisted scalers |
| INPAINT-CITRAS | 120 h | Eight glucose/basal/bolus value and availability features; **no carb channel** |
| NF-TFT | 48 h | Glucose, basal, bolus, carbs, persisted min-max scalers |
| CITRAS-FM W38.7 | 120 h | Ten features: the eight above, plus carbs/100 and a meal-known mask |

The display uses **the model's maximum horizon** on both phone and watch, including the
forecast metric and complications. CITRAS and NF-TFT export 24 five-minute future steps
(120 minutes). INPAINT-CITRAS and CITRAS-FM declare a 48-step gap, so the app shows all 48 steps
(240 minutes). KronLSTM returns 120 steps (600 minutes), and Timestral returns 24 (120 minutes).
The watch requests up to 600 minutes and receives the selected model's available horizon without changing the phone-link layout.
Small dense imports use their output length up to 120 minutes; the built-in
linear trend keeps its 30-minute phone default. The comparison below evaluates the common
first 120 minutes; its scores do not establish accuracy at 240 minutes.

## Accessible models

With no imported model the phone starts on **Koopman (EDMD)** (`koopman`). The watch starts on the phone's forecast when the
phone is its source, otherwise on Koopman. A forecast the person picked is never replaced, by an update or by a screen that
turns the forecast on (D53, `ForecastStart`). Koopman needs an hour of readings without a gap; until then the apps say so and draw
no forecast. The phone's chart and Model tab label the simple line **Linear trend (simple)**.

Until 0.1.50 both apps started on Linear trend. After the update the phone leaves it unless it was picked there; the watch
leaves it only where its forecast was off, since an older watch app did not note who chose it. That assumes nobody
picked Linear trend there and then hid the forecast; whoever did has to pick it once more.

**One tap on the phone.** While the forecast is a built-in one, or the imported model is missing, Today and the
Model tab show the card **Use our forecast model**: KronLSTM R.80, about 41 MB. **Download and use** downloads its
two graphs with a progress bar, checks them on the phone and makes the model the forecast; no key is needed, and
nothing is fetched before the tap. **Cancel** stops it at any point, during the check too, and what was fetched
stays: **Resume download** (or **Check and use**) goes on from there, also after the app was closed. A download
that was stopped, or overtaken by another choice of model, never changes the forecast. Each graph is compared
with the SHA-256 the Hub lists for it. **Not now** puts the card on Today aside; the Model tab keeps it. With
another model imported and a built-in forecast chosen, the card is not shown. `scripts/default_model_check.py` runs
the whole path on the emulator with demo data.

Supplying a GlucoseDao key enables automatic download, validation and selection of **KronLSTM R.80**
when there is no installed model or explicit previous forecast choice. KronLSTM R.80 itself is
public: without a key it is not selected automatically, but it can be chosen by hand from
GlucoseDao models. Public on the Hub (checked 2026-11-19): KronLSTM R.80, Timestral R.81 and
CITRAS-FM W34.2. Private: CITRAS, INPAINT-CITRAS, NF-TFT, CITRAS-FM W38.7 and W38.2. Choosing Linear, another
model, or removing an import disables that automatic selection. Failed default setup keeps the
working predictor, shows an access/setup message on Model, and retries no more than hourly
(a changed key allows an immediate retry). Explicit model addresses in configuration take precedence.
A GlucoseDao import is selected on the phone's Model tab, or by `prediction.model` in a
configuration import. The phone pins whatever commit `main` names at download time.
Revisions below are the `main` commits read on 2026-10-12. Pasting `owner/repo@revision`
keeps that commit. W38.2 and W34.2 use the same ten-channel contract as W38.7, so the
GlucoseDao list offers all three.

- **Linear trend** — id `linear`. Least-squares line through the last 20 minutes.
- **Koopman (EDMD)** — id `koopman`. A fixed linear operator on a lifted state of the last hour (twelve 5-minute readings plus quadratic terms of level, velocity and acceleration), applied once per 5-minute step. This is the forecast that runs with no imported model. Its coefficients are Kotlin source in `KoopmanCoefficients.kt`, fitted offline by ridge regression on the 1,356 training people of MetaboNet 1.1 (the operator was first fitted on 30 simulated patients; the real-data refit lowered MARD on 165 held-out people from 12.7 / 21.7 / 29.8 % to 12.1 / 20.9 / 29.4 % at 30 / 60 / 120 min, against 16.3 / 31.5 / 55.6 % for the linear trend). Only the coefficients come from that data. It returns no forecast when a reading is missing in the last hour, forecasts at most 120 minutes, and drifts towards a typical level over hours. It shows no uncertainty band until one is calibrated on real data.
- **KronLSTM R.80** — `GlucoseDao/WHAT_IF_FORECAST-KronLSTM-R.80-10h-planned_bolus-physio_consistency`, verified revision `dce2aea195aedd6cd750d813ca3506a1e35ecdc6` on 2026-11-04. The version 3 bundle imports `history.onnx` and `decode.onnx` together, with metadata from the same commit. All memory outputs are read in one history call. New readings append to memory; corrected inputs or a different history stretch replay it from zero. `config.example.yaml` selects this model.
- **Timestral R.81** — `GlucoseDao/WHAT_IF_FORECAST-Timestral_28M-R.81-2h-announced_meals-physio_consistency`, verified revision `13bded1cc868e8e64009c36c0340fd1dd851ce8f` on 2026-11-04. Its `history`/`future` tensors and `glucose_mgdl` output use physical units. Persisted scalers must not be applied a second time.
- **CITRAS** — `GlucoseDao/CITRAS-full-1e-4-cov-lossmard-ctx864-futureallchannels-fdrop0-upperbound-mv1-s42`, revision `267db866277860b81d9f53229de7547c9557d0eb`. Published 2026-09-19, files last updated 2026-10-03. Forecast export with persisted scalers. The live app withholds future glucose, insulin and carbs. Shortcut name: CITRAS.
- **INPAINT-CITRAS** — `GlucoseDao/INPAINT-CITRAS-120h_past-116h_post-one_sensor_wear-bidirectional_attention-full_finetune-s42`, revision `f3a164774eff5c49f6743e410de0ef32a72502d5`. Published 2026-09-29, files last updated 2026-10-03. Eight-channel gap model, no carbohydrate input. The phone runs it forward: nothing after the latest reading is shown to the graph. This was the model named in `config.example.yaml` before W38.7. Shortcut name: INPAINT-CITRAS.
- **NF-TFT** — `GlucoseDao/NF-TFT-lossmard-ctx576-futurecarbs-fdrop0-refit-mv1-s42`, revision `2934223c9ff80c06f18e858de81a143597e3e3ad`. Published 2026-09-29, files last updated 2026-10-03. Refit TFT with persisted min-max scalers. Missing pump channels stay missing. Shortcut name: NF-TFT.
- **CITRAS-FM W38.7** — `GlucoseDao/DUAL_MODE-CITRAS-FM-W38.7-120h_past-116h_post-threemodes-hybridrefiner-ilet10-s43`, revision `063cd7d6236e0a57bb72d3eb8d7f0e67a074b9e2`. Published 2026-10-08 22:13:37 UTC, files last updated 22:23:50 UTC. Continued from W37.3b (CITRAS-FM plus a trained refiner head) at seed 43 on 65% MetaboNet, 10% iLet and 25% AI-READI, backbone learning rate 1e-5 and head learning rate 3e-4, early stopping off for 24,000 updates. Same weights do inpainting, strict forward forecasting, and forward forecasting with announced carbohydrates. The phone uses strict forward: past glucose and pump events, including carbohydrate grams, and no observations after the origin. Earlier example configurations selected this repo; it remains available in GlucoseDao models. On the corrected iLet pair its strict-forward MARD is 18.55 and its announced-carb MARD is 18.41, the best forecast of the three siblings, with inpainting MARD 7.35. Those figures are internal single-seed readings, not a live-board score, and the iLet people were seen in other periods.
- **CITRAS-FM W38.2** — `GlucoseDao/DUAL_MODE-CITRAS-FM-W38.2-120h_past-116h_post-threemodes-threesource-ilet3-s42`, revision `9e91079d4ffde483c33e392f009ac6a274fef717`. Published 2026-10-08 22:13:36 UTC, one second before W38.7; files last updated 22:22:59 UTC. Continued from W37.2, a plain CITRAS-FM, at seed 42 on 72% MetaboNet, 3% iLet and 25% AI-READI, learning rate 1e-5. Best inpainting of the three (MARD 7.21) and within noise of W38.7 when both jobs are weighted equally. It appears in GlucoseDao models as CITRAS-FM W38.2. Sugar Sugar's scoring registers this bundle next to W38.7.
- **CITRAS-FM W34.2** — `GlucoseDao/DUAL_MODE-CITRAS-FM-W34.2-120h_past-116h_post-jointmask-carbgrams-s42`, revision `3b151c5d8d0b78221dede6ba2875333c50d6815b`. Published 2026-10-08 22:13:35 UTC; files last updated 22:24:38 UTC. MetaboNet only, so its iLet score is the unseen-person reading (strict-forward MARD 18.86, inpainting 8.71). Same ten-channel ONNX contract. It appears in GlucoseDao models as CITRAS-FM W34.2.

Basal uses U/h, bolus uses U per five-minute bin, and carbs use g per bin. Delivered basal
pulses in U are multiplied by 12. Nightscout schedules respect their version/effective time
and timezone, with temp basals overriding the schedule for their recorded duration. Rates
are averaged over each bin at event/schedule boundaries. A CareLink rate reported now is
not fabricated into a historical delivery schedule. Missing channels remain NaN or have
an observation mask of zero; empty bins within a fetched treatment log mean recorded zero
bolus/carbs. Pump inputs outside the glucose interval are ignored. Different people’s
sources must never be paired.

Both new models use all available historical therapy from the selected glucose source and
additional pump sources, with matching events merged once. Their masked-history rule keeps
missing glucose as NaN, starts again after more than 288 missing five-minute steps, carries
basal forward for at most 24 steps, and leaves bolus/carbs missing until that channel first
logs an event in the stretch; subsequent empty bins are zero. A recorded basal rate or temp
does not require a separate coverage record to be used.

Future input is capability-gated: the core adapter accepts explicit meal announcements for
both models and planned extra bolus for KronLSTM only. An announcement must already be known
at the forecast origin. Source treatment logs describe delivered/history events and are never
reinterpreted as a planned extra dose. There is currently no what-if editor in the app, so
live future channels remain NaN. Unknown future glucose and basal are always withheld.

When pump history is unavailable, the live app continues with glucose and shows a small
“Glucose only” note in Model. If an export cannot return a finite, plausible forecast from
the available inputs, it uses the glucose trend and labels that fallback. This commonly
applies to NF-TFT with short history or missing historical channels. The app does not
silently fabricate zero insulin/carbs. Freshness checks still apply to glucose.

The phone computes a forecast for a paired watch through the existing phone link. Select
“Phone app model” on the watch. No model or Hub token crosses that link.

## Repeating the private comparison

```bash
# Download revision-pinned bundles and fetch glucose:
uv run scripts/benchmark_predictions.py --nightscout
# Glucose + the SAME participant’s pump history, using cached bundles:
uv run scripts/benchmark_predictions.py --entries readings.json --treatments treatments.json \
  --profiles profiles.json --offline --glucose-fill-max-minutes 15 --results data/output/prediction/pump
```

`treatments.json` accepts Nightscout treatment documents or the normalized CareLink export.
`profiles.json` accepts versioned Nightscout profile documents. The benchmark intersects
glucose and treatment coverage before selecting origins; it rejects nonoverlapping input
files for a requested pump comparison. Glucose-only comparison omits `--treatments`.
The native app’s missing-pump fallback is separate from this strict evaluation protocol.

Share offers at most 24 h per request. The phone accumulates two weeks of history as it
continues fetching; a new install initially has only that first day. CareLink recent data
also covers approximately a day. Export both at the same time (absolute paths are necessary
because Gradle’s CLI runs from core):

```bash
./gradlew -q --console=plain :core:run --args="--source share --hours 24 --export-readings $PWD/data/output/prediction/share.json"
./gradlew -q --console=plain :core:run --args="--source carelink --hours 24 --export-treatments $PWD/data/output/prediction/pump.json --export-readings $PWD/data/output/prediction/carelink.json"
uv run scripts/benchmark_predictions.py --entries data/output/prediction/share.json \
  --treatments data/output/prediction/pump.json --offline --minimum-context-hours 12 \
  --minimum-coverage .85 --stride-minutes 15 --results data/output/prediction/share-pump
```

The full-context comparison requires 120 h with 95% glucose coverage and observed 120-minute
targets. The optional causal glucose carry-forward fills small gaps only, never pre-history.
A shorter Share comparison pads unavailable earlier context as missing. All models see
common origins, future glucose never enters inputs, and the forward inpainter has no
post-origin glucose or pump observations. Its padding has real_slot=0 before observed history.
The default future covariates are withheld. `--future-covariates oracle` is an explicitly
separate upper-bound experiment using later pump records; it cannot be deployed live.
`--nf-history-zero-imputed` is a separate, declared missing-channel ablation, not the main
comparison. Non-finite models are reported; metrics use common finite outputs.

Reports record model/input hashes, participant labels when supplied, preprocessing, coverage,
origins, runtime, timing, MAE, RMSE and MARD at 30/60/90/120 minutes, plus glucose baselines.
Overlapping windows are correlated. No weights are fitted, but training-participant overlap
is unverified: these runs do not establish performance on unseen people.
All raw data, reports, models and real screenshots are private under ignored data/output.
Run feature/mask/redirect checks with `uv run scripts/test_benchmark_predictions.py` and
Kotlin checks with `./gradlew :core:test`.

## Emulator captures

```bash
uv run scripts/phone_screenshots.py dexcom --model-bundle data/output/prediction/1 \
  --also CARELINK --preserve-settings --keep \
  --snapshot-out data/output/prediction/phone-snapshot.json
uv run scripts/screenshots.py dexcom --phone-snapshot data/output/prediction/phone-snapshot.json \
  --out data/output/screenshots/prediction --keep
```

Sign CareLink into the phone first. Preserve its rotating session; do not copy the token to
another running device. The phone capture requires an actual model forecast before accepting
screenshots. The watch renders that real phone forecast through a private debug snapshot file:
this verifies rendering and account-cache handling, **not Bluetooth RFCOMM pairing**. Local
watch ONNX inference can also be captured with `--model-bundle` using its own source inputs.

## Phone model navigation and credentials

The Model tab has Linear trend, Koopman (EDMD) and Imported ONNX. Imported ONNX opens a source menu: **GlucoseDao organization** or **Import another model**. GlucoseDao lists names without requiring an address. Its token is the existing `HF_TOKEN`; a blank token accesses public repositories. Refresh persists an edited organization token. **Back to model sources** and Android Back return to the source menu.

The other-model page has an address and a separate optional access token. Debug builds initially fill both model token fields from `HF_TOKEN` or `HUGGINGFACE_TOKEN` in `.env`; each field can then be edited independently. **Find ONNX model** lists repositories/files and **Download & import** validates the selected bundle before replacing the previous model. **Import downloaded ONNX file** works without a token. There is one source-menu control per page and one download/import action per file.

Both tokens stay in application-private preferences with backup disabled and are excluded from Android view-state/autofill. Hugging Face authorization is sent only to `huggingface.co`, never to redirected artifact hosts. Neither token nor model bytes are relayed to a watch or included in health exports. Switching back to Linear retains the imported model for later use.
## Alarms and notifications

**Alarms → Current glucose warnings** on the phone and **Alarms & notifications** on the
watch enable optional warnings independently on each device. They start off. Allow Android
notification permission and configure channel sound/vibration in that page. These are
supplementary warnings; keep the CGM's official alerts enabled.

Both devices use `core/GlucoseAlerts.kt`, with these editable defaults:

- Urgent low: a current reading at or below 54 mg/dL, including when no forecast exists.
- Falling near low: current glucose at or below 90 mg/dL and a measured fall of at least
  2 mg/dL/min. The previous reading must be 2 to 7.5 minutes earlier; gaps are excluded.
  A falling low reading can also warn when the current forecast reaches 54 within 20 minutes.
- High: a current reading above 220 mg/dL, or a rising observed trend whose current forecast
  crosses 220 within 20 minutes. The 220 value is a user-requested warning threshold.
- Repeat interval: 15 minutes, requiring a new reading. An escalation to urgent low can
  notify sooner. The same reading does not notify repeatedly. Recovery clears the visible
  warning; account changes reset throttling and the on-device warning history.

Only valid readings up to 10 minutes old are evaluated. Future readings, old forecasts,
demo data (including demo relayed from a phone), and historical imports cannot trigger
warnings. Forecast warnings require a forecast beginning just after the latest reading;
the watch uses the optional forecast already selected in Settings. The phone uses its
selected model when warnings are enabled. These warnings do not operate the pump.

Low messages ask the user to check glucose and follow their hypo treatment plan, and to
review active insulin/pump delivery according to their care plan. High messages ask them
to check glucose, basal and IOB before making changes. An unconditional pump-stop instruction
is deliberately excluded. Background scheduling, data availability, Android notification
permission, channel settings and Do Not Disturb affect delivery. The phone arms an inexact
five-minute alarm and uses a network job for background refresh, and also evaluates new
Dexcom notifications and foreground/watch-triggered refreshes. Boot, update and reopening
the phone app rearm the alarm. The watch uses its existing refresh schedule. Warnings are
local to each device, avoiding duplicate OS mirroring of a phone notification to the watch.

The clinical low categories follow [ADA's 2026 standards](https://doi.org/10.2337/dc26-s006).
Treatment wording follows [NIDDK's low-glucose guidance](https://www.niddk.nih.gov/health-information/diabetes/overview/preventing-problems/low-blood-glucose-hypoglycemia).
Android controls [notification channel behavior](https://developer.android.com/develop/ui/views/notifications/channels).

## Saved forecast comparisons

New forecast checks record the displayed model identifier/name, source-profile fingerprint,
save time and originating glucose time/value. Model information belongs to the saved forecast;
changing the current model does not rename older checks. Older unassigned checks require an
explicit profile confirmation before joining observations; a model name absent from an old
record cannot be recovered retrospectively.

Both comparison views read actual observations from the shared compressed health archive,
also used by Workouts. Historical gaps remain gaps and future observations remain unavailable.
Matching uses actual samples no more than 2.5 minutes from a forecast timestamp. An isolated
actual sample is visible as a point, rather than disappearing because it cannot form a line.

Open a saved check for a shared time cursor and slider. The dark graph shows white observed
glucose, grey forecast dashes, green carb markers and the existing red bolus / blue basal
rectangles. Rate-based basal is labelled as a held estimate; recorded basal doses retain
their distinction. Nightscout and device-local logged doses are included without relabelling
them CareLink. Identical event identities do not count twice.

Tapping/dragging the graph opens written details for that time: recorded date, saved model,
forecast and observed values, held basal setting and nearby carbs/injections/pump events with
their sources. The view refreshes while open without replacing the saved forecast or cursor.
The optional automatic [predictive alarms](predictive-alarms.md) use complete user-saved rules
independently of the current-warning defaults above.
