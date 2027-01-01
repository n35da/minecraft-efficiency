# q65

Written by run_entry.py at 2027-01-01T00:42:27+00:00 (UTC). Raw numbers only; no analysis.

| run | build | jar | started (UTC) | scenario | avg ms | p50 | p95 | p99 | sprint TPS | CPU load avg (min-max) | crash | races/serial | WARN/ERROR | clean save |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| 1-travel | mt23 | d7ef7254dd5a | 2026-12-31T23:37 | travel | 9.52 | 8.23 | 16.66 | 26.08 | - | 62% (6-88) | no | 0 | 491 | True |
| 2-crowded | mt23 | d7ef7254dd5a | 2026-12-31T23:50 | crowded | 17.84 | 17.31 | 23.77 | 30.13 | - | 15% (7-37) | no | 0 | 369 | True |
| 3-travel | mt23 | d7ef7254dd5a | 2027-01-01T00:00 | travel | 9.57 | 8.23 | 17.02 | 27.24 | - | 63% (7-87) | no | 0 | 487 | True |
| 4-crowded | mt23 | d7ef7254dd5a | 2027-01-01T00:12 | crowded | 17.69 | 17.41 | 23.84 | 30.75 | - | 14% (3-38) | no | 0 | 369 | True |
| 5-crowded | mt23 | d7ef7254dd5a | 2027-01-01T00:22 | crowded | 18.31 | 17.85 | 25.12 | 32.31 | - | 15% (8-39) | no | 0 | 369 | True |
| 6-crowded-six-cores | mt23 | d7ef7254dd5a | 2027-01-01T00:32 | crowded | 18.08 | 17.63 | 24.41 | 30.95 | - | 15% (7-39) | no | 0 | 369 | True |

## Notes from the PC

- Scripts at `518647e`. No game open; other programs used at most 0.3 of 16 threads (`other-programs-load.txt`).
- All six runs ended by themselves with a clean save and exit code 0. From "Stopping the server" to "All dimensions are saved": 7, 1, 7, 1, 0 and 1 s. No race, serial fallback, `OutOfMemoryError`, freeze or stall file.
- Runs 1 and 3 each logged the answered self-wait (`a mod asked for the chunk ... while that land was being made`) once and went on.
- Each run has one full collection, a `System.gc()` that is the last line of its GC log (311 to 497 ms). The longest other pause was 78 ms (run 3).
- "Can't keep up" lines: 4, 1, 4, 2, 1, 1 for runs 1 to 6.
- `Detected setBlock in a far chunk` lines per run, with the feature they name (q64's are in its own notes):

| run | lines | feature | chunks |
|---|---|---|---|
| 1-travel | 8 | `spelunkery:large_lapis_vein` | [-370, 284] 7, [-370, 283] 1, all at 18:46:47 |
| 2-crowded | 0 | | |
| 3-travel | 8 | `spelunkery:large_lapis_vein` | [-370, 284] 7, [-370, 283] 1, all at 19:08:24 |
| 4-crowded | 0 | | |
| 5-crowded | 0 | | |
| 6-crowded-six-cores | 0 | | |

- The same chunks and counts came up in both travel runs here, but not in q63's travel run on the same build (0 lines), nor in the earlier 10-minute travel runs on mt.21 (q60, three runs, 0 lines). The travel run without the mod (q62) also has 0 lines; it froze 10 min 44 s after the server was ready, while the lines here came 8 min 15 s and 7 min 26 s after. The cause was not looked into.
- q66 was started at 19:43 local.
