# Apache Avro (Android subset)

`org.apache.avro:avro-android`, the format of the phone's track store: its segments and commit records
(`docs/multimodal-storage.md`). Releases: [Maven Central](https://repo1.maven.org/maven2/org/apache/avro/avro-android/),
notes in [Avro's Jira](https://issues.apache.org/jira/projects/AVRO).

| | |
|---|---|
| In use | 1.12.2 |
| Where | `core/build.gradle.kts:25` (`implementation`), added by RM11 step 1 (`d412f93`) |
| Read mark | 1.12.2, opened at the version in use with no backlog (2026-12-08) |
| Newest published | 1.12.2, 2026-08-07 (Maven Central, read 2026-12-08) |
| Last checked | 2026-12-08 |

## What the repository uses

The store writes and reads Avro container files through `core/`, which both apps compile. The
`-android` artifact is Apache's own subset for Android: no IPC, no code generation at run time.

## What the package carries (read 2026-12-08)

| Check | Result |
|---|---|
| Jar | 0.7 MB, SHA-1 `085e058ede87fc203180c9524a98190f2764f3ba` (matches Maven Central's `.sha1`) |
| Native code | none: no `.so` in the jar |
| Network | no class refers to `java.net.URL`, `Socket` or `HttpURLConnection` |
| Service hooks | no `META-INF/services` entry, no manifest |
| Licence | Apache-2.0 |
| Required dependencies | `jackson-core` and `jackson-databind` 2.22.1, `commons-compress` 1.28.0, `slf4j-api` 2.0.18 (their notices are in `core/src/main/resources/licenses/`) |
| Optional dependencies | `snappy-java`, `xz`, `zstd-jni`: not pulled in unless declared; `zstd-jni` and `snappy-java` carry native code |

F-Droid: allowed by its [Inclusion Policy](https://f-droid.org/docs/Inclusion_Policy/) as a
free-licensed binary from Maven Central (read 2026-12-07).

## Watch for

- A release that makes one of the three codecs required: it would bring native code into both apps.
- A change of Jackson's major version: Avro is the only build file line that brings Jackson in (2026-12-08).

## Verdicts

None yet.

## Reports sent upstream

None.
