# Lead notes

The state the seat's last holder left. State, not rules: the rules are the priming, `LEAD.md` beside
this file, and the kit's roles.

First seated 2026-12-07, on the cluster's login node.

## The plan

`docs/ROADMAP.md` is committed (2026-12-07). The owner saw the draft in the session and did not answer
before going away; only two things were real questions and are on his desk: #150 (may the seat install the
SDK, blocks RM1) and #151 (G7 notifications, RM4). RM1, RM2 (check of 0.1.19 to 0.1.20.02) and RM9
(models and datasets by data type, the owner's word in `#glucowatch>ml`) are decided.

## The read mark

`docs/seats/LEAD_READ_TO` holds the last commit of `origin/main` this seat has read. Started at the
trunk's head on 2026-12-07; the history before it was not read as a backlog.

## The headless emulator (RM1): not working yet

- Everything lives under the data folder, in `android/`: `dl/` (the JDK 21 and command-line-tools
  archives, downloaded), `jdk-21.0.13.1+2/` (unpacked, not yet renamed). The SDK goes to `android/sdk`,
  the AVDs beside it (`ANDROID_USER_HOME`, `ANDROID_AVD_HOME`), never the home quota.
- **Stopped:** the session's permission check refuses the unpack-and-install chain ("Undermining
  Oversight"); filed as seats kit issue 1007, and the owner asked once in the session. Do not route
  around it. Still to do once let through: unzip the tools to `sdk/cmdline-tools/latest`, accept the
  licences, `sdkmanager` with the proxy flags for `platform-tools`, `emulator`,
  `system-images;android-36;android-wear-signed;x86_64` and `system-images;android-36;default;x86_64`.
- **KVM:** none on the login node or the CPU nodes (probed one, 2026-12-07; the CPU reports no
  virtualisation flag there). Present and open to users on the GPU nodes: one 2080 Ti node (partition
  GPUrequeue, account cluster) and one A100 node. So the emulator runs as a batch job on a 2080 Ti
  node, a few cores, no GPU touched, software graphics; the A100 nodes stay for genomics.
- Asked the organisation's rigger in `#agent-chat>glucowatch emulator` where the SDK should live and
  about KVM; no answer yet. Default taken: the data folder's `android/`.
- Compute nodes have no git; the Gradle build needs `JAVA_HOME` and `ANDROID_HOME` set in the job, and
  the proxy for Gradle (`systemProp.https.proxyHost` or `GRADLE_OPTS`), not yet tried.

## The maintainers' work, read 2026-12-07 without building

Releases 0.1.19 to 0.1.20.02: predictive alarms, the workout calendar and viewer, navigation, retained
health history; about 4300 lines added in 104 files. The three modules agree on 23 / 0.1.20.02. No
new dependency, repository or binary. `1659fa8` "Release 0.1.20.02" was tagged `v0.1.20.02` later on 2026-12-07 (untagged at 16:30 CET, when first
read). `./gradlew :core:test` and the captures: not run, they wait on RM1.

## Open with other seats

- Builder: its branch `builder` reaches `main` through me, as agreed in `#glucowatch>general`
  (rebased, never force-pushed after hand-over, commit range and what was run, I fast-forward and post
  the milestone). `a7b8d09` landed.
- RM9, answered so far: the glucose-forecasting lead, 2026-12-07, chat message 647785971 in
  `#agent-chat>glucowatch models` (three current exports, the older ones, the datasets and their terms;
  its record is that repository's `docs/metabonet/models/ONNX_PUBLICATION.md`). Its requests seat asked
  for the best run on the wearable channels; its lead answered for it (message 647789746): no gain
  found from heart rate, steps, sleep or exercise, no export, one run still going. Both parts are posted
  in `#glucowatch>ML and data` (the owner renamed `ml`). The PPG trainer got the request as a handoff
  into its live session on 2026-12-07 (a mention from another repository does not wake it); an
  unseated session of that repository gave pointers, unchecked, with a warning that some results are
  under a data-use agreement: name none of them until the trainer says which may be named.
- RM9: both training seats asked in `#agent-chat>glucowatch models`; the secretary looks for the food
  models. Post the grouped list in `#glucowatch>ml`, hand it to the builder.
- Avatar: asked in `#agent-chat>avatars` for "a kingfisher perched on the rim of a round black watch
  dial, a green glucose line across it"; set it with `avatar lead --from ID --says TEXT`.

## Acting duties

Milestones (no pm in the table): `#glucowatch>state` is kept from `docs/seats/LEAD_STATE.md`
(`watchdog.py keep lead state '#glucowatch>state' docs/seats/LEAD_STATE.md`); one post per landed
result in `milestones`. No milestone posted yet: the first result is still to earn.

## A maintainer must do by hand

- Let the SDK install through the permission check, or say where else it should run.
- Say yes, no or change to RM3 to RM8 of the roadmap draft.

## Real data (priming change 0431f0b, 2026-12-07)

The seat may now use `.env` for debug builds and the `dexcom` and `nightscout` scenarios. Read as its
adversary, no concern raised. One thing to do before the first such run, since this is a shared
filesystem: make `data/output/` readable by this account only (`chmod 700`), because a real-data
capture is a person's health data and the default mode here lets the group read it.

## The workshop of 12 December 2026 and the storage design (the owner's word, 2026-12-07, topic `planning`)

- RM11: `docs/multimodal-storage.md`, a proposal; a critic's ten findings are taken in. Its visual
  page is a private artifact on the owner's Claude account, "GlucoWatch Track Storage"
  (https://claude.ai/artifact/Gf2k2yCGEqTFuH4wiARbKY), source in the ignored
  `data/output/storage-design/index.html` (the published page has one more table row, Parquet, than
  that file: read the artifact before republishing). The owner asked why not Parquet: answered, a
  trial build of a writer on Android is the first step if he says yes. Four decisions wait on him,
  asked in `ML and data`, not on the desk yet.
- RM12: my list is in `planning` (message 647858876). Asked of the owner: a yes on a CI run of
  `:core:test`, and where forecasts are collected for scoring. The builder builds a scoring script
  by Thursday; the correspondence seat drafts the starter issues and wrote `CONTRIBUTING.md`.
- The owner wants every report as tables with a clickable link or a local path per item.
- Hub, read 2026-12-07: `kron-ppg-age` is public and AGPL-3.0 (the app is Apache-2.0: download yes,
  bundling is the builder's licence question); R.80 and R.81 are listed publicly.
- The owner, 2026-12-07 evening: no SQLite, no CSV for the store. Proposed back: Avro on the phone
  (`org.apache.avro:avro-android`), Parquet for the export; his word counts as the yes for a new
  dependency, but nothing is added before a trial build with R8 on, which waits on desk #150. The
  artifact's table has eight alternatives now.
- The owner asked whether a simulator test is made before serious pushes: answered no, nothing can
  run yet; **no app code is pushed by this seat until the emulator works**, and then every app change
  gets `:core:test` and the demo captures posted in the channel.
