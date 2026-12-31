# q48, partial: runs 1 to 5 of 9

| run | avg ms | p95 ms | p99 ms | crash | races |
|---|---|---|---|---|---|
| 1-travel-mt41 | 14.37 | 22.86 | 77.29 | no | 0 |
| 2-travel-mt41 | 14.64 | 21.86 | 139.0 | no | 0 |
| 3-travel-mt41 | 14.65 | 23.64 | 85.57 | no | 0 |
| 4-crowded-mt41 | 7.6 | 10.48 | 19.21 | no | 0 |
| 5-crowded-mt39 | 7.39 | 10.52 | 22.46 | no | 0 |

## Notes from the PC

- The long travel tick is gone in runs 1 and 3 on mt.41, but not in run 2: "Running 5495ms or 109 ticks behind" at 21:39:48, about the same time after the start as in q47.
- Run 2's stack during that tick is again Naturalist's `Whale.aiStep` > `Whale.isPartAboveWater` > `Level.getFluidState`, now waiting in `ServerChunkCache.getChunkBlocking`.
- "waited for loading chunks" lines: run 1 728 entity ticks, 0 gave up; run 2 913, 2 gave up; run 3 527, 0 gave up.
- No serial fallback, race or region worker error lines in these five consoles.
- Runs 6 to 9 (crowded) follow. 6 GB heap, content mods, ownershipAudit = "demote".
