# Set up your data and connect phone to watch

Install [GlucoPhone](install-phone.md) and/or [GlucoWatch](install-watch.md) first.
A fresh install shows no glucose until you choose a source: it says **Not connected** and points to the setup.
To try the apps without an account or network, choose **Demo data** yourself; its numbers are made up, and
every screen, the face and the tiles then say **DEMO**.

[Data sources](#connect-your-data) · [Phone–watch pairing](#connect-your-phone-and-watch) ·
[Privacy and troubleshooting](#privacy-and-troubleshooting)

## Connect your data

On GlucoPhone, open **Connect → Sensor**, choose a source and set your display units, then go
back: the phone saves on leaving, tests the connection and shows the result on the Sensor lamp. On GlucoWatch, open **Settings**, choose a source and set your units, then go
back: the watch saves on leaving, tests the connection and shows the result.

On GlucoPhone's **Connect** tab, the **Sensor**, **Pump** and **Watch** cards each show a lamp
with the reason next to it: green is working, yellow needs a look (a late reading, a source not
checked yet, a watch that has not synced recently), red is not working, grey is not set up.

| Source | What you need | What it provides |
|---|---|---|
| Demo data | Nothing | Sample glucose, treatments and a forecast; works offline |
| Dexcom Share | Dexcom username, password and account region | Glucose and trend; enable Share in the official Dexcom app with at least one follower |
| Nightscout | Your site's URL and, for a private site, a read token | Glucose, uploaded treatments, insulin/carbs on board and loop forecasts when available |
| Nocturne (phone) | A share link, or your Nocturne address and a read token | The same as Nightscout: Nocturne serves Nightscout's API |
| Dexcom G6 notifications (phone only) | Official G6 app on the same phone, Quick Glance on, notification access | New glucose readings collected locally; no Share login or glucose backfill |
| CareLink (MiniMed) | A care partner account and the account's country | Pump data where uploaded; can also supply glucose, depending on the device |

Abbott FreeStyle Libre support is planned. No release includes it yet.

**Dexcom Share:** choose **Outside US (EU)**, **US**, or **Japan** for your account.
A wrong region can look like a failed login. Share does not supply insulin or carbs.

**Nocturne:** paste a share link (`…share.nocturne…`), which needs no token, or your own Nocturne address with a
read token. The link that creates a Nocturne account (`…/start?token=…`) holds no glucose; open it in a browser to set
up Nocturne first. The phone reads Nocturne as the Nightscout site it is, so the watch sees it as Nightscout.

**Nightscout:** enter your site's address. Use API v1 unless you specifically need v3;
API v3 requires a token. For a private site, create a token with the `readable` role under
**Admin tools → Subjects**. The app reads your site; it does not write treatments back.
Loop data is displayed only while fresh. See [Nightscout support](nightscout.md).

**G6 notifications:** on the phone's Connect tab, choose Dexcom and enable
**Use G6 notifications instead of Dexcom Share**. Turn on Quick Glance in G6, tap
**Allow notification access**, grant access in Android settings, return and go back to Connect: the phone saves and tests on leaving.
New readings can take five minutes to arrive. History starts when collection begins;
notification timestamps may differ from sensor timestamps. For the watch, use **Phone app** as its source.

**Additional insulin sources:** use your own Nightscout or CareLink alongside your CGM to
show therapy data. Only combine sources belonging to the same person.
[CareLink setup](carelink.md) explains browser sign-in and the pump data available.
On the phone, **More → Export data** makes a report of 1 to 90 days as PDF, CSV or both, from the data already on
the phone or after downloading the days that are missing. It shows how much of each day is stored
([details](export.md)). For a download you sign in on the provider's page, choose the dates it shows and download the CSV;
the app saves it, closes the page and opens the next source.
External browsers are an explicit fallback and retain control of their own download location.
Source files are kept in `Downloads/GlucoPhone/Raw`, split by provider, and generated reports
in `Downloads/GlucoPhone/Exports/PDF` and `Exports/CSV`. PDFs open in the built-in offline viewer.
**More → Insulin analysis** recomputes dated, conditional ISF/ICR response points from live sensor/pump history
while open. Three graphs over the day show the basal, ISF and ICR: a dashed line for what is set in the pump, and a white line with a band for
what the pump gave and what ISF and ICR came out as, with the biggest difference written above. The set ISF and ICR come from an imported CareLink CSV
report; hours it has no value for are marked. The lines do not change dosing settings.
**More → Exercise** imports a complete Strava ZIP or individual FIT, GPX and TCX activities,
including compressed recordings. Search the saved library and open an activity to compare interactive
pace, heart rate, glucose, bolus and basal charts. Import historical glucose/pump CSVs to compare the
hour before, during and after exercise. Missing data stays visible. This page is phone-only.
**More → Workout imports & reports** edits pace and heart-rate zones and creates separate activity
reports or includes activities immediately after their day in the general report. [Exercise details](workouts.md).
On either device, **Alarms & notifications** enables optional low, rapid-fall and high glucose warnings
with editable thresholds and recent warning history. Enable these separately on the phone and watch,
and allow notifications. Demo data and stale readings do not trigger warnings; Android can delay
background checks. Warnings never control the pump. [Warning settings](prediction.md#alarms-and-notifications).
A warning weighs the reading and the forecast together. A reading at or below **70 mg/dL** (editable, up
to 80) warns whatever its trend, until it is back above. **Strong** warnings ring with the alarm tone and three long
vibrations: every urgent low, a low that is not yet rising, a fall toward low, and a high that is not coming down.
**Gentle** warnings give a short tone and a double pulse: a low already rising whose forecast (covering at least half
the look-ahead) ends above the low line without touching urgent low, a high already falling whose forecast ends
under the high line without dipping to a low, and a forecast high while still in range. Lows come again every
**5 minutes** while newer readings stay low, gentle or not; highs every **15**, gentle highs every 30. A new
warning, or one that turns stronger, comes at once. Each kind has its own **Sound and vibration**, **Sound only**
or **Vibration only**, and its own system channel. The rule was reviewed by a second model (Codex); it is not
a medical device, and your CGM's own alerts stay first. The watch's **Old reading alert** in Settings offers
the same three choices and **Off**; it starts at sound and vibration (from 0.1.24; before, it only vibrated).
The tone plays on the alarm volume, so check that volume on the watch.
Fill the newest device and its first day in `.env` (`GLUCOWATCH_LATEST_DEVICE`, `GLUCOWATCH_DEVICE_SINCE`)
or in the YAML import (`latest_device`, `device_since`).
The file starts on the device day when the interval reaches further back. [Export files](export.md)
describes each column. The CSV is the form to use
for a model: a basal rate is a setting, not a dose.

### A meal you ate earlier

A meal is saved as eaten **Now** unless you choose otherwise. If you log it later, tap **Select date** in the meal form
and pick the date and the time you ate. The chart, the forecast, the reports and the exports then use that time. To
change the time of a saved meal, open the meal, tap **Correct**, then tap the time beside **Eaten**.

### Meals written in more than one place

If you write carbohydrates in more than one place (an estimate from a photo on the phone, the amount you give
your pump for a bolus, a loop's uploads, a sensor app), open **Connect → Meal profile** once. It asks how you take
insulin and which log you use most, which other places to include, and one rule for a meal written twice: the
larger amount, or your main log's. Entries in two places within 15 minutes are taken for one meal and counted
once. A pump bolus with carbohydrates up to 2 hours after a meal you logged on the phone is taken as that meal's
bolus too: the carbohydrates still on board that you told the pump are not added as a second meal. Two entries in
the same place are always two meals. You are not asked at each meal; where a guess was wrong, part the entries
under **Meals as counted**.

**About → Files & storage → Meals as counted** lists each meal with every original entry and why its amount was
taken. A match by time is a guess and says so: open the meal and tap **These were separate meals** to part it, or
**Count them as one meal again** to undo that. When no loop reports carbs on board, Home estimates it from these
meals, each counted down in a straight line over three hours, marked "≈" and "Log estimate · 3 h". With no profile
set, only meals logged on the phone are counted.

You can also import an existing configuration with **Connect → Upload .env / YAML** or
**Import from URL**. See [configuration import](configuration-import.md) and the
[YAML example](../config.example.yaml). A filled configuration contains credentials; keep it private.

## Connect your phone and watch

First pair your watch with your phone through its usual Wear OS or Galaxy Wearable setup.
Then pair the two GlucoWatch apps:

1. On the phone, open **GlucoPhone → Connect → Watch → Pair a watch**.
2. On the watch, open **GlucoWatch → Settings → Pair with phone**.
   Allow **Nearby devices** on both devices and keep the pairing screens open.
3. Compare the six-digit codes and tap **Codes match** on both devices.
4. Choose how the watch gets its readings:

   | Mode | Watch setting | When to use it |
   |---|---|---|
   | The phone fetches and relays | Source **Phone app**, then go back | Use the phone's CGM/pump data or G6 notifications; the watch needs Bluetooth range, but no internet or login |
   | The watch fetches directly | Source **Dexcom Share** or **Nightscout** → **Copy login from phone**, then go back | Enter the login on the phone once, then let the watch use its own network connection |

Under each paired watch, **Connect → Watch** shows the versions the watch runs, for example
`Watch app 0.1.35 · face 0.1.35`, with the time the watch reported them, and says when the watch app or the face
is older or newer than the phone app. A watch app from 0.1.35 reports when a version changed, after a new pairing
and once a day, whether it gets its readings from the phone or by itself; an older full watch app reports at each
sync with the phone. Until then the line reads **Version not reported yet**.

With **Phone app** as the watch source, choose **Phone app model** under Forecast to
show the forecast computed by GlucoPhone. The model stays on the phone.

On 2026-11-04 the owner reported successful pairing, syncing and copying a login between
a physical phone and watch. Other device combinations and background/battery behavior still
need testing. See [phone link status and limits](phone-link.md#what-is-verified).
If you report a test result, include device models, OS versions and app versions, and remove
credentials and personal health data from anything you post publicly.

## Privacy and troubleshooting

Credentials and caches stay in each app's private storage. Source requests go to the services
you select; there is no project server. The phone–watch exchange is encrypted after you confirm
pairing. Manually logged meals/insulin and phone heart-rate data stay on the phone. Meal photos do too,
unless you tap Estimate carbs on one, or ask several models to compare it: that meal's photos and your note on it then go to the model service you set ([guide](any-model.md)).
An imported model runs locally; selecting a Hugging Face model downloads its files without
uploading your glucose. See the [phone link guide](phone-link.md).

**Trials → Play on my own** keeps that trial's readings, guesses and results on the phone.
Joining or hosting a shared trial is a separate choice: the selected trial data is sent to
its host's server after **Start sharing**. See [solo and shared trials](trials.md).

- **No reading:** check the selected source, Dexcom Share/follower setup or Nightscout token,
  and the Sensor lamp on the phone's Connect tab (tap **Test again** there), or on leaving the watch's Settings.
- **Old readings:** check your upstream CGM and internet connection. A successful connection
  does not make an old reading fresh. In phone relay mode, also check Bluetooth range.
- **Dexcom works on Wi-Fi but fails on mobile:** use watch Settings → **Connection check**.
  [Carrier blocking](carrier-blocking.md) explains the errors and available routes.
  **Resolve over HTTPS** is off by default; use it only for a diagnosed DNS failure.
- **Emulator reports `ERR_NAME_NOT_RESOLVED`:** if the PC resolves the same site, follow
  [the emulator DNS guide](emulator-dns.md) for the verified resolver override and restart steps.
- **Watch updates only when the app is opened, hours late otherwise:** the watch's power saving,
  or an option that puts apps to sleep, drops or delays the app's 5-minute alarm. Exclude GlucoWatch
  from sleeping apps (on Galaxy watches, in the battery settings of the Galaxy Wearable app; menu names vary), keep **Alarms & reminders**
  allowed for it, and compare an hour with power saving off. The face and tiles start a fetch
  themselves when the app has not tried one for over 6½ minutes.
- **Phone sync stops:** check Nearby devices permission and the phone's battery restrictions.
  Some manufacturers stop background services; see [known limits](phone-link.md#known-limits).
- **Empty face:** install both the watch app and face, open the app once, then check complication providers.

### How your data is stored, and which files you can delete

GlucoPhone keeps your data in two places:

- **The app's own history** is in its private storage. Charts, reports and analysis read it. It holds your glucose, insulin,
  carbs, pump events and workouts, and what you logged by hand. You cannot see these files, and the app does not remove old days.
- **Your downloaded files** are in **Downloads/GlucoPhone/Raw**: the CSV files from Dexcom Clarity and Medtronic CareLink, and
  workouts from Strava. The app reads each file once and copies what it uses into its own history. After that, it does not need
  the file to show your data.

**When can I delete a downloaded file?** When the app says that everything it reads from the file is in the history:

1. Open **About**, then **Files & storage**, then **What takes space, and which files can go**.
2. Tap **Check the files now**.
3. Tap **Show the files, to delete them yourself**. A file with **✓ In the history** can go, and your charts and reports stay the same.

When you tap **Delete**, the app compares the file again first: read that answer, and choose **Keep it** if anything
is missing or uncertain, since the app still lets you delete a file it warns about. A file another app saved (a browser
download) is deleted in Android's **Files** app, after the check; it may need folder access in **Files & storage**
before it shows at all.

| What you see | What it means | Delete it? |
| --- | --- | --- |
| ✓ In the history | The app has everything it reads from this file | Yes, see the warning below |
| ! Rows are not in the history, or Not in the app | Something is only in this file | No. Add the file first, then check again |
| ? Not compared | The app could not tell, for example for a whole Strava archive (ZIP) | Keep it |
| Not checked yet, or Your history changed since the check | There is no current answer | Check again first |

**Keep a copy somewhere else before you delete.** The app's history is only on this phone, and Android does not back it up.
Uninstalling GlucoPhone, clearing its storage or losing the phone removes it. Your downloaded files are then the way to get those
days back, unless Dexcom, CareLink or Strava still has them. A file can also hold details that the app does not read.
Meals and insulin you logged by hand are in none of these files.

| Other files and buttons | What happens |
| --- | --- |
| Reports (PDF) and exported CSV files in **Downloads/GlucoPhone/Exports** | You can delete them at any time. The app can make them again while the history is there |
| Android's **Clear cache** for GlucoPhone | Does not remove the history |
| Android's **Clear storage** (or **Clear data**), or uninstalling | **Removes the whole history**, with your settings. Files in Downloads stay |

The app never deletes a downloaded file by itself.

### The refresh logs on the watch and the phone

From version 0.1.45 the watch keeps a log of its refreshes. It writes one line each time a refresh runs and adds no
extra wakeups, so it costs no battery of its own. It keeps the last 7 days.

**To read it on the watch:** open GlucoWatch, then **Settings**, then **Connection check**, and scroll down to
**Refresh log**.

- **Trouble in the last week** lists two kinds of stretch, newest first. **No refresh** means that the app did not
  run at all for that time. The line under it says what started the next refresh and whether the watch was in Doze. Long stretches of this kind point to power saving or app
  sleeping (see the point above on hours-late updates). **No fresh reading** means that refreshes ran but either
  failed or brought a reading older than 15 minutes. The line names the source and the error, such as "Phone: not
  answering". That points to the phone, Bluetooth range or the CGM upload, not to the watch.
- **Battery** is the watch's average drain an hour off the charger. It counts the whole watch, not GlucoWatch alone.
- **Last refreshes** shows each refresh with its time and what started it. **alarm** is the 5-minute schedule,
  **app** is opening the app, and **complication** is the face asking for data. **looked** means a
  face or tile was shown with an old reading, so the watch asked the phone at once. **missed** means the face
  noticed that the 5-minute schedule had not run and started a refresh itself. Each line also shows the source, the network, the age of the reading and the battery.
  A refresh that ran 2 minutes or more after its scheduled time says how late it was, and one in Doze says
  "doze".
- In the shared file, the last column of a watch line, `link`, says how far the request to the phone came: "connected
  2 s; answered 9 s", "connected 12 s; no answer 45 s" or "not connected 45 s".

**On the phone (from 0.1.45):** the phone keeps the same kind of log for its own fetches, one line each time it
fetches from your source. It also writes an **answer** line each time it answers a watch; the last column, `link`, says
where the time went, such as "request read 0 s; answer ready 2 s; from held readings". Demo data never fetches, so it writes nothing. A paired watch sends the phone its log
about once an hour, after a sync it makes anyway. To read both, open GlucoPhone, then **About**, then
**Troubleshooting**. **Logs** is the first thing there. It shows the trouble of each device, its battery drain and
its last refreshes. **Android in Doze** on the phone's lines means that Android had put the phone into its deepest
battery saving.

**To send the logs to someone:** on that screen, tap **Share logs**. Android's share menu opens with two files,
`phone-refresh-log.csv` and `watch-refresh-log.csv`. Pick the app to send them with: mail, a chat app or a cloud
drive. The files stay on the phone until you do. If the phone app
crashed in the last week, `crash-log.txt` goes with them: when, on which phone and where in the code, without the
error's own words. The two logs hold times, battery levels and the age of each reading, but
no glucose values.

**With CareLink connected on the phone (from 0.1.46)** a third file goes with them, `carelink-log.csv`: every basal,
insulin and suspend entry CareLink sent, and what GlucoWatch did with it, with the reason when it left one out. A value
of a field GlucoWatch does not know is written only as `(number)` or `(text of 5)`. Event times are in UTC.
It holds your doses and basal settings with their times, for a week. It holds no name, login, serial number or sensor
glucose. **Record what CareLink sends**, in the same place, switches it off and on; switched off, it adds nothing more and what
it has goes after a week. If a temporary basal is missing in
the app, let the phone refresh while one runs and once after it ended, then share the logs. Signing in to another CareLink
account or clearing the cache deletes this file.

**Without the phone app, or with a watch before 0.1.45:** connect the watch to a computer over Wi-Fi debugging
([install-watch.md](install-watch.md)) and run `uv run scripts/watch_diagnose.py` from a clone of this repository.
It saves a zip on the computer that holds the watch's log (`fetch-log.csv`) and its system logs.

### Battery and processor use

If the phone's battery screen flags GlucoPhone (on Samsung: Device care, "High CPU usage"), do not put the app in
deep sleep: that stops the glucose alarms, background trials and the watch link. Look at what is switched on instead.

What each feature costs was measured on 15 December 2026 with version 0.1.38 on an Android emulator, reading a
public Nightscout-type record. The figure is seconds of processor time the app used in the window. An emulator is
not a phone and has no chip for neural models, so compare the rows with each other; they are not battery percent.

| What was on | Window | Processor time |
|---|---|---|
| App in the background, no trial, simple forecast | 20 min | 0.01 s |
| One trial, every 5 min (the default) | 20 min | 1.4 s |
| Three trials, every 5 min | 20 min | 2.0 s |
| One trial, every 30 s | 20 min | 7.7 s |
| Home open, Linear trend | 10 min | 1.9 s |
| Home open, KronLSTM (runs on the phone) | 10 min | 88 s |

- **The forecast model is the largest cost.** KronLSTM used about 45 times what Linear trend did on an open Home
  screen. That window began just after the app was installed again, so it includes loading the model once. Choose
  Linear trend on the Model tab when battery matters more than the forecast.
- **A trial at the default interval is cheap, and a second or third one adds little:** they share one read of the
  source. A trial at 30 seconds costs about five times one at 5 minutes and keeps a notification. Stop trials you
  no longer follow.
- **The first minutes after an install or update cost more** (59 s in a 10-minute window in this measurement),
  while saved history is read in.
- **A forecast worked out on a server is not an option in the app:** every forecast model runs on the phone. Such a
  model would cost the phone about one small request per reading; that is an estimate, nothing was measured.

Not measured: a real phone, glucose warnings checking in the background with KronLSTM, a shared trial that sends
to a server, and the screen itself, which usually uses more battery than any of the rows above.
