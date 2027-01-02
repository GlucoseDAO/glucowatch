# Export files

GlucoPhone exports from **More → Export data**. Everything is chosen on one screen, and the button at the bottom says what a tap will do.

- **Dates:** **Start**, **End** and **Days**, 1 to 90 days. Change any one and the others follow. The end is yesterday, the last full day, unless you choose an earlier one.
- **What:** **Pump and sensor**, **Pump** or **Sensor**.
- **Files:** **PDF**, **CSV** or both. At least one is needed.
- **The button** names the report, for example **Make 30-day report**. The note under it says which days are already complete on the phone and what is downloaded now, with the dates.
  - **Dexcom Clarity** is read once for all the days of a new report, also where every reading is there, unless you tap **Use the data I have** on its download page. The button is there when every day of the sensor is complete on this phone. The export goes on with its next step, the pump's page if that is still due, and the finished report says that the Dexcom download was skipped. Clarity is read because food, insulin, illness and other notes can be added in the Dexcom app days later. The report says how many notes are new. A note already stored is not added twice. One that is not in the file Clarity gives now stays in the report, and its `detail` in the CSV says so. A file you share or pick yourself is added, and never counts as what Clarity has now.
  - **CareLink** is asked only for days that are not complete. Days that fit into one download come together, with the complete days between them, so you sign in as few times as possible: CareLink gives up to 30 days at once, Clarity 90. A day that a downloaded file covers from beginning to end is not asked for again, even when a gap is left in it. A day the file does not reach is asked for the next time.
- **Show days on this phone** opens a calendar of the stored days. The more of a day is there, the stronger its green: a grey frame alone is a day with nothing stored, the strongest green a complete day. A day counts as complete from 80 % (below). One that is not shows its percentage and a red letter for what is missing, **P** pump or **S** sensor. Tap a day to read how much of it is there, when CareLink and the Dexcom notes were last downloaded for it, its sensor gaps, its heart rate and its workouts. For a CSV file from another folder, tap **Add one file from another folder** in **About → Files & storage**.
- **Your downloaded files are added by themselves** (Android 12 or newer). Set your browser to save in **Downloads/GlucoPhone/Raw** and allow that folder once in **About → Files & storage**. See [the GlucoPhone folder](#the-glucophone-folder).
- **While it is made**, the screen says which day is being read, drawn or written, for example "Drawing the PDF, day 12 of 30…", with a bar for the whole report. The history is read one day at a time, so a long report does not have to fit into the phone's memory at once.
- **More options** has **Use only what is on this phone** (no sign-in, with the day the Dexcom notes were last checked), the workouts, downloading every day again, and three months at once.

**What complete means.** A day is complete when at least 80 % of its 24 hours is there, for each source by itself: sensor readings no more than 7.5 minutes apart, and pump records with no silence over 12 hours inside a downloaded file. Pump events that came over the live connection count only where they follow each other within 30 minutes, since a few single boluses do not show that the whole day was read. Tap a day in the calendar to read its sensor gaps over 30 minutes. Heart rate, workouts, steps and meals never count toward it.

**What stays on the phone.** Downloaded and imported files are added to the stored data. They also fill the holes in Home's chart, for as far back as it reaches (14 days): the live readings stay as they are, and the forecast, the alarms and the watch do not use them. The chart reads the stored data when the app opens and after an import, not on a timer.

Workouts come in through **More → Workouts**, which also makes a report of single workouts. See [Workout imports](workouts.md).

**Days saved under earlier settings.** The history belongs to the connected sources, so changing one (reading Dexcom from the G6 app's notifications instead of your login, handing CareLink to the watch, another login) starts a new one. When **Export** or **Storage** opens, the app looks for days that this phone saved before such a change:

- Days whose readings or boluses agree with the present ones of the same time are added by themselves.
- When there is nothing or too little to compare, the Export screen asks once whether these days are yours, with their dates.
- When their values contradict the present ones, the question says so and that they may be another person's. They are never added without your word.
- Days you left out are not asked about again, and are never added by themselves, also when newer days agree with them. They stay under **More options → Days saved under earlier settings**, and in **About → Files & storage**.

The days are copied: the earlier files stay on the phone as they were. Corrections and deletions made in the earlier history come with them, and what you deleted from the present one stays deleted. **Share logs** says how many days each earlier history has, from when to when, without accounts, addresses or readings.

## The GlucoPhone folder

The phone reads new Dexcom Clarity and CareLink CSV files and new workouts (FIT, GPX or TCX, also packed as `.gz`) from **Downloads/GlucoPhone/Raw** and the folders in it, which the app made itself. It does not matter who put a file there: a browser, or you with a file manager. It looks when **Export** or **About → Files & storage** opens or comes back to the front. There is no timer and nothing runs in the background for this.

- **Once, in one place:** open **About → Files & storage** and tap **Allow the GlucoPhone folder**. Android opens the folder; tap **Use this folder**. Export and Workouts have no choice of their own; they lead there when the folder is not allowed yet. A permission for another folder is used only while an export waits for its files, as before.
- **One folder for everything.** Only **Downloads/GlucoPhone/Raw** itself is accepted, nothing above it and no folder in it; Dexcom, Medtronic, Strava and any other folder in it are found from there. If an earlier version was given only a part, such as Raw/Strava, the screen says so until you allow Raw.
- **Import all unused files** on the same page reads every file of the folder again, also those that were left out, could not be read or were read by an earlier version, and adds what your data does not have yet. Nothing is added twice.
- **A whole Strava archive** (`.zip`) in the folder is offered as a button in Files & storage, since it can hold years of workouts.
- **Whose file it is.** A workout says nothing of whose it is, so the first one is asked about; your yes holds for the later ones. A CSV file is added by itself when its sensor readings or boluses agree with the stored ones of the same time. When there is nothing to compare, the app asks once whether the files of this folder are from the same person as the data on the phone; another account or CareLink login asks again. When the values contradict the stored ones, or too few of the same time agree to tell, the app asks about that file each time. An answer holds only for the accounts and the folder it was asked for. Files you leave out stay in the folder and are not asked about again.
- **Dates** that can be read as day/month or month/day are asked about, unless the format of your CareLink files is known.
- **What it did** stands at the top of **About → Files & storage**: the folder that is allowed, and for each folder in it how many files there are, how many were added, and why the others were not. Every look, added file, waiting file, skipped file and failure is a line in **Share logs**, without names of files, addresses or readings.
- Nothing is copied, moved or deleted: the file stays where the browser saved it.

The check compares every day that both have, and one day that contradicts is enough to ask. After you said that the folder is yours, a file with nothing to compare is added: one of other days, or with another kind of data than the stored one. Such a file of another person is not noticed.

## Historical downloads

The days to download are joined into the longest stretches a site gives at once: 30 days for CareLink, 90 for Clarity, newest first. CareLink comes first. When a page has given its file it closes, the file is added to the stored data, and the next page opens by itself. A page you close is where **Continue** starts again; what came before it is kept and not asked for twice, also when Android closed the app behind the page. A file that holds none of the days asked for is refused with the reason. After the last file the PDF and CSV are made, and the result says which days are still not complete and names the sensor gaps. A save that fails keeps the collected data, so it can be tried again. You can leave the screen while the files are made: a notice says so, the work goes on, and the result waits for you in GlucoPhone. Only when Android ends the whole app does the report have to be made again, from the **Make report** button.

- **Target interval:** before each external site opens, a prompt shows the exact inclusive dates and offers Copy dates. The app portal screen keeps the interval pinned above changing status text. Users still select those dates on the provider site.
- **Sign-in and dates:** you press sign in, solve any captcha and choose the dates on the provider's site yourself.
  - **Dexcom Clarity:** if GlucoPhone holds your Dexcom login (Connect, Dexcom Share), it fills it in on Dexcom's sign-in. Choose **Email or username**: the name is filled in. On the next page the password is filled in, if the page shows the account whose login GlucoPhone holds; for another account you type it. A field you change or empty yourself is left as you made it. Each is used only on its own step, at the exact sign-in address of your region over HTTPS: the name at `signup.dexcom.*`, the password at `keycloak-prod.dexcom.*`. If Dexcom changes its pages, the fields stay empty and you type the login.
  - **CareLink Personal:** if you typed your CareLink Personal login into Connect, Pump (**CareLink login for reports**), the username and the password are filled in on CareLink's sign-in; you solve the captcha and press Sign in. They are used only at `carelink-login.minimed.com` for a US account and `carelink-login.minimed.eu` otherwise, over HTTPS, and the password only beside the saved username. The login stays in the phone app's private storage; it is not sent to the watch, exported or logged. Empty both fields and save to remove it. CareLink Personal uses the patient's own account, separately from the live CarePartner connection, which keeps a sign-in token only. Reports on one phone are for one person: after you change the CareLink name, the app asks before the next report whether it is still the same person, also for a report from stored data, and drops a report you had not finished. After a changed or removed name the page signs the earlier account out. It cannot see whose file you import by hand or download in another browser.
  - Export never presses sign in, chooses portal dates or requests a sharing code.
- **Regional portals:** CareLink opens `carelink.minimed.com` for US accounts and `carelink.minimed.eu` otherwise. Clarity follows the configured Dexcom region: `clarity.dexcom.com` (US), `clarity.dexcom.eu` (International), or `clarity.dexcom.jp` (Japan).
- **Managed downloads (default):** sensor/pump sites open in the app-owned portal, independent of the preferred browser or an older saved Chrome preference. CSV responses are captured from the signed-in page, archived directly in the provider folder and handed back only after saving succeeds. The portal finishes before the next provider opens. Manual sign-in and date selection are unchanged. Portal errors offer an explicit external-browser fallback rather than launching it automatically.
- **External browser fallback:** this is optional for authentication or device compatibility. Browser downloads still belong to the browser and can land in its configured Downloads location. Share/open the CSV with GlucoPhone, or return to select it, to archive a provider copy and continue. The app requests a non-history Custom Tab; it cannot change another browser's download setting or forcibly close an unrelated tab. Strava Google sign-in continues to use Chrome.
- **Automatic folder import (Android 12+):** allow **Downloads/GlucoPhone/Raw** in **About → Files & storage** (category subfolders are included; Exports is excluded) in device storage, and set the browser's download location to that same folder. Android does not permit a grant to the root Downloads folder. This setup is remembered. A temporary **Collecting export downloads** foreground notification keeps collection runnable while the browser owns the screen; ordinary cached apps can be frozen by Android. It stops after collection or cancellation and does not start at boot. New CSVs are checked twice per second; accepted files return to the export task and open the remaining source. GlucoPhone requires stable file metadata, matching Android media-index size/time, no pending/partial flag, a valid CSV and selected events in the requested dates. It does not scan files before the index matches: a read can itself trigger indexing. This avoids treating a briefly stalled, open transfer as finished. These checks cannot certify a provider's successful server response; check coverage before saving. Unsupported providers or files Android has not indexed require the handoff below.
- **Open/Share fallback:** **Open** or **Share** the downloaded CSV with **GlucoPhone**. Android grants access to that file, and the portal tab in the app's task closes. Alternatively, close the browser tab: the Downloads file picker opens directly. Select the CSV once; there is no second browser-choice step. Android 10–11 use this handoff.
- **Browser availability and embedded capture:** the Chromium WebView test shell is not a downloading browser. Install a full browser on an AOSP emulator. Without one, GlucoPhone uses the embedded portal, with Desktop site, Fit to screen and pinch zoom. Its origin-restricted script retains blobs from short-lived windows/iframes, captures original fetch/XHR responses, and preserves Clarity export form POSTs. It never reads login fields or replays authentication as an unrelated native GET. A failed capture or renderer automatically switches to a full browser when available. Downloads are limited to 20 MB and CSV headers are checked.
- **Visible files:** embedded captures and CSVs selected through the portal's picker are saved in **Downloads/GlucoPhone/Raw/Dexcom** or **Raw/Medtronic** before import. Browser originals remain in that browser's configured download location. The phone header's **Downloads** button and completion screen's **Open Downloads** open that specific folder. The completion screen offers **Open PDF** and/or **Open CSV** for the files actually saved. PDFs open in the built-in viewer; CSV uses an installed spreadsheet or text viewer. Files shared directly from a browser or read from the granted folder are imported privately without moving their original. Scoped storage requires an explicit folder, file selection or Open/Share grant; GlucoPhone does not request broad file access.
- **Next device:** the CSV's actual headers identify CareLink or Clarity, independently of which portal was open. Accepted files close the embedded portal or app-task Custom Tab and advance to the remaining source. Duplicate files do not reopen completed sources. Unreadable timestamps, an unselected source or an empty selected interval block advancement. Missing-day checks still run before final export.
- **Date order:** CareLink format detection examines every CSV date, including rows outside the requested interval. Dates after the 12th or an unambiguous selected interval distinguish day/month from month/day. The format is remembered privately per account. Only a new account's genuinely ambiguous file needs a one-time confirmation; year-first dates (`yyyy-MM-dd` and `yyyy/MM/dd`) and identical day/month values do not overwrite the learned format. Semicolon exports, decimal commas and CareLink's repeated device tables are supported.
- **Use phone cache:** explicitly uses already stored readings/events, supplemented by files imported during this export. The live cache keeps 14 days; Share/CarePartner recent requests provide roughly a day. A saved CarePartner token is not used to backfill the portal's history.

Pending historical CSVs stay in app-private storage, separate from live source caches. An account-bound checkpoint, including every selected activity ID and both format choices, lasts up to 24 hours, so Android reclaiming the app while a browser is open preserves every native file, its date format, completed chunk and requested interval. Native chunks are merged by internal event identity, with overlapping events retained once. A duplicate file or new events outside the current target cannot advance collection. Account/region changes discard it; successful export or explicit cancellation clears it. Application backup is disabled. Temporary portal files are deleted after parsing or activity destruction. Downloads originals are never deleted by import. Final output goes to **Downloads/GlucoPhone/Exports/CSV** and **Exports/PDF**, with a separate system save dialog per selected file as a fallback. Saving one format never silently skips another. The built-in offline PDF viewer opens saved reports, including files opened from Android Files; no third-party PDF app is required. CSV and FIT source copies use **Raw/Dexcom**, **Raw/Medtronic** and **Raw/Strava**. App-owned files in the previous flat GlucoPhone folder are migrated into these categories while retaining their MediaStore URIs. Browser originals are not moved or deleted. Identical CSV imports reuse their archived copy. WebView cookies stay in private WebView storage; external-browser sessions belong to that browser. GlucoPhone does not save a password you type on a provider's page.

CSV glucose stays mg/dL. Meals logged on this phone, with their photos and notes, heart rate, steps, night heart rate variability and resting heart rate are in **Sensor and pump** exports only. None of these counts toward how complete a sensor or pump day is. Sensor-only exports retain Clarity food logs and sensor annotations while omitting pump events and sensor-entered insulin. Pump-only exports omit sensor readings, calibrations and meter readings. Combined exports preserve both sensor series when provided, separately labelled. The file is an event table; it does not interpolate readings or invent matching timestamps.

Times in the CSV are corrected with the same whole-hour pump clock shift as the chart. `time_utc` is UTC. `time_local` is that instant in the phone's time zone at the moment of export. Join and sort on `time_millis` (Unix epoch milliseconds). Do not parse `time_local` as UTC.

**Files from another time zone.** Clarity and CareLink files give local times and no time zone. From 0.1.55 the app works out their real time each time it reads them, and changes nothing it stored:

- **Dexcom:** by the time zone the phone noted in those days, else by the same readings collected live. On the day of a journey each reading is compared on its own.
- **CareLink:** only where at least three doses of a day are the same ones that were read live. A pump's clock does not follow the phone.
- Between two matches that agree, the times between them are moved too: over at most 12 hours for Dexcom and two days for a pump. Before the first match and after the last one nothing moves.
- The report says what was moved and by how much. Where nothing could be compared it says "time difference unconfirmed. No adjustment made."
- Not solved: when you fly west, one hour comes twice in Dexcom's file, and some readings of that hour may stay unsure.

One sensor reading often reaches the phone three ways: in the file, from Dexcom Share and from the notification, some seconds apart. The report counts it once. The CSV keeps every row.

The file is UTF-8 with a byte-order mark, so Excel opens the encoding correctly. Decimals use a dot. A comma, quote, or line break inside a cell is quoted by the usual CSV rules, and quotes inside a cell are doubled. A cell that would otherwise start with `=`, `+`, `-`, or `@` is prefixed with an apostrophe so a spreadsheet does not treat it as a formula. An empty cell means the field does not apply. A `0` is a real zero.

This is health data. A CareLink payload can include a pump serial number and the name on the account. Keep the file private. The PDF says the same. None of this is a medical device, and none of it is a Dexcom Clarity report: the arrangement is the familiar one, the numbers are computed here.

## What every field means

This part is for anyone reading a report. The sections after it hold the finer rules, for people who compute with the file.

**An empty cell or a dash (`--`) means the app has no such value. It never means zero.** A `0` is a real zero.

### In the PDF

| What you see | Unit | What it means | Where it comes from |
|---|---|---|---|
| Average glucose, Mean glucose | mg/dL | The average of all sensor readings | Calculated from your sensor |
| Standard deviation | mg/dL | How far readings usually are from the average | Calculated from your sensor |
| GMI | % | The HbA1c that this average glucose usually goes with. Not a laboratory result | Calculated from your sensor |
| CV | % | The standard deviation as a share of the average: how much glucose varies | Calculated from your sensor |
| Time in Range | % | The share of readings below 54, 54–69, 70–180, 181–250 and above 250 mg/dL | Calculated from your sensor |
| Coverage | days | Days with any data, out of the days asked for. A counted day can still have gaps | Counted from your files |
| Bolus | U | Insulin the pump recorded as delivered for a meal or a correction. Red | Your pump |
| Basal, recorded | U | Background insulin the pump recorded as delivered | Your pump |
| Basal, calculated from rates | U | The rate your pump was set to, multiplied by time. Used when the file has rates but no delivered amounts. Blue | **An estimate** |
| Estimated total insulin | U | Recorded bolus plus calculated basal | **An estimate** |
| ISF: black circle and pale step | mg/dL per U | How far your pump assumes one unit lowers glucose. The circle is the setting recorded when the pump's bolus calculator was used, the step holds it for up to 24 hours | A pump setting |
| ICR: black circle and pale step | g per U | How many grams of carbohydrate your pump assumes one unit covers | A pump setting |
| ISF and ICR: blue diamonds | as above | What glucose actually did after a bolus or a meal. A hollow diamond is an early estimate | **An estimate by the app**, not a pump setting |
| Food circle, for example `42 g · app` | g | Carbohydrates logged at that time. P is the pump, S the sensor's app, `app` this phone | As the letters say |
| Heart rate | beats per minute | The average of each minute. The line breaks where the wait between two samples is more than twice the usual one that day | Your watch, Health Connect or an imported file |
| Meal photo and name | | The first photo of the meal, and what it was called | Logged on this phone |
| Carbohydrates: *typed by hand* | g | You entered the number | You |
| Carbohydrates: *matches a photo estimate* | g | A food model read the photo, and the saved number is within half a gram of an answer or of their average | **An estimate** |
| Carbohydrates: *differs from photo estimates* | g | A food model read the photo, and the saved number is not one of its answers, usually because you changed it | Usually you |
| Carbohydrates: *photo estimate, no answer kept to compare* | g | The number began as a model's, and the meal did not keep the answer, so the app cannot compare them | **An estimate**, perhaps corrected |
| Models said | g | Each food model's own answer, before any correction | **An estimate** |
| Fat, protein, energy, weight | g, kcal | What else is known of the meal | You or a food model |
| Note | | Your words about the meal. The private comment on a meal's page is never exported | You |
| Grey area | | An imported workout | Your workout file |

### In the CSV

One row is one event, so most cells of a row are empty. `source` says who recorded it and `kind` what it is. New columns are always added at the end.

| Column | Unit | What it means | Filled for |
|---|---|---|---|
| `time_utc` | | Time in UTC | Every row |
| `time_local` | | The same moment in the phone's time zone | Every row |
| `time_millis` | ms | The same moment as a number (since 1970), for sorting and joining | Every row |
| `source` | | Who recorded the row, see the table below | Every row |
| `kind` | | What the row is, see [`kind`](#kind) | Every row |
| `glucose_mgdl` | mg/dL | Sensor glucose of 40 or more | Sensor readings |
| `trend` | | Direction of the arrow (`Flat`, `SingleUp`, …). Older points from the app's cache say `None` | Dexcom readings, some CareLink ones |
| `sensor_state` | | What the sensor said of itself, such as `WARM_UP` | CareLink readings, when sent |
| `insulin_u` | U | Insulin delivered. Never a rate. On an `other` row from Clarity it is a dose you logged in Dexcom's app, not a pump's record | Boluses, delivered basal, logged doses |
| `insulin_kind` | | `BOLUS` or `BASAL` | Insulin rows |
| `automatic` | | `true` when the pump gave it by itself, `false` when a person did | Boluses, when the pump says; automatic basal deliveries |
| `activation_type` | | How the bolus was started, in CareLink's words | Boluses, when sent |
| `bolus_type` | | `FAST` for all at once, `DUAL` for part now and part over time; imported files can also say `Square` or `Extended`, all of it over time | Boluses, when sent |
| `programmed_fast_u` | U | The part ordered at once | Boluses, when recorded |
| `delivered_fast_u` | U | The part of it that was delivered | Boluses, when recorded |
| `programmed_extended_u` | U | The part ordered over time | Extended boluses |
| `delivered_extended_u` | U | The part of it that was delivered | Extended boluses |
| `carbs_g` | g | Carbohydrates | Meals |
| `basal_rate_u_per_h` | U/h | The rate the pump was set to. Not a dose | Basal rates |
| `basal_percent` | % | A temporary basal as a share of the usual rate. What means unchanged depends on `percent_of_profile` | Temporary basals |
| `duration_min` | min | How long it was set for, or lasted. 0 on a temporary basal means it was cancelled | Temporary basals, extended boluses, stops, workouts |
| `percent_of_profile` | | `true`: 100 in `basal_percent` means unchanged. `false`: 0 means unchanged, and the number is added or taken away | Temporary basals |
| `iob_u` | U | Insulin still active, as the pump calculated it at that moment | Pump status |
| `value` | see `value_unit` | A number with no column of its own: a finger-stick, a calibration, an estimate, a workout reading | Those rows |
| `value_unit` | | The unit of `value` | With `value` |
| `marker_type` | | The name the original file or service gave the event | When it had one |
| `detail` | | Everything else the original record said. It can hold a pump's serial number and the name on the account | When there is more |
| `pump_isf_mgdl_per_u` | mg/dL per U | The pump's ISF setting, recorded when its bolus calculator was used. Estimates are separate rows, `isf_response_estimate` | `pump_therapy_settings` rows |
| `pump_icr_g_per_u` | g per U | The pump's ICR setting, recorded when its bolus calculator was used. Estimates are separate rows, `icr_response_estimate` | `pump_therapy_settings` rows |
| `bolus_id` | | The pump's own number for a bolus | Boluses from CareLink files |
| `heart_rate_bpm` | beats per minute | The average of that minute. A minute without a row has no stored sample | `heart_rate` rows |
| `meal_name` | | What the meal was called | Meals logged on this phone |
| `carbs_from` | | Where the grams come from, in the four phrases of the PDF table above | Meals logged on this phone |
| `fat_g`, `protein_g` | g | Fat and protein | Meals logged on this phone, when known |
| `energy_kcal` | kcal | Energy | Meals logged on this phone, when known |
| `meal_weight_g` | g | Weight of the food | Meals logged on this phone, when known |
| `meal_photos` | | **How many** photos the meal has. The pictures themselves are only in the PDF | Meals logged on this phone |
| `meal_note` | | Your words about the meal | Meals logged on this phone, when written |

| `source` | Who recorded it |
|---|---|
| `carelink` | Your MiniMed pump, through CareLink |
| `dexcom_share` | Dexcom, through its Share service |
| `dexcom_clarity` | Dexcom, from a Clarity file |
| `dexcom_notifications` | Dexcom's notification on this phone, and points Share filled in after a gap |
| `nightscout` | Your Nightscout |
| `phone_log` | You, on this phone |
| `body` | Heart rate, from your watch, Health Connect or an imported file |
| `watch`, `health_connect`, `health_connect:…`, `samsung_health` | Your watch; Health Connect's own total; the named app through Health Connect; a Samsung Health export |
| `strava_fit` | An imported workout file |
| `activity_context` | An imported workout that was not chosen for this export, only its time |
| `user_reported` | Something you told the app, such as swimming without the pump |
| `response_model` | **An estimate by the app**, never something measured |

## One row is one event

Glucose, boluses, meals, and basal pulses do not share timestamps. The file is a long table, one event per row, not a grid with one column per signal. That is the form that does not invent an alignment.

In the combined file both glucose series are present when the phone has them. They are not averaged and not spliced. The chart uses one glucose source; the file keeps both so a model can choose. Dexcom rows are only `sensor_glucose`. Pump rows are only `carelink`.

## Notes on the columns

- `glucose_mgdl`: a CareLink reading under 40 is left empty here; its raw number is in `value`.
- `trend`: a CareLink glucose row leaves this empty. A row rebuilt from the chart cache copies the stored trend: the newest reading has CareLink's arrow mapped onto Dexcom's names, and older points are `None`. The raw `lastSGTrend` is in the device row's `detail`.
- `automatic`: `true` when CareLink said `AUTOCORRECTION`, `false` for another activation type, empty when it sent none.
- `iob_u`: one sample per fetch, not a curve.
- `marker_type`: CareLink's marker type, or `SG`, `BASAL_RATE`, `ACTIVE_INSULIN`, `DEVICE`.
- `detail`: a JSON object of the fields that did not fit a column. An unfamiliar marker keeps its payload here.

Numbers are rounded to 4 decimal places. Insulin pulses of 0.025 U survive that.

## `kind`

| `kind` | What the row is | What to train on |
|---|---|---|
| `sensor_glucose` | One sensor point | `glucose_mgdl` when it is filled. When it is empty, `value` is the raw `sg` CareLink sent (0 is a gap, under 40 is not a glucose). Do not treat an empty glucose as 0 mg/dL. A pump without a Medtronic sensor sends a whole day of empty points with every read; from 0.1.54 one of them is kept for each read, and from 0.1.55 one for each hour and sensor state. Those stored earlier are thinned the same way when a finished day is read for a report. A point with any field beyond its time, the state and its place in the answer stays |
| `bolus` | An insulin marker | `insulin_u` is delivered now-bolus plus delivered extended, the same total the chart shows. The programmed and delivered columns are the split. A row can exist with programmed units and no delivered units |
| `meal` | Carbs | `carbs_g` |
| `basal_delivery` | An `AUTO_BASAL_DELIVERY` pulse | `insulin_u` is the pulse, in units, already the amount delivered in that interval. Do not multiply it by hours |
| `temp_basal` | A temporary basal setting | `basal_percent` or `basal_rate_u_per_h`, plus `duration_min`. `insulin_u` is empty. Do not turn the rate into units by multiplying by the duration: the pump may have changed or cancelled it, and the delivered pulses are the `basal_delivery` rows. It ends at its start plus `duration_min` unless a `temp_basal` row with `duration_min` 0, a newer `temp_basal` or a `suspend` row comes first. A CareLink marker that carries both `programmedDuration` and `effectiveDuration` keeps both in `detail`; `duration_min` is the first of `duration`, `programmedDuration`, `effectiveDuration` |
| `reported_basal` | `basal.basalRate` at the upload | A single rate sample, U/h, not a schedule and not a delivered dose. The app does not reconstruct the basal program from it |
| `active_insulin` | Pump IOB | `iob_u` at that instant. The next sample may be many hours later. Forward-filling it across a long gap invents a curve the pump did not send |
| `calibration` | A calibration marker | `value` |
| `meter_bg` | A fingerstick marker | `value` |
| `auto_mode` | Auto-mode status | `detail` |
| `suspend` | A suspend marker, including low-glucose suspend | `duration_min` when CareLink sent one, otherwise `detail` |
| `alarm` | An alarm marker | `detail` |
| `device` | Pump and sensor snapshot at the upload time | `detail`: model, serial, reservoir units, sensor time left, conduit battery, trend name, and the account's first and last name when CareLink sent them. The time is the upload, not the moment each field changed |
| `limit` | A limit object from the payload | `detail` |
| `notification` | One item from notification history, at most 200 per fetch | Its own time when the item had one, otherwise the upload time |
| `algorithm` | `therapyAlgorithmState` | `detail` |
| `banner` | `pumpBannerState` | `detail` |
| `heart_rate` | Heart rate, averaged over one minute | `heart_rate_bpm`. Minutes without a row have no stored sample |
| `pump_therapy_settings` | The pump's ISF and ICR at the moment its bolus calculator was used | `pump_isf_mgdl_per_u`, `pump_icr_g_per_u` |
| `isf_response_estimate`, `icr_response_estimate`, `apparent_carb_absorption` | The app's estimates from glucose | `value`. Not measured and not pump settings |
| `workout_start`, `workout_end` | Start and end of an imported workout | `duration_min`, `detail` |
| `workout_heart_rate`, `workout_speed`, `workout_elevation`, `workout_distance` | Readings inside an imported workout | `value` with `value_unit` |
| `workout_total_distance`, `workout_total_ascent`, `workout_moving_time`, `workout_mean_heart_rate`, `workout_max_heart_rate` | The workout file's own totals, at its end; only those the file has | `value` with `value_unit` |
| `steps` | Steps in 15 minutes, from Health Connect, which counts a watch's and the phone's steps once; from an import when Health Connect gives none | `value`. Quarter hours without steps have no row. From 0.1.55 they are asked for a week at a time, and by the day where a week is refused; the finished report says for how many days Health Connect did not answer |
| `hrv_rmssd` | Heart rate variability at night (RMSSD). From a health app as it wrote it, or, with the source `watch`, worked out for 3 minutes of the watch's heartbeats | `value` in ms. `duration_min` where the length is known. Do not mix sources: apps measure it differently |
| `resting_heart_rate` | Resting heart rate, as a health app worked it out | `value` in bpm |
| `pump_disconnected`, `pump_reconnected` | You said the pump was off while swimming; the times are the workout's | `duration_min` |
| `other` | A marker type this app does not classify | `marker_type` and `detail`. Nothing from `dataValues` is dropped on purpose |

`detail` is a flat JSON object. Nested objects use dotted keys. Arrays are stored as JSON text. Keys that contain `token` or `password` are left out. The object is cut at 2,000 characters.

## Building a model matrix

A 5-minute grid is a reasonable match to Dexcom and to Guardian points, but it has to be built from this file rather than read off it.

1. Pick one `source` for glucose. Sort by `time_millis`.
2. Keep `sensor_glucose` rows whose `glucose_mgdl` is filled. Leave gaps empty. Do not interpolate a `value` of 0 into a glucose, and do not fill a missing point with the previous glucose unless that is an explicit choice.
3. Sum `bolus.insulin_u` and `meal.carbs_g` into the bin that contains the event, or onto the next grid time. Do not also add `programmed_*` or you will count the bolus twice.
4. Sum `basal_delivery.insulin_u` into the bin. That sum is delivered basal for the bin. Do not also integrate `reported_basal` or `temp_basal` across the same minutes.
5. If a model wants the setting rather than the delivery, use `temp_basal` and `reported_basal` as their own channels, held only until `duration_min` runs out or another setting replaces them. A `reported_basal` row has no duration. It is not a warrant to paint that rate across the whole day.
6. `active_insulin` is sparse. Either leave it sparse or hold the last value for a few minutes. Holding it for hours is the model's assumption, not a measurement.
7. Dexcom and CareLink glucose in the combined file are two sensors. Give them two columns.

The PDF's daily insulin uses the same split: bolus units, plus `basal_delivery` pulses, divided by the number of requested calendar days, including days with no recorded events. Temporary basals and the reported rate are counted as settings (how many, and for how long) and are not added to the units.

## PDF

The report follows the reference's categories without claiming to be an official Dexcom report:

- Overview: mean, sample SD, GMI, CV, time in range, sensor coverage, recorded insulin/carbs and best day.
- Compact coverage: sensor, pump and both, each as days with any data out of the requested days. No separate device or Clarity alert-configuration section.
- Patterns: best-day chart and its descriptive statistics. Best day needs at least 24 readings and uses the share of recorded samples.
- Glucose by time of day: quarter-hour 15th–75th percentile bars with a black mean line, followed by separate red bolus and blue basal summaries when pump data is selected.
- Weekly overlays: every requested week, with glucose, red bolus and blue basal on three aligned graphs. Hourly insulin min-max/median bars and individual day traces use that same week's dates. Grey marks imported exercise time.
- Compare: first versus second halves of the selected interval; no invented previous-period data.
- Daily and hourly statistics: ranges, counts, extrema, mean, sample SD, quartiles, IQR and CV. Empty buckets are shown as unavailable.
- Pump by day: every requested day, paginated; delivered basal pulses remain distinct from rates and temporary settings.
- Daily pages: each selected day has aligned glucose, bolus and basal graphs. Food logs from pump and sensor are annotated with circles, grams and source instead of event tables. Exercise days add an HR/GAP graph, grey interval shading and enlarged activity detail pages. CSV retains all event fields.
- Heart rate and meals: after each day with either, heart rate under glucose on one clock, then every meal logged on this phone with its first photo and food details.
- Event categories: counts for all supplied categories, including unfamiliar markers.

Sensor-only PDFs omit pump sections; pump-only PDFs omit glucose sections. No category or setting is fabricated when a portal has not supplied it. Insulin averages use requested calendar days, including days with no recorded data. Zero recorded units does not confirm zero delivery. Sensor coverage uses the requested time span up to generation time, not only the first and last sample. All report dates use the requested range.

Time-in-range bins are non-overlapping: under 54, 54–69, 70–180, 181–250, above 250 mg/dL. GMI is `3.31 + 0.02392 × mean mg/dL`; CV is `100 × sample SD / mean`. Percentiles interpolate sorted observed values; missing timestamps stay missing. These statistics are descriptive and the app is not a medical device.

The approved layout and drawing rules are recorded in [PDF standard](pdf-standard.md). `ReportPdf` is the production renderer; `ReportStyle` holds the printable palette, spacing, rounded corners and opacity constants. `ReportPresentation` computes the chart distributions and inferred basal timeline separately from drawing.

For local rendering checks, the debug-only `ReportPreviewActivity` generates synthetic PDFs in private cache. By default it renders 90-day combined, sensor-only and pump-only reports; `--ez all_cases true` covers 14 days in each mode plus 1-day and 90-day combined reports. It has no network or account access and is excluded from release builds. A debug-only `ExportPortalPreviewActivity` supplies synthetic downloaded CSV blobs to verify capture, closure, sequencing and export without account access. Live Clarity/CareLink downloads still require manual account/portal testing.

## Completed dates and descriptive filenames

Historical exports default and clamp saved drafts to yesterday in the device time zone. Calendar choices and resumed exports cannot target today: CareLink requires a completed day. Today's FIT can be archived now and included in a combined report tomorrow. Portal instructions continue to show the exact inclusive target interval.

Generated PDF/CSV names use `glucophone-START_to_END-cgm-pump-workouts`, omitting unselected channels. These are requested report bounds; coverage is documented inside. Provider CSV copies use their full parsed data interval, provider/content and a SHA-256 suffix, never the download date. Ambiguous date order yields `dates-unresolved` until confirmed, then the same URI is renamed using the correct date order.

Strava downloads are archived byte-for-byte under `Download/GlucoPhone/Raw/Strava/Unedited/` with their incoming names, including `(1)` and `(2)`. Arranged copies in `Raw/Strava` include native start/end timestamps with offsets, sport and a digest suffix. Duplicate decisions never use the filename or its suffix: only identical content is automatically reused; different exports, even with overlapping times, remain separate. Unedited aliases are preserved even if identical activity bytes have already been imported. Unsupported FIT bytes are also retained before decode so failures do not discard the original. Browser source files remain untouched.

## Reviewable merged CSV

CSV is a chronological union of native sensor, pump and selected FIT events. It does not resample sources onto a synthetic grid, forward-fill glucose or overwrite native records. Each row retains UTC/local/epoch time, source, event kind, applicable numeric channels and original non-sensitive detail. Appended columns are `pump_isf_mgdl_per_u`, `pump_icr_g_per_u` and `bolus_id`. Programming and delivery remain separate source events; Bolus Number links them for analysis without double-counting programmed amounts as delivered.

`user_reported` rows mark `pump_disconnected` (with duration) and `pump_reconnected`; FIT timing is explicitly approximate. `response_model` rows hold `isf_response_estimate`, `icr_response_estimate` and `apparent_carb_absorption`; these use the `value` / `value_unit` columns, not native dose or food columns. The JSON detail records model assumptions and source baseline values. Distinct native meals are retained; identical time/grams from sensor and pump share food-marker provenance in PDF.

Generated report names now end in `cgm-pump-workouts` without numeric activity-count suffixes. Report length and activity count remain facts inside the report. The saved historical phone analysis is account-bound and always displays its analysis date. It is separate from current live data.

Known archived activity intervals may appear as `activity_context` start rows even when their detailed FIT stream was not selected. They prevent exercise-confounded response fits. Analysis uses all supplied surrounding history before clipping the exported sample; a sample does not invent a clean window at its first timestamp. Sample CSV events remain bounded to the stated file dates.

## Storage: what takes space, and which files can go

**About → Files & storage → What takes space, and which files can go** shows how much the downloaded files, meal photos, reports and exports, the history and the rest take. The page reads the phone when it is opened, and never in the background.

**Check the files now** reads every downloaded original again and looks for each of its rows in the history the app reads for the connected accounts. It runs only on a tap.

- **✓** every row the app reads from the file is in the history. For CareLink that includes the set ISF and ICR, basal rates and alarms.
- **!** some rows are not, with their number. One cause: up to 0.1.51 the history kept only one of two different alarms that the pump wrote in the same second. Adding the file again brings the other. Up to 0.1.52 the same held for two active insulin values or two pump stops of one second, and for active insulin the check missed it: it showed ✓. Another: the file belongs to other accounts than the connected ones, or was read in another time zone.
- **?** the file could not be compared: its dates fit both day / month and month / day, it is a whole Strava archive, or the app keeps another file of the same workout.

A tick holds only while the days it was compared with stay as they were: after an import or a new reading in those days the file says that your history changed since the check. **Delete** does not rely on the tick. It compares the file with your history again before it asks, and once more at the last tap; if the file, the accounts or the answer changed meanwhile, nothing is deleted.

The check covers what the app reads. A column the app does not read, or a patient's name, is only in the original.

**Show the files, to delete them yourself** lists every file with its size. **Delete** asks first and removes that one file. The app deletes none by itself. Once you have allowed the GlucoPhone folder, the files that you or another app put there are counted with the rest, but Android lets only you delete those, in its Files app. Until then the screen says that they are not counted. Files outside that folder are not seen.

## Folder creation and observed response points

Opening the app, Workouts or a sensor/pump export prepares all six leaf folders in **Downloads/GlucoPhone**: Raw/Dexcom, Raw/Medtronic, Raw/Strava, Raw/Strava/Unedited, Exports/PDF and Exports/CSV. A small README keeps otherwise empty folders visible. Missing notes/folders are recreated, initialization is serialized across the main and portal processes, and every MediaStore publication verifies its actual relative path. An unexpected fallback to flat Downloads is reported as an error. Original external-browser files remain untouched.

**More → Insulin analysis** refreshes selected-account live caches and recomputes response points every minute while open. It uses the sensor's actual observation times, not an hourly grid or the previous imported-report snapshot. Values retain their window start/end, effective insulin, glucose change, method and provisional status. Stale readings and older points retain their dates. Points stand at their time of day beside the ISF and ICR last set in the pump for that hour, with the basal below them. The chart is there without points too; the screen then counts what it read and why each bolus and meal gave no point.

ISF points use glucose fall divided by the model effect of all insulin that ran, confirmed boluses and basal, in isolated correction windows from 90 minutes to 4 hours. The ICR of a meal comes from its food zone (`docs/DECISIONS.md`, D60): its carbs over the boluses within 30 minutes of it and all basal delivered from 3 hours before to 3 hours after, the time to a nearer meal split in half. Which meal a bolus was for is not recorded, so the 30 minutes are a guess; food logged within 15 minutes that shares one bolus counts as one meal. The same grams from two sources within 15 minutes may be one meal logged twice or two meals, so they give no ICR. Neither number is made where the pump's record has a break: its events must follow each other within 12 hours inside one CareLink file, or within 30 minutes when read live. After a stop without a known end nothing counts until an event shows that the pump gives again. Food logged within 15 minutes is one meal. The settings of the pump are never used in either (D58); the screen shows them beside the result, with an ISF of 1800 divided by all insulin of the day (D61) and the carbs of a day over all its insulin. Several days give the mean of the days. No dose setting is changed.

All points are causal: future CGM, future settings and later delivery confirmations do not populate earlier points. Six hours of preceding sensor context, adequate window coverage, confirmed insulin and absence of overlapping food/exercise are required. A basal change or a suspend does not exclude a point (`docs/DECISIONS.md`, D52): all basal that ran counts as insulin, and the point carries the units above or below the pump's own pattern (`basal_above_pattern_u`, `basal_below_pattern_u`). Where nobody knows how much basal ran, there is no point. The explicit triangular 10/75/360-minute action model remains experimental. CSV response rows are timestamped at the CGM observation and include window metadata in JSON detail. See [LoopDocs prediction](https://loopkit.github.io/loopdocs/operation/algorithm/prediction/) for the insulin/carb balance relationship.

CSV archive reuse is checked against the actual app-owned MediaStore file and its full SHA-256 under a cross-process lock. It does not rely on process-local preference caches; portal capture and main-app acceptance reuse one source copy. Folder watchers ignore app-owned archives to avoid racing the normal portal result.

## Insulin totals and pump parameter comparison

The overview adds recorded bolus to basal. Where the native file supplies basal rates rather than delivered basal doses, basal units are calculated as rate multiplied by interval duration, including recorded temporary rates, suspensions and annotated disconnections. The result is labelled **Estimated total insulin**, with the bolus/basal components. The reconstruction holds rates within days with rate data, using the first unambiguous rate for an earlier day boundary; it does not invent basal for days without rate data. Partial coverage is identified rather than converted to measured delivery. Reported U/day divides the known interval sum by all requested calendar days.

The supplied CareLink CSV contains `BWZ Insulin Sensitivity (mg/dL/U)` and `BWZ Carb Ratio (g/U)` at Bolus Wizard timestamps, rather than a complete programmed time-of-day schedule. Daily/activity plots show these native settings as black circles and a pale forward-held step reference (up to 24 hours or the next setting). Conflicting same-time settings break the curve; values are never filled backward. Calculated response diamonds remain at their real observation timestamps, with hollow provisional points. The overview adds two compact hourly panels: rounded response min-max rectangles with median marks over pale pump reference ranges/steps. Missing hours stay missing. Hourly aggregation is for display only; the CSV retains all response points, native parameters and timestamps.

**About GlucoPhone** shows the installed version name and version code. The Model tab reports the imported model's accepted inputs. GlucoseDAO bundles already accept historical basal U/h and bolus U; CITRAS, NF-TFT and ten-channel CITRAS-FM also accept carbs, while eight-channel INPAINT-CITRAS does not. The built-in trend and small generic ONNX imports use only glucose. Channels are fixed by the trained model's metadata and graph: extra inputs cannot be added to a glucose-only model without training/exporting a compatible model. Missing pump data remains masked/missing. See [Prediction](prediction.md) for units, context and fallback behavior.
