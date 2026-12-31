# q51b

Written by run_entry.py at 2026-12-31T08:54:37+00:00 (UTC). Raw numbers only; no analysis.

| run | build | jar | started (UTC) | scenario | avg ms | p50 | p95 | p99 | sprint TPS | CPU load avg (min-max) | crash | races/serial | WARN/ERROR | clean save |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| 1-travel-mt41 | mt41 | 7392da2cd6b4 | 2026-12-31T07:53 | travel | 14.6 | 13.08 | 22.69 | 75.14 | - | 73% (8-89) | no | 0 | 56 | True |
| 2-travel-mt42 | mt42 | b5c5f5b68acb | 2026-12-31T08:05 | travel | 14.59 | 12.95 | 23.84 | 74.08 | - | 79% (30-97) | no | 0 | 54 | True |
| 3-travel-mt41 | mt41 | 7392da2cd6b4 | 2026-12-31T08:17 | travel | 14.45 | 12.86 | 22.49 | 78.43 | - | 77% (26-96) | no | 0 | 60 | True |
| 4-travel-mt42 | mt42 | b5c5f5b68acb | 2026-12-31T08:29 | travel | - | - | - | - | - | 95% (52-100) | yes | 0 | 110 | False |
| 5-travel-paced-mt41 | mt41 | 7392da2cd6b4 | 2026-12-31T08:38 | travel | - | - | - | - | - | 93% (50-100) | yes | 0 | 79 | False |
| 6-travel-paced-mt42 | mt42 | b5c5f5b68acb | 2026-12-31T08:47 | travel | - | - | - | - | - | 93% (47-100) | yes | 0 | 69 | False |

## Notes from the PC

- Scripts from main at `79e0c50`, which contains the fix in `85efa72`. 6 GB heap, content mods, ownershipAudit = "demote".
- **Other programs, before and during each run** (`other-programs-load.txt`, samples once a minute): runs 1 to 3 about 1 to 3 of 16 threads, no game open. A game other than Minecraft was started at 03:28 to 03:32 local, just before run 4, and stayed open: about 4 to 6.5 threads during runs 4 to 6.
- **Runs 4, 5 and 6 were all stopped by the server watchdog** (a tick over 60 s): mt.42 at 03:38:04, mt.41 paced at 03:47:09, mt.42 paced at 03:54:20 local. Both builds, with and without `--travel-paced`. None of runs 1 to 3 was, on either build.
- Server thread at the crash: run 4 in `DistanceManager` ticket updates (`ChunkTaskPriorityQueue.resortChunkTasks`); run 5 in a fake player's `Player.aiStep` > `Level.getEntities` > Naturalist's `includeMobParts`; run 6 waiting in `ServerChunkCache.getChunkBlocking` below `Entity.setOnGround` > `Level.findSupportingBlock`. Details in each run's `crash-excerpt.txt`.
- **Whale wait:** run 3 (mt.41) fell 6583 ms behind at 03:18:54 with Naturalist's `Whale` in the slow-tick lines and 1 entity tick that gave up waiting. Run 5 (mt.41) has 4 such lines too. The three mt.42 runs have none.
- "waited for loading chunks": run 1 638, 0 gave up; run 2 914, 0 gave up; run 3 686, 1 gave up. The stopped runs print no such line.
- travel_batches: 980 in each of runs 1 to 3; the stopped runs have none in `summary.json`.
- No serial fallback, race or region worker error line in any of the six consoles.
- **Added after q53, memory:** the heap was nearly full (about 6.0 of 6 GB still in use after the last collections) in all three stopped runs, with 55, 72 and 73 full collections and 75, 94 and 92 s of GC pauses for runs 4, 5 and 6. Runs 1 to 3 have no full collection and about 16 s of pauses. The three mt.42 travel runs that the watchdog stopped in q51 are different: no full collection, 2.0 to 2.5 GB in use at the end.
