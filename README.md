# GlucoWatch & GlucoPhone

Glucose on your Wear OS watch and Android phone: current readings, trends, history,
insulin and carbs, and optional forecasts. **GlucoWatch** is a watch app with a separate
watch face and three tiles. **GlucoPhone** is an optional phone dashboard and Bluetooth relay.
The watch can fetch directly; either app can run on its own with built-in demo data.
There is no project server and no Google Play Services dependency.

## Start here

| What you want to do | Follow this guide |
|---|---|
| Clone, build and run on a simulator | [Development: setup through first run](docs/development.md) |
| Change the code and open a pull request | [Contributing: fork, branch, checks and PR](CONTRIBUTING.md) |
| Install on an Android phone | [Phone installation](docs/install-phone.md) |
| Install on a Wear OS watch, including the face | [Watch installation](docs/install-watch.md): computer walkthrough or [optional phone route](docs/install-watch.md#install-a-release-from-your-phone-optional) |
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

Download the APKs under **Assets** in the [latest release](https://github.com/GlucoseDAO/glucowatch/releases/latest).
The `-phone-` file goes on the Android phone; the watch app and optional face go on the watch.
Follow [phone installation](docs/install-phone.md) and [watch installation](docs/install-watch.md)
for the steps. The watch guide's main route uses a computer with adb and explains how to enable
Developer options and wireless debugging. An [optional Wear Installer 2 route](docs/install-watch.md#install-a-release-from-your-phone-optional)
can transfer the watch APKs from an Android phone; it can have device or connection issues and
is not required. Obtainium on a phone does not install the watch packages.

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
- **Meals and insulin:** photograph food, record carbs, and log bolus or basal doses on the chart.
  These personal logs and photos stay on the phone, with one exception you choose each time: a meal photo
  goes to a model when you tap Estimate.
- **Food estimates from a photo:** a vision model fills a meal's carbohydrates, fat, protein and weight
  for you to correct, through OpenRouter or any OpenAI-compatible service, with your own key.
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
- **Workout history:** browse a calendar of saved activities and interactive PDF-style heart-rate,
  pace, glucose and insulin charts. Imports reuse the existing folders and compressed local history.
  See [workouts](docs/workouts.md).
- **Scrollable navigation:** Home, Connect, Model, Analysis, Alarms, Workouts, Export and About
  stay available along the bottom of internal screens. Connect groups Sensor, Pump and Watch.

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

Garmin support is experimental and is not in a release yet.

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

- **The phone side is only in the extended build of GlucoPhone**, not in the FOSS build that F-Droid
  compiles. Talking to a Garmin watch needs Garmin's closed Connect IQ Mobile SDK, and the F-Droid build
  carries no closed libraries. The extended build is the same app with such parts added; it is not
  published yet.
- **What both builds share:** what a watch and the phone say to each other is open and in this repository,
  [the watch link](docs/watch-link.md), with reference code and test messages any watch app can run.

## Trials

**In one sentence:** a trial is a small experiment that many people run at the same time, each at home with
their own sensor, by the same rules, so their results can be put side by side.

**Why it matters.** One person's glucose after one lunch tells you about that person on that day. It does
not tell you whether the same happens to others, or whether it was luck. Twenty people doing the same thing
under the same rules can show what is typical and what is personal. This is "distributed citizen science":
the participants are ordinary people with their own devices, spread out, and the study comes to them.

**Why a group, and why the app.** A shared trial is only useful if everyone does the same thing and the data
arrives in the same shape. The app does that part: the host writes the rules once (which data, for how long,
what people guess), each person joins with one link, and their phone sends exactly the readings they agreed
to, under a made-up id, to one server. Guessing your own next readings turns it into a game, and the score
shows how well people, and models, can predict glucose.

**What it gives you:**
- **A biohacker:** try an idea on yourself ("does a walk after lunch flatten my rise?"), then see whether the
  same holds for others who ran it. No lab, no paperwork for a private test.
- **A student or a workshop:** a live dataset you collect yourselves in a day, and a fair way to compare
  forecasts, human or machine, on real readings.
- **An academic lab:** a cheap way to run a pilot study with remote people who already wear sensors: one
  protocol, data labelled the same way from every phone, on a server the lab runs itself, so the data never
  passes through us. It is a tool, not a clinical trial: consent, ethics approval and the medical questions
  stay with the lab.

For a private game, open **Trials → Play on my own**. Choose glucose, heart rate or both,
create the trial and tap **Start trial**. Draw a guess and see it scored against your later
readings and a plain "no change" guess. Readings, guesses and results for this trial stay
on the phone; no server or invitation is needed. See [playing alone](docs/trials.md#play-on-my-own).

The host/join path below is for shared trials with a server and other people:

<table>
  <tr>
    <th>Host a trial, share an invitation, and join with it</th>
    <th>Draw a guess on your own chart</th>
  </tr>
  <tr>
    <td><img src="docs/images/gifs/trial.gif" width="300" alt="Animation: Host a trial with a title and a server, Create, Make invitations, Share or Copy the invitation; then Join a trial, paste the link, Read the trial, Join and Start sharing"></td>
    <td><img src="docs/images/trials/guess-locked.png" width="300" alt="A running trial with a locked guess drawn ahead of now on the glucose and heart-rate charts"></td>
  </tr>
</table>

In the animation one emulator plays both the host and the participant, against a trial server on the same
computer; on two phones the participant opens the shared link instead of pasting it.

A trial is a game with your own readings: draw how you think your glucose or heart rate will go on, and
see how close you were, beside a plain "no change" guess. Play alone, or with others on a server its host
chooses.

```mermaid
flowchart LR
    sensor["Sensor and watch"] -->|"glucose, heart rate"| phone["GlucoPhone<br/>Trials: what is shared,<br/>guesses, scoring"]
    host["Host's phone"] -->|"the trial's rules,<br/>a login per invited person"| server[("Trial server<br/>Apache IoTDB")]
    host -.->|"one invitation link per person"| phone
    phone -->|"between Start and Stop,<br/>only the data ticked"| server
    server -->|"read-only"| board["Dashboards<br/>Grafana, Python"]
```

- **A host** makes the trial, says which data it asks for and which is guessed, and invites people: one
  invitation link per person.
- **A participant** opens their invitation link, ticks what they share, and starts. There is nothing to set up.
- **Nothing leaves the phone** before Start or after Stop, and only the data ticked for that trial.
- **The server is an Apache IoTDB that the host runs.** The project still has no server of its own; the
  repository has a tool that sets one up, with a starter Grafana dashboard.

The [trials guide](docs/trials.md) has the steps for solo players, hosts and participants, how a guess is judged, and
how to run the server. Trials have been run on the Android emulator, not yet on a phone.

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
