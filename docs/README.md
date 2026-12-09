# OBD-Aqua docs

Requirements per build milestone, taken from the spec ("Aqua OBD — Android App Spec", https://claude.ai/artifact/Fcqcm8Y6Vvgea3SNxN9KHj), plus what was actually built and decided. Project-wide status, decisions and caveats are in [`../CLAUDE.md`](../CLAUDE.md).

## Milestones

Each milestone ends with an installable build and a short in-car test. The developer sends back the session log, and the next milestone starts from it.

| Milestone | State | Car test |
| --- | --- | --- |
| [M0 Scaffold](phases/M0-scaffold.md) | Done | None |
| [M1 Transport and terminal](phases/M1-transport-terminal.md) | Built, waiting on car test | Connect; run the M1 command set; share the log |
| [M2 ELM session and live data](phases/M2-elm-session-live-data.md) | Built (demo adapter), waiting on car test | Same session as M1: then a 10 min drive; compare with the car's gauges |
| [M3 Codes and readiness](phases/M3-codes-readiness.md) | Built (demo adapter), waiting on car test | Same session: codes and Mode 06 at idle and after the drive |
| [M4 Toyota data](phases/M4-toyota-data.md) | Planned | Discovery sweeps in 3 states, then a drive |
| [M5 Trips, replay and export](phases/M5-trips-replay-export.md) | Built (demo + replay), waiting on car logs | Two trips, export both |
| [M6 Health engine](phases/M6-health-engine.md) | Planned | A week of normal driving, then review |
| [M7 Polish](phases/M7-polish.md) | Planned | General use |

## Reference

- [Raw frame log format](reference/raw-log-format.md): session log files, line format, escaping, rotation
- [Signal catalog format](reference/signal-catalog.md): catalog JSON fields and the formula language

## Conventions in the phase docs

- `[x]` done and in `main`; `[ ]` to do.
- "Car test results" sections are filled in from the developer's exported logs, with the log's session id.
