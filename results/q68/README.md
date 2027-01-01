# q68

Written by run_entry.py at 2027-01-01T08:16:28+00:00 (UTC). Raw numbers only; no analysis.

| run | build | jar | started (UTC) | scenario | avg ms | p50 | p95 | p99 | sprint TPS | CPU load avg (min-max) | crash | races/serial | WARN/ERROR | clean save |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| 1-crowded | mt24 | 681930544eb3 | 2027-01-01T06:54 | crowded | 17.96 | 17.37 | 24.29 | 30.76 | - | 16% (7-39) | no | 0 | 369 | True |
| 2-travel | mt24 | 681930544eb3 | 2027-01-01T07:04 | travel | 10.66 | 9.23 | 18.87 | 29.27 | - | 63% (7-95) | no | 0 | 485 | True |
| 3-spread | mt24 | 681930544eb3 | 2027-01-01T07:16 | spread | 40.08 | 38.92 | 52.48 | 59.18 | - | 61% (7-97) | no | 0 | 379 | True |
| 4-crowded | mt24 | 681930544eb3 | 2027-01-01T07:30 | crowded | 18.33 | 17.64 | 23.94 | 30.77 | - | 28% (11-79) | no | 0 | 370 | True |
| 5-crowded-six-cores | mt24 | 681930544eb3 | 2027-01-01T07:40 | crowded | 18.1 | 17.35 | 24.31 | 32.56 | - | 22% (8-59) | no | 0 | 369 | True |
| 6-travel | mt24 | 681930544eb3 | 2027-01-01T07:50 | travel | 11.83 | 10.4 | 19.64 | 29.29 | - | 70% (7-92) | no | 0 | 465 | True |
| 7-spread | mt24 | 681930544eb3 | 2027-01-01T08:02 | spread | 40.41 | 39.35 | 52.31 | 60.0 | - | 58% (31-90) | no | 0 | 386 | True |

## Notes from the PC

- Scripts at `810ddcb`. No game open.
- **The PC was not quiet for runs 3 to 7, so compare their tick times with care.** The load log on this PC missed protected system programs; it showed at most 3.1 of 16 threads and mostly under 1. spark's own numbers at the end of each run show more. System minus server processor use, in % of the whole processor, over the last 10 s, 1 min and 15 min:

| run | 10 s | 1 min | 15 min |
|---|---|---|---|
| 1-crowded | 5 | 5 | 6 |
| 2-travel | 12 | 9 | 9 |
| 3-spread | 23 | 22 | 17 |
| 4-crowded | 17 | 16 | 18 |
| 5-crowded-six-cores | 10 | 8 | 13 |
| 6-travel | 15 | 15 | 16 |
| 7-spread | 7 | 8 | 14 |

- In the runs of q56 to q66 the 15-minute number is 5 to 9. In q67 it is 8, 8 and 5 for runs 1 to 3 (run 1: 13 and 14 over the last 10 s and 1 min) and **25 for the 90-minute run** (32 over the last minute). The program behind it was not found; when looked at after q68 it was no longer busy. The load log now counts every program.
- All seven runs ended by themselves with a clean save and exit code 0. From "Stopping the server" to "All dimensions are saved": 0, 9, 5, 1, 1, 6 and 5 s. No race, serial fallback, `OutOfMemoryError`, freeze or stall file.
- The Distant Horizons line from q67's 90-minute run (`The database has been closed`) is in none of these runs.
- The only full collection in each run is the `System.gc()` at the end of the GC log (305 to 665 ms). The longest other pause was 75 ms (run 3).
- Run 2 logged the answered self-wait once and went on. No `Detected setBlock in a far chunk` lines.
- "Can't keep up" lines: 1, 6, 6, 1, 1, 5, 10 for runs 1 to 7. The latest ones in runs 2, 6 and 7 came 499, 541 and 432 s after the server was ready.
