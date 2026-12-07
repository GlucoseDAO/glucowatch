# ONNX Runtime Android

`com.microsoft.onnxruntime:onnxruntime-android`, the phone's model runtime. Releases:
https://github.com/microsoft/onnxruntime/releases and Maven Central.

| | |
|---|---|
| In use | 1.28.0 |
| Where | `phone/build.gradle.kts:103` (`implementation`), `app/build.gradle.kts:95` (`debugImplementation`) |
| Read mark | 1.28.0 (opened 2026-12-07, no backlog) |
| Newest published | 1.32.0, 2026-11-13 (GitHub release and Maven Central, read 2026-12-07) |
| Last checked | 2026-12-07 |

## What the repository uses

The phone runs imported ONNX graphs through the adapter in `onnx-inference/`; the watch's debug
build compiles the same adapter (`docs/prediction.md`). A bump changes both lines above together.

## The telemetry check

`docs/prediction.md` records that 1.28's Android package has no telemetry initializer or transport
classes, and that every later version is checked again before an upgrade. **No version after 1.28.0
has been checked.** A bump is not proposed until that check is done on the version it would move to.

## Releases after the read mark

Seen in the release list on 2026-12-07 and not yet read against the repository: 1.30.1 (2026-10-29),
1.31.1 (2026-10-26), 1.32.0 (2026-11-13). Releases between 1.28.0 and these were not listed in the
six newest and are to be enumerated at the first reading.

## Verdicts

None yet.

## Sent upstream

Nothing.
