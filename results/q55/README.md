# q55

Written by run_entry.py at 2026-12-31T11:36:27+00:00 (UTC). Raw numbers only; no analysis.

| run | build | jar | started (UTC) | scenario | avg ms | p50 | p95 | p99 | sprint TPS | CPU load avg (min-max) | crash | races/serial | WARN/ERROR | clean save |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| 1-spread-options | mt7 | 58423917b39d | 2026-12-31T11:06 | spread | 45.21 | 44.61 | 57.17 | 63.46 | - | 49% (17-87) | no | 0 | 374 | True |
| 2-spread-options-profile | mt7 | 58423917b39d | 2026-12-31T11:14 | spread | 44.69 | 43.49 | 59.8 | 67.02 | - | 39% (4-80) | no | 0 | 375 | True |
| 3-stop-defaults | mt7 | 58423917b39d | 2026-12-31T11:21 | spread | 41.68 | 41.42 | 53.08 | 58.04 | - | 43% (6-80) | no | 0 | 370 | False |
| 4-stop-options | mt7 | 58423917b39d | 2026-12-31T11:25 | spread | 40.9 | 39.63 | 56.21 | 66.36 | - | 27% (4-96) | no | 0 | 370 | False |
| 5-stop-defaults-again | mt7 | 58423917b39d | 2026-12-31T11:32 | spread | 41.03 | 40.24 | 55.41 | 60.68 | - | 39% (16-62) | no | 0 | 369 | False |

## Notes from the PC

- Scripts at `fd68705`. No game open; other programs used at most 0.6 of 16 threads (`other-programs-load.txt`).
- **How each stop ended:**

| run | Java options | stop |
|---|---|---|
| 1-spread-options | the two options | clean |
| 2-spread-options-profile | the two options | clean |
| 3-stop-defaults | defaults | one `OutOfMemoryError` in a `Worker-Main` thread during "Saving worlds", after "Retried waiting for GCLocker too often"; the chunks were saved and the server ended by itself |
| 4-stop-options | the two options | **hung, killed after 3 minutes; no memory error** |
| 5-stop-defaults-again | defaults | as run 3 |

- **Run 4 is a different failure from q54's.** It hung before "Saving worlds" was printed. In the stall file the server thread waits in `MinecraftServer.handler$zhf000$adrenaline$cancelWorldgenJobsOnStop`, a hook that the pack's Adrenaline mod adds to the server's stop, inside `class_1255.method_18857`. The `Worker-Main` threads in the stall file that were looked at are idle. The heap held 4.3 of 8 GB.
- With the options, no `OutOfMemoryError` and no GCLocker line in 3 runs; with the defaults, both in 2 of 2.
