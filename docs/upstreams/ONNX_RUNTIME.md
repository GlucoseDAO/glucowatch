# ONNX Runtime Android

`com.microsoft.onnxruntime:onnxruntime-android`, the phone's model runtime. Releases:

| | |
|---|---|
| In use | 1.28.0 |
| Where | `phone/build.gradle.kts:103` (`implementation`), `app/build.gradle.kts:95` (`debugImplementation`) |
| Read mark | 1.32.0 for the telemetry check and the release notes' telemetry and Android entries; the other entries of 1.29 to 1.32 are not read (2026-12-07) |
| Newest published | 1.32.0, 2026-11-13 (GitHub release and Maven Central, read 2026-12-07) |
| Last checked | 2026-12-30 |

## What the repository uses

The phone runs imported ONNX graphs through the adapter in `onnx-inference/`; the watch's debug
build compiles the same adapter (`docs/prediction.md`). A bump changes both lines above together.
The adapter turns telemetry off on the environment before any session
(`onnx-inference/AndroidForecastEngine.kt:19`, `setTelemetry(false)`).

## Verdicts

### Breaks us: every Android package after 1.28.0 ships telemetry (checked 2026-12-07)

**Decided 2026-12-30 (`docs/DECISIONS.md` D59, [25bcc43](https://github.com/GlucoseDAO/glucowatch/commit/25bcc43)):
both builds move to 1.32.0 for the 1.28.3 security fixes below; the F-Droid build removes the telemetry provider and
its two permissions, and ships only once the built APK is checked free of them and the forecast still runs.** Until
that lands, 1.28.0 stays. The check `docs/prediction.md` asks for, run on
each Android package on Maven Central after the one in use:

| Version | Manifest | Classes | SHA-1 of the `.aar` |
|---|---|---|---|
| 1.28.0 (in use) | `uses-sdk` only | none named telemetry | `bfda8430dfebfdf01001d123abea7dc3d622343a` |
| 1.29.0 | adds the provider and both permissions | 14 telemetry classes | `22c4a984c9c6f86c188b4d5ae792527db4527889` |
| 1.30.0 | same | 14 | `656d941369b97c730c4dc963799b159667893a45` |
| 1.31.0 | same | 14 | `09e434725ac3aea8a313f74d942c1b6e0ad5091e` |
| 1.31.1 | same | 14 | `3c0fccc45f50e684c9d79a8f016f674488377223` |
| 1.32.0 | same | 14 | `e66a7eab2d1ce3118eb0cfb75ef190c2f4a83024` |

There is no 1.30.1 Android package on Maven Central; 1.30.1 is a GitHub release only.

What the packages from 1.29.0 on contain, read from 1.32.0's `AndroidManifest.xml`, the class list
of its `classes.jar` and the strings of its arm64 `libonnxruntime.so`:

- **A start-up component.** The manifest declares a content provider,
  `ai.onnxruntime.TelemetryInitializer`, with `initOrder="100"`. Android creates an app's content
  providers when the process starts, before the app's own code, so it would run on every start of
  GlucoPhone, whether or not a model is ever loaded. Its class loads the native library and creates
  `ai.onnxruntime.telemetry.HttpClient`.
- **Two permissions**, merged into any app that takes the package: `INTERNET` and
  `ACCESS_NETWORK_STATE`.
- **A transport.** `ai/onnxruntime/telemetry/*`: an HTTP client over `HttpURLConnection`, a
  connectivity callback and a power-state receiver.
- **A collector address** in the native library:
  `https://mobile.events.data.microsoft.com/OneCollector/1.0/`, with Microsoft's 1DS client
  (`Microsoft::Applications::Events`). 1.28.0's library has none of these strings.

What upstream says (release notes, read 2026-12-07): 1.29.0, "POSIX telemetry is now available on
Linux, macOS, Android, and iOS when ONNX Runtime is built with telemetry enabled ... setting
`ORT_DISABLE_TELEMETRY=1` before initialization disables non-Windows telemetry for the process";
1.31.0, "Supported native builds now default to 1DS telemetry ... telemetry can be disabled with
`--no_telemetry`" (#32384).

What this does **not** establish: whether anything is sent. That was not run. Our adapter's
`setTelemetry(false)` runs when the forecast engine is first used, which is after the provider has
started; whether the provider sends before that, and whether the switch stops it, is not known
from reading the package.

What it touches here, for the lead and the builder to weigh (not this seat's to decide):

- `AGENTS.md`, "Keep these out of a release tag": "A tracking or advertising library". The phone
  app is not on F-Droid yet, and a package with this provider would meet that rule at its review.
- Ways a later bump could go, each to be checked rather than assumed: removing the provider and the
  permissions in the manifest merge; `ORT_DISABLE_TELEMETRY`; building the runtime from source with
  `--no_telemetry`, which is a build F-Droid would have to reproduce.
- Until one is chosen and checked, 1.28.0 stays, and its security fixes stop there. Whether
  1.29 to 1.32 fix anything the phone's use needs is the unread part below.

Said to the lead and the builder on 2026-12-07. Not filed as a GitHub issue: a public issue is a
maintainer's to post.

## Releases after the read mark

1.29.0 (2026-08-12), 1.30.0 (2026-09-10), 1.31.0 (2026-10-09), 1.31.1 (2026-10-26), 1.30.1
(2026-10-29) and 1.32.0 (2026-11-13): only their telemetry and Android/Java entries are read.
The rest (operators, fixes, security entries that would argue for a bump) is still to read against
what `onnx-inference/` uses.

### 1.28.x patch releases: security fixes, no Android package (read 2026-12-30)

Upstream kept a 1.28 line after the read mark: 1.28.2 (2026-09-03) and 1.28.3 (2026-10-02), GitHub
releases. Maven Central's `onnxruntime-android` metadata, read 2026-12-30, lists 1.28.0 and then
1.29.0: there is no 1.28.1, 1.28.2 or 1.28.3 Android package. No release newer than 1.32.0 exists
(GitHub, read 2026-12-30).

- 1.28.2: one Compile API serialization fix (#32303). Not used here.
- 1.28.3: memory-safety and model-validation fixes in shape inference and graph loading: an
  out-of-bounds read in `EmbedLayerNormalization` (#32610), a heap buffer overflow on packed sub-byte
  buffers (#32611), out-of-bounds reads for Loop/Scan bodies with initializer inputs (#32609) and in
  `ConvTransposeWithDynamicPads` / `getInputData` (#32679, #32681), hardened contrib-op shape
  inference (#32607), and invalid graph structures rejected (#32633, #32641).

Checked 2026-12-30 with GitHub's compare against each tag: all eight fix commits above were merged to `main`
between 2026-09-17 and 2026-09-23 and are in the 1.31.0 and 1.32.0 tags; 1.30.0 (2026-09-10) predates them.

What it touches here: the phone runs ONNX files the user imports (`docs/prediction.md`), so a
crafted model reaches exactly the code 1.28.3 hardens. 1.28.0 lacks these fixes. Taking them means
either an Android build of 1.28.3 from source (no telemetry, but a build F-Droid would have to
reproduce) or a package from 1.29.0 on (telemetry, above). Neither is this seat's call; said to the
lead and the builder on 2026-12-30.

## How to repeat the check

For a version `V`: download
`https://repo1.maven.org/maven2/com/microsoft/onnxruntime/onnxruntime-android/V/onnxruntime-android-V.aar`,
compare its SHA-1 with the `.sha1` beside it, then read `AndroidManifest.xml`, the class names in
`classes.jar`, and `strings` of `jni/arm64-v8a/libonnxruntime.so` for `telemetry`, `1ds` and
`events.data.microsoft`. Nothing from the package is executed.

## Sent upstream

Nothing.
