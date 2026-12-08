# Apache TsFile

`org.apache.tsfile:tsfile`, the format of the track store's dense signals (raw pulse signal, accelerometer;
`docs/multimodal-storage.md`, step 7). Releases: [Maven Central](https://repo1.maven.org/maven2/org/apache/tsfile/tsfile/),
source and notes at [apache/tsfile](https://github.com/apache/tsfile).

| | |
|---|---|
| In use | 2.5.0 |
| Where | `core/build.gradle.kts:33` (`implementation`, five exclusions), store step 7 (`ad769c5`, landed on `main` by merge `9923e36`, 2026-12-08) |
| Read mark | 2.5.0, opened at the version in use with no backlog (2026-12-08) |
| Newest published | 2.5.0 (Maven Central metadata last updated 2026-10-14, read 2026-12-08) |
| Last checked | 2026-12-08 |

## What the repository uses

The store writes and reads dense segments through `core/`, which both apps compile. It writes GZIP, which
the JDK provides, so TsFile's other compressors are excluded (below).

## What the package carries (read 2026-12-08)

The builder read these first; the correspondence seat checked the checksum, the size, the dependency
list and the files under `META-INF/` again from Maven Central the same day.

| Check | Result |
|---|---|
| Jar | 1.9 MB, SHA-1 `449eff1eb8d500fcb27fb1f35c290dcb5050fc64` (matches Maven Central's `.sha1`) |
| Native code | none: no `.so` in the jar |
| Network | no class refers to `java.net.URL`, `Socket` or `HttpURLConnection` (the builder's reading) |
| Service hooks | no `META-INF/services` entry |
| Class files | Java 17 |
| Licence | Apache-2.0 (`META-INF/LICENSE`, `META-INF/NOTICE`; the notice is in `core/src/main/resources/licenses/`) |
| Required, kept | `slf4j-api`; `antlr4-runtime` 4.13.2 (BSD-3, its licence in `core/src/main/resources/licenses/`) |
| Required, excluded in `core/` | `org.apache.tsfile:common` (its classes are already in the jar, and Android refuses duplicates); `zstd-jni`, `snappy-java`, `lz4-java` (each carries native code); `xz` |

R8 removes TsFile from both release APKs as of `9923e36`. Release builds gain only the two licence notices.

F-Droid: allowed by its [Inclusion Policy](https://f-droid.org/docs/Inclusion_Policy/) as a
free-licensed binary from Maven Central (read 2026-12-07). The excluded compressors never reach an APK.

## Watch for

- A release that needs one of the excluded compressors to write or open a file. Taking that compressor
  back would bring native code into both apps.
- Android API use above API 29: TsFile's own classes are not checked by the API 29 guard, which reads only
  `core/`'s classes. The emulator store check covers it: it passed on Android 10 and 16 at landing (2026-12-08).
- A release that splits `common` out of the main jar, so the exclusion would then drop needed classes.

## Verdicts

None yet.

## Reports sent upstream

None.
