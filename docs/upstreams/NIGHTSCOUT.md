# Nightscout

`nightscout/cgm-remote-monitor`, read through its API v1 and v3, read-only (`docs/nightscout.md`).
Releases: https://github.com/nightscout/cgm-remote-monitor/releases

| | |
|---|---|
| Checked against | 15.0.3, API v3 3.0.3-alpha, on 2026-09-25 (`docs/nightscout.md:3`) |
| Read mark | 15.0.3 (opened 2026-12-07, no backlog) |
| Newest published | 15.0.9 "Cinnamon Muffin", 2026-10-21 (read 2026-12-07) |
| Last checked | 2026-12-07 |

There is no version in the build files: the user runs their own server, at whatever version they
keep. The read mark is the version the client was last checked against.

## What the repository uses

`core/`'s Nightscout client, as `docs/nightscout.md` lists it: `entries` (sgv), `treatments` and
`devicestatus` over v1 and v3; the token and API-secret forms; v3's `limit` cap and its
`created_at` filters. An entry in a release matters when it touches one of these.

## Releases after the read mark

15.0.4 to 15.0.9 (six releases, 2026-02-28 to 2026-10-21 by their GitHub dates) are not yet read
against the list above. 15.0.4's title says "Node 22 support"; nothing else is known of them yet.

## Verdicts

None yet.

## Sent upstream

Nothing.
