# Stores

Where each store's thread stands. The rules of each store are in `docs/store-publishing.md` and
`AGENTS.md` ("What F-Droid builds"); this file holds only the state, with the date it was read.

Last checked: 2026-12-07.

## F-Droid

| Package | Merge request | State | Recipe on fdroiddata `master` | In the index |
|---|---|---|---|---|
| app, `io.github.antonkulaga.glucowatch` | [!49882](https://gitlab.com/fdroid/fdroiddata/-/merge_requests/49882) | merged 2026-10-31 by `linsui` | builds 0.1.17 (18) to 0.1.20.01 (22); `CurrentVersion` 0.1.20.01 | 0.1.17, 0.1.18, 0.1.19; suggested 0.1.19 (20) |
| watch face, `…glucowatch.watchface` | [!49898](https://gitlab.com/fdroid/fdroiddata/-/merge_requests/49898) | open; last updated 2026-10-08 | none (404) | not listed (404) |
| phone, `…glucowatch.phone` | not requested (`AGENTS.md`) | none | none (404) | not listed (404) |

Read from GitLab's public API (`/projects/fdroid%2Ffdroiddata/merge_requests/N`), the raw recipe
on `master`, and `https://f-droid.org/api/v1/packages/<id>`.

### What follows from it

- **The app is on F-Droid and its recipe follows the tags.** `UpdateCheckMode: Tags` and
  `AutoUpdateMode: Version` added 0.1.18 to 0.1.20.01 without a new request. The recipe's commit
  for 0.1.20.01 is `443fbbfb1cb414da18498dcacb3d3024e46b64bf`.
- **The index is two versions behind the recipe.** 0.1.20 (tagged 2026-12-03) and 0.1.20.01
  (2026-12-04) are in the recipe and not in the index. Whether that is the build cycle's usual
  delay or a failed build is not known: F-Droid's build log for the package was not read.
  To check at the next reading.
- **The watch face's request has not moved for two months.** Its recipe still names 0.1.12 (13),
  commit `b9f2b73fcd9a25514bb7323bc70fae5c0c8618c0`, eight versions behind the tag. Both requests
  carry the labels `New App`, `reproducible-builds` and `review-requested`.
- **The build files are ahead of the last tag.** `app/build.gradle.kts` says 0.1.20.02 (23); the
  newest tag and GitHub release is `v0.1.20.01`.

### Not read: the reviewers' comments

!49882 has 21 comments and !49898 has 10. Neither thread could be read from this machine:
GitLab's notes API answers 401 without a token, and the page loads its comments by script. So what
the reviewer last asked on !49898, and whether it was answered, is **unknown**, not "nothing".
It needs a GitLab token with `read_api` on this machine, or a maintainer pasting the thread.

## Other stores

Not read today. `docs/store-publishing.md` has each store's status as checked on 2026-09-25.
