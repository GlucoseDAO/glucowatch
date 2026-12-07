# Build chain: Android Gradle Plugin, Kotlin, Gradle

| Upstream | In use | Where | Read mark | Newest stable (read 2026-12-07) |
|---|---|---|---|---|
| Android Gradle Plugin | 9.0.1 | root `build.gradle.kts:2`, and line 10 of `app/`, `watchface/`, `phone/` `settings.gradle.kts` | 9.0.1 | 9.5.3 (Google's Maven metadata) |
| Kotlin | 2.2.21 | root `build.gradle.kts:3`, and line 11 of `app/` and `phone/` `settings.gradle.kts` | 2.2.21 | 2.5.0, 2026-12-02 (GitHub releases) |
| Gradle | 9.1.0 | `gradle/wrapper/gradle-wrapper.properties` | 9.1.0 | 9.9.3, 2026-11-27 (GitHub releases) |

Opened 2026-12-07, no backlog. Last checked: 2026-12-07.

## What the repository uses

- The plugin versions are declared in four places that change together (`AGENTS.md`). The face's
  settings file declares only the Android plugin: it has no Kotlin sources.
- F-Droid builds each module from inside its directory on Java 21, with no toolchain download
  (`AGENTS.md`, "Build"). A bump that needs a newer JDK, a new plugin or a new repository is not a
  bump: it goes to the lead.
- Reproducibility: the signed GitHub APK must match F-Droid's build byte for byte
  (`apksigcopier compare`). A build-chain bump can change the APK's bytes, so it lands only at a
  version boundary, never between a tag and its release.

## Releases after the read marks

Not read yet. Each upstream is several minor versions ahead; the releases between the read mark and
the newest are to be read against the list above before any bump is proposed.

## This machine

It has no JDK 21 and no Gradle cache (checked 2026-12-07: `java` is 1.8, no `javac`). `:core:test`
and `assembleRelease` cannot run here until a toolchain is set up, so no bump can be verified yet.

## Verdicts

None yet.

## Sent upstream

Nothing.
