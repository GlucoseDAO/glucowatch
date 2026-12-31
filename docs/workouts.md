# Workout imports

The phone's **Workouts** tab opens four destinations:

- **Settings**: existing heart-rate/pace zones, user-reported swimming pump context and
  the preference to generate a report after a Strava download. Valid edits save automatically.
- **Import**: Strava ZIP, individual FIT/GPX/TCX, historical glucose/pump CSV and the
  Chrome/download-folder workflow. Importing a recording does not require an export.
- **Generate & export**: select up to 50 saved activities, including across pages, and
  choose PDF, CSV or both. Search by activity/date, then confirm or extend the covering
  dates before the existing sensor/pump workflow starts. Activities are reused by ID.
- **Viewer**: a month calendar with exercise counts, all types initially shown and an
  exercise-type filter. It starts at the newest saved activity's month. The month title
  opens a date picker; arrows navigate months. Today and Refresh are explicit actions.

In **Import**, **Import Strava ZIP**
opens Android's document picker, including Downloads and connected cloud providers. It
accepts the complete account export without extracting it first. **Add activity** accepts
an individual FIT, GPX or TCX recording, including gzip-compressed recordings. Open/Share
of a ZIP also opens Exercise. No Strava account or network connection is needed to import.

Selecting a calendar day expands its activity cards below the calendar; selecting the
same day folds it away. Only one activity comparison is expanded and decoded at a time.
Days with many activities paginate at 40. A day with a single activity opens it directly.
The comparison uses the reviewed PDF painter: red filled heart rate, blue pace/GAP,
recorded elevation behind the traces, light glucose with threshold badges on the app's transparent background, and one
combined red bolus / blue basal plot. Summary values and zone bars use the same report
calculations. Tap to inspect, drag to pan, pinch to zoom and double tap to reset.
Recorded metrics and before/during/after comparisons have secondary foldable sections.
Missing measurements remain unavailable. Sport filters contain only stored activity types.
Glucose percentages describe observed samples, not coverage of gaps. Baselines use the
hour before and after the native session, while the activity interval is clipped to the
selected local day. Today's context stops at refresh time instead of estimating future basal.

The viewer refreshes on return and when local imports, workout preferences, account settings
or the live cache change. It does not request historical data from a provider or schedule a
new background fetch. **Use saved glucose / pump files** lists accessible provider originals
from the existing Raw folders. The user selects files and links them to the current profile
before they enter its account-bound history. A selected download-folder grant can also reach
retained files from an earlier installation. Chart zoom is retained across
data updates. Account changes clear the preceding account's visible comparison before loading.

Calendar marks come from the existing small archive index, without decoding every recording.
Older index entries missing a sport are enriched once from derived metadata (or the validated
native recording when metadata is absent). A one-time upgrade also identifies exact duplicates;
aliases keep earlier IDs usable and native originals remain intact. Distinct overlapping
observations remain separate. A midnight end is exclusive; a zero-duration summary still marks
its start day but does not invent observations. The viewer starts in the activity's stored import
time zone, with an explicit switch to the current phone zone or UTC. Local dates respect DST.
Blank calendar days mean no saved recording, rather than evidence of no exercise.

**Import historical glucose / pump CSV** accepts the existing English Clarity and CareLink
formats, asking for day/month order when necessary. These account-bound rows persist in
private `files/exercise-history/` as lossless gzip JSON by UTC day. CSV imports in the export
workflow retain the complete source history, including rows outside that report's dates.
Legacy plain JSON migrates on read and atomic backups remain recoverable. Live
cache data is joined when present; changing source/account hides history associated with
the previous configuration. These retrospective imports never enter live alert evaluation.

ZIP limits: 2 GB compressed and 2 GB of expanded activity recordings, 100,000 archive
entries and 20,000 activities. Each recording remains bounded to 32 MB and 300,000
observations. Only activity recordings and `activities.csv` are read; photos, videos and
route files are ignored. Paths are never extracted. XML external entities and DTDs are
disabled; gzip expansion is bounded. One recording is decoded and saved at a time.
Exact SHA-256 duplicates are reused, including imports interrupted by closing the page.
Keep Exercise open until import completes; retrying preserves already-saved activities.

Strava's CSV repeats several column names: the last Distance column is native metres;
the first is display kilometres. CSV names, sports and summary fields supplement native
recordings. GPX distances between continuous observations are calculated from coordinates;
gaps and segment boundaries are not bridged. A recording without timestamped points
still contributes its CSV summary, with missing traces explicitly unavailable. Zero-duration
activities are retained without inventing an elapsed interval. Summary-only records cannot
provide detailed heart-rate or motion comparisons.

ZIP imports keep native recordings and lossless gzip derived JSON privately in
`files/workouts/strava/`, indexed alongside earlier FITs. The complete original ZIP is
archived once under `Downloads/GlucoPhone/Raw/Strava/Unedited`; repeated identical ZIPs
reuse that copy. Bulk imports do not publish hundreds of unpacked files automatically.
**Organize stored activities in GlucoPhone folders** restores arranged copies under
`Raw/Strava`, reusing identical public files regardless of their names. The browser's
original stays at its original location; temporary staging is removed at import end. Removing Downloads copies
does not remove the private archive; uninstalling the app removes private history.

Use **Workouts → Settings** for pace and heart-rate zones, one boundary per field;
valid edits save automatically. Existing values are
preserved. Four HR boundaries define five zones (clear all four to omit HR zones), and
five min:sec/km pace boundaries define six zones.

**Generate a report after a Strava download** applies to **Import workout from Strava** under
**Import → Strava downloads & download folder**. Chrome is
checked before opening Strava; if it is missing or disabled, the app offers its official
Play Store installation page. Authentication stays in Chrome. Choose an activity and
**Export Original**. GlucoPhone does not collect Google/Strava passwords or script the site.

**Choose downloaded FIT files** under Import opens a multi-select Android file picker.
Select up to 50 files; exact duplicates are reused and invalid files are reported individually.
Then use **Generate & export** to select saved recordings and their output formats. The app
asks you to confirm or extend the covering calendar dates before opening either portal.
The range includes every selected activity and stays within 90 days. One PDF contains
day context once per date, followed by each selected activity. Open/Share FIT with GlucoPhone also
works. **Allow the GlucoPhone folder** grants access to **Download/GlucoPhone/Raw** with the folders
in it, once for Workouts, Export and Storage together; the button is gone when that is done, and a
later choice of another folder does not replace it. On Android 12+, completed
FITs are collected while the user-started Strava import is active. Original copies go to
**Download/GlucoPhone/Raw/Strava**. Collection requires stable document metadata and a
matching completed media-index entry, then checks the complete FIT length/checksum.
It stops after 24 hours, does not start at boot, and can be cancelled with the last
**Stop waiting for workout** button. Downloaded originals are retained.

## Archive and formats

The first version accepts one-session FIT activity files up to 32 MB and 300,000
distinct sample timestamps, with a workout span no longer than seven days. It rejects
truncated/corrupt files, multi-session files and files without a usable session interval. Summary-only sessions and pool-length-only swim files are accepted; missing observations are shown as unavailable.
The native FIT decoder still rejects multi-session/multisport files; Exercise can retain
their CSV summary from a Strava ZIP and reports that the detailed recording was unavailable.
FIT compressed timestamp headers are supported, including record definitions that contain the replaced timestamp field.

Import validates and decodes the original once to find the session interval. It merges
different native fields at the same timestamp; it does not fill gaps or mix in GPX
elevations. Stored fields are heart rate, speed, elevation, cumulative distance,
session duration/distance/ascent/descent, sport, and actual session timestamps. Heart-rate warm-up/recovery records outside that session are excluded from the analysis, counted in the report, and retained in the original FIT. The importer no longer rejects an otherwise valid swim because of those records. Native pool length, length durations, active/rest types and length speed are also read.
Unknown fields remain preserved in the original file, but are not interpreted.

Originals persist in private, unbacked `files/workouts/strava/`. A visible copy is
published through MediaStore in **Downloads/GlucoPhone/Raw/Strava**. Its name is assigned
before publication: `yyyy-MM-dd_HHmmss±HHmm_name_sha256-prefix.fit`, using the actual
workout start in the phone's time zone at import. Existing browser downloads are
never renamed or deleted. If Downloads publication fails, the private archive is
still available and can be restored with the organize action. Exact SHA-256 duplicates are
reused. Re-encoded copies with identical native bounds, sport, fields and observations also
reuse one canonical activity. A stable Strava ID at the same native start links a summary
to a richer recording. Approximate overlaps never establish identity. Earlier IDs remain aliases.

A small private index records ID, start/end instants, archive name, display name,
import time zone and optional published URI. Export queries this index for interval
overlap before decoding matching FITs. Renaming a visible copy cannot move an activity
to the wrong day. Private archive files are verified against their original digest
when loaded. Removing the public copy does not remove the private archive. Uninstall
removes the private archive; user-visible Downloads copies remain.

`FitWorkoutReader` is a bounded Kotlin adaptation of the definition/data framing in
the [MIT fitdecode reader](https://github.com/polyvertex/fitdecode), with a small
workout-only FIT profile. The attribution/license ships in
`core/src/main/resources/licenses/fitdecode.txt`. No Garmin SDK, downloaded parser
binary or Python runtime is added to the Android app. `fitdecode` is also useful as
an independent local inspection tool; it is not a project runtime dependency.

## Reports

**Generate a report after a Strava download** saves the workout, then starts the existing
sensor-and-pump historical download flow for its calendar dates. The PDF starts with
whole-day context, followed by the exact workout interval. Downloaded day data is retained
so the activity can use the preceding basal setting. Both sensor and pump data are required.
The phone cache remains
an explicit alternative, with the same missing-source checks. The account-bound
export checkpoint preserves the workout ID and activity choice across process death.

The whole-day page shows large mean glucose, sample SD, time in range, activity share
of the day, and aligned glucose/insulin charts. The activity page recalculates the
summary for its own interval, adds distance/time/ascent/descent/speed/pace, and shows
separate heart-rate and estimated-GAP charts with zone summaries on the right. The
same light uniform grey elevation shape appears behind heart rate, GAP and glucose.
The activity charts share a narrower time axis; insulin retains rounded hourly blocks,
25% scheduled and temporary layers, 50% overlap, suspension hatch and native bolus spikes.

`WorkoutAnalysis` implements the published Minetti (2002) running cost polynomial:
`C(g) = 155.4g^5 - 30.4g^4 - 43.3g^3 + 46.3g^2 + 19.5g + 3.6`.
Equivalent flat speed is `v * C(g) / C(0)`. Grade uses a centered 100 m distance
window, limited to the studied +/-45% range; speed uses 30 s cumulative-distance
changes because native FIT speed can report zero while distance advances. This is
an estimate, not Strava's model. Source: [Minetti et al.](https://journals.physiology.org/doi/10.1152/japplphysiol.01177.2001).
One-minute medians are printed, with slow/stopped GAP visibly capped at 30 min/km.
Stationary time remains in zones. Genuine gaps over 15 s break workout traces and
are excluded from zone time; gaps over 15 minutes break glucose traces.

`ReportBasalEstimate` integrates recorded rate settings over exact durations, applying
absolute/percent temporary settings and suspend/resume. Each day with rate data holds
the first unambiguous rate back to its start and the last rate to its end; conflicts
are noted. Missing days are not filled. The summary adds this estimate to recorded
bolus as **Calculated total**, distinct from independently measured delivery. If basal
doses are actually supplied they remain recorded doses, never doubled with the estimate.
Raw CSV events are unchanged.

Set four increasing **Heart-rate zones** boundaries in bpm to calculate five zones.
The reviewed editable HR defaults are 115, 143, 157 and 171 bpm. An explicitly blank
setting disables HR zones. **Pace zones** also accepts five editable min:sec boundaries;
the reviewed defaults are 6:45, 7:11, 7:40, 8:33 and 9:56 min/km.
These are the user's report settings, not inferred physiological thresholds or Strava results.

Ordinary **Export data → More options → Include workouts from Strava and other imports** defaults on and applies independently of the
sensor/pump selection and CSV/PDF format. PDF daily charts mark the workout interval
on glucose, bolus and basal panels, add an HR/GAP graph on exercise days, and append enlarged
workout pages clipped to the selected report dates. General reports keep their weekly
overlays and statistics. The separate workout export and its reviewed layout remain available.
CSV keeps the existing header and adds `strava_fit` event rows: workout start/end and separate HR,
speed, elevation and distance observations in `value` / `value_unit`. Original sensor
and pump rows retain their own sources and timestamps. No saved workouts means zero
imported activities; it does not establish that no exercise happened.

## Verification

Run `:core:test`, then build the phone app. `WorkoutTest` covers byte orders, invalid
values, corruption/truncation, interval boundaries, naming and zone gaps. An optional
local smoke test reads `GLUCOWATCH_WORKOUT_FIXTURE`; no personal workout is committed.
`WorkoutAnalysisTest` covers the Minetti flat/uphill/downhill cost ratio, distance-based
speed recovery, stationary time, real gaps, and basal conflicts/temporary rates/suspension
including changes crossing midnight. A selected private FIT can be cross-checked against
the reviewed calculation without adding it to the repository.

`WorkoutCalendarTest` covers ID reuse, distinct recordings, type filters, midnight bounds,
zero-duration summaries, local dates and DST. `ExerciseComparisonTest` covers clipped
calendar intervals, native baseline bounds, missing channels and refresh-time limits.
The `ExerciseSmokeTest` instrumentation mode `workout-viewer` uses an isolated private
directory and preferences for synthetic recording round-trips, re-encoded duplicate reuse,
summary replacement, index enrichment, gzip/legacy/atomic recovery, public-folder reuse,
history deduplication, comparison joins, invalidation and account isolation; it clears them afterward.
No second workout/history store or persisted comparison cache is introduced.

The debug-only `ReportPreviewActivity --ez workouts true` produces
`cache/workout-synthetic.pdf` and `cache/workout-in-daily-synthetic.pdf`. Render and
inspect them with Poppler. `--ez inspect_fit true` explicitly imports the local private
`cache/workout-fixture.fit` twice and checks duplicate suppression and archive reload;
its summary is written to `cache/workout-inspection.txt`. It is excluded from release.
For private report QA, `--ez reviewed_fixture true --es zone Europe/Bucharest` reads
explicitly supplied `cache/sensor-fixture.csv`, `cache/pump-fixture.csv` and
`cache/workout-fixture.fit`, and writes `cache/reviewed-fixture.pdf`. Keep all of these
private and outside git. This entry point is debug-only and makes no network request.
Live Strava/Google login, access permissions, browser download completion, and automatic
collection of the downloaded sensor/pump/FIT files still need debugging on hardware.
The report implementation and local fixture checks do not establish that this access
and file-acquisition flow works end to end. Keep diagnostic outputs local.

## Activity types and target dates

Running, walking and hiking keep the existing estimated-GAP calculation when elevation
and distance support it; otherwise the report uses recorded pace. Swimming uses min/100m
from native pool lengths or recorded motion, never the running cost model or GAP zones.
Cycling and other activity types use recorded speed (km/h). Missing HR/GPS/elevation
channels and stationary/summary-only activities remain valid and visibly sparse.

Every managed Clarity/CareLink opening shows the exact inclusive target interval
on the portal screen. Dates stay pinned on the app's portal screen. External fallback browsing
does not initialize an unused WebView. The embedded fallback runs in its own process,
so a native WebView failure cannot take down the main dashboard.

For local regression checks, set `GLUCOWATCH_WORKOUT_FIXTURES` to an explicitly selected
private directory of FITs and run `:core:test`. The debug-only `ReportPreviewActivity
--ez activity_matrix true` reads `cache/workout-cases/*.fit`, renders selected-activity
and general reports plus synthetic missing-field cases, and writes private QA output
to cache. These files are never included in release APKs.

## Native originals, date bounds and page order

Individual imports keep incoming bytes in `Raw/Strava/Unedited` and publish arranged copies
alongside that folder. Browser suffixes such as `(1)` and `(2)` are not duplicate indicators.
Full content hashes reuse identical originals even under another name. Native session bounds
are decoded for every distinct checksum, and arranged names include both bounds and sport.
Only a source identity or exact observation identity can coalesce different encodings.

Combined reports require completed dates, ending no later than yesterday. Activities imported today remain available for later export. The whole-day context is immediately followed by the detail pages for its activities, including clipped cross-midnight intervals. This ordering applies to both general and dedicated multi-activity exports. Daily insulin shares one red bolus / blue basal panel; summary distributions remain separate.

## Elevation and swimming context

Recorded altitude is shaded behind the time graphs, normalized within each activity; no terrain lookup or invented swim elevation is used. The saved `Pump disconnected during swimming` checkbox adds user-reported disconnection to reports/CSV, with FIT session bounds as timing approximation. Original FIT and pump rows stay unchanged. Dedicated activity reports are newest-first and place each activity immediately after its whole-day context.

The download folder tree is created on app/workout/export opening. Strava Google sign-in still belongs to Chrome; importing or sharing a downloaded FIT archives an exact copy into Raw/Strava/Unedited even when Chrome left its own original in Downloads.

## Phone navigation and watch status

The persistent, horizontally scrollable phone menu contains Home, Connect, Model, Analysis,
Alarms, Workouts, Export and About. A left-arrow button handles back navigation. Home contains
Refresh now. Connect groups Sensor, Pump and Watch; Analysis groups Predictions and Insulin
analysis. About contains privacy and heart-rate access. Current glucose warnings are within
Alarms and remain available when predictive setup is off or no model is selected.

The retrospective workout archive and interactive viewer currently run on the phone only.
The watch does not receive workout files or provide this calendar/report browser. Its existing
live glucose/insulin views and phone link are unchanged.

For visual QA, the debug-only `WorkoutUiPreviewActivity` shows the production summary and
interactive plots with synthetic data and saves `cache/workout-ui-synthetic.pdf`. No real
account, public download or private workout index is changed by that fixture.

The interactive viewer keeps a transparent background with light text and glucose traces,
adapting the report's aligned plots, zone graphics and red/blue insulin colours to the dark
app. Exported PDFs retain their white paper background and dark glucose traces.

## Shared glucose and insulin history

The phone's rolling live cache holds up to 14 days; provider access can supply less. Successful
real-data collections now also merge into the existing `files/exercise-history/` daily gzip
archive, using the same source/account fingerprint and event deduplication as CSV imports.
Existing cached observations are preserved before a fetch can trim them. No second chart
database or persisted comparison cache is introduced. Unchanged days are not rewritten.

Workouts, saved forecast comparisons and retrospective insulin analysis query that archive
alongside the current cache. Device-local food/injection log entries are overlaid with their
`phone_log` source label; they retain their existing device-wide lifetime and are not silently
assigned to a provider account. Provider archives remain isolated across source profiles.

An activity/calendar marker establishes that an exercise file exists, not that CGM or pump
records were collected for that date. Old observations already removed from the live cache
cannot be reconstructed from FIT files. Import matching provider originals, or use **Load
saved glucose / pump files** to recover saved CSVs with explicit profile confirmation.

**About → Files & storage** computes glucose/bolus/basal/carb counts, date coverage and
compressed archive bytes for the current profile on the phone. It lists private storage
roles and opens the public `Download/GlucoPhone/Raw` provider folders and `Exports/PDF` and
`Exports/CSV` folders. Clearing app data/uninstalling removes private history; public saved
originals remain. **About → Troubleshooting** explains missing historical channels and
shows live alarm diagnostics.
