# CareLink and a separate CGM

GlucoPhone and GlucoWatch can read glucose from Dexcom Share while adding basal, bolus, carbs
and active insulin from a MiniMed pump through CareLink. In **Connect** on the phone, choose
**Dexcom Share** as the glucose source and check **CareLink (MiniMed)** under **Additional insulin
sources**. Nightscout can also add therapy data. The main source supplies the glucose trajectory;
the extra sources never splice a second sensor's glucose values into it.

**Sign in to CareLink** opens Medtronic's page. Choose the account's two-letter country code
and sign in with a care partner account linked to the patient. A debug build fills the username
and password from `.env`; you still solve the captcha. Release builds open the system browser
with an empty form. The app validates OAuth state,
uses PKCE and stores the resulting rotating tokens in private app storage. It does not save a
CareLink username or password. The country is required before sign-in because it selects the
account's regional server; it is the account country, not necessarily the phone's current
location. If mobile DNS cannot resolve the official `.eu` CarePartner cloud, the client retries
the identical discovery/API path on MiniMed's official `.com` cloud. This retry happens only for
a DNS failure and keeps normal HTTPS certificate verification. The flow uses the CarePartner discovery endpoint, as described by
[xDrip's CareLink maintainers](https://github.com/NightscoutFoundation/xDrip/discussions/4318).

For the watch to show the phone's combined data, choose **Phone app** on the watch. Its encrypted
Bluetooth relay includes merged treatments and active insulin. Alternatively, the watch's
settings allow the same combination with independent network fetching. **Get CareLink sign-in
from phone** moves the sign-in to the watch: the phone forgets it. Do not use one refresh-token
session on two devices. Sign in separately if both must connect directly.

Each source has an account-specific cache. Changing or disabling a pump source immediately
removes its data from the combined view, and changes the relay's upstream identity. A late fetch
for an old configuration is discarded. A failed source is named in the dashboard without
preventing the other source from fetching. Treatment merging keeps basal separate from bolus
and removes matching duplicated boluses/carbs from overlapping uploads.

A dual or square wave bolus is read as its direct part and its extended part, the second spread over the time it ran.
A MiniMed 780G does not report that time in the bolus entry, and until the bolus is over it reports 0 U for both parts
(seen in one person's log, December 2026). While such a bolus runs, GlucoWatch counts the direct part as set and the slow
part as an estimate, marked "about", in the chart and in the forecast. The length is the time left on the pump's
`DUAL_BOLUS` or `SQUARE_BOLUS` banner when CareLink sends one (not seen from a pump yet), else 30 minutes. When the bolus is over, the
pump's real amounts replace the estimate, and the length is the banner's, or the middle between the last answer that
said it runs and the first that said it was over when they are at most 15 minutes apart, or 30 minutes. A bolus that is
stopped is counted too high until the pump reports it. An export holds only what the pump reported. The insulin on
board shown is the pump's own number.

The fields are the ones other CareLink apps read (`deliveredExtendedAmount`, `programmedExtendedAmount`,
`programmedDuration`). No pump that sends a duration has been seen here yet; the CareLink log says when there was none.

CareLink data varies by pump and upload. The reader keeps `INSULIN` boluses, `MEAL` carbs and
`AUTO_BASAL_DELIVERY` pulses where supplied. A temporary basal (`TEMP_BASAL`,
`MANUAL_TEMP_BASAL`, `USER_TEMP_BASAL`, or a `tempBasal` object) is kept as a setting: percent
of the scheduled rate, or U/h, plus how long it was set for. While that duration is still
running the watch says it is on, the percent or the U/h, and the time left. A duration of 0
cancels it.

A running temporary basal is also read from the `basal` object: `tempBasalPercentage` or `tempBasalRate`, by
`tempBasalType`, with `tempBasalDurationRemaining` in minutes, or the `timeRemaining` of a `TEMP_BASAL` entry in
`pumpBannerState`. Other CareLink readers name these fields
([paul1956/CareLink](https://github.com/paul1956/CareLink/blob/master/src/CareLink/Records/PatientData/Basal.vb),
[xDrip+](https://github.com/NightscoutFoundation/xDrip/blob/master/app/src/main/java/com/eveningoutpost/dexdrip/cgm/carelinkfollow/message/PumpBannerState.java));
no real answer with one has been checked here yet. What is left is counted from the pump's upload time. Such a temporary
basal starts, for the app, when it was first seen running, since these fields carry no start. It ends early when a
later upload gives a remaining time of 0 beside a basal rate, with no setting, banner or marker of one that runs; an
absent field ends nothing. The phone's CareLink log
(`CareLinkLog`, sent by **Share logs**) records what each answer said about basal and why anything was left out.

A temporary basal is an interval (`TempBasal` in `core`): its start, its planned end, and the end it
really had when a cancel, a newer temporary basal or a suspend marker came first. A later pulse or
reported rate does not hide one that still runs. A percentage becomes U/h only with the rate
scheduled at that time, which today comes from a Nightscout profile: 130 % of 1.0 U/h is 1.3 U/h,
and across a change of the schedule the same percentage follows the new rate. CareLink's own data
carries no schedule, so with CareLink alone a percentage stays a percentage, for the screen and for
the forecast's basal input alike; it is never filled in from the single reported rate. An absolute
rate passes through. This describes the setting, not what the pump delivered (the pump also rounds).
On the phone the chart draws it in the basal row as a bar from its start to the end it really had,
labelled *Temp 130%*, or *Temp 130% · 1.3 U/h* with a known schedule; the line under the chart says
*Temp basal on · 130% · 18m left* while it runs.

CareLink answers with the last day, and each answer replaces that day in the app. A temporary
basal that CareLink shows only while it runs (the `tempBasal` object, with no marker in the
history) is carried over, so a later answer without it does not erase it; read again with less time
left, it stays one temporary basal from its first sight. What ended it (a cancel, a suspend) is
carried over too, and one set again after a stop is a second temporary basal. When a marker has both
`programmedDuration` and `effectiveDuration`, both are kept as they came and the planned length is
the programmed one: what the effective one means has not been checked against a pump. Also not
checked on a pump: whether the `tempBasal` object disappears at once when a temporary basal is
cancelled early. The app takes only a cancel, a newer temporary basal, a suspend, or the 0 described above as an early end.
A marker with `deliverySuspended=false` is no suspend: a MiniMed 720G sends one `LOW_GLUCOSE_SUSPENDED` like that with
every answer, stamped at the start of its 24 hours (seen in a log of 2026-12-26). Until 0.1.47 each was saved as a suspend.
A stop by hand shows in the answer's `pumpSuspended`: each answer that says `true` is kept with its time, and the first `false`
after it. The stop is known to the refresh interval; over a silence of more than 20 minutes its end is marked as not known.

`basal.basalRate` is shown as **Reported basal** in U/h at the pump upload's
timestamp. This is a rate setting, not measured delivered insulin or a reconstructed historical
schedule. The IOB value is taken from `activeInsulin`. No dose is calculated from a rate. The pump and uploading phone can have different clock offsets, so pump
events use `medicalDeviceTime` paired with `lastMedicalDeviceDataUpdateServerTime` when present;
the conduit clock is a fallback for older payloads.

## Local development with `.env`

1. `uv run --with playwright scripts/carelink_login.py` opens a visible browser and fills
   `CARELINK_USERNAME` and `CARELINK_PASSWORD` from `.env` where possible. Complete sign-in there.
   The session is saved outside the repository at `~/.config/glucowatch/carelink-token.json`.
2. Build/install a phone or watch debug APK. Dexcom defaults come from `.env`. Debug builds
   also fill the CareLink sign-in page from `CARELINK_USERNAME` and `CARELINK_PASSWORD`; solve
   the captcha there. Release builds contain empty credentials. This sign-in saves no
   password; the phone app keeps one only for report downloads, in Connect, Pump (see
   [export.md](export.md)). Tokens are never compiled into an APK.
3. `uv run scripts/carelink_to_phone.py --serial emulator-5554` moves the session into the debug
   app's private storage through adb stdin and opens **Dexcom Share + CareLink insulin**. Tokens
   never appear in adb command arguments. After the import is confirmed, the desktop copy is
   deleted. `--source CARELINK --also ''` selects CareLink alone.

Screenshots and fetched payloads with real data belong under the gitignored `data/output/` and
must not be published. This integration has emulator/network checks. Phone–watch pairing, syncing
and login copy also have an owner-reported hardware check dated 2026-11-04; see the
[verification status and limits](phone-link.md#what-is-verified) before generalizing to other devices.

The phone can write the cached CareLink rows, alone or next to Dexcom glucose, as CSV, and a
PDF that adds pump delivery to a Clarity-style glucose summary. The columns and the rules for
training on them are in [export.md](export.md).
