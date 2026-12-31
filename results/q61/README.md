# q61

Written by run_entry.py at 2026-12-31T20:19:34+00:00 (UTC). Raw numbers only; no analysis.

| run | build | jar | started (UTC) | scenario | avg ms | p50 | p95 | p99 | sprint TPS | CPU load avg (min-max) | crash | races/serial | WARN/ERROR | clean save |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| 1-spread-mt22 | mt22 | efc0ca912549 | 2026-12-31T19:14 | spread | 42.57 | 41.56 | 54.86 | 61.83 | - | 53% (6-85) | no | 0 | 377 | True |
| 2-spread-mt21 | mt21 | 15567843b211 | 2026-12-31T19:28 | spread | 42.08 | 41.25 | 54.31 | 60.45 | - | 50% (2-86) | no | 0 | 377 | True |
| 3-spread-mt22 | mt22 | efc0ca912549 | 2026-12-31T19:42 | spread | 40.94 | 40.0 | 52.62 | 58.09 | - | 49% (4-78) | no | 0 | 375 | True |
| 4-spread-mt21 | mt21 | 15567843b211 | 2026-12-31T19:55 | spread | 43.42 | 42.61 | 55.34 | 62.06 | - | 51% (7-100) | no | 0 | 378 | True |
| 5-crowded-mt22 | mt22 | efc0ca912549 | 2026-12-31T20:09 | crowded | 19.1 | 18.68 | 24.81 | 31.26 | - | 17% (6-43) | no | 0 | 369 | True |

## Notes from the PC

- Scripts at `63c19d9`. No game open; other programs used at most 1.0 of 16 threads (`other-programs-load.txt`).
- Spread, average of the two runs per build: mt.22 41.76 ms (42.57, 40.94), mt.21 42.75 ms (42.08, 43.42). The builds differ by 1.0 ms, and two runs of the same build by 1.6 and 1.3 ms.
- All five stops ended by themselves with a clean save: 5, 5, 4, 7 and 0 s from "Stopping the server" to "All dimensions are saved". No race, serial fallback, `OutOfMemoryError` or stall file.
- "Can't keep up" lines: 6, 4, 6, 7, 1 for runs 1 to 5.
- q62 (the runs without Tessellate) has not been started: the owner has been asked on the PC and has not answered yet.
