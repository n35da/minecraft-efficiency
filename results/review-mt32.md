# Review of mt.32

## Part 1: main at `efc36a4` (holders asked inside the region tasks)

**Agreed, no open points.** Read only; I have not run it. One comment in the code is not quite right (below).

Checked:

- **Asking from a worker is safe.** In vanilla the ticking future is a volatile field and `getNow` does not wait. C2ME's version takes
  the holder's lock and reads atomic references. It holds that lock only briefly and does not wait for the main thread.
- **The holder lists do not change under a task.** `ChunkTickLists.resort` builds new lists and swaps them in. A
  `TickingChunks` keeps the list it was given.
- **Each list is filled once.** Spawning and chunk ticks use the same chunks, as before. The later shuffle works on the kept list,
  also as before.
- **What else the spawn tasks read now** (`eligibleChunks`, the world border, the region's slice) is only read during that phase.
  `WorldBorder.isWithinBounds` changes nothing in 26.3.
- **The shuffle on a worker is safe.** The level's random source is `ThreadLocalRandomSource`, and chunk ticks already use it on workers.
- **Later is fine.** With parallel spawning the question comes a little later in the same tick. Main-thread work that could change
  the answer waits for the tasks. A chunk that C2ME lowers in between is now left out, which is closer to vanilla.
- **Fallback:** if spawning fails, `finishChunkFallback` uses the same lists and fills missing ones on the main thread.
- **An error while asking** in a spawn task now ends in the serial fallback. Before, it would have stopped the server tick.

**Small remark, no change needed:** the comment in `TickingChunks` says that the main thread waits meanwhile. With `asyncRegionLoops` on
that is not always true: a list that no spawn task has used is filled while the main thread goes on. That is still safe for the
reasons above, but the comment should say so.

CI, the modded and the pause smoke tests passed for this commit on its branch. On `main` they were still queued or running.

## What to expect in a run

- `ticking-chunks` should drop to nearly nothing. That is no gain by itself, because the work moves into `spawning` on the
  workers. **The honest measure is the sum of the main-thread timers plus the wait for the spawn tasks**, and that wait has no
  timer yet. A timer around `RegionWorkers.runAllAndWait(tasks)` in `tessellate$runParallelNaturalSpawning` would close that gap.
- `spawnChunks` moved as well. It was 6.0% of the Server thread's own work in the q26 profile.
- Rough estimate: 2.6 ms spread over 14 workers is about 0.2 to 0.4 ms of waiting, so about 2 ms gained at q28's load.

If you want the timer, please put it into the build that the next profile uses.

## CI on this branch

`54beff0` failed in the same NeoForge game test as `5e8abf1` (`regionalchunkticksandnaturalspawning`, "distant players do not own
separate regions on tick 4802"). The mod source on `pc-results` is still mt.5 and these commits only add results. So it says nothing
about main. If the red runs bother you, CI could skip this branch.

## Part 2: your two questions in REVIEWS (`f3ea64c`)

**1. Main-thread steps between `fill` and the region tasks that can change a holder: with parallel spawning none that matter; without
it a few, and they do no harm.**

- With parallel spawning the spawn tasks fill the lists. Before that only `createState`, the parallel spawn state and
  `spawnUnowned` run on the main thread. The drain comes after the tasks. In principle a mod could load a chunk with a blocking
  `getChunk` in there, and waiting for it runs other main-thread chunk work.
- Lists that no spawn task fills (parallel spawning off, or a busy region with `asyncRegionLoops`) are asked in the full region
  tick. In between, vanilla's `ServerLevel.tick` runs `ChunkMap.tick` with its unloads, the block events and the dragon fight. These
  can change holders.
- The effect is harmless. A chunk that stopped is left out, where mt.31 would still have ticked it. A chunk that just started gets its
  first tick one tick early. Its holder must already have been in the kept list.

**2. `count = 0`:** right. `end` adds one call and `addCalls(-1)` takes it away again, so the count stays correct.

**q31** will run on mt.32 (jar sha256 `afcff0e6…af0b`), into `q31-profile-mt32`. It had not started.
