# ZXing core

`com.google.zxing:core`, the QR encoder that draws a trial as a QR code on the phone. Releases:
[GitHub](https://github.com/zxing/zxing/releases), [Maven Central](https://repo1.maven.org/maven2/com/google/zxing/core/).

| | |
|---|---|
| In use | 3.6.0, **on the trial branch only** (`trial/protocol-v2`), not on main or in any release |
| Where | `phone/build.gradle.kts:122` on that branch (`implementation`), added in `fe62d1a` (2026-12-24) |
| Decision | Anton approved ZXing over an encoder of our own, on the trial branch, 2026-12-24 (Zulip 654511306) |
| Read mark | 3.6.0, opened at the version in use with no backlog (2026-12-24) |
| Newest published | 3.6.0, 2026-12-19 (GitHub and Maven Central, read 2026-12-24) |
| Last checked | 2026-12-24 |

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

- The trial branch reaching main: from then on this line is in an F-Droid tag, and this ledger is
  read at every release like the others.
- A release that adds a dependency or native code to `core`.

## Verdicts

None yet.

## Reports sent upstream

None.
