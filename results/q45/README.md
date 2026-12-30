# q45

Written by run_entry.py at 2026-12-30T15:45:29+00:00 (UTC). Raw numbers only; no analysis.

| run | build | jar | started (UTC) | scenario | avg ms | p50 | p95 | p99 | sprint TPS | CPU load avg (min-max) | crash | races/serial | WARN/ERROR | clean save |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| 1-travel | mt39 | df883e15786f | 2026-12-30T15:10 | travel | 14.84 | 12.99 | 24.45 | 85.53 | - | 67% (9-83) | no | 0 | 64 | True |
| 2-travel | mt39 | df883e15786f | 2026-12-30T15:21 | travel | 14.76 | 12.97 | 24.07 | 80.14 | - | 66% (9-83) | no | 0 | 64 | True |
| 3-travel | mt39 | df883e15786f | 2026-12-30T15:33 | travel | 15.34 | 13.5 | 25.15 | 80.96 | - | 67% (8-90) | no | 0 | 65 | True |

Notes from the PC:
- Heap 6 GB, content mods, `ownershipAudit = "demote"`, scripts at `ba0f3de`. All three runs finished before noon.
- Mean of the three runs: average tick 14.98 ms, p95 24.56 ms, p99 82.21 ms.
- The long tick came back in all three runs, 3.3, 3.8 and 4.2 s behind, 1:16 to 1:18 after the start. The "slow tick" lines were captured each time and are in `tessellate-lines.txt`.
- In all three runs the server thread was waiting in `ServerChunkCache.getChunkBlocking`, called from Naturalist 2.0.7's `Whale.aiStep` > `Whale.isPartAboveWater` > `Level.getFluidState`: 8 of the 10 samples taken during these long ticks. The other two were in `LevelChunkTicks.unpack` (run 1) and `ChunkTracker.getComputedLevel` (run 3).
- Each run also has one shorter slow tick (1.0-1.2 s) during setup, from the bench's `forceload` command, and one (1.0-1.2 s) at shutdown.
