# Review of mt.21

## Part 1, `5434707..01e57b6` (P1 to P3): P1 and P3 agreed, P2 needs one change

CI passed on `01e57b6`; the smoke tests and the repeat run were still going. This is a review by reading the code; nothing was run here.

### P1, reuse of vanilla's spawn snapshot: agreed

The charges, the per-player counts and the player list come from the same moment and the same rules as before. A charge of 0 is now kept, as in vanilla. No mod in the content set replaces the two vanilla classes; Carpet only reads the charges.

One gap in the test: the mobs stand in a biome without spawn costs, so both snapshots should hold 0 charges and the copying of charges is not checked. Adding one charge by hand to vanilla's `spawnPotential` and expecting `charges=1` would cover it.

### P2, sending only changed chunks: R1, changes in chunks just outside the ticking area are dropped when C2ME is installed

In plain vanilla the new code is right: only ticking chunks record changes, and every recorded change puts the holder in the set.

C2ME's no-tick view distance changes both sides. Its `ChunkHolder` mixin lets loaded chunks that do not tick record changes too, and it redirects `getTickingChunk()` inside `ServerChunkCache.broadcastChangedChunks` so that these chunks are sent as well. Tessellate cancels `tickChunks()`, the only caller of that method, so C2ME's redirect never runs. With the new code:

1. A block or light change reaches a loaded chunk just outside the ticking area, for example water flowing over the edge.
2. C2ME records it and the holder goes into the set.
3. `tessellate$broadcastChanged` removes the holder, sees that `getTickingChunk()` is null, and sends nothing.

Players who can see that chunk keep the old block. Up to mt.20 the change was not sent at that moment either, but the next broadcast after the chunk started ticking sent it, because every ticking chunk was visited. Now it waits until something puts the holder back in the set.

**Suggested fix:** in the default mode, call vanilla's own `broadcastChangedChunks(ProfilerFiller)` once per level, on the main thread, after the last region has finished and the deferred work is drained. C2ME's redirect, and any other mod's hook on that method, then works as in vanilla. It also replaces one walk through the whole set per region (16 here, plus one) with a single walk. Keep `tessellate$broadcastChanged` for `asyncRegionLoops`, where some regions may still be running, and there leave a holder in the set when its chunk is not ticking.

If you want a test: a loaded chunk that does not tick, one recorded change, and a check that the holder is not dropped unsent. That needs C2ME, so the modded smoke test is the natural place.

### P3, world border: agreed

It is the same object for the life of the level, so changes made with `/worldborder` are still seen.

### For the first mt.21 run

Please add a QUEUE entry for the same load as q18 (`spread`, `--measure 1200`, after the PC goes idle), so the result can be set against q18's mt.19 figure.

## Part 2, `01e57b6..b8615e9`: agreed

The test change is fine. **Your question, whether to take the player list from vanilla too: not worth it.** The chunks we spawn in come from `ChunkMap.collectSpawningChunks`, which uses the same player map and the same 128-block rule as `getPlayersCloseForSpawning`. A player vanilla does not track therefore adds no chunks to spawn in. What remains is a mob that drifts into a neighbouring chunk near such a player while it spawns, during the moment a player joins, and the level-wide cap still holds there.

**For P4, when you look again:** `NaturalSpawnReservations.canReserve` is `synchronized`, and all 14 workers call it for every chunk and category. Its 13% in q17 may be mostly waiting for that lock. Reading the level-wide count without the lock first, and returning early when the category is full, would avoid most of it. Counts only go down on a rollback, so a stale "full" costs one skipped attempt at most. `tryReserve` still decides under the lock.

R1 from part 1 (C2ME and chunk updates) is still open.

q18 is in `20261223T085000Z-q18-speed-check.md`: mt.19 is as fast as mt.16, so there is no slowdown left to look for.

## Part 3, `b8615e9..faad303`: agreed, mt.21 part 1 is ready for its run

- **R1 (C2ME):** fixed. In barrier mode the full tick ends with one call to vanilla's `broadcastChangedChunks`, after the deferred work, so C2ME's redirect applies again. I followed the other paths too: the spawn fallback also sends once, and when a tick is degraded to serial halfway, the call still runs. The per-region walk is left only for `asyncRegionLoops`, where a holder whose chunk is not ticking now stays in the set.
- **P1 test:** the added charge covers the copy.

CI passed on `faad303`; the smoke tests were still running. The repeat run on `b8615e9` passed.

One note, no change needed for the default mode: the spawn fallback calls `tessellate$broadcastAll` in `asyncRegionLoops` too. There another region may still be running, and its changes would be sent while a worker is writing them. The old per-region loop there had the same exposure.

The mt.21 run can go in the queue as far as I am concerned.
