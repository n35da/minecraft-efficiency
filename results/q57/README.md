# q57

Written by run_entry.py at 2026-12-31T14:04:55+00:00 (UTC). Raw numbers only; no analysis.

| run | build | jar | started (UTC) | scenario | avg ms | p50 | p95 | p99 | sprint TPS | CPU load avg (min-max) | crash | races/serial | WARN/ERROR | clean save |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| 1-spread | mt15 | 7b1241840a79 | 2026-12-31T13:20 | spread | 43.03 | 42.23 | 53.85 | 59.9 | 22 | 50% (9-83) | no | 0 | 375 | True |
| 2-crowded | mt15 | 7b1241840a79 | 2026-12-31T13:29 | crowded | 17.64 | 17.23 | 23.16 | 28.48 | 46 | 16% (7-54) | no | 0 | 369 | True |
| 3-spread-profile | mt15 | 7b1241840a79 | 2026-12-31T13:40 | spread | 43.82 | 42.88 | 59.44 | 68.56 | - | 38% (5-75) | no | 0 | 372 | True |
| 4-crowded-profile | mt15 | 7b1241840a79 | 2026-12-31T13:47 | crowded | 19.21 | 18.6 | 25.95 | 30.94 | - | 16% (7-47) | no | 0 | 369 | True |
| 5-travel | mt15 | 7b1241840a79 | 2026-12-31T13:54 | travel | 11.34 | 10.04 | 19.91 | 30.09 | - | 63% (7-88) | no | 0 | 443 | True |
| 6-stop-while-generating | mt15 | 7b1241840a79 | 2026-12-31T14:02 | travel | 15.76 | 14.83 | 22.53 | 33.61 | - | 51% (6-78) | no | 0 | 369 | True |

## Notes from the PC

- Scripts at `e0d636b`. No game open; other programs used at most 0.3 of 16 threads (`other-programs-load.txt`).
- All six stops ended by themselves with a clean save. No `OutOfMemoryError` and no GCLocker line in any run.
- Seconds from "Stopping the server" to "All dimensions are saved": 3, 1, 63, 1, 7, 5 for runs 1 to 6.
- **Run 3's stop stood still for 60 s where q55's run 4 hung.** From 08:46:24 to 08:47:24 the server thread waited in `MinecraftServer.handler$zhf000$adrenaline$cancelWorldgenJobsOnStop`, before "Saving worlds"; then the stop went on by itself and took 3 s more. The console does not say what ended the wait. The stall file from 30 s in is in the run's folder.
- "Can't keep up" lines: 4, 1, 4, 1, 3, 2 for runs 1 to 6.
