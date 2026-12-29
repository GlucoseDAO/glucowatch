# Food estimates from a photo, and "Any model"

Two features of the phone app for using a model you choose. An online service gets only what you hand it
when you tap. An installed ONNX model runs with the photo on the phone.

## Food estimates from a photo

When you log a meal with a photo, taken then or chosen from the phone's images, **Estimate carbs** asks a
model what is on the plate. The answer fills the carbohydrates, with the range of the model's readings beside
them and the model's name for the meal beside the photo. You correct the number and tap **Save meal**;
**Estimate again** asks once more. The carbohydrates can also be typed without any estimate.

**Note** holds your own words about the meal ("only half", "sweet sauce"). The line under it says who reads
it: an online model gets the note with the photo, and a model on the phone reads the photo only, so the note
then goes to no model; it is printed in a combined report. With an online model, **+ photo** adds up to two more pictures of the same meal. If
you change the note, a photo or the weight after an estimate, the dialog says the estimate is from before the
change and keeps your numbers.

Weight, fat, protein, the values per 100 g of a label and the model that estimates stand behind one link,
**Add weight, fat, protein or another model**. A weight you typed stays, and stays on the phone: no model is told it, and the
model's amounts are scaled to it. If you change something while an estimate is on its way, the answer that comes
back is not used, and the dialog says so. A saved meal
can be corrected later by tapping it on the glucose chart or in the meal list, then tapping **Correct**.

**Which model estimates.** Behind the same link, **Estimates from** lists the food models on this phone and,
once its key is in, the online service; the ticked one estimates, and the phone remembers your choice. Under them
stand [GlucoseDao's food models](https://huggingface.co/GlucoseDao) on Hugging Face (the ones tagged
`food-from-photo`) that are not on the phone yet, each with its size and licence. Tap one to download it: its line
shows how far the download is, and a second tap stops it. Once the phone has checked the model it is ticked and
estimates this meal at once, with no other screen to visit. A model larger than the app can run (200 MB) is listed
as too large and cannot be tapped. With no key for an online service, a downloaded model is what estimates. The
same list stands in Connect, **Food photos**. Opening the list (the link in the meal dialog, or Food photos) asks
huggingface.co which models there are: the app does not ask before that, and it asks as anyone would, with no
token and nothing about you or your meals. A repository that turns out not to be a food model (another task, no
photo as its input, or no carbohydrates in its answer) is not installed.

**Several models on one meal.** With two or more food models (models on the phone, or several online model
names in Connect, **Food photos**, separated by commas), the dialog shows one more line under Save meal,
**Compare … models**. It opens a screen of its own. First it says, for each model, what that model gets and
where it goes: a model on the phone reads the first photo and sends nothing, an online one gets the photos and
your note. Nothing is sent until you tap **Ask … models**. Each answer then stands with a tick; untick the ones
you do not trust. **Use average** puts the average of the ticked answers into the meal, where you can still
correct it; until then the number in the meal stays as it was. Every answer is kept with the meal, ticked or
not, and the meal says which models made its number when you open it again. If you typed a weight, it stays on the phone and
each answer is scaled to it and marked *scaled*. With one food model
the dialog has no such line.

| Logging a meal | Adding a model from GlucoseDao's list |
|---|---|
| <img src="images/gifs/meal.gif" width="260" alt="Animation of logging a meal with an estimate made on the phone"> | <img src="images/gifs/model.gif" width="260" alt="Animation of adding the food model from GlucoseDao's list and running it"> |

The animation and the picture below show the dialog as it was before this layout. With an online service
the dialog also gives the range of its two readings and what it was unsure of:

<img src="images/anymodel/meal-estimate.png" width="230" alt="The meal dialog filled by an online model, with the range of its two readings">

When a `food-estimate` ONNX model is installed in Any model, **Estimate carbs** uses the first installed match
in the model list. It reads the photo once, fills the numbers it can, and keeps the photo on the phone.
Otherwise **Estimate carbs** uses the configured service. With both, the link's last rows let you choose.

- The online service's name for the meal stands beside the photo; the note stays yours.
- The photo is read twice. When the two readings differ, the range stands beside the carbohydrates
  ("⚠ 60–73"), and the field holds the middle. For one breakfast photo, repeated readings gave 48 to 102 g,
  so treat the number as a starting point.
- One short line says what the model was unsure of ("whether the coffee has sugar").
- A meal whose numbers came from a photo keeps a "⚠ Photo estimate" mark.

**Setting it up:** Connect tab, **Food photos**. For a model on the phone, tap one of GlucoseDao's in the list at
the top; no key is needed and the photo stays on the phone. For an online service (its lamp turns green once the key is tested), paste a key: it is saved and tested on its own a moment later. The
default service is [OpenRouter](https://openrouter.ai) with the model `qwen/qwen4-35b-a3b`; any service that
speaks the common chat format works (the chat-completions format that open-source servers such as Ollama,
llama.cpp and vLLM also use; it does not mean ChatGPT), with any model that takes pictures. One estimate cost about
0.03 cents and took 5 to 8 seconds when tried in December 2026.

**What leaves the phone:** that one photo, shrunk to at most 1024 pixels, to the service you set, when you tap
Estimate. The first time for a service the app asks. Nothing else is sent: no glucose, no name, no other
photo. With no key, nothing can be sent.

**On the chart:** a meal is a small picture in a row at the chart's foot (a plate icon when it has no photo),
with its carbohydrates beside it and, when a model named the meal, its short name and time above them
(*Cake 13:05*; where two meals stand close, the time or the name gives way). Tap the picture or the words for the
meal's page.

**Afterwards, on the meal's page:** under the photo, what the meal was and its carbohydrates, then what your
glucose did after it, read off your own readings: how much it rose from the reading at the meal, how long after
the meal the peak came, and when it was back within 9 mg/dL (0.5 mmol/L) of where it started. The peak is looked
for over three hours, or until your next meal if that comes first, and the page says so; within the first half
hour it says nothing yet, while the three hours run it says "so far", and where the readings stop it says where.
A rise under 10 mg/dL is called no rise. Under it stand the rises of your last three meals of the same name
(*Your last 3 meals named Cake: +55, +61, +49 mg/dL*). These lines describe; they do not say why: insulin,
exercise and whatever else you ate are in the same numbers. **How did it go?** takes a comment for yourself
("less than usual, half portion helped"). It is kept with the meal on this phone and is separate from the Note:
no model is ever sent it. The meal's other numbers, your note, and Correct and Remove are on the same page.

## Any model

A tab for trying a model on anything, health or not: a recipe from a photo, a food label read out, a plain
chat.

| The list | Adding a model | A model's page |
|---|---|---|
| <img src="images/anymodel/list.png" width="240" alt="The Any model tab with four ready examples and Add a model"> | <img src="images/anymodel/add.png" width="240" alt="The Add a model form, started from the recipe example"> | <img src="images/anymodel/model.png" width="240" alt="The page of the Recipe from a photo model: take or pick a photo, a text box, Make a recipe"> |

- **Ready examples** are added with one tap: Ask about a photo, Recipe from a photo, Read a food label, Chat.
- **Add a model** starts from an example you change. You say what you give it (photo, text), where it runs,
  and what it should do. **Test the key and model** checks the key, the model's name, and, when Photo is
  ticked, that the model takes a picture. Another service or model ID is under Advanced.
- **A model's page** is built from that description: take or pick a photo, write, send, and go on as a chat.
  Conversations are not kept after you leave the page.
- A key is kept per service, in the app's private storage, and is never part of a model's description.

### An ONNX model on the phone

**Add a model → On this phone → Choose one of GlucoseDao's models** lists the organisation's Hugging Face
repositories that this app can run: `anymodel.json` and an ONNX graph at the top of at most 200 MiB, with a
manifest the app accepts. The list is read from the Hub only when you tap. You can still type any repository.

Choose **On this phone** and enter a Hugging Face repository as `owner/name` or `owner/name@revision`.
Save, tap **Download**, then take or pick a photo and tap **Run model**. Private repos use the optional
Hub token from **Model → Imported ONNX → Import another model**. The download pins both files to the same Hub
commit. After that, the model runs offline. Under each result a grey line says how long it took: the photo
or recording made ready, the model opened from its file, and the run itself. A model is opened for every run
and closed after it.

Put `anymodel.json` and a self-contained `.onnx` graph at the top of the repository. For example:

```json
{
  "file": "model.onnx",
  "task": "food-estimate",
  "licence": "Apache-2.0",
  "max_bytes": 100000000,
  "input": {
    "kind": "image",
    "tensor": "pixels",
    "resize_short": 256,
    "crop": 224,
    "interpolation": "bilinear",
    "range": "0..1"
  },
  "output": {
    "kind": "values",
    "tensor": "nutrition",
    "values": [
      {"name": "carbs_g", "unit": "g", "low": 0, "high": 1000},
      {"name": "fat_g", "unit": "g", "low": 0, "high": 1000},
      {"name": "protein_g", "unit": "g", "low": 0, "high": 1000},
      {"name": "mass_g", "unit": "g", "low": 0, "high": 5000},
      {"name": "kcal", "unit": "kcal", "low": 0, "high": 10000}
    ]
  }
}
```

The app applies EXIF orientation and samples large photos during decoding. It resizes the short side to
`resize_short` with bilinear interpolation, then takes a square centre crop of at most 2048 pixels per
side. The input is RGB float32 in `[1, 3, crop, crop]` (NCHW), with a
range of `0..1` or `0..255`. Put any mean and standard deviation normalisation inside the graph.
The output is a float32 vector `[N]` or `[1, N]`, in the listed order. The app drops non-finite
numbers and numbers outside their inclusive bounds. Use an empty unit for a unitless number.
`max_bytes` is optional and can lower the 200 MiB limit. `task` is a label, with `food-estimate` used
by the meal dialog for the names in the example.

#### A model fed the phone's sensors

A model can take a recording of the phone's own motion sensors instead of a photo, and answer with events in
it, such as steps. The model page then shows **Start recording**: the person starts it, puts the phone where the
model expects it (a trouser pocket for a gait model), moves, and taps **Stop and run**. The screen stays on while
recording, and the recording stops by itself at `max_seconds`. The page shows the count, the mean time between
events and its spread, beside the earlier recordings. Each result is kept with the model's other results.

```json
"input": {
  "kind": "sensors",
  "tensor": "sensors",
  "channels": ["accelerometer.x", "accelerometer.y", "accelerometer.z", "gyroscope.x", "gyroscope.y", "gyroscope.z"],
  "rate_hz": 100,
  "min_seconds": 10,
  "max_seconds": 120
},
"output": {
  "kind": "events",
  "tensor": "strike",
  "threshold": 0.3,
  "min_gap_samples": 25,
  "event": "step"
}
```

Channels are `accelerometer` (gravity included), `gyroscope`, `linear_acceleration`, `gravity` and
`magnetic_field`, each with `.x`, `.y` or `.z`, in Android's units. The app records each sensor with its own
timestamps, then puts all channels on one clock at `rate_hz`: from the latest first reading of any sensor to
the earliest last one, each axis interpolated linearly between its own readings. The input is float32
`[1, C, T]` in the listed channel order, with T from `min_seconds` to `max_seconds` worth of samples. The output
is a float32 score per sample, `[1, T]` or `[T]`. An event is a local maximum above `threshold`; of two closer
than `min_gap_samples`, the higher is kept (the rule of scipy's `find_peaks` with `height` and `distance`).
A photo model must answer with `values` and a sensor model with `events`.

A sensor or camera model may score its own recording: `"quality": {"tensor": "quality", "min": 0.7}` names a
second output of one number. A recording that scores below `min` is not counted: no line under Earlier, and in the
tracks only its quality score, with no count, rate or event times. With an optional `"show_from": 0.4` (a finite
number no greater than `min`), a recording between the two is still shown, as *Uncertain: about N bpm* with its
quality and how to record again, and nothing of it is kept, not even the score. A score that would round to `min`
is written with more decimals (*0.699 … below the 0.700*). With no interval to estimate from (a lone beat), with a
missing score, below `show_from`, or with no `show_from`, the screen only says the recording was not clear enough.
The words and what is kept are decided in one place, `SensorReading` in `core`.

`uv run scripts/any_sensor_check.py OWNER/NAME EVENTS.csv REFERENCE.json` checks a sensor model on the emulator
against its author's reference walk: raw events (`timestamp_ns,sensor,x,y,z`) through the app's resampling, the
graph and the peak picking, compared with the author's step count and mean interval. The emulator's sensors are
not moved, so the recording itself stays a hardware check. `GlucoseDao/gait-steps-phone-pocket` passed it on
2026-12-11: 51 steps, mean step time 0.58 s, as its authors measured.

Bicubic interpolation, local text, sound, glucose readings and heart rate inputs, and local text,
picture and sound outputs are still pending. Glucose forecast ONNX models use the separate
[prediction contract](prediction.md).

## Status

The online service flow ran on the emulator with real answers (2026-12-10).
The code is in `core/.../food/`, `core/.../anymodel/`, and the phone's `AnyModelActivity.kt` and
`MainActivity.kt` (`mealDialog`). `uv run scripts/food_screenshots.py PHOTO.jpg` retakes the screens; it
needs `OPENROUTER_API_KEY` in `.env` and an emulator that reaches the internet.
