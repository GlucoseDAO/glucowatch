# ZXing core

`com.google.zxing:core`, the QR encoder that draws a trial as a QR code on the phone. Releases:
[GitHub](https://github.com/zxing/zxing/releases), [Maven Central](https://repo1.maven.org/maven2/com/google/zxing/core/).

| | |
|---|---|
| In use | 3.6.0, on main since the trial merge `74a92c7`, first released in [0.1.47](https://github.com/GlucoseDAO/glucowatch/releases/tag/v0.1.47) (2026-12-26) |
| Where | `phone/build.gradle.kts` (`implementation`; line 122 at the `v0.1.53` tag), added in `fe62d1a` (2026-12-24) |
| Decision | Anton approved ZXing over an encoder of our own, 2026-12-24 (Zulip 654511306), and confirmed it for main on 2026-12-25 |
| Read mark | 3.6.0, opened at the version in use with no backlog (2026-12-24) |
| Newest published | 3.6.0, 2026-12-19 (Maven Central, read 2026-12-26) |
| Last checked | 2027-01-01, at the `v0.1.53` tag check (still 3.6.0) |

## Upkeep (read 2026-12-24)

The project calls itself in maintenance mode: changes come from contributed patches, with no new
features from the original team. It is still active: 78 pull requests merged in the six months to
2026-12-24, the last commit on 2026-12-23, the release before 3.6.0 was 3.5.4 (2025-11-11).

## What the package carries (read 2026-12-24)

| Check | Result |
|---|---|
| Jar | 0.6 MB, SHA-1 `ffda31dc7155305dcde40b000f1d9d44d649e6e3` (matches Maven Central's `.sha1`) |
| Native code | none: no `.so` in the jar |
| Network | no class refers to `java.net.URL`, `Socket` or `HttpURLConnection` |
| Service hooks | no `META-INF/services` entry |
| Licence | Apache-2.0 |
| Required dependencies | none (only JUnit, at test scope) |

F-Droid: allowed by its [Inclusion Policy](https://f-droid.org/docs/Inclusion_Policy/) as a
free-licensed binary from Maven Central.

## Watch for

- Every release: this line is in each F-Droid tag from `v0.1.47` on, so the tag check reads it like the
  other dependencies.
- A release that adds a dependency or native code to `core`.

## Verdicts

None yet.

## Reports sent upstream

None.
