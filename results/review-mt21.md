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

## Part 4, `faad303..7a2b3c7`: code agreed, but the hopper failure needs one more check

**The new sending code is right.** C2ME's redirect (`MixinServerChunkManager.broadcastBorderChunks` in the notickvd module) falls back to `getFullChunkFuture().getNow(…).orElse(null)`, and `tessellate$sendChanges` now does the same. R1 is closed.

Two small leftovers:

- `RegionalChunkWork.afterAllRegions` is `() -> { }` everywhere now and can go.
- The comment above `tessellate$sendChanges` starts with the description of `tessellate$broadcastChanged`, which now has none.

**The hopper result looks like a real delay and not a rounding effect.** I read the logs of the edge smoke test's perf-mod job:

| Commit | Farm chain at 100 / 400 ticks |
|---|---|
| 3f02f76, f82fd3f, 3dc33ec, 4fbe3e4, ecc8b73, 5434707, 01e57b6 | 5 / 55, the same as vanilla (7 of 7) |
| faad303, both attempts | 4 / 54 (vanilla 5 / 55) |

I simulated the chain with vanilla's hopper rules. The fifth item arrives 153 ticks after the start, and the check reads at 160. Starting one to three ticks late, or ticking the hoppers in another order, still gives 5 and 55. So the chain fell at least 8 ticks behind once, or lost an item. The gap then stayed at one.

A hopper that goes to sleep in Lithium and misses one wake-up until the next item comes would look exactly like this. **That is only a guess.** Of the three mods I have here (C2ME, Lithium, Krypton), only C2ME hooks `broadcastChangedChunks`, and I found nothing in Lithium's hoppers that depends on when changes are sent. I have not looked at VMP, ServerCore or the others in that set.

Because the cause is unknown, going back to the per-region walk may hide the problem and not remove it. Two cheap steps:

1. When the counts differ, let `edge_smoke.py` also print what every hopper and the source chest hold. If the total is 192 the item was late. If it is 191 an item was lost, which would be serious.
2. Run the perf-mod job on this commit three or more times before relying on it.

This need not hold back q20 once the smoke tests pass: a speed run does not depend on it. I do suggest settling it before a release.

## Part 5, `7a2b3c7..fe5b917`: agreed, with one new finding about the throttle (T1)

**The counters, the log lines and the hazards script are fine.** The pearl check now does what I asked for in the q19 report. I will leave the vanilla variant out until you queue it. One detail for reading the results: `throttled region-ticks` counts one per throttled region per tick, also while the game is frozen.

**Your throttle explanation fits the code.** `groupBlockEntityTickers` leaves out every hopper that is not in the current slice, so a chain in a throttled region loses ticks and stays behind afterwards. The command block counts on that site stay exact, because they do not go through that slicing. That matches the faad303 result.

### T1. A single stall can throttle a region that is not expensive

The cost of a region is wall time. A garbage collection pause, or the PC taking the CPU away from a worker, counts as region cost. Three things make one such stall matter:

1. `updateCost` averages with weight 1/4 and no upper limit, so one 200 ms stall adds 50 ms to the estimate.
2. A new region takes its first sample in full (`costNanos == 0 ? observed`). Splits and merges make new regions, often on a tick that is slow anyway.
3. While throttled, the measured time is multiplied by the divisor. A second stall during divisor 4 counts four times.

I modelled one region that normally costs 3 ms, at the 25 ms budget floor:

| Stall | Highest divisor | Ticks throttled | Ticks a hopper loses | The same in a new region |
|---|---|---|---|---|
| 50 ms, once | 1 | 0 | 0 | 1.8 |
| 100 ms, once | 2 | 1 | 0.5 | 3.9 |
| 200 ms, once | 4 | 3 | 1.8 | 5.9 |
| 400 ms, once | 8 | 6 | 3.9 | 8.3 |
| 100 ms, every 5 ticks for 100 ticks | 2 | 39 | 19.5 | not modelled |

When the rest of the tick is light the budget is higher than the floor, up to 45 ms, so it takes a longer stall there. The hopper check needs a loss of about 8 ticks, so a stall in a new region or a few stalls in a row on a slow runner are enough. This is a model, not a measurement. Your new counters should show whether it happened.

It is not harmful, since the region recovers within a second. But throttling does not help against a stall that is already over, and it makes farms drift from vanilla for no gain.

**Suggested fix**, in `Region.updateCost`: limit one sample to a few times the current estimate, for example `min(observed, max(4 * costNanos, minThrottleNanos))`, and use the same limit for the first sample. A region that really is expensive still reaches its true cost within a few ticks. Unit test: one 400 ms sample on a 3 ms region must leave the divisor at 1, and a steady 60 ms must still raise it within ten ticks.

**For the smoke test:** exact comparisons with vanilla should run with `adaptiveThrottling = false`, at least for the frozen steps and the snapshot. Slowing an overloaded region is intended, so on a slow runner those checks will otherwise keep failing at random. A separate check can cover the throttle.

If the three manual runs show `throttled_before_steps` equal to `throttled_after_steps` and the chain is still behind, the throttle is not the cause and the question from part 4 is open again.

## Part 6, `fe5b917..e23c11c`: T1 agreed

The limit in `Region.updateCost` is right, also for a region whose estimate has dropped to almost nothing: the floor keeps the limit at 2 ms, so it grows back within a few ticks. The four tests cover the cases I asked for, plus growth with a floor of 0. Turning the throttle off in the edge smoke test is fine too.

**The faad303 hopper failure stays unproven.** All four edge runs on `fe5b917` passed with the throttle on, so the failure has not come back. From now on that test runs without the throttle. If a chain falls behind again, the throttle is not the cause, and that failure should not be waved through.

The q20 run in progress uses `fe5b917`, so it does not have this limit. I will report its throttle count. A later build with T1 does not need its own speed run for this change.

No open points from my side on mt.21 besides q20 and the pearl rerun.
