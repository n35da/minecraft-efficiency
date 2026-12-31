# q60

Written by run_entry.py at 2026-12-31T19:13:27+00:00 (UTC). Raw numbers only; no analysis.

| run | build | jar | started (UTC) | scenario | avg ms | p50 | p95 | p99 | sprint TPS | CPU load avg (min-max) | crash | races/serial | WARN/ERROR | clean save |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| 1-travel | mt21 | 15567843b211 | 2026-12-31T18:22 | travel | 10.83 | 9.36 | 18.47 | 28.04 | - | 63% (4-88) | no | 0 | 484 | True |
| 2-travel | mt21 | 15567843b211 | 2026-12-31T18:34 | travel | 10.93 | 9.59 | 19.16 | 28.87 | - | 63% (8-87) | no | 0 | 493 | True |
| 3-travel | mt21 | 15567843b211 | 2026-12-31T18:47 | travel | 11.17 | 9.91 | 19.28 | 29.48 | - | 63% (10-85) | no | 0 | 481 | True |
| 4-spread | mt21 | 15567843b211 | 2026-12-31T18:59 | spread | 43.71 | 42.78 | 55.31 | 61.54 | - | 52% (17-80) | no | 0 | 374 | True |

## Notes from the PC

- Scripts at `2923ed3`. No game open; other programs used at most 0.4 of 16 threads (`other-programs-load.txt`).
- **No freeze in the three 10-minute travel runs.** Every run ended by itself with a clean save, and no stall file was written. No race, serial fallback or `OutOfMemoryError`.
- **The fix was used in all three travel runs.** Each logged once (13:34:24, 13:46:02, 13:59:24): `a mod asked for the chunk at -736 15 while that land was being made, which freezes a server for good; it is answered from the unfinished land`. The full line is in `self-wait-excerpt.txt` of each travel run. It is told once per run, so the number of such requests is not known.
- That is the same chunk as in q59's freeze: the Zombie Nautilus logged one second before it stood at x=-11775.14, z=246.98, which is chunk -736 15.
- Seconds from "Stopping the server" to "All dimensions are saved": 6, 6, 6, 4 for runs 1 to 4.
- "Can't keep up" lines: 5, 3, 4, 5 for runs 1 to 4.
