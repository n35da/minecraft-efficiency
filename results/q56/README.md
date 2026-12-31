# q56

Written by run_entry.py at 2026-12-31T12:59:05+00:00 (UTC). Raw numbers only; no analysis.

| run | build | jar | started (UTC) | scenario | avg ms | p50 | p95 | p99 | sprint TPS | CPU load avg (min-max) | crash | races/serial | WARN/ERROR | clean save |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| 1-spread | mt11 | 861f41f0c20c | 2026-12-31T12:17 | spread | 44.71 | 43.98 | 55.83 | 62.15 | 20 | 49% (4-77) | no | 0 | 372 | True |
| 2-crowded | mt11 | 861f41f0c20c | 2026-12-31T12:27 | crowded | 18.87 | 18.73 | 25.28 | 32.33 | 49 | 15% (6-41) | no | 0 | 369 | True |
| 3-spread-profile | mt11 | 861f41f0c20c | 2026-12-31T12:38 | spread | 43.05 | 42.34 | 56.7 | 64.26 | - | 44% (9-86) | no | 0 | 374 | True |
| 4-travel | mt11 | 861f41f0c20c | 2026-12-31T12:44 | travel | 11.38 | 10.17 | 19.23 | 29.53 | - | 62% (6-100) | no | 0 | 441 | True |
| 5-stop-while-generating | mt11 | 861f41f0c20c | 2026-12-31T12:52 | travel | 17.32 | 16.82 | 23.29 | 30.5 | - | 56% (4-100) | no | 0 | 374 | True |
| 6-stop-while-generating-again | mt11 | 861f41f0c20c | 2026-12-31T12:55 | travel | 18.15 | 17.08 | 26.38 | 34.48 | - | 57% (6-99) | no | 0 | 374 | True |

## Notes from the PC

- Scripts at `0f56cf3`. No game open; other programs used at most 0.4 of 16 threads (`other-programs-load.txt`).
- **All six stops ended by themselves with a clean save.** No `OutOfMemoryError` and no GCLocker line in any run.
- Seconds from "Stopping the server" to "All dimensions are saved": 8, 1, 5, 39, 39, 38 for runs 1 to 6. The three travel stops took over 30 s, so each wrote a stall file, although none hung.
- "Can't keep up" lines: 6, 1, 7, 3, 2, 2 for runs 1 to 6.
