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
| `model-builder` | composed: `run-log`, `correctness-gates`, `licence-care`, and its own `model-suite` | the model side (`onnx-inference/`, the predictors, `docs/prediction.md`), the benchmark, the datasets | [MODEL_BUILDER.md](MODEL_BUILDER.md) | [MODEL_BUILDER_NOTES.md](MODEL_BUILDER_NOTES.md) |

The lead pushes its `build/` branches and opens pull requests; the model builder pushes its branch
`model-builder`; the correspondence seat commits and hands its branches to the lead. Nobody but a
maintainer pushes `main`, tags or releases.
