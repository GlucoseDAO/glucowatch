# Nightscout

`nightscout/cgm-remote-monitor`, read through its API v1 and v3, read-only (`docs/nightscout.md`).
Releases: https://github.com/nightscout/cgm-remote-monitor/releases

| | |
|---|---|
| Checked against | 15.0.3, API v3 3.0.3-alpha, on 2026-09-25 (`docs/nightscout.md:3`) |
| Read mark | 15.0.9 (read 2026-12-07; opened that day at 15.0.3, no backlog) |
| Newest published | 15.0.9 "Cinnamon Muffin", 2026-10-21 (read 2026-12-07) |
| Last checked | 2026-12-07 |

There is no version in the build files: the user runs their own server, at whatever version they
keep. The read mark is the last release read against the client.

## What the repository uses

`core/`'s Nightscout client (`core/src/main/kotlin/glucowatch/core/NightscoutClient.kt`), as
`docs/nightscout.md` lists it: `entries` (sgv), `treatments`, `profile` and `devicestatus` over v1
and v3; the token and API-secret forms; v3's `limit` cap and its `created_at` filters. An entry in
a release matters when it touches one of these.

## Verdicts

Releases 15.0.4 to 15.0.9, read 2026-12-07 from their GitHub release notes, each candidate against
the client's code and, where the notes left it open, against Nightscout's source at tag `v15.0.9`.
**Read, not run:** no request was sent to a 15.0.9 server. `docs/nightscout.md` still says the
client was checked against 15.0.3; that line is true as written and can only move after a run.

Nothing breaks the client. Sorted by how close each comes:

| Release | Entry | What it touches here | Verdict |
|---|---|---|---|
| 15.0.9 | API v1 accepts a fixed list of query operators; any other gets HTTP 400 (#8743) | v1 reads send only `find[date][$gte]` and `find[created_at][$gte]` (`NightscoutClient.kt:102,115,135`) | nothing for us: `$gte` is in the list (`lib/server/query-operator-allowlist.js:72` at `v15.0.9`). A new v1 filter here must use an operator from that list |
| 15.0.9 | API v1 `count`: `count=0` without a date range now returns the default number of records; malformed counts get 400 (#8738, #8748, #8761) | every v1 read sends `count` with a positive number, and all but `profile` a date range | nothing for us, as long as `count` is never sent as 0 |
| 15.0.9 | v3 `limit` validation, v3 paging and dotted `fields` fixed (#8738) | v3 reads send `limit` and `fields` (`NightscoutClient.kt:104-137`) | not settled by reading: the notes do not say what changed. The first thing to check on a run against 15.0.9 |
| 15.0.9 | Records AndroidAPS deletes (`isValid: false`) no longer appear in v1 reads (#8775) | the client drops `isValid == false` treatments itself (`NightscoutClient.kt:261`) | the server now does on v1 what we do. Our filter stays: v3 and older servers still send them |
| 15.0.9 | A bearer token whose subject was deleted: v3 answers 401 instead of 403 (#8815) | 401 and 403 both become `Unauthorized`, with different texts (`NightscoutClient.kt:204-208`) | nothing breaks. On 15.0.9 that user reads "Nightscout refused the token or API secret" where they read "The token may not read this data" before; both are fair |
| 15.0.9 | Error replies carry only a status and a short message (#8793) | the 403 text appends the server's `message` | nothing breaks; the appended text gets shorter |
| 15.0.9 | Live-update connection and alarm socket check read permission (#8744, #8745) | not used: the client reads over HTTP only | nothing for us |
| 15.0.8 | v3 filter parsing hardened; v3 `filter_parameters` arrays (#8487, #8253) | v3 filters `type$eq`, `date$gte`, `created_at$gte`, `sort$desc` | nothing seen for us; covered by the same run as the `limit` entry |
| 15.0.8 | Write endpoints validate payloads and cap batches at 10,000 (#8592); stored text sanitised (#8591) | the client never writes | nothing for us |
| 15.0.7 | `predBGs` arrays in device status are cut to a configurable maximum | the loop forecast is read from `openaps.*.predBGs` (`NightscoutClient.kt:306-311`) | nothing for us at the default: `PREDICTIONS_MAX_SIZE` defaults to 288 points per curve (`lib/server/env.js:164-173` at `v15.0.9`). A site that sets it low sends shorter forecasts, and the app draws what arrives |
| 15.0.7 | UUID `_id` promoted to `identifier` for Loop and Trio records | the client reads no `_id` | nothing for us |
| 15.0.4 to 15.0.6 | Node 22, Docker and Heroku build fixes | none | nothing for us |

Nothing was filed on the repository's tracker: no entry asks anything of the code today.

### For a maintainer with a 15.0.9 server

One run of the Nightscout scenario against a server on 15.0.9, over v3, settles the `limit` and
filter entries. Which version the maintainers' own server runs was not read.

## Sent upstream

Nothing.
