# q40

Written by run_entry.py at 2026-12-30T11:37:15+00:00 (UTC). Raw numbers only; no analysis.

| run | build | jar | started (UTC) | scenario | avg ms | p50 | p95 | p99 | sprint TPS | CPU load avg (min-max) | crash | races/serial | WARN/ERROR | clean save |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| 1-mt37 | mt37 | 0b493f62fd39 | 2026-12-30T10:15 | spread | 17.86 | 17.1 | 24.26 | 41.48 | 62 | 39% (21-97) | no | 0 | 13 | True |
| 2-mt35 | mt35 | 642d46d5a621 | 2026-12-30T10:28 | spread | 20.69 | 19.51 | 30.87 | 65.1 | 53 | 40% (16-100) | no | 0 | 14 | True |
| 3-mt37 | mt37 | 0b493f62fd39 | 2026-12-30T10:42 | spread | 18.13 | 17.48 | 23.87 | 44.13 | 56 | 40% (21-89) | no | 0 | 13 | True |
| 4-mt35 | mt35 | 642d46d5a621 | 2026-12-30T10:56 | spread | 19.06 | 18.36 | 24.98 | 44.15 | 56 | 39% (24-94) | no | 0 | 13 | True |
| 5-mt37 | mt37 | 0b493f62fd39 | 2026-12-30T11:09 | spread | 17.31 | 16.58 | 23.36 | 42.83 | 55 | 37% (22-88) | no | 0 | 13 | True |
| 6-mt35 | mt35 | 642d46d5a621 | 2026-12-30T11:23 | spread | 19.19 | 18.54 | 25.25 | 42.07 | 58 | 38% (22-82) | no | 0 | 13 | True |

Notes from the PC:
- Heap 6 GB, content mods, `ownershipAudit = "demote"`, scripts at `e1cfb60`.
- Mean of the three runs, mt.37 against mt.35: average tick 17.77 against 19.65 ms, p95 23.83 against 27.03 ms, p99 42.81 against 50.44 ms. Every mt.37 run has a lower average tick than every mt.35 run.
- Run 2 (mt.35) is the slowest run and the only one with a p99 above 45 ms; without it the mt.35 averages are 19.06 and 19.19 ms.
- Run 2 also logged one "Can't keep up" line, 2679 ms behind, at 05:34:43 local time. No other run did.
