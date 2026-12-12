# GlucoWatch & GlucoPhone

[![Latest release](https://img.shields.io/github/v/release/GlucoseDAO/glucowatch?label=release)](https://github.com/GlucoseDAO/glucowatch/releases/latest)
[![F-Droid](https://img.shields.io/f-droid/v/io.github.antonkulaga.glucowatch?label=F-Droid)](https://f-droid.org/packages/io.github.antonkulaga.glucowatch/)
[![License: Apache-2.0](https://img.shields.io/github/license/GlucoseDAO/glucowatch)](LICENSE)
![Phone: Android 10+](https://img.shields.io/badge/phone-Android%2010%2B-3ddc84)
![Watch: Wear OS 4+](https://img.shields.io/badge/watch-Wear%20OS%204%2B-4285f4)
![No Google Play Services](https://img.shields.io/badge/Google%20Play%20Services-not%20needed-555)
[![Last commit](https://img.shields.io/github/last-commit/GlucoseDAO/glucowatch)](https://github.com/GlucoseDAO/glucowatch/commits/main)

Your health on your Android phone and Wear OS watch, from what you already wear and eat: heart rate and
workouts from the watch, meals from a photo, and blood glucose (blood sugar) if you wear a glucose sensor.
Log meals, get forecasts, run models you choose on the phone, and run small experiments on yourself, alone
or with a group: [citizen science](#trials) with the wearables you already have.

**No glucose sensor? The apps still work.** Meals with photo estimates, heart rate, workouts, models and
heart-rate trials need none, and built-in demo glucose shows everything else. If you do wear one: a CGM
(continuous glucose monitor) is a small patch on the arm that reads blood sugar every few minutes, and the
apps show it, chart it and try to forecast it, on the phone and on the watch.

- **GlucoWatch** shows glucose on a Wear OS watch: an app, a watch face and three tiles (swipe-in screens).
  It fetches readings itself; the phone app is optional.
- **GlucoPhone** is the phone app: a dashboard, meals and insulin, forecasts, reports, a Bluetooth relay to
  the watch, and trials: guess your next hour of glucose or heart rate, alone or with a group
  ([what a trial is](#trials)).

Free and open source (Apache-2.0). There is no project server, and nothing needs Google Play Services.
[How it grew from a number on the wrist](docs/story.md).

## Start here

| What you want to do | Follow this guide |
|---|---|
| Try it with no sensor and no account | Install GlucoPhone ([phone installation](docs/install-phone.md)), open **Connect** and choose **Demo data**: made-up numbers, labelled DEMO |
| Clone, build and run on a simulator | [Development: setup through first run](docs/development.md) |
| Change the code and open a pull request | [Contributing: fork, branch, checks and PR](CONTRIBUTING.md); [tasks for newcomers](#try-it-tell-us-build-with-us) |
| Install on an Android phone | [Phone installation](docs/install-phone.md) |
| Install on a Wear OS watch, including the face | [Watch installation](docs/install-watch.md), from a computer |
| Connect real data or pair the apps | [Data sources and phone–watch setup](docs/usage.md) |
| Guess your own glucose or heart rate: solo on the phone, or in a shared trial | [Trials](docs/trials.md) |

A simulator here is the **Android Emulator**, configured with a phone or Wear OS Android
Virtual Device (AVD). You need no physical phone, watch, sensor or account to develop.
The [development guide](docs/development.md) explains the tools, system images, AVD names,
Windows graphics settings and commands in order. Device installation is a separate workflow.

**Device requirements:** Android 10+ (API 29) for the phone; Wear OS 4+ (API 33) for the
watch app and face. There is no iPhone app.

<a id="install-and-test-from-your-phone"></a>

## Install or update

> [!CAUTION]
> **Google may make you wait 24 hours before your first install.** Google is rolling out "developer
> verification": on a phone where it has arrived, installing an app from outside Google Play (like this one,
> downloaded from GitHub) asks you to turn on installs from unverified developers and then **wait 24 hours,
> once**. It is Google's rule, not a fault of the app. **To skip the wait, install from a computer with
> adb** (steps below); Google says that route is not affected.

Download the files under **Assets** in the [latest release](https://github.com/GlucoseDAO/glucowatch/releases/latest):
the `-phone-` file goes on the Android phone; the watch app and the optional face go on the watch.

**Two builds.** The **F-Droid build** is the free-software subset: it is what [F-Droid](https://f-droid.org/packages/io.github.antonkulaga.glucowatch/)
compiles and carries no closed libraries and no self-updater. The **full build** is the proper complete version:
the same app plus automatic updates of the phone and watch apps, and parts that need closed libraries, such as the
phone side of [Garmin watches](#garmin-watches-experimental). Both are signed with the same key, so you can switch
between them and keep your settings and readings. The full build starts with [0.1.27](https://github.com/GlucoseDAO/glucowatch/releases/tag/v0.1.27):
its phone app is `glucowatch-phone-full-<version>.apk` in the same release. From
[0.1.30](https://github.com/GlucoseDAO/glucowatch/releases/tag/v0.1.30) the full build has its own watch app,
`glucowatch-full-<version>.apk`: with it, a phone update brings the watch app and the face along. The watch gets them
from the phone at its next sync and asks you once to install both; the phone updates itself after the watch. The face
is the same file for both builds. From [0.1.31](https://github.com/GlucoseDAO/glucowatch/releases/tag/v0.1.31) the
full phone app can also put the watch app and the face on the watch the first time: **About → Install on watch**
([how](docs/install-watch.md#install-from-glucophone-full-build)).

<details>
<summary><b>Install GlucoPhone on a phone, step by step</b> (and the warnings Android shows you)</summary>

**From a phone, no computer.** Android will warn you several times: that is normal for any app that does not
come from Google Play. The pictures are from an emulator; on your phone the screens look much the same.

<img src="docs/images/gifs/install.gif" width="300" alt="Animation of the whole install on a phone: the release page, the downloaded file, Android saying it is not allowed to install unknown apps, Allow from this source, Install, App installed, GlucoPhone open on demo data">

| Step | What you see | What to tap |
|---|---|---|
| 1 | <img src="docs/images/install/1-release-file.png" width="200" alt="The release page's Assets list with the phone APK"> | On the [latest release](https://github.com/GlucoseDAO/glucowatch/releases/latest), under **Assets**, tap `glucowatch-phone-<version>.apk`. If the browser warns the file "might be harmful", tap **Download anyway** |
| 2 | <img src="docs/images/install/2-downloaded.png" width="200" alt="File downloaded, with Open"> | **Open** (or tap the file in Downloads) |
| 3 | <img src="docs/images/install/3-unknown-apps-blocked.png" width="200" alt="Your phone currently isn't allowed to install unknown apps from this source"> | **Settings**. Android blocks installs from a browser until you allow it, once per browser |
| 4 | <img src="docs/images/install/4-allow-from-this-source.png" width="200" alt="Install unknown apps: Allow from this source"> | Turn on **Allow from this source**, then go back |
| 5 | <img src="docs/images/install/5-install.png" width="200" alt="Do you want to install this app?"> | **Install**. If **Play Protect** asks to scan or calls the app unknown, choose **Install anyway** (sometimes under **More details**). If Android asks you to allow unverified developers and wait 24 hours, see the red box above |
| 6 | <img src="docs/images/install/6-installed.png" width="200" alt="App installed, with Open"> | **Open** |
| 7 | <img src="docs/images/install/7-app-open.png" width="200" alt="GlucoPhone open on demo data"> | From 0.1.25 GlucoPhone starts **Not connected** and shows no numbers: open **Connect** and choose your source, or **Demo data** to try it (labelled DEMO). The picture is from an earlier version |

Not in the pictures: the Play Protect and 24-hour screens appear only on phones with Google Play, which the
emulator lacks; they are described in words in step 5.

**From a computer, no 24-hour wait.**

1. Download the phone file into the `platform-tools` folder and open a terminal there
   ([how to get adb](docs/install-watch.md#install-a-release-from-a-computer)).
2. On the phone: **Settings → About phone**, tap **Build number** seven times, then in **Developer options**
   turn on **USB debugging**.
3. Connect the cable, tap **Allow** on the phone, and run `./adb -d install -r glucowatch-phone-<version>.apk`.
   It prints `Success`. Turn USB debugging off again.

The full guide, with updates and what to do when something fails: [phone installation](docs/install-phone.md).

</details>

<details>
<summary><b>Install GlucoWatch on a Wear OS watch</b></summary>

The watch apps go on from a computer with adb, over Wi-Fi; the [watch installation](docs/install-watch.md)
guide shows how to turn on Developer options and wireless debugging on the watch. A phone app, Wear
Installer 2, can do it without a computer, but it works on some phone and watch combinations and fails on
others: give it ten minutes at most ([optional phone route](docs/install-watch.md#install-a-release-from-your-phone-optional)).
Obtainium on a phone does not install the watch packages.

</details>

## On your watch

![GlucoWatch watch face and its three tiles: glucose, glucose with time and heart rate, and the light tile](docs/images/screenshots/watch-overview.png)

- **Glucose at a glance:** a large reading, trend arrow and reading age, with a chart from rim to rim.
- **A watch face and three tiles:** glucose only, glucose with time and heart rate, and a light theme.
  Tap the glucose value to open the app for more detail.
- **Complications for other faces:** glucose, chart, forecast, insulin/carbs on board,
  and the last bolus/carbs, where your data source supplies them.
- **Treatment context:** Nightscout or the phone's connected pump source can add boluses,
  carbs, basal events, and insulin/carbs on board.
- **Optional forecasts:** a glucose trend, your Nightscout loop's forecast, or a model running on the phone.
- **Predictive alarms:** complete saved rules evaluate the selected model, with independent sound,
  vibration, reminders and a five-second preview. See [alarms](docs/predictive-alarms.md).
- **Freshness you can see:** old readings are marked **OLD DATA**. An optional notification
  tells you when readings are more than ten minutes old; Android can delay background refreshes and alerts.

<details>
<summary>See the watch app and individual tiles</summary>

![GlucoWatch app, scrolled from the current reading through treatment details to settings](docs/images/screenshots/watch-app.png)

<table>
  <tr>
    <th>Glucose</th>
    <th>Glucose, time and heart</th>
    <th>Glucose (light)</th>
  </tr>
  <tr>
    <td><img src="docs/images/screenshots/watch-tile-glucose.png" width="230" alt="Glucose tile with a current reading, history and forecast"></td>
    <td><img src="docs/images/screenshots/watch-tile-time-heart.png" width="230" alt="Tile showing time, glucose history, heart rate and battery"></td>
    <td><img src="docs/images/screenshots/watch-tile-light.png" width="230" alt="Light glucose tile with time, history, heart rate and battery"></td>
  </tr>
</table>

[Watch face screenshot](docs/images/screenshots/watch-face.png)

</details>

## On your phone

<table>
  <tr>
    <th>Glucose and history</th>
    <th>Meals, insulin and heart rate</th>
  </tr>
  <tr>
    <td><img src="docs/images/screenshots/phone-today.png" width="300" alt="GlucoPhone Today dashboard showing demo glucose, a chart, insulin, time in range and a forecast"></td>
    <td><img src="docs/images/screenshots/phone-log.png" width="300" alt="GlucoPhone dashboard with food photography, insulin logging and the optional heart rate track"></td>
  </tr>
</table>

- **A glucose dashboard:** current value and trend, reading age, time in range, the
  30-minute change, and an optional forecast, in mmol/L or mg/dL.
- **Draggable history:** switch between 3, 6, 12 and 24 hours and drag back through up to
  two weeks of locally retained readings. Longer history builds up as the app collects data.
- **Meals and insulin:** take or pick a photo of food, record carbs, and log insulin doses on the chart.
  Meals, doses and photos stay on the phone.
- **Food estimates from a photo:** a model fills a meal's carbohydrates, fat, protein and weight for you
  to correct. It runs on the phone once you download one of [GlucoseDao's food models](https://huggingface.co/GlucoseDao) (a tap in the meal dialog or in Connect, Food photos), or on a model service you
  choose, open-source models included: OpenRouter by default, or your own server (Ollama, llama.cpp, vLLM),
  set up with its address, model and key; only then do a meal's photos and your note on it leave the phone, and only when you tap Estimate carbs, or ask several models to compare that meal.
  Tap a meal on the chart to see its photo and numbers. See the [guide](docs/any-model.md).
- **Any model:** try a model on a photo or text, health or not: a recipe from a photo, a food label read
  out, a chat. Add your own from an online service. See the [guide](docs/any-model.md).
- **Experimental Garmin watches:** a watch app for Garmin, [gluco-garmin](https://github.com/GlucoseDAO/gluco-garmin),
  is in development. See [Garmin watches](#garmin-watches-experimental); it needs the extended build.
- **Pump and loop data:** combine your CGM with your own Nightscout or CareLink insulin data.
- **Heart rate:** an optional Health Connect track on Android 14 or later, when your phone
  has samples and you grant access.
- **Local prediction:** choose a built-in forecast or import a compatible ONNX model from
  a file or Hugging Face. Inference runs on the phone. See the [prediction guide](docs/prediction.md).
- **Alarm customization:** choose beeps, device tones or a favorite audio file; set volume,
  vibration and repeat preferences, and try a five-second preview. Complete enabled rules trigger
  automatically using fresh selected-model output. See [alarms](docs/predictive-alarms.md).
- **Easier watch setup:** relay readings and forecasts over Bluetooth, or copy your Dexcom
  or Nightscout login to the watch so you can avoid its keyboard.
- **Exports and PDF reports:** save 1 to 90 completed days of sensor and pump history as CSV, PDF, or both.
  Reports include glucose and insulin by time of day, daily overlays, and imported workouts.
  See [export files](docs/export.md).
- **Workout history:** browse a calendar of saved activities, with heart rate, pace, glucose and
  insulin charted for each.
  See [workouts](docs/workouts.md).
- **Connection lights:** the Connect screen's Sensor, Pump and Watch cards each show green, yellow or red, or grey when not set up.

<table>
  <tr>
    <th>Log a meal from an image: a model on the phone fills the numbers, you correct them</th>
    <th>Add a model from GlucoseDao's list and run it</th>
  </tr>
  <tr>
    <td><img src="docs/images/gifs/meal.gif" width="300" alt="Animation: Log a meal, Choose an image, pick the photo, Estimate fills carbohydrates, fat, protein and weight on the phone, the carbohydrates are corrected, Save puts the meal on the chart, and tapping it opens the meal"></td>
    <td><img src="docs/images/gifs/model.gif" width="300" alt="Animation: Any model, Add a model, On this phone, choose the food model from GlucoseDao's list, Save, Download, then Run model on a photo shows the numbers"></td>
  </tr>
</table>

<table>
  <tr>
    <th>Report overview</th>
    <th>A day in the report</th>
  </tr>
  <tr>
    <td><img src="docs/images/screenshots/report-overview.png" width="300" alt="PDF report overview page with average glucose, time in range, coverage, insulin totals and time-of-day charts"></td>
    <td><img src="docs/images/screenshots/report-daily.png" width="300" alt="PDF report daily page with the glucose trace, bolus and basal layers, daily totals and the recorded events"></td>
  </tr>
</table>

### GlucoSuite: our models to try

**The collection: https://huggingface.co/collections/GlucoseDao/glucosuite-models-that-run-on-the-phone-or-watch**

GlucoseDAO's own models for the phone and the watch, trained in the open in
[GlucoseDAO/glucosuite-ml](https://github.com/GlucoseDAO/glucosuite-ml). In the app, open **Any model → Add a model → On this phone**
and pick one from GlucoseDao's list. Each model's page says what it does and how well it did.

| Model | What it does |
|---|---|
| [food-photo-nutrition-dinov2-small](https://huggingface.co/GlucoseDao/food-photo-nutrition-dinov2-small) | Carbs, fat, protein, kcal and weight from a meal photo |
| [food-photo-nutrition-finetuned](https://huggingface.co/GlucoseDao/food-photo-nutrition-finetuned) | The same from a meal photo, fine-tuned end to end |
| [finger-heart-rate-camera](https://huggingface.co/GlucoseDao/finger-heart-rate-camera) | Heart rate from a fingertip on the phone's camera, or a video of one (in the app from 0.1.27) |
| [kron-ppg-age](https://huggingface.co/GlucoseDao/kron-ppg-age) | Vascular age from a pulse wave (coming to the app) |
| [gait-steps-phone-pocket](https://huggingface.co/GlucoseDao/gait-steps-phone-pocket) | Steps, and how even they are, with the phone in a pocket |
| [watch-activity-wisdm](https://huggingface.co/GlucoseDao/watch-activity-wisdm) | Activity from the watch's motion sensors (coming to the app) |
| [watch-exercise-mmfit](https://huggingface.co/GlucoseDao/watch-exercise-mmfit) | Which of ten gym exercises you are doing, from the watch (coming to the app) |
| [face-expression-emotiefflib](https://huggingface.co/GlucoseDao/face-expression-emotiefflib) | Facial expression from a selfie (expressions, not feelings) |

They are research models, not medical devices.

### Bring your own model

Any model you can export to ONNX can run on the phone, offline, without a line of code in the app: a food
estimator, a classifier for photos of anything, your own research model. Publish it on Hugging Face with a
short description file, type its name in the app, and run it.

<img src="docs/images/anymodel/bring-your-own-model.svg" width="900" alt="Bring your own model in three steps: 1 publish a Hugging Face repository with model.onnx and anymodel.json at the top, the JSON saying what goes in and out; 2 in the app, Any model, Add a model, On this phone, type your-name/your-model or pick one from GlucoseDao's list; 3 download once, take or pick a photo and tap Run to get named numbers. Glucose forecast models in ONNX are imported under Model.">

<table>
  <tr>
    <th>Your own model, by its Hugging Face name</th>
    <th>A model from GlucoseDao's list</th>
    <th>A glucose forecast model, imported by name</th>
  </tr>
  <tr>
    <td><img src="docs/images/gifs/custom.gif" width="250" alt="Animation: Any model, Add a model, a name, On this phone, the Hugging Face repository typed in, Save, Download, then Run model on a photo shows the numbers"></td>
    <td><img src="docs/images/gifs/model.gif" width="250" alt="Animation: Any model, Add a model, On this phone, choose the food model from GlucoseDao's list, Save, Download, then Run model on a photo shows the numbers"></td>
    <td><img src="docs/images/gifs/forecast.gif" width="250" alt="Animation: Model tab, Imported ONNX, Import another model, a forecast model's Hugging Face name typed in, Find ONNX model, Download and import, and the home chart then draws its forecast"></td>
  </tr>
</table>

- **What the description file says:** which file is the model, what it takes (a photo, its size and range)
  and what it returns (named numbers with units and limits). The [Any model guide](docs/any-model.md#an-onnx-model-on-the-phone)
  has a complete example to copy.
- **Pinned and private:** a download is pinned to one Hub commit; private repositories work with your Hub
  token. After the download the model never needs the network.
- **Not on Hugging Face?** Paste an `https://` link to the model's `anymodel.json` on any server instead of a
  name; the app fetches the model file next to it and pins it by its checksum. Your Hub token is only ever
  sent to huggingface.co.
- **A food model fills meals:** one whose task is `food-estimate` fills a meal's carbohydrates, fat,
  protein and weight when you tap Estimate carbs.
- **Glucose forecasts** have their own format: import an ONNX forecast model from a file or Hugging Face under
  **Model**, as the [prediction guide](docs/prediction.md) describes.
- **Online models too:** under **Any model** a model can also run on a service you choose, as described above.

All screenshots above use **synthetic demo data**, captured on Galaxy Watch6 Classic
43 mm and Galaxy S22-sized emulators. Demo heart rates and forecasts are illustrative.
The meal photos are test photos; their numbers are real answers of the models, on an emulator. A yellow ring in
the animations marks each tap.
The report pages are from a synthetic 14-day report rendered by the phone app's own PDF code.

> GlucoWatch and GlucoPhone are not medical devices. Do not use them for treatment decisions.
> Keep using your CGM's official app and alarms.

Dexcom Share and Medtronic CareLink are proprietary services. GlucoWatch reads them through
undocumented interfaces, so a change on their side can stop that source until the app is
updated. History exports open the Dexcom Clarity and CareLink Personal websites, where you
sign in yourself. Nightscout and demo data need none of these services. Dexcom, Clarity,
Medtronic, MiniMed, CareLink, Abbott and FreeStyle Libre are trademarks of their respective
owners. GlucoWatch is not affiliated with or endorsed by them.

## Garmin watches (experimental)

Garmin support is experimental. The phone side is in the full build from
[0.1.29](https://github.com/GlucoseDAO/glucowatch/releases/tag/v0.1.29); it has not yet been tried with a real
Garmin watch.

- **The watch app** is [gluco-garmin](https://github.com/GlucoseDAO/gluco-garmin), a Connect IQ app in its
  own repository, with a glance, a full app and a data field. It shows the reading, its age and trend, the
  forecast and alarms that GlucoPhone sends it, and has an offline demo. It compiles for six watches
  (fēnix 7 and 8, Forerunner 265 and 965, Venu 3, vívoactive 5) and passes its tests in Garmin's simulator;
  it has not yet run on a real watch.

<table>
  <tr>
    <th>Glance</th>
    <th>Full app</th>
  </tr>
  <tr>
    <td><img src="https://raw.githubusercontent.com/GlucoseDAO/gluco-garmin/main/docs/images/screenshots/fenix7-glance.jpg" width="300" alt="Gluco Garmin's glance on a fēnix 7 in Garmin's simulator, demo data: 7.0 mmol/L rising, 2 min old, and a short trend line"></td>
    <td><img src="https://raw.githubusercontent.com/GlucoseDAO/gluco-garmin/main/docs/images/screenshots/fenix7-app.jpg" width="300" alt="Gluco Garmin's full app on a fēnix 7 in Garmin's simulator, demo data: 7.0 mmol/L rising, a forecast line, Forecast +20 min, no alarm"></td>
  </tr>
</table>

- **The phone side is only in the full build of GlucoPhone**, not in the F-Droid build that F-Droid
  compiles. Talking to a Garmin watch needs Garmin's closed Connect IQ Mobile SDK, and the F-Droid build
  carries no closed libraries. The full build is the same app with such parts added ([Two builds](#install-or-update)). The full
  build carries it from 0.1.29. It needs [Garmin Connect](https://play.google.com/store/apps/details?id=com.garmin.android.apps.connectmobile) on the phone and the
  gluco-garmin app on the watch, which is not in the Connect IQ store yet.
- **What both builds share:** what a watch and the phone say to each other is open and in this repository,
  [the watch link](docs/watch-link.md), with reference code and test messages any watch app can run.

## Trials

**A trial is a small experiment people run on themselves**, each at home with their own sensor or watch, by
the same rules, so the results can be put side by side. In the app it is a game: draw where you think your
glucose (or heart rate) goes in the next hour (or any length you choose), then see how close you were, and whether you beat a lazy
"nothing changes" guess.

<img src="docs/images/trials/how-a-trial-works.svg" width="900" alt="How a trial works, four steps: 1 the host makes the rules (which data, what is guessed, the server); 2 each person joins with an invitation link, ticks what to share and taps Start sharing, appearing under a made-up id; 3 each person draws the next hour of glucose and locks the guess; 4 the guess is scored against what happened and against 'no change', and the host's dashboard shows everyone who shares. Playing on your own: create a solo trial, then steps 3 and 4, and nothing from it leaves the phone. Only ticked data, only between Start and Stop, goes only to the host's server.">

### Try it alone in one minute

Open **Trials → Play on my own**, choose glucose, heart rate or both, tap **Create solo trial**, then **Start trial**. Draw a guess
and lock it; when that time has passed, the app scores it. Nothing from this trial leaves the phone, and with demo data
you need no sensor. Details: [playing alone](docs/trials.md#play-on-my-own).

### Why do it with a group

One person's glucose after one lunch is an anecdote: maybe they slept badly. Twenty people following the
same rules can hint at what is typical and what is personal: who reacts strongly to the same meal, whose guesses
get better over a day, which patterns hold for everyone. This is citizen science: ordinary people with
their own devices collect data by the same rules, with no lab in between. It is *distributed*: the host
chooses the server, and no company sits in the middle. Each phone keeps its data and sends only what its owner ticked to the server of whoever runs the
trial.

- **Self-experimenters:** test an idea on yourself ("does a walk after lunch flatten my rise?"), then run it
  with friends and see whether it holds for them.
- **Students and workshops:** a room collects its own live dataset in a day and compares their guesses against what
  really happened.
- **University labs:** try a protocol with remote volunteers who already wear sensors before planning a
  formal study. The data goes to a server the lab runs, never through this project. Consent and ethics
  approval stay with the lab; the app is a data tool, not a clinical trial.

**An example.** A workshop of 20 people: the host makes a trial that shares glucose, and people share from 10:00
to 18:00, drawing a 30-minute guess after each meal. Everyone joins with their own
link. By evening the host's dashboard shows every person's line, every guess drawn ahead of it, and each
guess's error.

### How a shared trial works

<table>
  <tr>
    <th>Host a trial, share an invitation, and join with it</th>
    <th>A saved guess about what happens next</th>
  </tr>
  <tr>
    <td><img src="docs/images/gifs/trial.gif" width="300" alt="Animation: Host a trial with a title and a server, Create, Make invitations, Share or Copy the invitation; then Join a trial, paste the link, Read the trial, Join and Start sharing"></td>
    <td><img src="docs/images/trials/guess-locked.png" width="300" alt="A running trial with a locked guess drawn ahead of now on the glucose and heart-rate charts"></td>
  </tr>
</table>

In the animation one emulator plays both the host and the participant; on two phones the participant opens
the shared link instead of pasting it.

- **The host** makes the trial: which data it asks for, what is guessed, and the server. The rules are fixed
  once made. The host sends one invitation link per person.
- **A participant** opens the link, ticks what to share, and taps **Start sharing**. There is nothing else
  to set up.
- **What leaves the phone:** only the data ticked, only between **Start sharing** and **Stop sharing**, and
  the guesses and their scores. Never the history from before, other kinds of data, a name or a login.
- **Who you are on the server:** a made-up id such as `p3a096533`, new for every trial, not your name.
  **Leave this trial** forgets the trial on the phone; what was already sent stays on the server.
- **How a guess is scored:** the average gap between your curve and the readings that came, beside the
  same gap for "nothing changes". A guess with readings for fewer than half its points is not scored.
- **The server** is an Apache IoTDB that the host runs; the repository has a script that sets one up, with
  a starter Grafana dashboard. GlucoseDAO runs one for its workshops (`https://iotdb.glucosedao.org`, logins
  from the organisers); the app knows no server by name.

### No sensor? A streamed trial

<img src="docs/images/gifs/streamed-trial.gif" width="300" align="right" alt="Animation, each frame labelled with its phone: the host streams; participant 1 opens the invitation, sees the host's last 3 hours and locks a guess; participants 2 and 3 lock theirs; 20 minutes later each is scored">

For a class or a workshop where most people wear no CGM: the host ticks **Everyone guesses my readings** and
taps **Stream my readings**. Every participant's phone then shows the host's glucose (and heart rate) for the
last hours, and they guess where it goes next. A participant sends only their guesses and scores.
[Details](docs/trials.md#a-trial-for-people-without-a-sensor).
The animation is a run on the GlucoseDAO trial server with four emulated phones and made-up data.
<br clear="right">

### Consent, when an institution needs it

A host may add a data-protection form: who is responsible, the purpose, how long data is kept, a contact, and
optionally the legal basis and an information sheet. Participants read it and tick that they agree before they
can join; the agreement and any withdrawal are recorded on the server. Without a form a trial works as before.
[Details](docs/trials.md#consent-and-data-protection).

### Run or simulate a trial server

`uv run scripts/trial_iotdb.py start` and `setup` give a local server with three logins; `demo` fills a trial
with made-up participants, and `scripts/trial_stream_check.py` plays a streamed trial with several emulated
phones. [Run a trial server](docs/trials.md#run-a-trial-server), [simulate a trial](docs/trials.md#simulate-a-trial).

**Limits today:** trials have run on the Android emulator, not yet on a real phone or watch. A trial goes
on with the screen closed, every 5 minutes by default (30 s to 1 h, or only while open, to choose); Android may
stretch the intervals in deep sleep. Heart rate reaches the phone in one-minute steps, through Health Connect. The host can administer the
server, so join trials of hosts you trust.

The [trials guide](docs/trials.md) has the steps for each role, the scoring in detail, what is stored on
the server and how, and how to run the server and its dashboard.

## Try it, tell us, build with us

We want people to try the apps on their own phones and watches, and to tell us what breaks. Most of what
is here has run on emulators and on a few of our own devices, not on yours.

- **Try it on your devices:** an Android phone, a Wear OS watch, or a Garmin watch with the experimental
  [gluco-garmin](https://github.com/GlucoseDAO/gluco-garmin) app. Demo data needs no sensor and no account.
- **Report what you see:** [open an issue](https://github.com/GlucoseDAO/glucowatch/issues/new) with your
  phone or watch model, the app version (About), what you did and what happened; a screenshot helps.
  Garmin problems go to [gluco-garmin's issues](https://github.com/GlucoseDAO/gluco-garmin/issues). Do not
  post screenshots that show your own health data.
- **Pick a task:** issues marked [help wanted](https://github.com/GlucoseDAO/glucowatch/issues?q=is%3Aissue+is%3Aopen+label%3A%22help+wanted%22)
  are written for newcomers, students included: each says what to build, where in the code to start, and
  how to check it. [CONTRIBUTING.md](CONTRIBUTING.md) has the setup and the pull-request steps, and the
  [development guide](docs/development.md) runs everything on an emulator, with no device needed.

## Words used here

| Word | Meaning |
|---|---|
| CGM | Continuous glucose monitor: a small sensor worn on the arm or belly that measures glucose every few minutes |
| Dexcom Share, CareLink, Nightscout | Online services a CGM or insulin pump uploads to; the apps read glucose and insulin from them. Nightscout is free software people run themselves |
| Tile, complication, watch face | A tile is a screen you swipe to on a Wear OS watch; a complication is a small slot on a watch face; the face is the whole home screen |
| Bolus, basal | Insulin taken for a meal or a correction (bolus), and slow background insulin (basal) |
| Forecast | The apps' guess of where glucose goes next, from a simple trend or a model |
| APK | An Android app file you install by hand |

## Repository map

| Path | What it contains |
|---|---|
| `core/` | JVM source clients, sync, glucose/treatment models, predictors, local storage, encrypted link protocol and desktop CLI |
| `app/` | Wear OS app, settings, complications and tiles |
| `watchface/` | Watch Face Format XML; uses GlucoWatch's complication providers |
| `phone/` | GlucoPhone dashboard, source setup, model imports, exports and Bluetooth relay |
| `android-shared/` | Android source shared by the phone and watch apps |
| `onnx-inference/` | Inference source included by phone builds and watch debug builds |
| `scripts/` | Emulator launchers, screenshots and developer utilities, run with `uv run` |
| `docs/` | Setup, user guides, implementation details and release documentation |

Contributor checks and the pull-request workflow live in [CONTRIBUTING.md](CONTRIBUTING.md).
Repository constraints for coding agents and maintainers live in [AGENTS.md](AGENTS.md).
Release builds, signing and store constraints are covered in
[store publishing](docs/store-publishing.md); contributors do not need a release key.

## More documentation

- [Data sources, pairing and troubleshooting](docs/usage.md)
- [Screenshots and demo store images](docs/screenshots.md)
- [Nightscout APIs and freshness](docs/nightscout.md), [CareLink setup](docs/carelink.md)
- [Phone link, encryption and verification status](docs/phone-link.md), [what any watch must do: the watch link spec](docs/watch-link.md)
- [Local prediction](docs/prediction.md), [predictive alarms](docs/predictive-alarms.md)
- [Food estimates from a photo, and Any model](docs/any-model.md)
- [Configuration import](docs/configuration-import.md), [export files](docs/export.md), [workouts](docs/workouts.md)
- [Carrier/network failures](docs/carrier-blocking.md), [emulator DNS troubleshooting](docs/emulator-dns.md)

## Authors and license

GlucoWatch and GlucoPhone are written by [Anton Kulaga](https://github.com/antonkulaga) and
[Livia Zaharia](https://github.com/Livia-Zaharia). Other contributors are listed on
[GitHub](https://github.com/GlucoseDAO/glucowatch/graphs/contributors).
The project is licensed under [Apache-2.0](LICENSE).
