# The phone app and the Bluetooth link

Written on 2026-09-25, for the first version of `phone/` (after tag `v0.1.5`). The protocol is
in `core/src/main/kotlin/glucowatch/core/link/`, and its tests in `core/src/test/.../link/`.

The watch still works on its own. The phone app is optional and does two things:

- **Relay.** On the watch, the source **Phone app** reads the phone's readings, treatments, loop
  status and, if asked, a forecast from the phone's model. Then the watch needs no login and no
  internet. The phone reads G6 notifications, fetches from Dexcom Share, Nightscout or CareLink,
  or generates demo data. Additional
  insulin sources add pump/loop data to the selected CGM's trajectory (see [CareLink](carelink.md)).
- **Copy login.** With the source **Dexcom Share** or **Nightscout**, the watch can copy the
  phone's login instead of the user typing it on the watch. After that the watch fetches by itself.

## Local Dexcom G6 notifications

In GlucoPhone's **Connect** tab, select **Dexcom** and check **Use G6 notifications instead of
Dexcom Share**. Turn on **Quick Glance** in the official G6 app on the same phone. Tap **Allow
notification access**, enable GlucoPhone in Android settings, then return and leave the page: it saves and tests itself.
The next G6 notification update can take five minutes. Uncheck the box and save to return to Share;
the saved Share credentials are retained. Existing installs continue using Share by default.
On the watch, choose **Phone app** as the source. Notification mode cannot supply a login for
the watch to copy, and does not require Share, followers or internet access for glucose.
Any separately selected insulin sources still use their own network connections.

The platform `NotificationListenerService` receives notifications after Android grants access.
When the glucose provider changes, leaving the Sensor page asks whether to keep the glucose history already
on the chart or clear it. Keeping history carries only glucose points into the new provider's cache;
new readings then come from the newly selected provider. Treatments and connection state are loaded
again from the currently selected therapy sources. The switch uses the repository lock and account
guard, so a late Share response or notification callback cannot write into the new source.
That permission covers all apps, but GlucoPhone ignores everything except ongoing notifications
from the G6 US package and the eleven known regional G6 packages. It reads standard text extras
and visible text/content descriptions in custom Quick Glance layouts. Other notifications and
their text are not stored or logged. Only parsed glucose, its timestamp/trend, the G6 package
name and a generic status are stored privately; glucose is relayed to paired watches through the
existing encrypted link. No SDK, cloud service, accessibility service or Play Services is added.

Units come from explicit notification units, falling back to the G6 regional package, independently
of GlucoPhone's display units. Ambiguous values, known error/alert text, `LOW`/`HIGH` without a
numeric reading and unsupported layouts are rejected. Image-only arrows remain unavailable.
The parser does not extract numbers from arbitrary alarm prose or infer glucose from thresholds.
Only one G6 package is accepted at a time; changing sources clears that package binding.

History accumulates while enabled. Notifications themselves are not replayed: timestamps are Android's notification
post times, **not guaranteed sensor times**. Reconnecting the listener does not import existing
notifications or mark them fresh. Old/future posts and callbacks within a minute of the previous
sample are rejected. A G6 app that republishes stale glucose with a new post time cannot always be
detected, so the official G6 app remains the reference. When a Dexcom username and password are saved, a hole in this series is filled from Share on the next fetch: that is the history the official app uploads after the transmitter was out of range. Share failing does not remove the notification points. After ten minutes without a readable
update, the phone reports that notification data is stale. Source switches change the watch's
upstream identity. The phone either carries glucose history into the new source or clears it,
according to the user's choice; late callbacks cannot write into another source.

This option uses the public Android notification API, but G6 notification layouts are not a
stable Dexcom data API. Parser tests and emulator checks cover synthetic standard/custom layouts;
collection across real G6 versions, screen-off operation and battery restrictions needs hardware
verification. See [xDrip's companion-mode description](https://navid200.github.io/xDrip/docs/Follow/CompanionApp.html)
for the same general collection approach. This implementation is independent code.

## Why no Play Services

The usual phone–watch channel, the Wearable Data Layer, is part of Google Play Services. F-Droid
rejects that dependency, and it would contaminate every tag of this repo (see `AGENTS.md`). The link
uses only platform APIs instead: `BluetoothAdapter`, RFCOMM sockets and `javax.crypto`. The
phone and the watch are already bonded by Wear OS, so there is no scanning and no second system
pairing. The phone app has its own package id, `io.github.antonkulaga.glucowatch.phone`. The Data
Layer would need the same package name on both sides; RFCOMM does not.

## The exchange

The phone app runs a foreground service (type `connectedDevice`) that listens on an RFCOMM
service record, `PhoneLink.SERVICE_UUID`. The watch opens one connection per request and the
phone answers it. Each message is a 4-byte length followed by the body.

Protocol version 2 added the insulin kind, basal rate/percentage and duration to each relayed
treatment. Version 3 (0.1.9) adds the flag distinguishing a pump's percent of the scheduled
basal from Nightscout's percentage adjustment. Update the watch and phone together; a version mismatch shows an update message.
The service UUID and pairing keys are unchanged, so existing pairings survive the update.
Old four-field treatment caches still read as boluses/carbs, and eight-field basal caches remain readable.

| Request | When | Answer |
|---|---|---|
| `PAIR` | The user taps **Pair with phone** on the watch while pairing is open on the phone | The phone's id, public key and name |
| `SYNC` | On every watch refresh with the source **Phone app** | The last 24 h: readings, treatments, loop status, the phone's source name and its last error, and a forecast if the watch asked for one |
| `ACCOUNT` | The user taps **Copy login from phone** | The phone's source and login |
| `SENSOR` | After a refresh, while the watch holds recorded night beats (full build on a Galaxy watch, D43), one request per batch | How many beats the phone kept; the watch then deletes that batch |
| `LOG` | After a sync, at most once an hour, when the watch's refresh log has lines the phone has not had (0.1.45) | How many lines the phone kept; the watch then moves its mark past them |

`LOG` came in 0.1.45 without a version change, like `SENSOR`. The watch sends at most 128 KB of its newest
unsent lines; about a dozen lines an hour is under 2 KB. A phone app from before 0.1.45 answers "Unknown request",
and the watch keeps the lines and tries again an hour later. The phone keeps the lines in its private files beside
its own refresh log, a week at most, and they leave the phone only through **Share logs** in Troubleshooting.

The phone sends the whole day on every sync, which is a few kB. The watch merges the readings
into its cache while `LinkSnapshot.upstream` stays the same. `upstream` is a hash of the phone's
account keys and selected additional insulin sources. When the phone switches account or pump
selection, `upstream` changes and the watch replaces its cache
instead of merging. The watch's own cache rule still applies: `Settings.accountKey` is
`phone:<phone id>`, so a new pairing with another phone starts empty.

The phone merges what it holds from its glucose source and its additional insulin sources, so
one sync carries both: Dexcom readings next to CareLink boluses, basal and active insulin. With
the source **Phone app**, the watch offers no additional sources of its own. A CareLink extra on
the watch would have to take the phone's sign-in, which cannot live on both devices. When one of
the phone's sources fails, the sync still relays what the others returned; the watch shows the
phone's error but does not record it as a failure of its own network.

A sync makes the phone fetch, unless its last fetch is under 30 s old. When the phone already holds a reading less
than 4.5 minutes old, it answers with what it holds and fetches after the answer, so insulin that comes in with that
fetch reaches the watch with its next sync. Otherwise it fetches first, for at most 15 s from the watch's connection;
a slower fetch goes on for the next answer. The answer waits at most 3 s for the forecast
on its latest reading. If that is not done, the phone's last finished forecast goes in its place, when it was made from the reading before, at
most ten minutes earlier, by the same model and from the same sources (0.1.50, D54); the new one is finished for the next answer. The watch makes
no request of its own for it.

An earlier forecast is sent as a forecast whose first point is the reading it was made from; a current one starts after the latest reading.
The watch draws it from that start, paler, with its time in the app, until the second reading without a new one, a longer gap or another
account. Forecast alarms and stored accuracy checks never read it. A watch app before 0.1.50 leaves it out, since it takes only a
forecast that starts after its latest reading; the Garmin extras are never sent one. The phone's `answer` line in the refresh log says when an
earlier one was sent, and how often the model ran since the last answer, how long it waited and took, the app's processor time, the cores it
could use and whether the screen was on.

The phone works out its own warnings after the answer, or after 25 s. While the phone dashboard
is visible, it also checks for updates every minute and when reopened. This polling stops when
the dashboard is hidden. Glucose older than ten minutes is grey and labelled **STALE**; a
successful request does not make an old reading current. The watch waits up to 45 s for an
answer, which is enough for a Dexcom or Nightscout round trip.

After failures in a row the watch waits longer between tries, up to 15 minutes. When Android reports that the paired phone's
Bluetooth connection is back (`ACL_CONNECTED`), the watch asks at once instead of waiting that out: at most every five minutes, and not for a
connection it opened itself. There is no timer or polling for it, and nothing in the link looks at whether Android has an active network: the
`network` column of the refresh log is only a label, and an exchange over Bluetooth works with "none" in it. Why a phone in range sometimes
does not answer is not known. This shortens the wait afterwards. Checked by unit tests of the rule, not yet between two real devices.

The phone holds a partial wake lock from the moment it accepts a watch's connection until its answer is written,
at most a minute (`WAKE_LOCK`). Without it a phone in doze accepted the request and then slept: in one person's
refresh logs of 24 Dec 2026, in 140 of the watch's 158 "GlucoPhone did not answer" failures the phone did answer,
starting a median 48 s after the watch asked, after the watch had given up. With the wake lock (0.1.46), the same
person's log of 25 and 26 Dec 2026 has 6 such failures in 203 requests over 16 hours and no gap above 30 minutes; before
the update it was 308 of 505. Whether the six had no connection or no answer the log could not tell; its `link` column
now does. In the same person's log of 27 Dec 2026 (0.1.47), 139 of 366 tries got no answer, half of them within 21 s
of a new reading. The likely cause, read from the code and not measured on a phone, is that the answer waited for a fetch
from CareLink and for the forecast behind the phone's own warnings; the order above is the change made for it. The
phone's log now has an `answer` line for each request, with the time until its answer was ready.

## Night beats from the watch

The full build of the watch app records beat-to-beat intervals at night on a Galaxy watch, with Samsung's Health
Sensor SDK (`glucowatch-extra`'s `samsung-sensor`, D17 and D43). The F-Droid build has no recorder and shows no
setting. On the watch, **Settings → Night beats** is Off or Nights (default Nights): a foreground service of type
`health` runs from 22:00 to 10:00 local time, the continuous heart rate tracker only while the off-body sensor says
the watch is worn, and keeps intervals whose status is 0. The SDK gives intervals, not beat times, so each beat's end
is estimated back from the newest data point's time (`time_quality` estimated). The beats go to a file in the app's
storage, sealed into a batch each hour and when recording stops.

After each refresh with a pairing (whatever the watch's glucose source), the watch sends the sealed batches, oldest
first, one `SENSOR` request each, and deletes a batch only after the phone's answer. A phone out of reach, or one
from 0.1.40 or before ("Unknown request 8"), leaves them queued; about three weeks of hours are kept, the oldest
dropped first. The phone keeps each batch as `beat_interval` body rows of the source `watch`, one store member per
watch and batch id with the batch's content as its input, so a batch sent twice is kept once. The morning card
computes the night's HRV from those rows. The line under the setting says "recording", how much of last night was
sent, or what stops it (a permission, no Health Platform, Samsung's `SDK_POLICY_ERROR` without developer mode).

Permissions on the watch, all asked from the Night beats setting: `BODY_SENSORS` and `BODY_SENSORS_BACKGROUND` up to
Wear OS 5, `health.READ_HEART_RATE` and `health.READ_HEALTH_DATA_IN_BACKGROUND` on Wear OS 6, and
`FOREGROUND_SERVICE_HEALTH`; the background ones and the service come with the full build's library only. A debug
watch build makes an hour of synthetic beats for the emulators: `adb shell run-as io.github.antonkulaga.glucowatch
touch files/debug-beats`, then the next sync sends it. Not verified on a Galaxy watch yet.

## Pairing and encryption

1. Start on **either device**. On the phone, **Connect → Watch → Pair a watch** waits for three minutes and
   tells the user to open **GlucoWatch → Settings → Pair with phone** on the watch. On the watch,
   **Pair with phone** checks the phone, then retries automatically for up to three minutes while
   showing **GlucoPhone → Connect → Watch → Pair a watch** instructions. A phone that is not yet ready is
   retried; the user does not have to press Pair on the watch again after starting the phone.
   Allow Nearby devices on both devices and keep their pairing screens open. Both sides offer
   Cancel; a timeout returns to the start button. The phone still refuses `PAIR` outside its window.
2. The watch sends a SHA-256 commitment to a fresh P-256 public key. The phone answers with its
   own public key. Then the watch reveals its key, and the phone checks it against the commitment.
3. Both derive a key and a six-digit code from the ECDH secret and a hash of both ids and both
   public keys (HMAC-SHA256). Both screens show the code, and the user confirms it on both. The
   phone keeps the key only after its user confirms, and so does the watch.

Each watch attempt has an eight-second budget across bonded devices, with a two-second pause
before retrying. Success ends retries; cancellation or closing the watch settings screen closes
the in-flight socket. Retries rotate the first bonded candidate so an unavailable old phone
cannot block the current phone indefinitely. The phone reports Bluetooth/permission/startup
problems in its pairing screen. A cancelled or restarted phone window rejects late handshakes,
and another request cannot replace a code already being compared. Expiry also stops an unpaired
phone's listener when the activity is not visible. The service UUID, message format and saved
pairing keys are unchanged; no Data Layer or new discovery permission is needed.

The commitment comes first so a device in the middle cannot choose keys that make the two codes
match. It would have to guess the code, a one-in-a-million chance per attempt.

Each later request and answer is AES-256-GCM under that key. The authenticated data binds each
message to its direction, its kind and the watch's id. Each request carries a fresh random
challenge, and the answer must return it. A replayed or reflected message therefore fails.
Error answers are not encrypted. They carry only text such as "Pair them again".

The keys are in app-private storage on each device, as the settings are (`allowBackup` is off
in both apps). Forgetting a watch on the phone removes its key.

## Permissions

| | Watch app | Phone app |
|---|---|---|
| `BLUETOOTH_CONNECT` ("Nearby devices") | Asked when the user pairs, copies a login or saves with the source **Phone app** | Asked when pairing, or on startup if a watch is already paired |
| `BLUETOOTH` | Not needed: minSdk 33 | API 29–30 only (`maxSdkVersion="30"`) |
| `FOREGROUND_SERVICE_CONNECTED_DEVICE` | – | For the listening service |
| `POST_NOTIFICATIONS` | – | For the service's notification. Optional; the service runs without it |
| `CAMERA` | – | Not declared. A meal photo is taken by the phone's own camera app through a `FileProvider` |
| `health.READ_HEART_RATE` | – | Optional, foreground only, Android 14+. Never relayed or uploaded |

## Forecast on the phone

The watch's forecast setting gets a choice **Phone app model** (`PhoneLink.MODEL_ID`) when its
source is **Phone app**. The phone then runs the model chosen in its own settings, from
`Predictors` or a user-imported ONNX model. The latter stays in the phone's app-private storage;
no model is bundled, fetched automatically, uploaded or sent to the watch. The source-only
interpreter in `core/` accepts a single float32 input `[1,12]` or `[1,24]` of five-minute
glucose values in mg/dL, oldest first, and a single float32 output `[1,1..24]` of future
five-minute mg/dL values. Supported operators are Gemm, MatMul, Add, Sub, Mul, Relu, Sigmoid,
Tanh, Identity, Flatten and Reshape. Other ONNX graphs are rejected on import.

A model comes from one of two places, and only when the user asks for it:

- **A Hugging Face repo.** The repo id on its own is enough (`owner/model`, or `owner/model@rev`);
  a repo page, a `tree`, `blob` or `resolve` link works too. `HuggingFaceModel` in `core/` turns
  what was typed into `https://huggingface.co/api/models/<repo>/revision/<rev>`, the app reads
  that listing, and the repo's `.onnx` files are shown for the user to pick from. Only then is a
  file downloaded, over HTTPS, following Hugging Face's redirect to its file storage. A `resolve`
  or `blob` link to one file skips the listing, so a repo whose listing is unavailable still
  works. The **Hugging Face access token** field allows private or gated repositories that the
  user's account can read. **Save model settings** keeps the address and masked token in private
  phone settings; **Find .onnx files** saves them too. The token is sent only to the HTTPS origin
  `huggingface.co` (the default port or 443), never to file-storage redirect hosts, Dexcom,
  Nightscout, or the watch. A `tree/main/onnx` link limits the chooser to the `onnx/` directory.
- **A file on the phone**, through the system document picker.

Either way the model is loaded and checked before it replaces the one already stored, is capped at
10 MB, and lives only in `filesDir`. A new bundled model still belongs in `core/` as source and
implements `GlucosePredictor`. The watch shows the
phone's forecast when it starts from the latest reading, or for one more reading while the next is late. Otherwise
it shows "No fresh phone forecast". The choice **Loop (Nightscout)** also works through the phone,
because the phone relays the loop status.

`HF_TOKEN` (or `HUGGINGFACE_TOKEN`) and `HF_MODEL_ADDRESS` in `.env` supply phone settings only
in debug builds. The token seeds both model pickers, which remain independently editable.
Rebuilding with changed model defaults reapplies them to an installed debug app; unchanged
defaults preserve edits made in the app, including an intentionally blank token.
Release defaults are empty, as with the source credentials. Adding a token does not expand the
source interpreter's supported graphs: the GlucoseDao CITRAS, INPAINT-CITRAS, NF-TFT and CITRAS-FM exports
require a full ONNX runtime and different feature layouts. They currently fail phone import.
See [prediction.md](prediction.md) for the local inference comparison and its restrictions.

## The phone screen

The scrollable bottom navigation is defined in `phone/…/PhoneNavigation.kt`: **Home**,
**Connect**, **Model**, **Analysis**, **Alarms**, **Workouts**, **Export** and **About**.
Screens are built in code with Android views. **Connect** groups **Sensor**, **Pump** and
**Watch**; pairing is under **Connect → Watch → Pair a watch**.

**Home** shows readings, trends, history and treatment context. **Model** selects or imports
a forecast. The other destinations open their corresponding analysis, alarm, workout,
export and app-information screens. User setup starts in [usage.md](usage.md).

The chart is `GlucoseChartView`, a plain `View` drawing on a `Canvas`, in the style of the
GlucoseDAO logo: readings are ball-and-stick atoms — a coloured ball with a dark core — strung on
bonds. Gaps longer than 20 minutes are left open rather than bridged, the forecast is dashed in
grey because it is a guess and not a measurement, and logged meals hang off the chain.

Both apps use `core/…/GlucosePalette.kt`, with role aliases in their `Brand.kt` files;
the face repeats its values in `watchface/src/main/res/raw/watchface.xml`. Keep palette
changes consistent with the [repository UI rules](../AGENTS.md#simulators-and-screenshots).

## History

The chart follows now until it is dragged. Drag sideways to go back, fling to travel further,
pinch to show between 1 and 48 hours, tap to read one moment (time, glucose, heart rate, insulin
and carbs there), and double-tap or **Now** to come back. Midnight is marked and labelled with the
day, and the day being shown sits in the top corner.

A solid grey **Now** line marks the current time, independently of the newest reading. The live
view leaves at least ten minutes of space after now, including when no forecast is available.
Missing readings break the glucose curve after a 7.5-minute interval (a five-minute sample plus
jitter allowance). Faint red shading runs from the first expected missing sample until readings
resume, or until now for an ongoing gap. It is labelled **No readings**, since the chart cannot
distinguish a sensor signal loss from a missing cloud or phone update. Tapping the shaded period
shows that it has no readings instead of snapping to a nearby glucose value.

**30 min change** compares the latest fresh reading with the actual reading nearest thirty
minutes earlier, within five minutes. It never substitutes an hours-old reading or interpolates
through a gap. When both endpoints exist, their difference is shown even across a gap, with
**Gap in data** underneath. Without a suitable baseline it says **Need 30 min history**; with
stale current data it says **No recent data**. A comparison more than a minute away from thirty
minutes reports its actual interval underneath.

The phone keeps 14 days (`PhoneRepository.HISTORY_HOURS`), through `SourceSync(retainMs = …)`;
the watch keeps its day, the default. Dexcom Share only ever serves the last 24 hours, so a Share
user's longer history builds up fetch by fetch, from the day the app is installed. Nightscout's
first run backfills up to five days, as much as one request returns. The phone still sends the
watch only its last 24 hours, so the Bluetooth message is the size it was.

## Heart rate

The current heart rate is always in the header: a red heart and the bpm, greyed when the newest
sample is more than 30 minutes old. The row under the meals adds or removes a heart-rate track on
the chart: a thin red line across the top of the plot on its own bpm scale, so glucose keeps the
full height. It reads Health Connect (Android 14 and later) in the foreground only, and nothing
is relayed or uploaded. Demo data has its own synthetic heart rate
(`DemoData.heartRate`), so the demo shows both with no watch and no Health Connect.

## Insulin

Insulin comes from two places. From Nightscout: the treatments the loop or Careportal recorded,
and the loop's insulin and carbs on board. From the phone: **Log insulin** records a basal or bolus dose here,
which is the only insulin a Dexcom Share user has, since Share carries glucose only. On the chart
a bolus hangs from the top as a white atom with its units; a dose the loop gave on its own is a
smaller grey atom. The line under the chart shows insulin and carbs on board, while the loop's
report is under 30 minutes old, and the last bolus. Basal events have a separate row of square
markers with U for doses and U/h (or percentage adjustment) for temp basal settings. The latest
basal event appears with its age below the chart. Logged doses stay on the phone; basal doses
are excluded from "last bolus". Previously logged doses keep their original bolus classification.

A temporary basal is a grey sector over the time it ran, on the phone and the watch: plain when raised, hatched when
lowered, hatched close at 0 %, with "▲ 130 %" or "▼ 60 %" in it. What is still to come is fainter. A pump stop that is
not a temporary basal has no sector yet.

## Meals

Home can log what the user ate: **Food**, in the row under the chart, offers **Take a photo**, which opens
whatever camera app the phone has, **Choose an image**, which opens the system's photo picker (no storage
permission; the app copies the one picked image into its own files), or **Without a picture**. It then asks
for the carbohydrates and an optional note. The entry appears on the chart as a
marker on the curve with the grams and a thumbnail of the photo.

The app declares no `CAMERA` permission. It hands the camera app one private file through a
`FileProvider` limited to `filesDir/food/` (`res/xml/file_paths.xml`), and `android.hardware.camera`
is `required="false"`, so a phone with no camera still logs carbs. The photo is scaled down to
640 px and re-encoded before it is kept.

Meals and logged insulin are health data and stay on the phone: they are not relayed to the
watch, not uploaded, and not written to Nightscout. Nothing expires: an entry and its photo stay until the
person removes them, and every field is also kept in the phone's track store (D19). Screenshots of a real meal log are the user's health
data; do not publish them.

## Stores

- **F-Droid.** The phone app is a third package, with its own fdroiddata merge request and
  `subdir: phone`. `(cd phone && ../gradlew assembleRelease)` leaves one APK,
  `glucowatch-phone-release-unsigned.apk`. It reads Dexcom Share, so it needs the same
  `NonFreeNet` anti-feature as the watch app. Demo data keeps it usable with no account. Its
  store text is in `phone/fastlane/`. That directory sorts after the root `fastlane/`, so its text
  wins for this package, but the root screenshots still show on its page (see
  `docs/store-publishing.md`).
- **IzzyOnDroid, Obtainium.** They distribute the signed GitHub release APK, like the other two.
- **Google Play.** Copying the login moves the password input to the phone, which is what rule
  WO-P6 asks for. A Play build would also have to remove the login fields on the watch.

## What is verified

- `:core:test` covers pairing (same key and code on both sides), sync and copying a login over
  in-memory pipes, and the refusals: pairing that is closed, an unknown watch, a wrong key, a
  watch that reveals another key than it committed to, and tampered messages.
- Each module's release build, started inside the module as F-Droid does, leaves one APK.
  `fdroid scanner` 2.4.5 finds no non-free classes and no extra signing block in the phone and
  watch APKs.
- On an AOSP phone emulator (API 36, no Play Services), the app shows demo data, asks for Nearby
  devices only when pairing starts, and runs the listening service as a `connectedDevice`
  foreground service.
- On a Wear OS emulator, Settings offers the four sources, asks for Nearby devices, and reports
  when no phone answers. Dexcom Share and Nightscout still fetch through `SourceSync`.
- On a 1080 × 2340 phone emulator, the companion dashboard and its source, model and watch tabs
  were captured with Demo, Dexcom Share and Nightscout (`scripts/phone_screenshots.py`). The
  optional heart-rate card uses platform Health Connect on Android 14+ with foreground permission;
  the emulator has no heart-rate samples.
- Between two emulators (2026-10-15, emulator 37.1 on Linux, `glucowatch_phone` API 36 and
  `glucowatch_gw6c` Wear OS 6): the Bluetooth bond, the GlucoWatch pairing and syncs over RFCOMM,
  with the watch showing the phone's Nightscout readings. Before the fix described under
  [Two emulators](#two-emulators), one sync in three got through; after it, ten in ten.
- On 2026-12-10, the Windows software-graphics launchers built and opened both demo apps
  on `glucowatch_phone` (API 36) and `Wear_OS_Large_Round` (API 37). The paired script
  compared/confirmed matching system codes, but the Bluetooth bond did not complete.
  This combination did not reach the apps' pairing/sync stage. The phone's current
  **Connect → Watch → Pair a watch** navigation was separately verified. Standalone
  demo testing works on both; the Linux paired result above does not establish that
  every Windows/system-image combination will bond.
- On 2026-11-04 the owner confirmed that pairing, syncing and copying a login all passed
  between their physical phone and watch. This is an owner-reported hardware check; the
  0.1.18 forecast adapter's automated native tests run on the desktop CPU. Emulator results
  alone do not establish radio range or Samsung background/battery behavior.
- From 2026-12-28 20:34 to 2027-01-02 00:25 (Romania time), Livia's watch log on 0.1.50 to 0.1.53, a Galaxy S22
  Ultra (SM-S908B, Android 15) with her watch, power saving on throughout and Doze on in 769 of 1,241 refreshes: the
  watch got an answer in 1,155 of 1,241 refreshes (about 93 %), in a median of 4 s (at most 25 s), and every answer
  carried a forecast. Of the 86 misses, 50 were the phone not answering (spread over the days, at most 6 in an hour),
  25 the G6 notification showing no number, and 11 CareLink network errors on the phone. One G6 app version only.

## Two emulators

`uv run scripts/run_paired.py` opens the phone and watch emulators bonded and paired (see
[development.md](development.md)). Both connect to the SDK's netsim, a virtual Bluetooth radio
shared by every emulator on the PC, so the watch AVD finds the phone AVD and bonds with it the
way a watch bonds with a phone. The script then pairs the apps through their own screens and
confirms each code on both devices only after checking that the two match.

The first test found a bug that real devices share: the phone closed the connection right after
writing its answer, and Android dropped the answer while it was still queued in the Bluetooth
stack. The watch then read the end of the stream and reported that GlucoPhone did not answer.
`LinkService` now keeps the connection open until the watch, which closes as soon as it has read
the answer, hangs up.

One state needs a reset. If the phone forgets the watch, the watch keeps its key for the phone:
it leaves the phone out of its scan and fails a pairing the phone starts ("incorrect PIN or
passkey"). Wear OS has no Forget for its phone and the watch image is a user build without root,
so a reset of the watch AVD is needed **only for this asymmetric-bond state**. A reset deletes
that virtual watch's apps, credentials and pairing. Use the watch emulator's **Settings → System →
Reset**, then close it and rerun `uv run scripts/run_paired.py --demo`. Preserve the Windows
software-graphics settings from the [development guide](development.md#5-build-and-open-the-app);
do not start an unconfigured emulator command as a reset shortcut. The script never makes
either side forget the other, and identifies this state before asking for a reset.

## Known limits

- The watch has to be within Bluetooth range of the phone. When the watch uses Wi-Fi or LTE
  without the phone, the source **Phone app** shows an error and the watch keeps the last readings.
- Some phone makers stop foreground services to save battery. If syncs stop, exempt GlucoWatch
  from battery optimisation on the phone.
- The watch tries each bonded phone when pairing, and only the paired phone's address afterwards.
  A new phone needs a new pairing.
