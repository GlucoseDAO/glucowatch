# Upstream ledgers

What GlucoWatch stands on and does not control, one file per upstream, kept by the correspondence
seat (`docs/seats/CORRESPONDENCE.md`). Each ledger has a read mark (the last release read against
this repository), the verdicts on the entries that mattered, and the reports sent upstream.

Every ledger was opened on 2026-12-07 at the version in the build files that day, with no backlog.
A version, a store's state or an upstream's behaviour written here was read on the date beside it,
from the place named; nothing is written from memory.

| Ledger | Upstream |
|---|---|
| [STORES.md](STORES.md) | F-Droid's merge requests and index, the other stores |
| [ONNX_RUNTIME.md](ONNX_RUNTIME.md) | ONNX Runtime Android |
| [BUILD_CHAIN.md](BUILD_CHAIN.md) | Android Gradle Plugin, Kotlin, Gradle |
| [NIGHTSCOUT.md](NIGHTSCOUT.md) | Nightscout (cgm-remote-monitor) |
| [AVRO.md](AVRO.md) | Apache Avro, the format of the phone's track store (opened 2026-12-08) |
| [TSFILE.md](TSFILE.md) | Apache TsFile, the track store's dense signals (opened 2026-12-08) |
| [ZXING.md](ZXING.md) | ZXing core, the trial QR code; trial branch only (opened 2026-12-24) |

No ledger for Parquet: the export writes it with our own code (`core/.../store/Parquet.kt`, store step 8,
`e290fef`), no library. Not opened yet: the Wear OS libraries and the Watch Face Format; Dexcom Share, Clarity and CareLink,
which publish no changelog and are followed through users' reports.
