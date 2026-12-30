# GlucoWatch

Wear OS app and watch face, and an optional phone app. The watch reads Dexcom Share or the
user's Nightscout itself, or takes them from the phone app over Bluetooth. There is no project
server. License is Apache-2.0 (`LICENSE`). This is not a medical
device.

## Start here

This file records repository constraints for agents and maintainers. Step-by-step commands
for contributors and users live in the guides below; keep them consistent with the code.

| Task | Guide |
|---|---|
| Clone, SDK/JDK setup, AVD creation, first simulator run | [docs/development.md](docs/development.md) |
| Fork, branch, checks, commit and pull request | [CONTRIBUTING.md](CONTRIBUTING.md) |
| Install/update the phone app, or test a local build on a phone | [docs/install-phone.md](docs/install-phone.md) |
| Install/update the watch app and face, or test a local build on a watch | [docs/install-watch.md](docs/install-watch.md) |
| Connect sources and pair the apps | [docs/usage.md](docs/usage.md) |
| Release signing and store requirements | [docs/store-publishing.md](docs/store-publishing.md) |

Use demo data for a first run and public screenshots. Do not mix emulator instructions,
physical-device installation and release publishing in one walkthrough. Check SDK versions,
launcher options, APK paths and defaults against their source before documenting them.
An emulator check is not a hardware check; preserve the distinction in test reports.

## Modules

| Module | Id | Role |
|---|---|---|
| `core/` | JVM library | Dexcom Share and Nightscout clients, `SourceSync` (the fetch both apps use), glucose and treatment models, `GlucosePredictor`, demo data, the phone link protocol (`link/`), desktop CLI (`:core:run`) |
| `app/` | `io.github.antonkulaga.glucowatch` | Wear app, minSdk 33 (Wear OS 4). Fetches on a schedule, caches readings, settings, five complications, three tiles |
| `watchface/` | `io.github.antonkulaga.glucowatch.watchface` | Watch Face Format XML, minSdk 33 (Wear OS 4). No Kotlin sources. Shows the app's complications |
| `phone/` | `io.github.antonkulaga.glucowatch.phone` | Optional Android app, minSdk 29. Standalone dashboard, source setup, local forecasts, history/exports and Bluetooth RFCOMM relay. No Play Services |
| `android-shared/` | Shared source directory | Android UI, alarms, reports and utilities compiled by phone and watch |
| `onnx-inference/` | Shared source directory | ONNX inference adapter compiled by phone builds and watch debug builds |
| `scripts/` | Python developer tools | Emulator launchers, captures, replay and checks; run with `uv run` from the repo root |

`versionCode` and `versionName` live in `app/build.gradle.kts`, `watchface/build.gradle.kts` and
`phone/build.gradle.kts`. Keep the three modules on the same pair. A store that publishes a higher `versionCode` is the only
one that can update that install until the others catch up.

## Credentials and source behavior

Release builds write empty developer defaults into `BuildConfig`. Debug builds compile supported
`.env`/environment values in, including Dexcom/Nightscout credentials, CareLink username/password
and phone Hugging Face defaults. Debug APKs can expose these values; keep them private.
`.env` is optional and gitignored. Never commit it or put filled defaults on a release path.
Set the debug source explicitly when needed; phone, watch and CLI defaults are not identical.

Credentials at runtime stay in the app's private storage and are used for their selected service,
including Dexcom, the user's Nightscout, CareLink or an explicit model download. Phone–watch
credentials are sent only between devices the user paired, sealed with the pairing key.
Dexcom regions: `shareous1.dexcom.com` (outside US), `share2.dexcom.com` (US), `share.dexcom.jp`.
Follow [configuration import](docs/configuration-import.md), [CareLink](docs/carelink.md) and
[model download](docs/prediction.md) rules for each source's tokens and redirects.

The phone app and its link (why RFCOMM and not the Wearable Data Layer, pairing, encryption,
permissions and dated emulator/hardware verification) are in `docs/phone-link.md`. The Data Layer is
Play Services; do not add it. Keep `PhoneLink.SERVICE_UUID` and installed pairing compatibility.
Bump `PhoneLink.VERSION` for incompatible message-layout changes; changing the UUID is not
an alternative to protocol versioning.

What a watch must do toward the phone, whatever its brand, is `docs/watch-link.md`: numbered requirements
(W1…) and the logical messages. The Garmin watch app lives in its own repository, `gluco-garmin`, and pins
that spec's version. Change the spec here first, then both watches. The phone side of Garmin needs Garmin's
closed Connect IQ Mobile SDK, so it belongs only to a full build (`docs/DECISIONS.md`, D17), never to a
commit tagged for F-Droid.

Nightscout support (API v1 and v3, tokens, what each loop uploads, freshness rules) is described in
`docs/nightscout.md`. Nightscout is free software the user runs, so it is not a second proprietary
service. Keep it read-only.

When a network will not reach Dexcom, `docs/carrier-blocking.md` has what each failure means, the
fallback order the watch walks (another route, then DoH on a DNS failure only, then a proxy), and
the connection check behind Settings. `NetworkFailure.classify` is the one place that decides which
layer a failure belongs to; add a kind there rather than matching exception text elsewhere. The DoH
step must stay off by default and must never run speculatively: on an IPv6-only mobile link it
hands the app IPv4 addresses the link cannot route.

The cache on the watch is tagged with `Settings.accountKey`. Anything that caches per source must
go through the repository's `cached()`/`store()` (for `SourceSync`, through its `SyncCache`), so a
fetch that finishes after the user switched source cannot mix its data into the new one. The phone
app's `PhoneRepository` follows the same rule, and a relayed day carries `upstream`, which changes
with the phone's account.

Demo data must keep working with no account and no network. That is what makes the proprietary
Share service acceptable to F-Droid (`NonFreeNet`). A build that only works when Share is reachable
fails inclusion.

Forecast is optional. New models implement `GlucosePredictor` in `core/` and are registered on
`Predictors`. Ship bundled implementations as source; do not commit binary models (`.tflite`,
`.onnx`, blobs in `libs/`). User-initiated runtime imports are a separate existing feature,
described in `docs/prediction.md`; do not confuse those with models bundled in the tagged tree.

## Trials

**Play on my own** creates a `TrialSession(localOnly = true)`. Its readings, guesses and scores
are archived locally; `TrialRunner` must never send them. Its `TrialEntry` has no server endpoints or invitations, no send
queue, and a source/account key checked before and after collecting readings. Never convert a
saved solo trial into a shared trial. Keep existing host/join sessions compatible; their optional
IoTDB server remains the host's choice. See [docs/trials.md](docs/trials.md).

## Build

Gradle 9.1.0, Android Gradle Plugin 9.0.1, Kotlin 2.2.21. All APK modules compile against
Android SDK 36; install Platform 36 and Build-Tools 36.0.0. The wrapper runs on Java 17–25.
Compilation needs JDK 21 `javac` on the machine (`jvmToolchain(21)`). Use JDK 21 for both
wrapper and compilation for a straightforward setup. Repositories are only `google()`,
`mavenCentral()`, and `gradlePluginPortal()`, with `FAIL_ON_PROJECT_REPOS`.

F-Droid's build server is already on Java 21. Do not add `sudo`, a JDK download, or
`org.gradle.toolchains.foojay-resolver`. The scanner rejects that plugin by name.

Release minify stays on for all three modules. The face has no code; R8 is what drops the Kotlin
stdlib AGP still packages.

For normal development, run `:core:check` (tests plus Android API compatibility) and build
`:app:assembleDebug :watchface:assembleDebug :phone:assembleDebug` from the root. See
[development.md](docs/development.md#6-check-your-change) for PowerShell and Bash commands.
Keep unrelated local files out of commits. Contributors use a fork branch and PR unless the
maintainer explicitly requests a direct commit to `main`.

Check before a tag. The last three commands are the same builds F-Droid runs (the phone one once
its recipe exists). This block is Bash; on Windows use `gradlew.bat`, run each release command
from its module directory, and set `ANDROID_HOME` so all module roots can find the SDK:

```bash
./gradlew :core:check
(cd app && ../gradlew assembleRelease)
(cd watchface && ../gradlew assembleRelease)
(cd phone && ../gradlew assembleRelease)
```

## Watch face slots

The Wear runtime keeps a user's complication providers by the position of each `ComplicationSlot`
in `watchface/src/main/res/raw/watchface.xml`, not by `slotId`. Keep the elements in `slotId`
order and add new slots at the end, or an update swaps providers on every installed face.

## UI changes

A change to what a person sees follows `docs/DECISIONS.md` D28: a mockup or screenshot series goes to the owner in
`#glucowatch` before it is built; the simple path it touches (log a meal from a photo, read the glucose, pair a
watch) takes no more taps or fields than before, and new options fold away; gluco-astra walks the screenshots as
several simulated users (in a hurry, careful with diabetes, first-time, poor eyesight); after the build, D24's
checks apply.

## Simulators and screenshots

Create the AVDs first using [development.md](docs/development.md#4-create-the-virtual-devices).
The launchers do not create AVDs. Use `--demo` for an account-free test; `--no-build` skips
compilation. The phone launcher may provision Chrome with a roughly 1.9 GB image download
on x86_64; its fallback browser APKs are not suitable for ARM AVDs. The development guide
has the manual alternative.

On Windows, open an interactive simulator with `uv run scripts/run_emulator.py phone` or
`uv run scripts/run_emulator.py watch`. The shared launcher uses software graphics, two CPU
cores and no snapshots, and retains startup logs in gitignored `data/output/emulator/`.
This workstation has repeatedly frozen during emulator launches that selected host
Vulkan/OpenGL. Do not automatically retry a failed software launch with `-gpu auto` or
`-gpu host`. The capture scripts use the same Windows startup settings. Keep emulator console
ports even and between 5554 and 5584 so adb's port (console + 1) stays in the recommended range.
`uv run scripts/run_paired.py` opens both emulators and attempts virtual Bluetooth bonding,
app pairing and a sync. `docs/phone-link.md` records the successful Linux combination, the
Windows API 37 watch bond failure, and the one asymmetric-bond state that needs a reset.
Do not treat every pairing timeout as that reset condition.

For emulator-only `ERR_NAME_NOT_RESOLVED` when the host resolves the same names, use the
diagnosis and verified local DNS workaround in `docs/emulator-dns.md`. DNS overrides require
closing and restarting the emulator; the launcher reuses a running device. Preserve user data
and keep the software graphics settings while applying the workaround.

`uv run scripts/screenshots.py` produces round screenshots of the face, the three tiles and the
app on an emulator shaped like the user's Galaxy Watch6 Classic 43 mm (SM-R950, 432 × 432 px,
density 340), the default watch. `--watch all` adds the 438 px Watch8 Classic and the 480 px
Watch6 Classic 47 mm / Ultra: every round Galaxy watch from the Watch6 on must fit. Scenarios are
`demo`, `dexcom`, `nightscout` and `nightscout-replay`. Output goes to
`data/output/screenshots/<watch>/` (gitignored). When the user asks for screenshots, run it and
show `overview.png`, the `*-tile-glucose-*.png` and the `*-app.png` files. `docs/screenshots.md`
has the requirements, the scenarios and the pitfalls. The Dexcom login and `NIGHTSCOUT_URL` come
from `.env`. The Nightscout and the Dexcom login the owner puts in `.env` are test accounts he shares for
testing: screenshots from them may be posted in the project's chat and issues without asking again
(`docs/DECISIONS.md`, D16). They still never become store images, which come from `demo` only. Screenshots
of anyone else's real data are that person's health data: do not publish them without their word.

The face, the tiles and the first app screen use the whole round screen: the chart runs from rim
to rim through the wide middle (`ChartRenderer.render(..., edge = true)`), and text sits above
and below it inside the circle. Colours live in one place, `core/.../GlucosePalette.kt`, and `watchface.xml`
repeats its values: black, `#9AA3A8` grey and white for everything but glucose, and glucose as a
colour code (green, yellow, orange, red). No teal, no navy. `app/.../ui/Brand.kt` and
`phone/.../Brand.kt` only say which part takes which colour. When the user supplies a UI draft,
the draft is the spec; follow it over this paragraph and say so. Store
images and the face and tile previews come only from
`demo` captures (`uv run scripts/store_images.py`). The icon comes from `uv run scripts/make_icon.py`.
Pillow for these tools is the one dependency in the repo `pyproject.toml`; run them with `uv run` from the repository root.

## What F-Droid builds

F-Droid compiles a git tag on their server and ships that result. They do not take the GitHub
APK as the app they distribute. The tag's tree is the input: their scanner reads Gradle files,
plugins, and binaries in that commit. The scanner skips `debugImplementation` and the
configurations of flavors it does not build. It still flags an `implementation` line inside an
`if` that never runs. The reviewer reads the whole tree either way. If the coordinate or the file
is in the tagged commit, treat it as part of the pipeline.

The recipe is not in this repo. It is a merge request in `fdroiddata`, one package per request:

- app: https://gitlab.com/fdroid/fdroiddata/-/merge_requests/49882 (merged 2026-10-31; the recipe is now
  `metadata/io.github.antonkulaga.glucowatch.yml` in `fdroiddata`)
- watch face: https://gitlab.com/fdroid/fdroiddata/-/merge_requests/49898 (check the live request for its current state)
- phone app: https://gitlab.com/fdroid/fdroiddata/-/merge_requests/61618 (opened 2026-12-10 on the
  owner's word, `subdir: phone`, the same `NonFreeNet` anti-feature as the app). Opened after one
  owner-reported hardware check of the link (2026-11-04, `docs/phone-link.md`), before the fuller
  hardware checks that document lists.

`commit` is the full hash of the tag. `Binaries` points at the signed GitHub release.
`AllowedAPKSigningKeys` is the SHA-256 of the release certificate. Store text and screenshots
come from `fastlane/metadata/android/en-US/` here. Bump a tag and they update; do not open a
new metadata request for a routine version. Both watch packages can read the root directory;
`watchface/fastlane/metadata/android/en-US/` supplies face-specific overrides. Do not infer the
live store listing from those files alone: index-publisher behavior matters. Lookup rules and
historical listing issues are in `docs/store-publishing.md`.

The phone app's store text is in `phone/fastlane/metadata/android/en-US/`, which F-Droid reads
after the root directory for that package only.

Their builder looks for one unsigned APK. With `subdir: app`, `subdir: watchface` or `subdir: phone`, which is
what the reviewer asked for, F-Droid runs Gradle inside that directory. Since 0.1.4, each module
has its own `settings.gradle.kts`, and Gradle uses it when started there. `app/settings.gradle.kts`
and `phone/settings.gradle.kts` include `../core`. `assembleRelease` then leaves exactly one APK in that module's
`build/outputs/apk/release/`: `glucowatch-app-release-unsigned.apk`,
`glucowatch-watchface-release-unsigned.apk` or `glucowatch-phone-release-unsigned.apk`. A product flavor breaks this, because
`assembleRelease` then emits one APK per flavor.

A build started inside a module is its own root project, so AGP finds no `.git`. It writes
`NO_SUPPORTED_VCS_FOUND` into `META-INF/version-control-info.textproto`. A build started from the
repository root records the commit there instead, and its APK no longer matches F-Droid's. Build
the APKs you sign for a GitHub release from inside each module, and check each signed APK against
a fresh unsigned build with `apksigcopier compare <signed> --unsigned <built>`.

Assets, raw resources and Java resources are packaged byte for byte, so a CRLF copy changes the
APK. That happened to the 0.1.13 face (`res/raw/watchface.xml`) and phone (the ONNX Runtime
license texts), which were built on Windows. Each APK module applies
`gradle/line-endings.gradle.kts`, which rewrites those files to LF before `preBuild`.
`.gitattributes` keeps them LF in git and `.editorconfig` in editors. If you add another
directory that the APK packages verbatim, add it to that script's include list.

The AGP and Kotlin plugin versions are declared in the root `build.gradle.kts` and in the three
module settings files. Change all four together.

## Keep these out of a release tag

Adding any of these to a tagged commit fails the F-Droid build or the inclusion rules:

- Google Play Services, Firebase, Crashlytics, Maps, Play Billing, or any other closed SDK
- A tracking or advertising library
  (ONNX Runtime Android from 1.29.0 on carries a telemetry sender that starts with the app. We ship 1.32.0 with it
  taken out: the `tools:node="remove"` entry in the phone's and the watch debug build's manifests, the exception in
  `phone/proguard-rules.pro` and `ignoreFrom` in `phone/build.gradle.kts`. Never drop these, and repeat the check in
  `docs/upstreams/ONNX_RUNTIME.md` on the built APK before any other version)
- A JAR, AAR, `.so`, or other binary that is not built from source in this repo
- A Maven repository other than Google's and Maven Central
- A Gradle plugin that downloads toolchains or SDKs
- An updater that downloads an APK from outside the store
- Secrets, the release keystore, or a filled-in `.env`
- A license change away from Apache-2.0

Dexcom Share stays behind the existing `NonFreeNet` declaration. Do not add a second proprietary
service that the app cannot run without.

Code you write yourself is fine on every store. A proprietary SDK is fine only on a commit that
is never tagged for F-Droid. Do not put it on `main` and expect the flavor name to save the
build.

## Other stores

`docs/store-publishing.md` has the status and requirements of each store (checked 2026-09-25),
and a table of what a tagged commit may contain. Read it before adding store listings, assets,
build types, or Play tooling. Play will not accept the app as it is: it asks for a password on the
watch (Wear OS rule WO-P6) and it declares `USE_EXACT_ALARM`. The phone app's "Copy login from
phone" is the way around WO-P6, but a Play build would still have to drop the login fields on the watch.

Obtainium installs the selected GitHub release APK on the device running Obtainium; it does
not transfer the watch packages from a phone. Do not imply current IzzyOnDroid availability;
consult the dated store-policy notes in `docs/store-publishing.md` and `docs/upstreams/STORES.md`.
Play reviews an uploaded bundle rather than compiling this repository. Store eligibility and
regional availability change; verify the relevant store's current rules before publishing.

One install can move between stores only when every store signs with the same certificate.
That keystore is `~/.config/glucowatch/release.keystore` (password beside it in
`keystore.pass`). Never commit either file. The certificate SHA-256 is
`1c92cbaecd95fdeef869584f636d02180db22f1e363912d1d096af013351e6d1`.

Sign release APKs with `apksigner` from build-tools, `--alignment-preserved`, v3 on, v1 and v4
off. `apksigner` otherwise rewrites zip alignment and F-Droid's signature copy no longer matches
the GitHub APK.

For Play, upload this same key as the app signing key (PEPK) before the first open-testing or
production release. New Play apps default to a Google-generated key, so change the key under Play
app signing first. After that release the Play key is fixed. A Google-generated key makes the Play
install a different app from the F-Droid one. Use a separate upload key for bundles you send
to Play.

After Play enrollment, the certificate they display has to be the SHA-256 above. A different
value means the listings have diverged.

## Seats

Some clones run standing agent roles ("seats") with the seats kit (agent-seat-blueprints): a lead, a
correspondence seat and a builder. Their job descriptions and notes are under `docs/seats/`
(`docs/seats/README.md` has the table). The kit is an overlay: a clone without its untracked seat
table is unaffected, and a session that holds no seat works as this file says.
