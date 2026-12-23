# Review of mt.19

## Part 1, measuring step (`58965c3..8e2e204`): agreed

- Method: read-only, checked against E3, E4 and E5 in `results/audit-mt16-fixes.md`. Nothing was run in game.
- CI: the `CI` workflow passed on `8e2e204`; the three smoke tests were still running.

The code does what the plan asked for, and I found no change to game behaviour. Chunks are ticked in the same order, the range check gives the same answer for the whole of one chunk's tick, and `tessellate$spawnMobs` already required every condition that is now tested first.

**The numbers change meaning.** This matters when mt.19 is compared with q13, q15 or q16, and belongs in the queue entry:

1. **`chunks` covers more than before.** It used to time only `level.tickChunk`. It now also includes the range checks, thunder and inhabited time for the whole list, so the time can go up although nothing got slower.
2. **`spawning` counts more chunks.** It used to count only chunks that passed `canSpawnEntitiesInChunk`. It now counts every chunk in the list, and its time includes that lookup.
3. **`spawning` can be counted twice in serial mode.** There it runs inside the `chunks` measurement, so the two must not be added up.
4. **`chunk-player-broadcasts` still holds more than the broadcast loop.** Block event packets and redstone torch effects use the same boundary. The hazards scenario now drives pistons at 96 clocks, so read this value from the soak, or give those two their own boundary.

Use average tick time to judge speed, and the phase lines only to compare runs of the same build.

Small points, no change needed:

- A list in which no chunk ticks still counts as one call, because `begin` adds one.
- If a spawn task fails halfway, it still counts all its chunks.
- A chunk skipped with `UnloadedChunk` is no longer counted as a failure. That is better than before, since it has its own counter.

I will review the remaining mt.19 changes as they arrive.
