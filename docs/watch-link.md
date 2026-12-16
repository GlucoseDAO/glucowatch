# Watch link, version 1

This is the source of truth for what any watch does toward the phone app: the Wear OS app in this
repository and the Garmin app in [gluco-garmin](https://github.com/GlucoseDAO/gluco-garmin), which keeps a
copy pinned in its `SPEC_VERSION`. Change it here first; a change here means both watches change. The
requirements W1 to W13 are written to be tested one by one. Status on 2026-12-10: the Wear OS column says
what is built. The v1 dictionary reference is in `core` and awaits integration on both watches.

This contract describes what a watch and its phone exchange. It defines the
display and the logical messages. A transport may use native dictionaries or
map those messages to an existing binary format.

The current binary link has its own version, 3. Version 1 here does not change
that number, its service ID, pairing, encryption, or installed pairings.
A transport must use its authenticated or platform-paired channel. Keep
credentials, account names, and endpoint URLs out of this contract. Send
optional sensor data only with the user's explicit consent.

## Requirements

| ID | The watch must |
| --- | --- |
| W1 | Accept supported versions and message types. Validate required fields, types, enum values, times, ranges, and list bounds before changing state. Ignore unknown fields. An invalid or duplicate message leaves state intact. |
| W2 | Keep the latest accepted snapshot across restarts. Apply snapshots in increasing `sent_ms` order. Within a source, reject a snapshot that regresses the reading time. A new source replaces the old state even if the new reading is older or absent. Never mix sources. |
| W3 | Show the last reading and its age. Use elapsed whole minutes, `now` under one minute, and an equivalent age in hours or days on small screens. At exactly 10 minutes a reading is still fresh. After 10 minutes mark it stale in text and use grey for the value. Never show a glucose number without age. Hide a future-dated value until its time, and indicate the clock issue. |
| W4 | Show a distinct no-reading state. Keep and age the cached reading when the phone or source goes quiet. Surface a reported source error or unavailability. Do not silently fill missing live data with demo data. |
| W5 | Show the supplied trend using the table below. Preserve the differences between missing, uncomputable, and out-of-range trends. A graphic may stand in for the glyph. |
| W6 | Show the selected unit next to the reading. Convert mg/dL to mmol/L by dividing by 18.016 and back by multiplying by 18.016. Round glucose to the nearest integer in mg/dL or one decimal in mmol/L, with positive ties rounded up. Keep thresholds and stored values in mg/dL. Default to mmol/L and a target of 70–180 mg/dL if the transport has no settings. Use the supplied target for target markers when shown. |
| W7 | For fresh data use the glucose palette below. Interpolate each RGB channel and truncate the result to an integer. The configurable target does not move the palette anchors. Draw forecast marks in grey. |
| W8 | Show a forecast only for its exact base reading and while that reading is fresh. Draw only the still-future points after the base. Show the horizon when space permits. A new snapshot with no forecast clears it. |
| W9 | Show active or acknowledged alarms with their kind and level. Suppress alarms for demo, unavailable/error sources, future readings, or stale data. An alarm is current when its base matches the reading and the alarm time is at most 10 minutes old and at or before now. On an interactive surface, prompt once per active alarm ID using the platform's supported alert mechanism. Acknowledging an alarm silences that ID locally. Replay or retry does not prompt again. The phone retires cleared IDs and can use a new ID for a deliberate repeat. |
| W10 | If the watch advertises alarm acknowledgement, a user action queues an acknowledgement with the same alarm ID and source. Keep it across restart until the phone confirms it. The phone deduplicates by source and alarm ID and echoes the ID after applying it, including after a source switch. |
| W11 | Provide an explicit, visibly labelled offline demo with synthetic data. Demo works with no account, link or network. Never alert or upload demo data. |
| W12 | Report supported screens, delivery modes, optional controls, sensor modes and the supported maximum logical message size when initiating a session or responding to a capability request. Unsupported optional streams and actions stay disabled. Accept and retain a valid scalar model result in the current snapshot when sent. |
| W13 | A watch that advertises a sensor or button stream sends only the advertised data. Use the intervals, units, and clock rules below. Deduplicate retransmissions by message ID. Bound each batch by both the schema and the transport budget. |

Trend codes come from the original reading enum.

| Code | 0 | 1 | 2 | 3 | 4 | 5 | 6 | 7 | 8 | 9 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| Glyph | none | ⇈ | ↑ | ↗ | → | ↘ | ↓ | ⇊ | ? | - |

Dark palette, 8-bit RGB. Use black `000000`, white `FFFFFF` and grey
`9AA3A8`. Clamp outside these anchors.

| mg/dL | 45 | 58 | 68 | 80 | 160 | 185 | 225 | 280 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| RGB | F0525A | F0923A | F2C94C | 4FBF85 | 4FBF85 | F2C94C | F0923A | F0525A |

The optional light variant uses background `F7FAF9`, text `1A1A1A`, grey
`60717C`, green `2D8A5B`, yellow `B7791F`, orange `DE7C22` and red
`C4121B`. Use the same anchors with the light colors.

## Optional: packages from the phone (W14)

| ID | A watch that takes packages from the phone must |
| --- | --- |
| W14 | Install nothing without the platform's own confirmation on the watch. Take only packages the phone offers for its own release, newer than the installed ones, signed with the same key as the installed app, and checked whole by SHA-256. Stage the whole offered set before offering to install it; install the set together or not at all. A cut transfer resumes; a failed check discards the set. Optional: a watch that does not take packages ignores this. |

Only the Wear OS full build implements W14 (D17): it is a transport feature of the binary link, not a dictionary
message, so other watches are unaffected. Two request kinds carry it, sealed under the pairing key like every
request: `FILES` (5), in which the watch names its GlucoWatch packages and their version codes and the phone lists
what it offers (name, version code, size, SHA-256; at most 16), and `FILE_CHUNK` (6), which reads at most 512 KB of
one offered file from an offset. A phone app without them answers "Unknown request", which the watch reads as no
offer; the link version stays 3. The phone updates itself only after the watch reports the new versions, so phone
and watch never run different releases longer than the watch's confirmation takes.

From 0.1.35 a Wear OS watch of either build also says what it runs in a request of its own, `VERSIONS` (7): its
GlucoWatch packages, each with version code and version name; the answer is empty. It is sent after a fetch (from the
phone or directly) when a version or the pairing changed or a day passed, and is never a `FILES` request, which a
phone that offers packages reads as a watch waiting for an update. The phone keeps the list a paired watch sent
last, with the time it arrived, shows the watch app's and the face's versions beside that watch with a line when one
is older or newer than the phone app, and forgets the list with the pairing. A phone app without the request
answers "Unknown request"; the link version stays 3.

## Dictionary messages

Each top-level message is one JSON object with integer `v: 1` and string
`type`. Send native dictionaries and arrays on transports that support them.
JSON examples describe the data model. Absolute timestamps are integer UTC Unix
milliseconds from 1 through 253402300799999. Use a 64-bit integer representation.
`ibi_ms` is a duration. Integer fields require JSON numbers without a fractional
part or exponent in their spelling. Real fields accept any finite JSON number.
Strings with a size bound use printable ASCII so the bound is also a byte
bound before escaping. Omit optional members that have no value. A present
member must have its declared type, which excludes `null`. A well-formed unsupported version or
type is ignored. Enforce the smaller of the sender and receiver budget when
serializing compact UTF-8 JSON. That budget describes the logical message only.
The transport must apply its own wire limits too.

### Phone to watch

`snapshot` is a full replacement. Send it on change or in response to a
request. The phone must keep `sent_ms` strictly increasing per destination,
including across source changes and through restart, even if its wall clock
moves backwards. Reject the entire snapshot if its send time does not advance,
its reading time regresses within the current source, or its send, reading or alarm time
is more than 120 seconds ahead of the watch clock. A rejected snapshot leaves
pending acknowledgements intact. Accepted future readings stay hidden until
their observation time. An absent or hidden reading has no display age or stale
flag. Staleness uses elapsed milliseconds and begins immediately after 10 minutes.

On a same-source snapshot without a reading, retain the previous reading for
age and display and clear its forecast and alarm. An error snapshot can repeat
the last reading. On a source switch with no reading, clear it. Settings and
scalar model results still follow snapshot replacement.

To fit a selected budget, drop forecast points from the end until one remains,
then drop the model result, then drop the forecast. If the remaining snapshot
exceeds the budget, skip sending it. Keep the reading and alarm together when
an alarm is present.

```json
{"v":1,"type":"snapshot","sent_ms":1760000120000,"source":"s2","source_state":"ok","reading":{"t_ms":1760000000000,"mgdl":126,"trend":3},"settings":{"unit":"mmol/L","low_mgdl":70,"high_mgdl":180},"forecast":{"base_ms":1760000000000,"horizon_min":15,"model":"linear","points":[{"t_ms":1760000300000,"mgdl":132.5},{"t_ms":1760000900000,"mgdl":147}]},"alarm":{"id":"a42","kind":"high","level":"warning","t_ms":1760000110000,"base_ms":1760000000000,"acknowledged":false},"model_result":{"name":"30 minute change","value":12.5,"unit":"mg/dL"},"ack_ids":["a41"]}
```

| Member | Type, units and rules | Existing binary mapping |
| --- | --- | --- |
| `sent_ms` | Required send time and ordering key | New in this spec. |
| `source` | Required opaque string, 1–64 chars, changes on source/account change | The reference adapter uses the SHA-256 hex digest of `LinkSnapshot.upstream`. |
| `source_state` | Required enum `ok`, `unavailable`, `error`, `demo` | A demo label takes precedence, followed by a reported error, then `unavailable` for an absent reading or `ok` for an available reading. |
| `reading` | Optional object. `t_ms` is observation time, `mgdl` integer 20–600, `trend` integer 0–9 | Latest `GlucoseReading` from the snapshot's history. |
| `settings` | Optional object. `unit` is `mg/dL` or `mmol/L`. `low_mgdl` and `high_mgdl` are integers 20–600 with low strictly below high. Omission uses defaults | New in this spec. |
| `forecast` | Optional object. `base_ms` must equal the included reading's time. `horizon_min` integer 1–120. `model` string 1–32 chars. `points` array of 1–24 objects with `t_ms` and real `mgdl` in 20–600. Times are strictly ascending, after the base and at or before the horizon end. The first point is at most 10 minutes after the base | `Prediction.modelId` and timestamped points. Use a prediction computed from the included reading. When no request horizon is available, round up the offset of the last included point to whole minutes. Binary uncertainty bands have no v1 display field. |
| `alarm` | Optional object. `id` string 1–32 chars, unique for the paired phone and never reused. `kind` is `urgent_low`, `falling_low`, or `high`. `level` is `warning` or `urgent`. `t_ms` is issue time. `base_ms` equals the included reading time and is at or before issue time. `acknowledged` is boolean. Omission clears the current alarm | New in this spec. Existing alert kinds are evaluated locally. |
| `model_result` | Optional object. `name` string 1–32 chars, `value` real from −1e9 to +1e9, `unit` string 1–16 chars (use `1` if unitless) | New in this spec. |
| `ack_ids` | Optional array of up to 8 distinct alarm ID strings for this pairing. Include confirmed IDs on later snapshots while the watch may still retry. Also set `alarm.acknowledged` if that alarm is still present | New in this spec. |

Keep pending acknowledgements and remembered alarm IDs scoped to the pairing,
including on source changes. The alarm's `acknowledged` flag affects display
and prompting. An ID in an accepted snapshot's `ack_ids` clears the pending
acknowledgement even if its source differs from the current source.

A phone can ask for capabilities with `{"v":1,"type":"capability_request"}`
(new in this spec). It needs no other fields. A watch answers with a
`request` when its display app is active. The phone should send its latest
snapshot even when it has no new reading.

### Watch to phone

```json
{"v":1,"type":"request","horizon_min":30,"capabilities":{"raw_ppg":false,"heart_rate":"none","beat_intervals":"none","motion":"none","max_message_bytes":2048,"screens":["app","glance"],"delivery":["push","poll"],"alarm_ack":true,"buttons":false}}
{"v":1,"type":"alarm_ack","source":"s2","alarm_id":"a42","t_ms":1760000130000}
{"v":1,"type":"heart_rate","id":"h5","samples":[{"t_ms":1760000000000,"bpm":76}]}
{"v":1,"type":"beat_intervals","id":"b4","time_quality":"estimated","beats":[{"t_ms":1760000000000,"ibi_ms":802},{"t_ms":1760000000782,"ibi_ms":782}]}
{"v":1,"type":"motion","id":"m7","start_ms":1760000040000,"sample_count":600,"rms_mg":42}
{"v":1,"type":"button","id":"p1","button":"primary","t_ms":1760000000000}
{"v":1,"type":"ppg","id":"g3","sensor":"green","start_ms":1760000000000,"rate_hz":25,"values":[1012345,1012290,1012201,1012160]}
```

| Type | Fields and rules | Existing binary mapping |
| --- | --- | --- |
| `request` | `horizon_min` integer 0–120, zero requests no forecast. `capabilities` object is required. `raw_ppg`, `alarm_ack`, and `buttons` are booleans. `heart_rate` and `beat_intervals` each use `none`, `stream`, `batch`, or `both`. `motion` is `none` or `minute`. `max_message_bytes` integer 256–1048576. `screens` is a nonempty array of unique values from `app`, `glance`, `watch_face`, `data_field`, `complication`. `delivery` is a nonempty array of unique values from `push`, `poll`. `raw_ppg` true lets the watch send `ppg` packets | `SYNC` carries the requested horizon. Everything else is new in this spec. |
| `alarm_ack` | `source` and `alarm_id` as above. `t_ms` is when the user acknowledged the alarm | New in this spec. |
| `heart_rate` | `id` unique per pairing and type, 1–32 chars. `samples` array of 1–60 entries with strictly increasing `t_ms` and integer `bpm` 1–300. Stream one sample at a time | New in this spec. |
| `beat_intervals` | `id` as above. `time_quality` is `measured` or `estimated` for the whole batch. `beats` array of 1–60 entries with strictly increasing ending beat time `t_ms` and integer `ibi_ms` 1–10000. Never claim measured times when only intervals are provided | `SENSOR` (8), one `SensorBatch` a request, kind `beat_intervals`: the same `id`, `time_quality` and beats, up to 50 000 beats a batch on that transport (D43, Wear OS full build). |
| `motion` | `id` as above. `start_ms` is the UTC minute boundary. Summarize the half-open 60-second window using `sample_count` (integer 1–100000) and `rms_mg` (real 0–100000 in milli-g). Compute RMS of the vector magnitude minus 1 g. Omit a minute with no samples | New in this spec. |
| `button` | `id` as above. `t_ms` is the press time. `button` is `primary`, `secondary` or `refresh`. Acknowledgement uses its own message | New in this spec. |
| `ppg` | `id` as above. `sensor` is `green`, `red` or `infrared`. The raw optical pulse signal as the sensor gives it, without a gap: `values` is an array of 1–1500 finite numbers within ±1e9, the first at `start_ms` and one every 1/`rate_hz` s after it (`rate_hz` integer 1–1000). A gap starts a new packet; no value is invented for it. Sent only with `raw_ppg` and the person's consent, split to fit `max_message_bytes`. The phone's pulse models (issue 49) read 25 Hz green | New in this spec (2026-12-16). |

For a `stream` capability use single-entry packets for that stream. Use
ordered entries in a batch and keep the same ID when retrying. Do not
invent samples for a gap. A button refers to an app action and does not
capture system controls.

## Binary interoperability

The existing binary client sends a version, request type, watch ID, and
request body. Pairing is separate. Authenticated requests and responses use a
fresh challenge. The sync reply includes source identity, source label, error,
readings, treatments, loop status and forecast. Keep legacy binary framing
and its one MiB frame bound on that transport. Adapt only the logical fields
above. Credential copy, sign-in handover, history, treatments and loop status
are outside this dictionary contract. A binary adapter without a mapping
for a new message must report that feature as unsupported.

The binary `SENSOR` request (D43) carries one recorded batch: an `id` the watch keeps the same on every resend, a
kind (`beat_intervals` now; a later kind such as raw PPG is a new word), whether its times are measured or estimated,
and the beats as `t_ms` (8 bytes) and `ibi_ms` (4 bytes) each. The phone answers how many beats it kept, and the
watch deletes the batch only on that answer. A phone app from 0.1.40 or before answers "Unknown request 8", and a
phone that does not keep the kind answers an error: in both cases the watch keeps the batch for a later phone. No
`VERSION` change, since nothing earlier changed shape.

## Reference code and test vectors

The pure JVM reference lives in [`glucowatch.core.watchlink`](../core/src/main/kotlin/glucowatch/core/watchlink/).
An adapter supplies pairing, persistence, the clock, sensor consent and capture,
and platform alerts. Persist the receiver state with its prompt and acknowledgement
history. On the phone, keep received event IDs by pairing and message type.
The phone's side of one pairing is `PhoneWatchSession` there: it keeps `sent_ms` rising, gives an alarm
episode one ID and a repeat a new one, echoes acknowledgements, counts each received packet once per ID and
type, and fits a snapshot to what the watch said it takes (256 bytes until it has said). A transport calls it
with the phone's state and with each message from the watch. No transport calls it yet.
Sensor producers determine timestamp provenance and compute motion summaries from
their captured samples.

[`watch-link-vectors/`](watch-link-vectors/) contains synthetic messages in
`valid/` and `invalid/`. Each invalid filename names the rule it breaks.
In [`state.json`](watch-link-vectors/state.json), start with an empty state and
replay each step at `now_ms`. A `snapshot` arrives from the phone, an
`alarm_ack` represents a local action with acknowledgement capability enabled,
and `null` advances the clock. Compare the display fields and queued alarm IDs
in `expect` after each step.

## Implementation matrix

Platform names below identify implementations. They do not change the contract.
Paths in the Wear column are relative to this repository. `core` links
refer to the shared models there.

| Requirement | Wear OS as built | Garmin plan in this repository |
| --- | --- | --- |
| W1 | Binary version, frame bounds, challenge and decode in [PhoneLink.kt](../core/src/main/kotlin/glucowatch/core/link/PhoneLink.kt). Dictionary checks are new | Validate v1 before writing |
| W2 | Source identity and cached snapshots in [GlucoseRepository.kt](../app/src/main/kotlin/io/github/antonkulaga/glucowatch/data/GlucoseRepository.kt). Send ordering is new | Persistent newest snapshot per app |
| W3 | 10-minute threshold in [GlucoseRepository.kt](../app/src/main/kotlin/io/github/antonkulaga/glucowatch/data/GlucoseRepository.kt); muted value and age in [MainActivity.kt](../app/src/main/kotlin/io/github/antonkulaga/glucowatch/ui/MainActivity.kt). Explicit future-time handling is new | Recompute age while visible and on redraw |
| W4 | Cache and sync error handling in [GlucoseRepository.kt](../app/src/main/kotlin/io/github/antonkulaga/glucowatch/data/GlucoseRepository.kt) | Keep cache and show source state |
| W5 | [Glucose.kt](../core/src/main/kotlin/glucowatch/core/Glucose.kt) and [MainActivity.kt](../app/src/main/kotlin/io/github/antonkulaga/glucowatch/ui/MainActivity.kt) | Render vectors for arrows |
| W6 | Local mmol/L and 70–180 mg/dL defaults in [Settings.kt](../app/src/main/kotlin/io/github/antonkulaga/glucowatch/data/Settings.kt), conversion in [Glucose.kt](../core/src/main/kotlin/glucowatch/core/Glucose.kt) | Apply phone unit and target |
| W7 | Wear uses threshold- and surface-specific palette rules. The continuous ramp is defined in [GlucosePalette.kt](../core/src/main/kotlin/glucowatch/core/GlucosePalette.kt) and [ChartRenderer.kt](../app/src/main/kotlin/io/github/antonkulaga/glucowatch/chart/ChartRenderer.kt) | Dark palette and grey forecast |
| W8 | Timestamp window in [GlucoseRepository.kt](../app/src/main/kotlin/io/github/antonkulaga/glucowatch/data/GlucoseRepository.kt) and [Prediction.kt](../core/src/main/kotlin/glucowatch/core/Prediction.kt). Exact base on the wire is new | Exact base and future points |
| W9 | Local glucose and stale notifications in [RefreshReceiver.kt](../app/src/main/kotlin/io/github/antonkulaga/glucowatch/data/RefreshReceiver.kt) and [StaleAlertReceiver.kt](../app/src/main/kotlin/io/github/antonkulaga/glucowatch/data/StaleAlertReceiver.kt), warning deduplication in [AlertNotifications.kt](../android-shared/glucowatch/alerts/AlertNotifications.kt), rules in [GlucoseAlerts.kt](../core/src/main/kotlin/glucowatch/core/GlucoseAlerts.kt) | Show phone alarms, vibrate once in the open watch app |
| W10 | New in this spec; [PhoneLink.kt](../core/src/main/kotlin/glucowatch/core/link/PhoneLink.kt) has no alarm ack | Queue app acknowledgements and retry until confirmed |
| W11 | Local demo in [GlucoseRepository.kt](../app/src/main/kotlin/io/github/antonkulaga/glucowatch/data/GlucoseRepository.kt), offline rule in [AGENTS.md](../AGENTS.md) | Built-in watch app and glance demo |
| W12 | Horizon in [PhoneLink.kt](../core/src/main/kotlin/glucowatch/core/link/PhoneLink.kt). Capability report and scalar result are new | Advertise app/glance or data field and store scalar result |
| W13 | No sensor or button packets in [PhoneLink.kt](../core/src/main/kotlin/glucowatch/core/link/PhoneLink.kt) | Advertise none, keep sensor and generic button sending disabled |
