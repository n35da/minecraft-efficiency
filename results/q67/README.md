# q67

Written by run_entry.py at 2027-01-01T06:37:22+00:00 (UTC). Raw numbers only; no analysis.

| run | build | jar | started (UTC) | scenario | avg ms | p50 | p95 | p99 | sprint TPS | CPU load avg (min-max) | crash | races/serial | WARN/ERROR | clean save |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| 1-spread | mt24 | 681930544eb3 | 2027-01-01T04:27 | spread | 37.33 | 36.27 | 48.74 | 55.51 | - | 54% (22-97) | no | 0 | 375 | True |
| 2-travel | mt24 | 681930544eb3 | 2027-01-01T04:41 | travel | 9.37 | 7.99 | 17.61 | 28.7 | - | 64% (9-94) | no | 0 | 495 | True |
| 3-crowded | mt24 | 681930544eb3 | 2027-01-01T04:53 | crowded | 14.87 | 14.08 | 19.4 | 25.38 | - | 14% (5-53) | no | 0 | 369 | True |
| 4-spread-six-cores-soak | mt24 | 681930544eb3 | 2027-01-01T05:03 | spread | 43.52 | 42.21 | 58.07 | 66.54 | - | 59% (21-98) | no | 0 | 595 | False |

## Notes from the PC

- Scripts at `810ddcb`. No game open. Other programs used at most 0.7 of 16 threads until 01:14 local, then 0.8 to 3.2 from 01:15 to the end of run 4 (`other-programs-load.txt`).
- All four runs went to their end with exit code 0. No race, serial fallback, `OutOfMemoryError`, freeze or stall file. From "Stopping the server" to "All dimensions are saved": 5, 6, 0 and 8 s.
- **Run 4 (soak), clean save False:** Minecraft's own save finished (`All dimensions are saved` at 01:37:18), and in that same second Distant Horizons logged `[DH-LOD Builder Thread[7]/ERROR]: Unexpected issue after onDataSourceSaveAsync, error: [The database has been closed].` with a `java.sql.SQLException` from its `AbstractDhLevel.lambda$onDataSourceSaveAsync$0`. No other 1.20.1 run so far has this line. The stack is in `error-stacks.txt`.
- **Run 4, heap (limit 6 GB):** it levelled off while the server ran, and filled up during the stop.
  - Median after a collection, per 10 minutes from minute 10 to 90: 5017, 5301, 5184, 5086, 5099, 5052, 4966, 5049 MB. Highest in that time: 5759 MB.
  - From 5612.4 s (01:37:12, during "Saving worlds") the heap stayed above 5.9 GB after each collection, and one full collection for lack of space followed at 5614.6 s: 6124 MB to 3978 MB, 899 ms. It is the only one of the run apart from the `System.gc()` at the very end.
  - Longest other pause: 89 ms, also during the stop; 41 ms between minutes 10 and 90.
- **Run 4, tick time per tenth of the measured time:** 41.0, 42.8, 43.3, 43.7, 41.3, 40.8, 40.4, 45.1, 48.2, 48.5 ms. The rise in the last three tenths starts at about the time the other programs' load does; whether that is the cause was not tested. The one late "Can't keep up" line (2037 ms) is at 01:20:15.
- "Can't keep up" lines: 5, 4, 1, 5 for runs 1 to 4.
- `Detected setBlock in a far chunk` lines: run 2 has 8 (`spelunkery:large_lapis_vein`, the same chunks as in q65), run 4 has 195 (`minecraft:trees_jungle` 194, `minecraft:trees_jungle_extra` 1), 193 of them at 01:30:40 and 01:36:22 to 01:36:23.
- Run 2 logged the answered self-wait once and went on.
- Same settings on mt.23: spread 35.63 and 36.68 ms, travel 9.71, 9.52 and 9.57 ms, crowded 17.84, 17.69 and 18.31 ms (q63, q65); spread on 6 cores, 14 minutes, 40.65 and 41.01 ms (q66).
- **Correction, added after q68:** the load log missed protected system programs, so the other programs' numbers above are too low. By spark's numbers, programs other than the server used 25% of the whole processor (about 4 threads) over the last 15 minutes of run 4 and 32% in its last minute, against 5 to 9% in the runs of q56 to q66. Run 4's slower last part therefore can't be read as the build getting slower; it can't be ruled out either. Run 1 was also disturbed near its end (14% over the last minute).
