# Roadmap

Open work only. Each item has its state and its owner; a finished item leaves in the commit that lands
it. Kept by the lead seat (`docs/seats/LEAD.md`). The states are the seats kit's: `unattended` (decided,
built when a seat is free), `urgent`, `building`, `waits until <date>`, `after <item>`, `blocked: desk #N`.

ML and data-processing code moved to [glucosuite-ml](https://github.com/GlucoseDAO/glucosuite-ml) on 2026-12-08 (`docs/DECISIONS.md`, D15): where an
item below names `scripts/food_*.py`, `scripts/workshop_*.py`, the benchmark builders or
`docs/model-survey.json`, read that repository.

Written on 2026-12-07 from the open issues and the documents, and shown to the owner that day. A
maintainer may reorder, change or strike any item.

## RM2 — Check the releases 0.1.19 to 0.1.20.02 as the seat checks every change

**State:** unattended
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

**State:** unattended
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

## RM14 — Carbs of a dish computed from its ingredients

**State:** unattended
**Owner:** builder (the build), with lead (the plan, the check on the emulator) and correspondence (the food table's terms)

The owner, 2026-12-08, in `carbs and food`: "I also wonder if there are recipes that give fibal results and
by Ingredients we actually can comptute?". A person enters a dish once, as ingredients and weights; the
app computes carbs, fat, protein and fibre per portion from a food table shipped with it (USDA FoodData
Central, public domain, CC0, as the correspondence seat read on its page on 2026-12-08) and remembers
the dish. Offline, no model. Later, and only with RM13: a pasted recipe or a photo is turned into
ingredients and grams by an endpoint the person chose, and the same table does the arithmetic.
Proposed by the lead and told to the owner the same day; he may strike it. Not before the workshop.
Measured by the builder on 2026-12-08 (`scripts/food_ingredients_table.py`, no training, the 60 dishes):
Qwen3-VL 4B asked for ingredients and grams, with a table doing the arithmetic, has a carb error of 6.8 g
against 30.7 g for its direct answer, level with Claude's 6.6 g. So this is the main way to carbs on a
phone, not an extra. The table in that test was Nutrition5k's own 555 foods, the one the true values came
from; against USDA's SR Legacy table (about 7,700 foods), matched by plain rules an app could ship, the error
is 8.2 g (`6892960`). The matching rules were adjusted once on these same dishes, so a set from elsewhere
is the fair test; an alias list for the commonest names is the likely next gain.
Off the cafeteria (NutritionVerse-Real, 60 home-style dishes of about 414 g shot at an angle, `cc7c01d`) the
same pipeline has 27.1 g against 30.6 g for guessing the mean: the table still fixes the carb share (error
13 to 8 points), but on big plates the model's mass is off by 170 g. So the grams a person enters stay the
accurate path, and a photo gives a starting value to correct.

## RM15 — Our own small model for carbs from a photo

**State:** unattended
**Owner:** builder, with lead (the plan, landing)

The owner, 2026-12-08: "How much do we need to train our ownfood estimator?". Measured that day: the
small open vision-language models are worse than guessing the mean (30.7 g carb error against 12.8 g),
the endpoints are at 4.0 g and 6.6 g. Plan told to the owner: first the builder's depth test on the 60 dishes, then a small image model that outputs grams
directly, trained on Nutrition5k's overhead photos on a 2080 Ti, scored on the
same 60 dishes; done when its number stands beside the others in `docs/model-survey.json`. Known limit:
Nutrition5k is one cafeteria's plates from above; so the endpoints and our model are also scored on
weighed sets from elsewhere (NutritionVerse-Real, the Danish and the Chinese meal sets in the survey;
terms not read, which D14 allows for an experiment). Weights would be an optional download, never bundled.
The builder's depth test (2026-12-08, `scripts/food_portion_depth.py`) changed the picture: the small
model's error is in what the food holds, not in the portion (Qwen3-VL 4B says 26 % carbs where the dishes
hold 12 %, and still misses by 28.5 g when given the true mass), and mass from depth as tried (86 g error
from the depth camera, 102 g from Depth Anything V2) is worse than the endpoints' own guess (39 g, 56 g).
On heavier home-style plates (NutritionVerse-Real, same day) the mass error does dominate, 170 g, so a
fine-tune targets the mass; Nutrition5k and NutritionVerse-Real are both training material, one kept as
the test. So: no depth input for now; every model is scored on carb share and on mass separately; and the
ingredients-plus-table route of RM14 is tested first on the 60 dishes with no training.
Order told to the owner on his question about tuning and distillation: score Food-R1 (a 2026 food
vision-language model, not yet run) as it is; fine-tune Qwen3-VL 2B and the small direct model on
Nutrition5k; distil from an endpoint's answers on unlabelled photos (MM-Food-100K, FooDI-ML) only if both
stall above the endpoints. Labelling at that scale needs a way to pay for it that is not the seats' quota:
the owner's call when it comes.
First fine-tune, 2026-12-08 (builder; [food_finetune.py](https://github.com/GlucoseDAO/glucosuite-ml/blob/main/scripts/food_finetune.py),
LoRA on Qwen3-VL 2B, 2 epochs over 2,755 Nutrition5k dishes, 40 min on a 2080 Ti): on the 60 Nutrition5k
test dishes 3.7 g carbs (mass error 122 g to 24 g; 58 of 60 answered), ahead of Codex's 4.0 g; with the
USDA table 8.0 g. On NutritionVerse-Real it does not carry over: 21 of 60 answers loop on cafeteria names
to the token cap, and on the 39 it finishes it ties the untuned 4B (25.3 g against 25.4 g; mean-guess
31.9 g). So the gain is one cafeteria's menu learned. Next: a repetition penalty so all 60 are scored;
then training plates from other kitchens mixed in (NutritionVerse-Real outside its 60 test dishes, other
weighed sets), the 60 kept as the test; Food-R1 as it is still to run.
The owner, the same day: "Why can't we use seats quota?". So distillation labelling may use it: a first
batch of 500 photos from other kitchens labelled by Claude and Codex, the weekly window read before and
after to get the cost of a photo; labelling stops at 85 % of the weekly window (the lead's limit).
On hold the same hour: the correspondence seat read Anthropic's terms, and the consumer plans forbid
training any model on the outputs (the commercial ones only a competing model); which plan the seats'
account is on is not known, OpenAI's terms are not read. This is the account's terms, not a dataset
licence, so D14 does not cover it. Asked of the owner in `human decisions`; until he answers, weighed
sets only.
Later the same day (builder): a repetition penalty of 1.1 ends the loops (60 of 60 answered at home, still
3.7 g; 54 of 60 on NutritionVerse-Real) but the number on other kitchens stays at 25 g. The endpoints on
those 60 plates: Codex 17.9 g, Opus 18.1 g, Sonnet 19.2 g, Haiku 22.1 g (at home 4.0, 6.6, 7.0, 8.7 g);
mean-guess 30.6 g. So a distilled model could at best reach about 18 g there. Outside Nutrition5k only
165 weighed dishes are in hand (NutritionVerse-Real); DFood-TJ (3,280 photos, every item weighed) needs
a browser download, asked of the owner. A second fine-tune on Nutrition5k plus the 165 dishes is running.
The owner, the same day: "what about availible open-source models?". Only the 2B and 4B are measured; next
after the mixed run: Food-R1 and the largest open vision-language models that fit a 2080 Ti (and one
over a node's four cards), on both tests, direct and with the table; a good one is also a teacher with
no terms question.
The owner, the same day: "why cannot you search hugginface for food fine-tuned models and benchmarks?".
Searched then (lead, by keyword): ready models for the task are calorie-lens (95 M parameters, photo to
grams of 253 ingredients to nutrients, MIT), boba-0.8b-food (Qwen3.5-0.8B on Nutrition5k) and Food-R1;
weighed data from other kitchens is on the Hub: Food Portion Benchmark (14,083 photos, Central Asian,
every item weighed) and calorie-lens-data (Flavoria). Order now: score the three models as they are on
both tests; fetch the two sets, hold out a third test from Food Portion Benchmark, retrain on the wider
mix; then the larger open models. A Hub search comes before any new training.
Scored that evening (builder): the 2B tuned on Nutrition5k plus 165 NutritionVerse-Real dishes holds 3.8 g
at home and reaches 15.3 g on the NutritionVerse test with that set's foods in the table (Opus 18.1 g,
Codex 17.9 g), but all 41 foods of that test are in its training dishes: a second menu learned, not
portions in general. calorie-lens as it is: 3.6 g at home, 32.4 g on NutritionVerse (worse than the
mean's 30.6 g). So no score counts as generalising unless the test's foods are absent from training; the
third test is Food Portion Benchmark's 306 multi-item test plates (weights only: mass and item names are
its measured truth, carbs there come through a table and are reported as derived). Flavoria gives plate
weight but no carbs. Next: Food-R1 and boba as they are, then that third test.
The third test, scored that evening (builder; 60 Food Portion Benchmark plates, grams only, since just 2
of 60 plates get carbs from USDA): plate mass error 131 g for the untuned Qwen3-VL 4B, 198 g and 220 g for
our two fine-tunes, 320 g for calorie-lens, 191 g for always guessing the mean plate. So on unseen foods
both fine-tunes and calorie-lens are worse than the mean, and the untuned 4B is the best open model.
boba-0.8b: 3.3 g at home (its training split may hold our test dishes), 27.4 g on NutritionVerse. Still
to run: Opus, Sonnet, Haiku and Codex on the third test (waits on the account's weekly window, 98 %),
Food-R1 (waits on a card). Fine-tuning on a menu is stopped until there is training data wide enough
that a test of unseen foods improves.
