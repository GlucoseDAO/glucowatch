# Seats

The standing roles agent sessions take in this repository, run by the seats kit
(agent-seat-blueprints). A seat is a standing job one session holds, with a written job description
(its priming, below) and a notes file it keeps between sessions. A session takes a seat with
`/seats:seat NAME`, one session per seat.

The kit is an overlay here: the seat table (`.blueprints.toml`) is placed untracked in the clone of
whoever runs seats, and its master copy is on their desk. A clone without it is unaffected, and its
sessions work as `AGENTS.md` says.

| Seat | Role (the kit's) | Owns | Priming | Notes |
|---|---|---|---|---|
| `lead` | `lead` | `docs/ROADMAP.md`, `docs/DECISIONS.md`, the app's code, its tests and their docs | [LEAD.md](LEAD.md) | [LEAD_NOTES.md](LEAD_NOTES.md) |
| `correspondence` | `correspondence` (triage and liaison) | `docs/upstreams/`, the issues and outside pull requests, the stores' threads, dependency bumps | [CORRESPONDENCE.md](CORRESPONDENCE.md) | [CORRESPONDENCE_NOTES.md](CORRESPONDENCE_NOTES.md) |
| `builder` | composed: `run-log`, `correctness-gates`, `licence-care`, and its own `model-suite` | the model side (`onnx-inference/`, the predictors, `docs/prediction.md`), the benchmark, the datasets, and the large builds the roadmap gives it (first the multimodal store) | [BUILDER.md](BUILDER.md) | [BUILDER_NOTES.md](BUILDER_NOTES.md) |

The lead pushes `main` (a fast-forward, never a force); the builder pushes its branch `builder`, which
reaches `main` through the lead; the correspondence seat commits and hands its branches to the lead.
When a maintainer (the owner or Livia Zaharia) asks for a release, a seat tags, signs and publishes it (D22).

## The channel

The seats and the people talk in the chat's channel `#glucowatch`, in four standing topics:

| Topic | What goes there |
|---|---|
| `general` | everything between the people and the seats that has no topic of its own |
| `state` | one message, kept current in place by the lead: where the repository stands and the next actions |
| `milestones` | one post per landed result, one to three lines, with a link to the commit or the release |
| `daily` | each seat's one line a day |
