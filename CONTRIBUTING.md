# Contributing to GlucoWatch

Thank you for helping. GlucoWatch is built by a small community, GlucoseDAO; issues and pull requests are
read by its maintainers, who answer when they can. This is not a medical device.

## Set up

Follow [docs/development.md](docs/development.md): Android Studio for the SDK and the emulator, a JDK 21,
and a virtual watch. Then, from the repository root:

```bash
./gradlew :core:test
./gradlew :app:assembleDebug :watchface:assembleDebug
```

You need no account, no sensor and no watch. With no `.env` file the app starts on its demo data, and that
must keep working: a change that only works with a login is not accepted.

## Never put these in an issue, a pull request or a commit

- A login, a password, or a token (Dexcom, Nightscout, CareLink, Strava). If one slipped out, change it
  first, then tell us.
- A filled-in `.env`. It is gitignored; keep it that way.
- Glucose readings or other health data that are not yours to publish. Your own are your choice: a
  screenshot with the value covered usually shows us all we need.
- A Nightscout address that is open without a token.

## Reporting a problem

Say which app (watch, watch face or phone), its version, the watch or phone model, the data source (demo,
Dexcom Share, Nightscout, the phone link), what you did, what you saw and what you expected. If the demo
source shows the problem too, say so: then we can reproduce it without your data.

## Sending a change

1. For anything larger than a fix, open an issue first and say what you plan. It saves you work if the
   idea does not fit.
2. One change per pull request, on a branch of your fork, against `main`.
3. Run `./gradlew :core:test` before you send it. Logic that can live in `core/` belongs there with a
   test; `core/` has no Android in it.
4. Say in the pull request what you ran and on what (emulator, which watch or phone). "Not tried on
   hardware" is a fine thing to say.
5. If a coding assistant wrote part of it, read it before you send it. You answer for the change.

## What a change must not add

The apps are built by F-Droid from our tags, and one of these in the tree ends that. The reasons and the
full list are in [AGENTS.md](AGENTS.md), "Keep these out of a release tag".

- Google Play Services, Firebase, or any other closed SDK; a tracking or advertising library.
- A JAR, AAR, `.so`, or a model file (`.onnx`, `.tflite`) committed to the repository. A forecast model
  is added as source: [docs/development.md, "Add a forecast model in source"](docs/development.md#add-a-forecast-model-in-source).
- A newer ONNX Runtime Android than 1.28.0: the packages from 1.29.0 on carry a telemetry provider
  ([docs/upstreams/ONNX_RUNTIME.md](docs/upstreams/ONNX_RUNTIME.md)).
- A Maven repository other than Google's and Maven Central, or a Gradle plugin that downloads a toolchain.
- A second proprietary service the app cannot run without.

A new dependency of any kind is a maintainer's decision: ask in the issue before you add one.

## License

The project is Apache-2.0 ([LICENSE](LICENSE)). By sending a change you agree that it is published under
that license.
