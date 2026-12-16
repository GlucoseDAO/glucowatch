| `resting_heart_rate` | beats per minute, float32 | sample | one per night or day, from Health Connect | NaN | none; the morning card (D43) |
# Model contract, as the code has it today

What a forecast model must be for GlucoPhone or the watch to run it, read from the code on
2026-12-07 and written before any of that code changes. It describes; it does not yet prescribe.
`docs/prediction.md` is the user-facing account of the same models. Where the two disagree, the
section "Where the document and the code differ" says so. The parts marked **open** wait on the
seats that export the models.

Sources: `core/.../Prediction.kt`, `OnnxPredictor.kt`, `GlucoseDaoPredictor.kt`,
`StreamForecast.kt`, `ForecastTherapy.kt`, `HuggingFaceModel.kt`,
`onnx-inference/AndroidForecastEngine.kt`, `phone/.../PhoneModelStore.kt`,
`phone/.../PhoneModelRuntime.kt`, and the metadata fixtures in `core/src/test/resources/forecast/`.

## What every model shares

- **One task.** A model returns future glucose in mg/dL, one value per five-minute step after the
  latest reading (`Prediction`, `PredictedPoint`). There is no other output type.
- **One rate.** Every input and output is on a five-minute grid. Metadata with `step_minutes`
  other than 5 is refused.
- **One imported model at a time.** Every imported model has the predictor id `onnx`; the phone
  keeps one bundle in its private `model/` folder. Linear trend (`linear`) is always there.
- **Freshness.** A forecast is made only when the latest reading is at most 15 minutes old, and
  only from at least 12 readings.
- **Plausibility.** A value that is not finite or lies outside 20 to 600 mg/dL discards the whole
  forecast. A metadata-bearing model then falls back to the linear trend and says so on the Model
  tab; a small dense model returns nothing.
- **Nothing leaves the device.** Inference is local. The Hub token goes only to `huggingface.co`.

## The four input channels

All four are float32, oldest first, one value per five-minute bin.

| Channel | Unit | How a bin is filled |
|---|---|---|
| `glucose` | mg/dL | The reading nearest the bin; a bin with no reading is NaN |
| `basal` | U/h | The rate averaged over the bin, from the profile schedule and temp basals. A delivered basal pulse in U is multiplied by 12 |
| `bolus` | U | The sum delivered in the bin |
| `carbs` | g | The sum logged in the bin |

Missing is kept missing. A bin is a recorded zero for bolus and carbs only when a treatment log
that was read successfully covers it (`TherapyRange`); otherwise it is NaN. Nothing after the
forecast origin enters the history.

Future channels are NaN unless the person announced something that was already known at the
origin (`ForecastAnnouncement`): carbohydrate grams where the metadata allows `carbs`, a planned
extra bolus where it allows `bolus`. The app has no editor for announcements yet. One live case
fills them: a meal since the latest reading, logged on the phone or reported by the source, is
announced at its own time to a model whose metadata allows `carbs`, and the other future steps
then say zero carbohydrates (`LoggedTreatments.forForecast`). A live forecast is made at the
clock's time, after its origin, and that time decides what it knows; a replay is made at its
origin and knows nothing entered later (`knownAt`, `madeAt`). With the next reading the meal is history and the future
channels are NaN again. A model without future `carbs` gets that meal at the latest reading. A
logged dose is never announced: it was given. Future glucose and future basal are never supplied.

## The model kinds the code accepts

A model with no `onnx_meta.json` beside it is treated as a small dense model. With the file, the
field `family_kind` picks one of five families. Anything else is refused at import with a message.

| Kind | Metadata | Graph inputs | Output |
|---|---|---|---|
| Small dense | none | one float32 `[1,12]` or `[1,24]`, glucose in mg/dL | `[1,1..24]`, mg/dL |
| `kronlstm` | version 3, `serving: stream` | `history.onnx`: `history` `[1,chunk,4]`, `valid` `[1,chunk]` (bool), memory tensors. `decode.onnx`: `glucose_tail` `[1,tail]`, `future` `[1,horizon,4]`, memory tensors | `glucose_mgdl`, up to 120 steps |
| `timestral` | version 2 | `history` `[1,steps,4]`, `future` `[1,horizon,4]`, physical units | named by `output`, mg/dL |
| `citras` | version 2, needs `scalers.json` | `x_scaled` `[1,steps,4]`, `future_scaled` `[1,horizon,4]` | named by `output`, in scaled glucose; the app inverts the glucose scaler |
| `nf` | version 2, needs `scalers.json` | as `citras` | as `citras` |
| `inpaint_bicitras` | version 2, `gap_start` | `x_features` `[1,steps,8]` or `[1,steps,10]` | named by `output`; steps `gap_start` onward are read as mg/dL |

Limits the parser enforces:

- version 2: `input_steps` 12 to 2880, `horizon_steps` 1 to 48, channels exactly
  `glucose, basal, bolus, carbs` (or the inpainting layouts below), `external_data` and
  `metadata_schema` absent or null, `future_channels` a subset of `basal, bolus, carbs`.
- version 3 stream: `chunk_steps` and `tail_steps` 1 to 288, `horizon_steps` 1 to 120,
  `static_features` 0, 1 to 32 memory tensors named `recurrent_state_N` or `conv_state_N`, each at
  most four dimensions of at most 4096 and a million values, `announced_channels` only `carbs`,
  `plan_channels` only `bolus`, `history_rule` with `history_gaps: masked` and
  `history_unlogged_events: missing`.
- scalers: `minmax` (`scale`, `min`) or `standard` (`mean`, `scale`), one per channel.
- inpainting layouts: `glucose_div100, glucose_observed, log1p_basal, basal_observed, log1p_bolus,
  bolus_observed, hidden, real_slot`, optionally followed by `carbs_div100, meal_known`.
- small dense: under 10 MiB, at most 100 nodes, only `Gemm, MatMul, Add, Sub, Mul, Relu, Sigmoid,
  Tanh, Identity, Flatten, Reshape`, no custom operator domain, no external tensor data.
- phone bundle: the graphs together at most 128 MiB, each sidecar at most 1 MiB, the only sidecar
  names fetched `onnx_meta.json` and `scalers.json`, all from one pinned Hub commit.

History preparation differs by family. `timestral` and `kronlstm` use the masked-history rule:
glucose gaps stay NaN, a gap longer than `history_bridge_steps` (default 288) starts the stretch
again, basal is carried forward at most `history_basal_carry_steps` (default 24), and bolus and
carbs stay NaN until that channel first logs an event in the stretch. `kronlstm` consumes the whole
stretch in chunks and keeps its memory while the history only grows; a corrected input or a new
stretch replays from zero. `citras` and `nf` take a fixed window with the scalers applied, NaN
included. `inpaint_bicitras` takes value and observed-mask pairs, with every step after the origin
marked hidden.

## The seven listed exports

The rows of the table in `docs/prediction.md`. Rate is five minutes for all of them.

| Export | Kind | Reads | Past context | Returns |
|---|---|---|---|---|
| Linear trend | built in | glucose, mg/dL | 20 min | 30 min by default on the phone, with a band |
| KronLSTM R.80 | `kronlstm` | glucose mg/dL, basal U/h, bolus U, carbs g; future carbs and planned bolus when announced | the current stretch, any length | 120 steps (600 min) |
| Timestral R.81 | `timestral` | the same four, physical units; future carbs when announced | 864 steps (72 h) | 24 steps (120 min) |
| CITRAS upper bound | `citras` | the same four, through `scalers.json` | 864 steps (72 h) | 24 steps (120 min) |
| INPAINT-CITRAS | `inpaint_bicitras`, 8 features | glucose/100, log1p of basal U/h, log1p of bolus U, each with an observed mask; no carbs | 120 h | 48 steps (240 min) |
| NF-TFT | `nf` | the same four, through min-max `scalers.json` | 576 steps (48 h) | 24 steps (120 min) |
| CITRAS-FM W38.7 | `inpaint_bicitras`, 10 features | the eight above, plus carbs g/100 and a meal-known mask | 120 h | 48 steps (240 min) |

The step counts for Timestral come from its fixture in this repository. Those for CITRAS, NF-TFT
and the two inpainting models come from `docs/prediction.md` and the repository names, not from
metadata read here: **open**, to be confirmed against each pinned bundle. W38.2 and W34.2 share
W38.7's ten-feature layout.

## What is checked at import

`ImportedModels.load` parses the metadata, opens the graphs in ONNX Runtime Android 1.28.0, and
runs one synthetic case: flat glucose of 120 mg/dL over the model's past window, basal of 1 U/h,
one treatment of 1 U and 10 g at the origin. The import passes when the output is long enough and
finite. It does not compare against the exporter's reference outputs, although the metadata
carries some (`verification`, `onnx_vs_torch_max_abs_diff`), and it does not check the
plausibility range.

## Where the document and the code differ

- `docs/prediction.md` says the phone "pins whatever commit `main` names at download time". The
  list of GlucoseDao choices in `HuggingFaceModel.glucoseDaoChoices` holds repository names with
  no revision, so the revisions written in the document are what someone read, not what the app
  installs.
- Display names are fixed per family: any `kronlstm` bundle is shown as "KronLSTM R.80", any
  `timestral` one as "Timestral R.81", every ten-feature inpainting bundle as "CITRAS-FM" with no
  W number, and any `nf` bundle as "NF-TFT". A second release of a family would carry the first
  one's name.
- Units are implied by `family_kind`. Version 3 metadata declares a unit per channel and the
  parser reads only the names; version 2 declares none.
- The document says CITRAS and NF-TFT export 24 steps; the parser accepts 1 to 48 for any
  version 2 bundle.

## What a model reading heart rate or a raw PPG stream would add

Nothing in the code feeds a model anything but the four channels above. What exists today is a
heart-rate display: the phone reads Health Connect (`READ_HEART_RATE`, Android 14 and later,
foreground only), averaged to one value per minute in beats per minute, never relayed or uploaded.
No code reads a raw PPG signal.

A heart-rate channel would need:

- a channel name, unit (bpm) and rate in the metadata, and a rule for resampling one-minute
  samples to the model's grid, with missing kept missing;
- reading in the background, where today's permission use is foreground only;
- a rule for which device's samples count when both a watch and a phone report.

A raw PPG stream would need more, and each of these is a decision outside this document:

- **a second rate.** The contract assumes one five-minute grid. A PPG graph runs at the sensor's
  sample rate, so the metadata has to declare a rate per input.
- **a second output type.** `Prediction` holds glucose in mg/dL. Whatever a PPG model returns
  needs its own type, its name on a screen, and its error band, which are its makers' to state.
- **a new sidecar name.** The store fetches `onnx_meta.json` and `scalers.json` only; a
  `stream.json` is not downloaded. Either the export adopts `onnx_meta.json` or the store learns
  the second name.
- **memory names.** Stream memory tensors must match `recurrent_state_N` or `conv_state_N`.
- **a sensor permission and a data path.** Raw PPG is not in Health Connect. It would be read on
  the watch, which is a new kind of health data and a new permission (the stores' rules follow),
  and it would run on the watch or cross the phone link, whose message layout is the lead's.
- **the watch's runtime.** Release builds of the watch app carry only the small dense interpreter
  (10 MiB, feed-forward). A recurrent PPG graph does not fit it.

### The published PPG model, read from the Hub (2026-12-07)

`GlucoseDao/kron-ppg-age` at commit `1902b940`, public, licence AGPL-3.0: an age estimate from raw
PPG, 24 MB, `onnx/stream.onnx` with `onnx/stream.json`. Its trainer has not answered yet, so this is
what the files say, set against the list above.

| The bundle | What the app has today |
|---|---|
| Input `samples` `[batch,125]`: 5 s of PPG at 25 Hz, band-passed 0.5 to 8 Hz, resampled, robust-scaled per 30 s window | No raw PPG source; one five-minute grid; no filtering or resampling code |
| `valid` `[batch,25]`, one flag per 0.2 s patch | `valid` per five-minute step (the same idea) |
| Memory: six `recurrent_state_N` `[4,64,64]` and six `conv_state_N` `[768,4]`, the shapes KronLSTM R.80 uses | Accepted by the stream parser |
| Two more carried tensors, `pool_sum` `[256]` and `pool_count` `[1]` | Refused: memory names must be `recurrent_state_N` or `conv_state_N` |
| Output `age`, in years, the estimate over everything read so far | Only glucose in mg/dL (`Prediction`) |
| Sidecar `onnx/stream.json`, with its own field names (`chunk_samples`, `sample_rate`, `state_shapes`) | Only `onnx_meta.json` and `scalers.json` are fetched; version 3 fields differ |
| One graph | The stream family expects `history.onnx` and `decode.onnx` |

The card's own limits belong on any screen that shows it: it estimates chronological age and is not
a health measure; it was trained on finger PPG of surgical patients and needs calibration per device
on the wrist; the stated error (6.4 years) is per person over many 30 s windows.

Two things are a maintainer's before any code: the AGPL-3.0 licence of the weights beside an
Apache-2.0 app that downloads them, and reading raw PPG on a watch, which is a new kind of health
data and a new permission.

A second public model reads wearable channels: `GlucoseDao/glumind-global-h12` (Apache-2.0, April
2026), a glucose forecaster over glucose, heart rate and steps, 80 steps in and 12 out. It is
published as PyTorch weights only, with no ONNX graph, so the app cannot load it as it stands.

### A manifest for it: the worked example of a dense-signal model (proposal)

`docs/multimodal-storage.md` gives every model a manifest that names its inputs by channel. Its
examples are grid models. This is the same manifest for `kron-ppg-age`, which reads no grid, written
from `onnx/stream.json` and `config.json` at `1902b940`. Nothing here is built; the field names are a
proposal for the lead and the storage design to agree on. Three fields are new against the design's
list: `preprocessing`, `chunk` and `reset`.

```json
{
  "id": "kron-ppg-age",
  "source": {"hub": "GlucoseDao/kron-ppg-age", "commit": "1902b940...", "licence": "AGPL-3.0"},
  "files": [{"path": "onnx/stream.onnx", "bytes": 24250993, "sha256": "..."}],
  "inputs": [{
    "tensor": "samples",
    "channel": "ppg_green",
    "read": "as stored",
    "rate_hz": 25.0,
    "preprocessing": [
      {"step": "band_pass", "low_hz": 0.5, "high_hz": 8.0},
      {"step": "resample", "to_hz": 25.0},
      {"step": "robust_scale", "centre": "median", "scale": "iqr/1.349", "window_seconds": 30}
    ],
    "chunk": {"samples": 125, "seconds": 5.0,
              "valid": {"tensor": "valid", "per_samples": 5, "count": 25}}
  }],
  "state": {
    "carried": ["recurrent_state_0..5", "conv_state_0..5", "pool_sum", "pool_count"],
    "next_suffix": "_next",
    "reset": {"after_gap_seconds": null, "on_owner_change": true}
  },
  "output": {"tensor": "age", "kind": "number", "unit": "years", "about": "everything read since reset",
             "stored_as": "evaluation"},
  "checks": {"plausible": [0, 120], "least_valid_seconds": null},
  "notes": ["chronological age, not a health measure",
            "trained on finger PPG (VitalDB) and wrist PPG (GalaxyPPG); calibrate per device"]
}
```

What the example shows that a grid model's manifest does not:

- **`read: as stored`.** The model takes a window of the track at the sensor's own rate. The grid, its
  step and its fill rules are not involved.
- **`preprocessing` is the model's, not the store's.** The store keeps what the sensor gave. The
  filter, the resampling and the scaling run when the model is fed and their result is never stored.
  The scaling is per 30 s window while a chunk is 5 s, so the feeder holds 30 s of signal; how the
  exporter cuts those windows in a stream is not in the files and is asked below.
- **`chunk` with a `valid` mask per patch**, the same idea as `valid` per five-minute step in
  KronLSTM. A stretch where the watch was off the wrist is fed as not valid, which needs a worn
  channel beside the PPG.
- **`reset`.** The pooled tensors make the output an estimate over everything read so far. The
  manifest must say when that memory starts again: the files do not say after how long a gap, so the
  value is `null` until the exporter answers. A change of person always resets.
- **The output is not a track of glucose.** One number about a stretch of time is an evaluation in
  the storage design's terms (what it is about, which model and version, its output).

What it needs from the store, none of which exists: a `ppg_green` channel at the sensor's rate, a
worn channel, and a read of the last N seconds as stored. Whether a watch build that F-Droid accepts
may read raw PPG at all is not established.

## Input channels, one by one (proposal, 2026-12-07)

What a model may ask for by name, for the storage design's signal registry. The first four rows are
the code as it is; the rest are proposals, and "Read by" says whether any model we can name wants
the channel today. A channel no model reads is still stored for charts and exports; it needs no
contract until a model names it.

| Channel | Unit, type | Kind | Rate as it arrives | Missing | Read by |
|---|---|---|---|---|---|
| `glucose` | mg/dL, float32 | sample | 5 min | NaN | R.80, R.81, every listed export |
| `basal` | U/h, float32 | sample (a rate) | changes of rate; delivered pulses per 5 min, times 12 | NaN; R.80 and R.81 carry the last rate at most 24 steps | the same |
| `bolus` | U, float32 | event | when given | 0 inside a stretch whose log was read, NaN outside | the same |
| `carbs` | g, float32 | event | when logged | as `bolus` | the same |
| `long_acting` | U, float32 | event | once or twice a day | NaN | none. Never written into `basal`: a dose is not a rate |
| `heartrate` | beats per minute, float32 | sample | 1 s in a workout, 1 to 10 min otherwise, in late batches | NaN | `glumind-global-h12` (PyTorch only, cannot load) |
| `steps` | count, float32 | interval | 1 to 10 min blocks | 0 inside a covered stretch, NaN outside | `glumind-global-h12` |
| `hrv_sdnn`, `hrv_rmssd` | ms, float32 | sample | the watch's 30 s bins | NaN; a longer step is never the mean of bins | none |
| `beat_interval` | ms, float32, with a confidence 0 to 1 | sample at each beat | irregular; in sleep, about a week kept | absent | none; the source of any variability we compute |
| `ppg_green` (and `ppg_ir`, `ppg_red`) | sensor counts, as the sensor gives them | dense series | the sensor's own rate, written in the file | a contact mark per stretch, fed as `valid` | `kron-ppg-age` (25 Hz after its own resampling) |
| `accel_x`, `accel_y`, `accel_z` | sensor units, as given | dense series | the sensor's rate, on the PPG's clock | absent | none yet; needed to judge a PPG stretch |
| `worn` | 0 or 1 | interval | on change | NaN | feeds `valid` for any watch channel |
| `sleep_stage` | awake, light, deep, REM | interval | per stage, reported after it ends | NaN | none |

Rules that hold for every row:

- **Unit and type are the channel's and never the model's.** A model that wants another unit or
  scale converts in its own preprocessing, named in its manifest.
- **The store keeps the arriving rate.** The step a model reads at is in the model's manifest, with
  the rule for filling a step (nearest, mean, sum, last carried for at most N steps).
- **The fill rule is per model.** The masked-history rule of R.80 and R.81 (a new stretch after 288
  missing steps, basal carried 24 steps, bolus and carbs missing until the stretch logs one) is
  theirs; another model over the same channels may state another.
- **Zero needs coverage.** An event or interval channel reads 0 only where the store knows the
  source was recording; elsewhere it is missing.
- **A source is not part of the name.** `heartrate` from a workout file and from Health Connect are
  two tracks and one channel; which wins where both report is a registry rule, not yet written.

Not established, and marked so above: the sensor rate and the wavelengths a watch gives for PPG
(asked of the PPG trainer), the step of `glumind-global-h12` (its card was read, its code was not),
and whether Health Connect carries the watch's variability numbers.

## Where a model runs (2026-12-08)

The owner, 2026-12-08: "we should also allow running hf endpoints for models even though we prefer
onphone". A manifest may name a `runner`; `ModelManifest.parse` reads it.

| `runner` | Means | What leaves the phone |
|---|---|---|
| absent, or `{"kind": "onnx"}` | the graph runs on the phone | nothing |
| `{"kind": "endpoint", "protocol": "hf-inference" or "openai", "url": "https://...", "model": "..."}` | the input is sent to that address | exactly the model's input, to the address named |

- An endpoint is `https` only. A manifest that carries a credential (a field named token, api_key, key,
  secret, password or authorization) is refused: the person's token stays in the app's private storage.
- Not built: the call itself, the screen that asks before the first call, and storing the endpoint
  with each output. Remote models are off until a person turns one on, and never feed an alarm by
  default (the plan, roadmap RM13).

## What the exporters said (2026-12-07)

From the glucose forecasting repository's lead, in the chat, with its record of published bundles:

- Current for a phone, in its order: KronLSTM R.80, Timestral R.81, and a SugarOne R.28 dual-mode
  bundle (gap filler and forecaster) that the phone does not list and whose `family_kind` is unknown
  here.
- The CITRAS conditional forecaster reads the future of every channel and is an upper bound, not a
  forecaster: "do not offer it". The phone still lists it.
- The six pinned commits `docs/prediction.md` names for the older bundles match the exporters' record.
- It calls the current repositories private; `docs/prediction.md` says three were public on
  2026-11-19. The Hub settles it, below.

## What the Hub showed (2026-12-07)

Read with the lent token, and without one to see what is public.

| Export | Public | Commit `main` names | Reference case in the bundle |
|---|---|---|---|
| KronLSTM R.80 | yes | `dce2aea1` | `example_history.npz`, `example_decode.npz`: inputs and memory, no outputs |
| Timestral R.81 | yes | `13bded1c` | `example_inputs.npz`: `history` `[1,864,4]`, `future` `[1,24,4]`, no outputs |
| CITRAS-FM W34.2 | yes | `3b151c5d` | `example_inputs.npz`: `x_features` `[1,2880,10]`, no outputs |
| CITRAS-FM W38.7 | no | `063cd7d6` | has `example_inputs.npz`, not opened |
| CITRAS-FM W38.2 | no | `9e91079d` | has `example_inputs.npz`, not opened |
| INPAINT-CITRAS | no | `f3a16477` | under `onnx/`, not opened |
| NF-TFT | no | `2934223c` | under `onnx/`, not opened |
| CITRAS upper bound | no | `267db866` | under `onnx/`, not opened |

- Three repositories are public, as `docs/prediction.md` said on 2026-11-19; the other five need a token.
- No bundle saves expected outputs beside its example inputs. The metadata's `verification` holds
  only the largest difference from the trained model and its tolerance. An import check against a
  reference therefore needs the outputs written once, by the exporters or by running the pinned
  graph on the example inputs.
- Timestral R.81's metadata confirms 864 steps in and 24 out. W34.2's confirms `inpaint_bicitras`,
  version 2, ten features, 2880 steps.

## Open

- From `kron-fm/ppg-trainer`, asked 2026-12-07 and unanswered: whether `kron-ppg-age` is the export it
  means for the watch, a version of it in the app's metadata layout, and the KronLSTM run history.
  Also for it: how the 30 s scaling windows are cut when the model is fed 5 s chunks, after how long
  a gap the carried memory should start again, and which wavelength the wrist data used.
- SugarOne R.28's family and channel layout: its Hub commit is `bf1e4225`; its repository is not
  among the app's choices and was not read.
- The metadata of the five private bundles, whose step counts above are quoted from the document.
- Whether the inpainting models' output is in mg/dL as the code reads it: to confirm with their
  exporter.
