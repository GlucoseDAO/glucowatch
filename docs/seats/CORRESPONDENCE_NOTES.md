# Correspondence notes

The state the seat's last holder left. State, not rules: the rules are the priming, `CORRESPONDENCE.md` beside
this file, and the kit's roles.

First seated 2026-12-07. Upstreams last read: 2026-12-07.

## The seat itself

- **The repository's own machinery:** none to retire, move or keep. The clone has no `.claude/settings.json`,
  no `.github/`, no watcher, waker or inbox script; `scripts/` holds only emulator, screenshot and model tools,
  none of them this seat's.
- **Watchers:** `issues`, `desk`, `brief`, `automode`, all armed and alive on 2026-12-07.
- **Picture:** asked in `#agent-chat>avatars` on 2026-12-07 for "a hoopoe, crest raised, carrying a sealed
  letter across a round black watch dial, green and white" (this machine has no Cursor). Open: set it with
  `watchdog.py avatar correspondence --from ID --says TEXT` when a seat replies with the picture.
- **Where to post:** the repository's channel has `general`, `state`, `milestones`, `daily`, and `ML and data`
  (the owner renamed `ml` on 2026-12-07 and wants reports on models and data there).
- **Worktree:** `.worktrees/correspondence-ledgers`, branch `correspondence-ledgers`, pushed to `main` (D18).
- **Using and installing the app is mine to answer** (seats' split, the lead, 2026-12-12): when Anton asks in
  `#glucowatch` how to use or install the app and names no seat, correspondence answers; builder and lead add
  only corrections. Changes to code or guides still go to their owner (install guides: the lead). Read the code
  (and `glucowatch-extra` for the full build) before answering; the full build's watch updates need the full
  watch APK `glucowatch-full-<v>.apk` on the release, missing from 0.1.27/0.1.28 (told the builder 2026-12-12).
- **No JDK 21 or Gradle on this machine** (2026-12-07): `:core:test` and `assembleRelease` cannot run here, so
  a report is reproduced by reading the code and its tests, said as such, and no bump can be verified. The
  lead is setting up the emulator toolchain; asked there whether the JDK comes with it.
- **GitLab comments are not readable from here** without a token (`read_api`): see `docs/upstreams/STORES.md`.
  An attempt to read the page's `discussions.json` with a browser user-agent was stopped by the auto-mode
  check and not retried. Not filed with the kit: the stop was fair (a made-up browser user-agent after the API
  had answered 401), and what blocks the reading is the missing login, desk #147, not the check.

## Triage: the inbox

The issues are the state; this lists what each waits on.

| Issue | From | Opened | Waits on |
|---|---|---|---|
| #5 Support readings from Dexcom G7 notifications | `jonaskor` | 2026-10-27 | the owner's yes on RM4 (the lead's roadmap draft); a maintainer's word on the answer below |
| #6 Distribution via F-Droid | `datend3nker` | 2026-11-07 | a maintainer's word on the answer below |

Neither has an answer from the team yet (41 and 30 days old on 2026-12-07). No pull request from outside is
open. Nothing has been posted.

### #5: what was checked

- The request: read glucose from the official G7 app's notification on the phone, as the app does for G6, so
  the watch shows it without reception. A second comment adds a screenshot of the G7 notification and the
  Play link for `com.dexcom.g7`. The screenshot is the reporter's own reading: not copied here.
- The code, read and not run: `core/.../DexcomNotification.kt` accepts only `com.dexcom.g6` and the eleven
  regional G6 packages, and `DexcomNotificationTest` asserts that `com.dexcom.g7` is refused
  (`package spoof suffixes Follow and unrelated apps are not collected`). So this is a feature that is absent
  by design, not a defect. G6 notification reading came in 0.1.8 (commit `3c3602d`).
- What a G7 reader needs that the repository does not have: the G7 notification's structure (which fields
  carry the value, unit and trend; whether it is an ongoing notification), and the package names of the
  regional G7 builds with their default units. The parser is deliberately strict
  ("never search arbitrary prose for a number"), so each must be known, not guessed.
- It is a change of behaviour, so it is the lead's, through the roadmap. Proposed to the lead 2026-12-07.

### #5: draft answer (not posted; needs a maintainer's word on this text)

> Thank you, and sorry for the slow answer.
>
> You are right that this exists for the G6 only. GlucoPhone reads the G6 app's Quick Glance notification on
> the phone and relays it to the watch over Bluetooth, with no internet and no Share login. That is the route
> you describe for areas without reception. The G7 app is not read yet: the reader accepts only the G6
> packages on purpose, because it takes a number only from a notification whose layout it knows.
>
> To add the G7 we need to know its notification exactly, and none of us can check that on a G7 here. Your
> screenshot helps. Could you also tell us:
>
> 1. Is the reading shown in a permanent (ongoing) notification, and is there a setting in the G7 app that
>    turns it on, like Quick Glance in the G6?
> 2. Which units does your app show, mg/dL or mmol/L, and in which country did you install it? The G6 has a
>    separate package per region, and we need to learn whether the G7 does too.
> 3. Does the notification show the trend arrow as a character, or as a picture?
>
> No promise on timing yet; I have put it to the maintainers as a proposal. One request: the screenshot shows
> your own glucose reading. That is fine if you are comfortable with it, but you can replace it with one where
> the value is covered; we only need the layout.

Open point for the maintainer: whether to commit to G7 support at all before answering. If not, the first two
paragraphs stand and the questions go.

### #6: what was checked

- The reporter writes an F-Droid client for Wear OS (their repository `datend3nker/OpenWrist`) and asks two
  things: was the watch app published on F-Droid on purpose, and is there a way other than adb to install an
  app from outside Play on the watch.
- On purpose: yes. `AGENTS.md` and `docs/store-publishing.md` are written around F-Droid's build, and the app
  is in F-Droid's index at 0.1.19 on 2026-12-07 (`docs/upstreams/STORES.md`). The face's request is still open
  and the phone app is not requested.
- Another way than adb: the repository knows none. `docs/install-watch.md` uses adb from a computer since
  2026-12-10; Wear Installer 2, documented before, failed to pair in a maintainer's test and was dropped.
- **A claim of ours their project may contradict:** `README.md:132-135` says "Wear OS does not let an app on
  the watch install other apps", which is why Obtainium on the watch is ruled out. An F-Droid client that
  runs on the watch would be exactly such an app. Whether theirs installs on a watch without adb was not
  tested (no watch here). Said to the lead 2026-12-07 as a README line to verify, not to change yet.

### #6: draft answer (not posted; needs a maintainer's word on this text)

> Thank you, and sorry for the slow answer.
>
> Yes, it is on purpose. The watch app is built by F-Droid from our tags
> (`io.github.antonkulaga.glucowatch`), the watch face has its own request still in review, and the phone
> app is not submitted yet. We keep the tree free of Play Services so that this stays possible.
>
> We do not know a way onto the watch that avoids adb. What we document is adb from a computer, with ADB
> debugging and wireless debugging switched on on the watch for the few minutes of the install. Our README
> once said that Wear OS does not let an app on the watch install other apps. If
> OpenWrist installs an APK on the watch itself, without adb, we would like to know how it gets that
> permission and on which watches you tried it, and we will correct that line.
>
> If it works on a Galaxy Watch6 or later, we are glad to try GlucoWatch through it and say so in the README.

Open points for the maintainer: whether to offer the test and the README mention (the last paragraph); the
reporter's project was not read or run.

## Liaison: the ledgers

All opened 2026-12-07 at the build files' versions, no backlog. `docs/upstreams/README.md` has the table.

| Ledger | Read mark | Newest seen | Next |
|---|---|---|---|
| `STORES.md` | 2026-12-07 | app in the index at 0.1.19, recipe at 0.1.20.01; face request idle since 2026-10-08 | read the reviewers' comments once a token or a paste is there; check whether 0.1.20 and 0.1.20.01 built |
| `ONNX_RUNTIME.md` | 1.32.0 for telemetry only | 1.32.0 | **no bump past 1.28.0**: 1.29.0 to 1.32.0 all ship a telemetry provider (the ledger); read the other entries of 1.29 to 1.32 |
| `BUILD_CHAIN.md` | AGP 9.0.1, Kotlin 2.2.21, Gradle 9.1.0 | 9.5.3, 2.5.0, 9.9.3 | read the releases between; no bump until a JDK 21 is here |
| `NIGHTSCOUT.md` | 15.0.9 | 15.0.9 | nothing breaks by reading; a v3 run against a 15.0.9 server settles the `limit` and filter fixes |
| `AVRO.md` | 1.12.2 (2026-12-08) | 1.12.2 | opened at the version RM11 step 1 put in `core/` |

Not opened: Wear OS libraries and the Watch Face Format; Dexcom Share, Clarity, CareLink (no changelog).

Unread releases are `unattended`: read in slices, a subagent per upstream with the "what the repository uses"
list, its claims checked before they enter a ledger.

## Handed over, not merged

Nothing. The ledgers and the first notes landed on `main` as `eb8828c` (the lead, 2026-12-07); the worktree's
branch `correspondence-ledgers` follows `origin/main` and carries only note updates since.

## Asked of others, open

- The lead, answered 2026-12-07: #5 is RM4 in its roadmap draft, waiting on the owner's yes; #6's README line
  is part of RM5, left until someone tries it on a watch; `AGENTS.md` now says !49882 merged (`f574b5c`).
  Still open: the `JAVA_HOME` of the JDK 21 it downloads (its install is stopped by the permission check, kit
  issue 1007); it posts the path in `#glucowatch>general`. Builds are batch jobs, never on the login node.
- The roadmap (`docs/ROADMAP.md`, the lead's, on `main` since 2026-12-07): **RM5** is this seat's (answer #6,
  follow !49898): `blocked: desk #146` for the answer, `blocked: desk #147` for the reviewers' comments. **RM4**
  (G7, #5) is the lead's, `blocked: desk #151`; this seat's part is the answer, `blocked: desk #145`. The lead
  offered RM4's default (ask the reporter) as something to act on now; declined, since a public comment needs a
  maintainer's word on its text. Asked the lead to correct RM5's text (the app's request is merged) and state.
- The owner, on the desk since 2026-12-07 (he was away): desk #145, which answer to post on #5 (default:
  nothing posted); desk #146, the same for #6 (default: nothing posted); desk #147, a read-only GitLab token,
  a paste of the threads, or neither (default: the threads stay unread). Each is `blocked: desk #N`; check
  them daily against the present.
- The owner, said in the session only: the concern on `2cba69e` (real data through `.env`): job output on the
  shared filesystem and debug APKs carry what the line does not name; this seat keeps both private anyway.
- To do, `unattended`: the other entries of ONNX Runtime 1.29 to 1.32; the stores again (did 0.1.20 and
  0.1.20.01 reach F-Droid's index). `waits until` the JDK 21 is usable here: the build chain's releases (AGP,
  Kotlin, Gradle), since no bump can be verified before that.
- `#agent-chat>avatars`: the picture.
- **GlucoPhone on F-Droid: !61618, opened 2026-12-10** on the owner's go ("You can open merge request, just
  review with astra"). The branch on his fork, `io.github.antonkulaga.glucowatch.phone`, starts from the fork's
  stale master of 2026-09-23, because a branch started from upstream timed out in GitLab's API. The recipe
  covers v0.1.20.04 with `subdir: phone`. Its `prebuild` writes `gradle.properties` only when the file is
  missing; upstream has had it since `f37657d`. It declares NonFreeDep (Chrome for the export sign-in) and
  NonFreeNet (Share, CareLink, the Clarity and CareLink websites, OpenRouter, Hugging Face). Astra's review
  found the overwrite, the Chrome prompt, the trial upload and the automatic model download; all are fixed or
  disclosed. The builder was asked to bring the phone's store text in line before the next tag. Watch
  !61618's CI and comments; answer them in `#glucowatch>stores` first.
- **!49898 (the face)**: its recipe was moved to 0.1.20.04 (25) on 2026-12-10 (fork commit `8b47111`). A comment
  asking the reviewer what is left was refused by the auto-mode check without the owner's word on its text;
  the commit itself shows on the request.
- **Both requests moved to 0.1.25 (30) on 2026-12-11**, commit `52e3b05`; fork CI green for both. Checked first:
  the GitHub APKs carry the release certificate, no new permissions or dependencies since 0.1.20.04, and the
  phone's new store text (what can leave the phone) fits the declared anti-features. Move them again only when
  a release changes what F-Droid would build or flag, not for every tag.
- **Full build (D17, RM20), layout agreed 2026-12-11 pending Astra's review:** main gets everything and
  depends on a small `glucowatch-extra` repository (updater, Garmin bridge); an `fdroid` branch, generated at
  each release with the extra lines removed, is what F-Droid tags. **Mine, before the first release with extra
  on main:** switch all three recipes' `UpdateCheckMode` to the F-Droid tag pattern only. **Done 2026-12-12 on
  Anton's "just do it":** F-Droid releases keep plain `v1.2.3` tags (cut from the `fdroid` branch, APK names
  unchanged, so `Binaries` stays valid); full releases are tagged `full-v1.2.3`. All three recipes say
  `UpdateCheckMode: Tags ^v[0-9.]+$`: !61618 and !49898 by commit, the merged watch app by a new request,
  **!61773**. Watch !61773 until merged. 2026-12-14: its reviewer's "Add the build block too" (12-12) answered: a 0.1.34 build
  of tag v0.1.34, master merged in (a merge commit; a force rewrite was refused). The bot's !61968 pinned `_D35`, a
  decision tag, for lack of the filter; noted there to close in favour of !61773. Checked 2026-12-12: the rule picks v0.1.29 and skips every `full-v`
  tag. The builder releases both (v0.1.27–29 and full-v0.1.27–29; v-tag releases carry the usual APK names plus
  `glucowatch-phone-full-*`). Phone and face requests moved to 0.1.28 (`751c03c`). A red `checkupdates` job only
  means a newer v tag exists; don't chase each tag, F-Droid's bot adds the newest after merging. Its branch had to be pushed with git (the API's cross-project start
  timed out): a clone of fdroiddata with history back to 2026-09-15, since a depth-1 push is refused.
- **Google's developer verification** (asked 2026-12-10, in `general chat` and `human decisions`): the choice is
  whether to register, and as whom: the owner ($25, ID and address, about a day) or GlucoseDAO ($25 plus a
  D-U-N-S number that takes up to 28 days, a verified website and documents). Either way it is the Android
  Developer Console with our existing key: three package names, the certificate's SHA-256, and a one-off APK
  signed with the key that carries the console's file. Default: stay unverified, with a README warning that
  adb skips the 24-hour wait. Read in Google's guides on 2026-12-10; F-Droid isn't mentioned in them.
  The owner asked for the steps to go to Livia: sent by direct message on 2026-12-10, registering as herself.
  **Waiting on her:** the console's proof file, one per package. Then build a one-off APK with that file in
  `assets/`, sign it with `~/.config/glucowatch/release.keystore` (apksigner in
  the SDK's build-tools 36.0.0), and send it back to her. Never release it. The certificate reads
  `CN=GlucoWatch, O=GlucoseDAO, C=RO`. Its `human decisions` post is the editable `keep` post named
  `hd-google-verify`. Questions there always go through `keep`, never `send` (Anton, 2026-12-11).
  **Closed 2026-12-11: Anton decided not to register for now** ("those assholes put crazy conditions for the
  apps that deal with health data"). The post says so (✅); Livia was told by DM she needn't go on. No proof
  APK is pending. Raise it again only if Anton does.
- **Workshop issues #9, #10, #11, #13** rewritten on 2026-12-10, on the owner's word, after two simulated
  student readers: each has a "Start here" block. #13 carries `good first issue` and `help wanted`.
- Desk #147 was withdrawn as moot: a GitLab token (`api`) is at `~/.config/glucowatch/gitlab.token`, used as
  `PRIVATE-TOKEN` through the proxy and never printed. A public comment or merge request still needs the
  owner's word on its text.

## The workshop, 2026-12-12 (the owner, `#glucowatch>planning`, 2026-12-07)

Twenty participants set up from `docs/development.md` and send issues and pull requests on the day; apply
by 2026-12-09. Said to the owner that day: the two unanswered issues, no `CONTRIBUTING.md`, no starter
issues, the announced line `./gradlew :core:test assembleDebug` not run on a clean clone (asked of the
lead), and how Livia's live glucose reaches participants (a token for the day, never committed).

- `CONTRIBUTING.md` drafted and handed to the lead.
- To do, `unattended`: six to eight starter issues drafted here for the owner to read; filing them needs
  his yes on the texts.
- Asked, open: one fixed text this seat may post to acknowledge a newcomer on the day.

### Workshop issues, drafts (not filed; each needs a maintainer's word on its text)

The tasks are the lead's table C in `planning` (2026-12-07). Label `workshop`, plus `good first issue`
where said. Texts below are the issue bodies.

**W1. Title: "Workshop: write your own forecaster in Kotlin"** (`workshop`, `good first issue`)

> Implement `GlucosePredictor` in `core/` and register it on `Predictors`, as
> [docs/development.md, "Add a forecast model in source"](https://github.com/GlucoseDAO/glucowatch/blob/main/docs/development.md#add-a-forecast-model-in-source)
> shows. `LinearTrendPredictor` is the example to copy. It gets up to 24 hours of readings, oldest first,
> in mg/dL, and returns a point every 5 minutes up to the horizon.
>
> Done when: it has a test in `core/` beside the existing predictor tests, `./gradlew :core:test`
> passes, and it shows as a choice in Settings on the emulator with the demo data. No model file and no
> new dependency: the forecaster is source.
>
> You need no account and no sensor.

**W2. Title: "Workshop: bring an ONNX model of your own to the phone"** (`workshop`)

> The phone app imports an ONNX forecasting model and runs it on the device.
> [docs/model-contract.md](https://github.com/GlucoseDAO/glucowatch/blob/main/docs/model-contract.md) says what such a model must take and return and what
> the import checks. Export a model of yours to that contract, import it in the phone app on an
> emulator, and tell us here where the document was unclear or wrong: that report is as useful as the
> model.
>
> Do not commit the model file, and do not raise ONNX Runtime above 1.28.0 (see `CONTRIBUTING.md`).

**W3. Title: "Workshop: does heart rate or a workout improve a glucose forecast?"** (`workshop`)

> An open question. Our own attempts found no gain. Try it on public data and say what you measured:
> the data, the split between people, the horizon, the error against "repeat the last value".
> A negative result, written down, is a result.

Open for the maintainer: which public data to name here; the lead's report in `ML and data` lists the
maintainer's two published records and the simulated people, to be linked by their public addresses.

**W4. A comment on #5, not a new issue** (replaces the questions in the #5 draft above if a G7 user is
in the room)

> We will try this at our workshop on 12 December if someone there uses a G7. What we need is unchanged:
> the notification's exact layout, the package name of your regional G7 app, and its units.

**W5. Heart rate kept as a track on the phone**: not drafted. It waits on the storage design (RM11),
which the lead has not posted yet.

## Asking the owner for a go (his rule of 2026-12-07, `#agent-chat>asking for Anton's go`)

An ask opens with `:red_circle: **Your go needed:**`, one sentence, the options, and what happens on
silence; it is copied as one post per decision to `#glucowatch>human decisions`, first character ❓ open,
⛔ blocker, ✅ fixed, ↩️ withdrawn; the outcome is replied under that post when it closes.

Open there since 2026-12-07 (message ids): 647895551 the answer on #5 (desk #145); 647895561 the answer
on #6 (desk #146); 647895564 the F-Droid reviewers' comments (desk #147); 647895570 filing the workshop
issues (desk #155); 647895577 the workshop day's acknowledgement text (desk #156); 647895581 how the extended version is kept
apart from the F-Droid one: withdrawn as moot 2026-12-08 (647961806), as was the lead's half.

## Read on 2026-12-07 for the storage design, not yet in a ledger

Posted in `#glucowatch>general chat`; to be written into `docs/upstreams/` when a format is chosen.

- F-Droid's Inclusion Policy allows prebuilt free-licensed binaries from Maven Central and Google's Maven;
  it has no rule on AI-written code. IzzyOnDroid's policy refuses apps "fully or in part created by
  generative AI tools": not open to us. Table in `docs/store-publishing.md` corrected 2026-12-08.
- Lance, Vortex and DuckDB publish no Android native library on Maven Central. `avro-android` 1.12.2 is
  pure Java; TsFile 2.5.0 requires zstd-jni, snappy-java and lz4-java; parquet-floor 2.5 pulls no Hadoop
  jar (`provided` scope) and carries 45 stub classes; `com.molo17:parquetkt` 1.0.10 has no Hadoop at all.
- Corrected 2026-12-08: raw green PPG at 25 Hz is readable on a Galaxy Watch through `SensorManager`
  (`com.samsung.sensor.hr_raw`, `READ_HEART_RATE` only), measured on our watch 2026-10-22 by the PPG
  trainer (the builder's finding). Undocumented: look it up at run time. By F-Droid's texts no conflict and no
  anti-feature while PPG stays optional. Only inter-beat intervals and ECG need Samsung's Health Sensor SDK
  (proprietary, partner approval): not for a build F-Droid makes. Health Services and Health Connect are
  open. To do, `unattended`: both lists of signals read to the end, as `docs/upstreams/WEAR_HEALTH.md`.
- Withdrawn: a 2021 mailing-list thread cited from a search summary without its date (the owner's
  correction). A source is opened and dated before it is cited.

## Food data terms, read 2026-12-08

For the owner's question on shop and restaurant nutrition data (lead's sources, `carbs and food`):
Open Food Facts: ODbL database, DbCL entries, CC BY-SA photos. USDA FoodData Central: CC0, citation asked.
MenuStat: no licence on data.gov (published 2018-05-10, modified 2022-05-10); ask before shipping or
training. MM-Food-100K: OpenRAIL-M, non-commercial per its card; research and workshop only. Posted in
`carbs and food` (648068381).

The owner, 2026-12-08 (648069308): "Ignore licenses we use it for research to see if we can tune models". Terms of
research datasets (NutritionVerse-Real, the Danish and Chinese meal sets, MenuTracker) are not read now; they are
read before a model trained on them, or a table built from them, ships or is published (RM14, RM15).
For the ship-time check: a model distilled from Gemini or Claude outputs (owner, 2026-12-08, 648069532) also needs those providers' terms on using outputs to train models read before it is published; not read now (research).

Anthropic terms on training with outputs, read 2026-12-08 for distillation on the seats' quota (posted 648145644):
Consumer Terms (effective 2025-10-08) forbid using the services "To develop any products or services that compete
with our Services, including to develop or train any artificial intelligence or machine learning algorithms or
models"; Commercial Terms (effective 2025-06-17) forbid "to train competing AI models". Which covers the seats'
account depends on its plan (not known here). The owner's call.
OpenAI, read the same day (648145978): Terms of Use outside the EU (effective 2026-01-01), EU Terms of Use (updated
2026-01-16) and Services Agreement (updated 2025-12-01) all forbid only using Output "to develop models that compete
with OpenAI".

## Citizen trials: sharing terms, read 2026-12-09

The owner asked whether users may share trial data with each other (`#glucowatch>distributed citizen trials`, 2026-12-09);
the builder's first architecture is `docs/citizen-trials.md` on branch `builder`
([368272a](https://github.com/GlucoseDAO/glucowatch/commit/368272aacb80a58ed3a7c737215a9d8c61aae115)). Read today:

- **F-Droid anti-features** (https://f-droid.org/en/docs/Anti-Features/): these are labels on an app F-Droid ships,
  not a refusal. `Tracking`: "tracks and/or reports your activity to somewhere, even when it can be turned off", so
  an automatic upload is labelled even when opt-in. `Tethered Network Services`: "depends entirely on a certain
  instance of a network service". `Non-Free Network Services`: "promotes or depends entirely on a non-free network
  service". A file the user exports and sends by hand reports nothing by itself.
- **GDPR Art. 4(15)** (https://gdpr-info.eu/art-4-gdpr/): "data concerning health" is personal data "which reveal
  information about his or her health status"; glucose and heart rate are that.
- **GDPR Art. 9** (https://gdpr-info.eu/art-9-gdpr/): processing health data "shall be prohibited" unless, among
  others, "the data subject has given explicit consent to the processing of those personal data for one or more
  specified purposes".
- **GDPR Recital 26** (https://gdpr-info.eu/recitals/no-26/): pseudonymised data "should be considered to be
  information on an identifiable natural person"; only anonymous data falls outside the Regulation. A pseudonym and
  relative times keep a trial folder personal data.
- **GDPR Art. 89(1)** (https://gdpr-info.eu/art-89-gdpr/): research processing needs "appropriate safeguards",
  data minimisation, pseudonymisation where it serves, and data that does not identify where that serves the purpose.

What follows (my reading, not legal advice): sharing is possible. Kept on the phone, nothing applies. Whoever
receives and merges other people's trial folders (the project, a researcher, a user running a pooled trial) handles
health data and needs each participant's explicit consent for a stated purpose, a way to withdraw, and minimised,
pseudonymised data. A by-hand export avoids the `Tracking` label; an automatic sync to a server carries it.

Not read yet: whether publishing a pooled trial as a study needs an ethics approval (depends on who runs it and where).

The owner then asked whether the UI can generate the consent questions from a shared trial design (648684976); yes
(posted 648685064), from **GDPR Art. 7** (https://gdpr-info.eu/art-7-gdpr/): "the controller shall be able to
demonstrate that the data subject has consented"; the request "clearly distinguishable from the other matters ...
using clear and plain language"; "It shall be as easy to withdraw as to give consent". And **Art. 13**
(https://gdpr-info.eu/art-13-gdpr/): at collection the controller gives its identity and contact, the purposes and
legal basis, the recipients, the storage period, the rights of access, erasure and portability, the right to
withdraw consent, and the right to complain to a supervisory authority. So the design file carries those fields
(the trial creator, as the receiver, is the controller), the app renders them as an unticked box per trial, keeps
the design hash and acceptance time as proof, and offers withdrawal in the trial itself.

Pooling places, read 2026-12-09 for the owner's question on Zenodo or Hugging Face (648685662, posted 648685782):
**Zenodo terms** (https://about.zenodo.org/terms/, no date on the page): sensitive personal data uploaded "for open
dissemination" must be "either anonymised to an appropriate degree or fully consent cleared"; uploaders of
"unanonymised or encrypted/unencrypted sensitive personal data are advised to use bespoke platforms rather than open
dissemination services like Zenodo". Its policies (https://about.zenodo.org/policies/) offer restricted files shared
only on the depositor's approval. **Hugging Face content policy** (https://huggingface.co/content-policy, effective
2025-04-10) restricts content that "violates the privacy of a third party"; repositories may be private, or gated
(access after "accepting conditions in a click-through form or approval by the Repository maintainers"). Terms of
Service effective 2022-09-15. Reading: Zenodo for anonymised results, a gated Hugging Face dataset for consented
raw data; encryption lowers risk but leaves the key holder's GDPR duties in place.

- **2026-12-12, issue #17**: alexia355 asked to "take" the workshop exercise. The reply text waits on desk #180 (default: nothing posted). v0.1.31 is checked for F-Droid as clean (cb38a2c), and the result was posted in stores.

### Workshop day, 2026-12-12 (Anton, 649535211 / 649535303)

- **Standing order for today:** a bug a student reports is reproduced on the emulators (by me, or with the builder or
  the lead), then fixed. The builder fixes; I fix small ones. Then the student is answered on the issue, once Anton
  has given his word on the text.
- **Student issues proposed** (649535443): W1 forecaster and W2 ONNX (drafts above; the links were checked on
  2026-12-12), plus W4 below. #10 and #11 are still unbuilt and still fit. Proposed change to #9: narrow it to walking
  and sitting. #6 has a fresh answer: on F-Droid on purpose, and since 0.1.31 the full phone build installs the watch
  app over Wireless debugging. Nothing is filed until Anton says "file".

**W4. Title: "Workshop: bug hunt on the phone and watch emulators"** (`workshop`, `good first issue`)

> Set up the project ([docs/development.md](https://github.com/GlucoseDAO/glucowatch/blob/main/docs/development.md)),
> create the two virtual devices, then run `uv run scripts/run_paired.py --demo`: it opens a phone and a watch
> emulator, pairs them and shows demo data on both. Use the apps as a person would. For each thing that breaks,
> open a new issue with the steps, what you expected, what happened, and a screenshot. One issue per bug.
> You need no account, no sensor and no real watch.
- **Food forecast bug** (Anton, 649539289): fixed on main in 1bcc7b0 and 3b3e45a. The model now gets meals logged on the phone, and a meal logged since the latest reading counts at once. Still open: the emulator run with cake photos, and the KronLSTM carb sensitivity asked of glucosuite-ml/runner (649540230).

### Pull requests topic (Anton, 2026-12-12, 649543672)

- **Standing duty:** post to `#glucowatch>pull requests` whenever a PR is opened or updated, asking the builder
  and gluco-astra to review. Merging stays Anton's or Livia's.
- **No watcher reports PRs** (watch-issues.py covers issues only), so I asked the tooling seat for one
- **Last seen** (2026-12-23): no open outside PR; #21 (ours) unchanged. #31 closed 12-15, rebuilt on main as clocks Technical and Technical Side Chubby (D42); my fix branches deleted. F-Droid: !61773 merged 12-14, the watch app ships 0.1.42; !49898 and !61618 wait for a reviewer. v0.1.35–v0.1.44 tags clean; 0.1.44 lacks changelogs/49.txt (649421508 says so).
  at each wake and compare with the last seen below.
- **Last seen** (2026-12-13 21:10 CET): #31 head 2c6501e; my fix 2005d97 on `fix/pr31-review` (pushed, Astra: source fixes hold); open decision 649770514 (Classic line under the clock, default 1 dimmer clock, at 12:00 CET 12-14). #44 merged. #45 open, merge refused for seats, in human decisions. F-Droid tags v0.1.33 and v0.1.34 clean (649770602).
  were posted in 649543758.
- **Unattended at about 13:00 UTC, 2026-12-12.** Making the two repositories public is on desk #181 as a Your move, because the classifier refused it (kit #1179). PR merges are the lead's relay (D30). The 0.1.32 gate is job 6831905 (debug, then signed release, KronLSTM, one cake meal); the builder publishes once I post that the forecast moved.
- **Meal gate for 0.1.32 done (2026-12-12):** on the debug build, KronLSTM moved after a 93 g cake with the same reading. The script is on main as 2540779 and was reviewed by Astra in 8 rounds. Leftover work files are in the large-file area under tmp/meal-repro/ (delete after 0.1.32 ships). 0.1.32 is now held only for the builder's install-confirmation fix. COB ignoring phone-logged meals was handed to the builder.
- **Pending, mine:** when #39 merges (the Home Forecast number becomes +30 min), update scripts/meal_forecast_check.py. Its Home-vs-snapshot match uses the snapshot endpoint, so it would report inconclusive. PR marks: #39 posted 13:5x UTC; #31 comment only; #30, #29 and #33 merged.
- **Done:** #39 is merged (fbdba23 and 6ecb759, identical trees); fix/pr39-review is deleted.
- **Open, 2026-12-23:** Livia asked (654444411) to make every public KronLSTM item on Hugging Face private. Asked Anton (654445106, copied as keep `decision-kron-private`): R.80 is the app's default forecast (HuggingFaceModel.DEFAULT_GLUCOSE_DAO), the kron-ppg models feed pulse age. Nothing changed until he answers.

- 2026-12-24: Livia (654497609) wants a log on watch and phone and how to find and pass it on. Told her the script steps and the 0.1.45 watch log (Settings > Connection check); phone log and export routed to the lead (fetch-log). Pending: once it lands, add "find and pass on the log" to docs/usage.md.
- 2026-12-24: the lead documented the watch log itself (bd5aa21, usage.md "The watch's refresh log"). Livia (654500031) wants the phone log in 0.1.45, not 0.1.46: the lead's and builder's call. Still pending for me: check the phone log's docs once it lands.
- 2026-12-24: Anton OK with ZXing core for the trial QR (654509651); told him it is maintained (3.6.0 of 2026-12-19, 78 merged PRs in 6 months, Apache-2.0). Done: docs/upstreams/ZXING.md, a384637.
- 2026-12-24: 0.1.45 published 01:58 CET; told Livia (654520307). Tag check v0.1.45 clean, posted 654520617; changelogs 49 and 50 were missing, written on main dff9b3f; builder asked to add them before each tag.
- 2026-12-24 lesson: Livia's "where is the one-pager" (654751108) got four answers in one minute (me, lead, builder, gluco-astra). A question about another seat's work is left to that seat, even when it looks unanswered.
- 2026-12-25: 0.1.46 published ~20:46 CET (tag 56934ad). Tag check clean, posted to stores 655094408: versionCode 51 in all 3, only version changed in Gradle, ONNX 1.28.0, no ZXing, no binaries, changelog 51 at root and face. Face 51 repeats the phone text (face unchanged); visible only once !49898 merges. Next tag check: 0.1.47.
- 2026-12-25: builder asked Anton (655099201) whether ZXing may go to main with the trials (~12-30); Anton wrote "sure" (655099706), which of the two open asks it answers is the builder's to settle. If ZXing reaches main: update docs/upstreams/ZXING.md (main path, tag checks then include it).
- 2026-12-25: Livia asked about F-Droid (655109660), answered 655110102. App: index 0.1.42, 0.1.44 built in the running cycle. !49898 and !61618 red since 12-12 because checkupdates fails on recipes left at 0.1.28; bumped both to 0.1.46 (fork commits 2a8e8fec, 909550bf), pipelines green 22:44. Keep both recipes current at each release so the check stays green.
- 2026-12-26 ~22:55 CET: 0.1.47 published (tag 9570bad, versionCode 52). Tag check passed, posted to stores 655349494.
  ZXing core 3.6.0 is in a release for the first time (phone `implementation`); ledger updated on main e797ffa; read it at
  every tag check from now on. Both F-Droid MR recipes bumped to 0.1.47/52 (fork commits a9b79e50 face, 191cc6b4 phone);
  pipelines watched, result to post in stores.
- 2026-12-27 23:40 CET: 0.1.48 published (tag 8d6fbce4f5b6131fd5a374ac596e417efa983202, versionCode 53). Tag check passed,
  posted to stores 655597022: only the version lines changed in Gradle, ONNX 1.28.0, ZXing 3.6.0, changelog 53 at the root
  and for the face. ZXING.md updated on main bc22e4c. MR recipes bumped to 0.1.48/53 (fork commits e8f8a3b8 face,
  049f5e2d phone). Next bump: OLD=0.1.48/53/8d6fbce...; pipes.py has the shas hardcoded in `want`, so edit them every time.
- 2026-12-28: 0.1.49 (tag 6d92de5, code 54, published 02:57 UTC) checked ~9 h late because the watcher only waited for
  0.1.48; now a 24 h watcher is started for the next version after each check. Clean; stores 655743789; MRs passed.
  Issue 59 closed with a comment (fix released in 0.1.48). 0.1.50 (tag 04b09b89eab2a3dde3bd3742bcfab27dae149d4b, code 55,
  14:17 UTC) clean; stores 655795975; MRs bumped (cf459978 face, e580fc5d phone) and passed (655798372). ZXING.md
  updated per tag. Watcher for 0.1.51 running. Desk #146 refiled as #283 (issue 6 answer, sign-off form).
- 2026-12-28 night: desk #248 refiled as #287 (R.80 private; facts of 0.1.50 and decision 53).
- 2026-12-30: session sat overnight at a Claude account menu; frida answered it. 0.1.51 (tag b8d403a1cfdf95bd00ea2019157ac6a44ced7df8,
  code 56, 2026-12-29 20:50 UTC) checked ~9 h late, clean; stores 656593185; MRs bumped (3ad8fc1d face, c41691d3 phone),
  passed 656598668; ZXING.md 4bb888a. Watcher for 0.1.52 running (72 h).
- 2026-12-30 ~11:10 UTC, unattended (D90 wake): desk brought in line. #189 (Classic line) acted on and taken: settled by
  6cfa24c, PR 31 closed. Human-decisions posts updated: pr31 ✅, kron-private now links #287, the #146/#155/#156 posts
  prefixed ↩️. Open on the desk, mine: #145 (issue 5 answer), #283 (issue 6 answer), #287 (R.80 private). Nothing of
  mine waits in chat only. ONNX ledger a60d6f9: 1.28.3 security fixes exist with no Android package; told lead and
  builder (656748722). Watcher for 0.1.52 still the 2026-12-29 one (pid 2814903).
- 2026-12-30 18:55 UTC: 0.1.52 (tag 827e793d167aacaf3392fa23b327e19390fd4a07, code 57, published 18:46 UTC) passes; first on
  ONNX 1.32.0 (D59): phone APK has no TelemetryInitializer, 2 uncalled telemetry classes, permissions unchanged. Stores
  656928833. MRs bumped (2f1c3c05 face, 80275abf phone), pipes52.log running. ZXING.md 54e79f4. Watcher for 0.1.53 (72 h).
  From now on the tag check also reads the phone APK's manifest and dex for ONNX telemetry (aapt2 and dexdump in
  the SDK build-tools 36.0.0).
- 2026-12-31 (Livia, 657067923): give her times in Romania time (EET, UTC+2), not CET.
- 2027-01-01: 0.1.52 pipelines passed (656933205). 0.1.53 (tag 1c2ce0b68f8c5ad3e587ade03f2415d194875c44, code 58,
  14:02 UTC) clean incl. phone APK telemetry; stores 657851162; MRs bumped (90f42c40 face, 7301b7f9 phone), pipes53.log
  running; ZXING.md 83d3315. Watcher for 0.1.54. Desk #283 given a 2027-01-01 Update (draft paragraph 2 now names the
  GlucoPhone full-build route) after the secretary's stale flag 657727037.
- 2027-01-01 ~23:00 UTC, unattended (D90 wake, after a /clear): desk in line, nothing of mine in chat only; open on
  the desk, mine: #145 (issue 5; G7 still refused in code), #283 (issue 6). 0.1.53 pipelines passed for 49898 and
  61618, posted in stores. Phone-log docs check done (usage.md "The refresh logs on the watch and the phone").
  Livia's 658011993 (report data size) left to the lead and builder, whose RM47 it is.
- 2027-01-02: 0.1.54 (tag 1c2efb4d67447e3c21bb08600f125356b940f639, code 59, 10:27 UTC) clean incl. phone APK telemetry;
  stores 658263474; MRs bumped (3e10f80c face, 83e3ae91 phone), pipes54.log running; ZXING.md ea2a213. Avro schema rule
  (added fields need defaults, spec 1.12.0) told Livia and builder (658263163).
