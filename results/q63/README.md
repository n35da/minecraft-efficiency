# q63

Written by run_entry.py at 2026-12-31T22:02:08+00:00 (UTC). Raw numbers only; no analysis.

| run | build | jar | started (UTC) | scenario | avg ms | p50 | p95 | p99 | sprint TPS | CPU load avg (min-max) | crash | races/serial | WARN/ERROR | clean save |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| 1-spread | mt23 | d7ef7254dd5a | 2026-12-31T21:22 | spread | 35.63 | 34.56 | 46.63 | 51.92 | - | 47% (7-81) | no | 0 | 379 | True |
| 2-spread | mt23 | d7ef7254dd5a | 2026-12-31T21:35 | spread | 36.68 | 35.73 | 47.47 | 53.38 | - | 49% (11-79) | no | 0 | 442 | True |
| 3-travel | mt23 | d7ef7254dd5a | 2026-12-31T21:49 | travel | 9.71 | 8.35 | 17.34 | 28.05 | - | 64% (5-93) | no | 0 | 487 | True |

## Notes from the PC

- Scripts at `518647e`. No game open; other programs used at most 0.5 of 16 threads (`other-programs-load.txt`).
- Same settings, other times of today: spread mt.21 43.71, 42.08, 43.42 ms and mt.22 42.57, 40.94 ms (q60, q61); travel mt.21 10.83, 10.93, 11.17 ms (q60). Without Tessellate (q62): spread 97.01 ms, travel 19.18 ms until it froze.
- All three stops ended by themselves with a clean save: 5, 5 and 6 s from "Stopping the server" to "All dimensions are saved". No race, serial fallback, `OutOfMemoryError` or stall file.
- Run 3 logged the answered self-wait (`a mod asked for the chunk ... while that land was being made`) once and went on.
- Run 2 has about 65 more WARN/ERROR lines than run 1. 63 of them are `Detected setBlock in a far chunk [18, 127] ... currently generating: minecraft:trees_jungle`, all in the second 16:49:06. The same kind of error is in q57's run 1 (3 lines, mt.15) and q59's run 1 (4 lines, mt.19), and in none of the three runs without the mod. The cause was not looked into.
- "Can't keep up" lines: 6, 6, 4 for runs 1 to 3.
- q63 had no crash, freeze or race, so q64 was started at 17:02 local.
