# q53

Written by run_entry.py at 2026-12-31T09:49:38+00:00 (UTC). Raw numbers only; no analysis.

| run | build | jar | started (UTC) | scenario | avg ms | p50 | p95 | p99 | sprint TPS | CPU load avg (min-max) | crash | races/serial | WARN/ERROR | clean save |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| 1-travel-loaded-mt39 | mt39 | df883e15786f | 2026-12-31T08:59 | travel | 62.19 | 8.96 | 425.39 | 622.63 | - | 97% (61-100) | no | 0 | 78 | False |
| 2-travel-loaded-mt42 | mt42 | b5c5f5b68acb | 2026-12-31T09:14 | travel | 14.58 | 12.94 | 23.81 | 76.49 | - | 71% (18-90) | no | 0 | 53 | True |
| 3-travel-loaded-mt39 | mt39 | df883e15786f | 2026-12-31T09:26 | travel | 14.64 | 12.99 | 23.74 | 75.57 | - | 73% (17-92) | no | 0 | 62 | True |
| 4-travel-loaded-mt42 | mt42 | b5c5f5b68acb | 2026-12-31T09:37 | travel | 14.21 | 12.59 | 22.28 | 78.98 | - | 75% (22-93) | no | 0 | 56 | True |

## Notes from the PC

- Scripts from main at `7444919`, which contains `8198fb1`. Run after q52 had been skipped (its setup failed). 6 GB heap, content mods, ownershipAudit = "demote".
- **Other programs, before and during each run** (`other-programs-load.txt`, samples once a minute): run 1 about 4 to 6 of 16 threads, with a game other than Minecraft open; runs 2 to 4 about 1.5 to 2 threads.
- **Run 1 (mt.39) was overloaded**: up to 58034 ms behind at 04:10:51 local, no watchdog stop, but the table says the save was not clean. It has no partner on mt.42 under the same load, so it says nothing about the difference between the builds.
- **Whale wait:** both mt.39 runs have Naturalist's `Whale` in slow-tick lines (4 lines each); run 3 fell 4272 ms behind at 04:27:23. Neither mt.42 run has such a line or any "Can't keep up" line.
- "waited for loading chunks" on mt.42: run 2 417 entity ticks, 0 gave up; run 4 804, 0 gave up.
- Average tick without the extra load: mt.42 14.58 and 14.21 ms, mt.39 14.64 ms.
- travel_batches: 875, 980, 973, 980 for runs 1 to 4.
- **Correction, run 1 ran out of memory.** The first version of this note said that no run crashed, as the table still does. Run 1's server threw `java.lang.OutOfMemoryError: Java heap space` from 04:11:48, did not answer `stop`, and was killed. Its GC log has 372 full collections and 444 s of pauses; the 6 GB heap was nearly full from about minute 7 to the end. Runs 2 to 4 have no full collection.
- No serial fallback, race or region worker error line in any of the four consoles.
