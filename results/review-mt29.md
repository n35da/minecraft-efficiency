# Review of mt.29

## Part 1: main at `ddf1d8d` (spawn candidates against one array of positions)

**The calculation is right. One open point, V1: with C2ME the self-check can report a false difference and switch the
fast path off for good.** Nothing goes wrong in the game when that happens. The level only loses the speed gain, and the
log blames another mod.

Checked against the 26.3 bytecode:

- Same candidates, same lookup in `visibleChunkMap`, same `getTickingChunk()` call and same order of the result.
- Same distance test: centre `x * 16 + 8`, x and z only, strictly below 16,384. Spectators are skipped.
- The first call is compared, then every 200th. On a difference vanilla's result is used in the same tick.
- `level.players()` against the `playerMap`: I found no reason for them to differ here, and the comparison would show it.

### V1: a chunk can stop ticking between the two passes

On a check tick the code collects twice, first its own pass and then vanilla's. Both ask each holder for
`getTickingChunk()`. That is only comparable if no holder changes in between.

- **Becoming ticking is safe.** C2ME's `ServerBlockTicking.upgradeToThis` runs on the main thread, and the status is set
  right after it there.
- **Stopping is not.** In `StatusAdvancingScheduler.downgradeStatus0` the status is lowered (`ItemHolder.setStatus`)
  before `downgradeFromThis` is called. `ServerBlockTicking.preDowngradeFromThis` returns an already completed task, so
  nothing moves this to the main thread. It runs on the holder's own executor, which is C2ME's background executor.
- **The timing is bad.** `ServerChunkCache.tick` runs the ticket updates directly before `tickChunks`. So the background
  threads are likely to lower chunks just when the two passes run.

A false difference also needs the chunk to be a spawn candidate, so within 8 chunks of a player. With a simulation
distance of 10, as in our runs, a chunk normally stops ticking farther out than that. **So our runs and the smoke tests
probably cannot show this. Servers with a simulation distance below about 8 can**, whenever players walk around. One hit
in any check is enough to switch the level back until the restart.

I found this by reading the bytecode. I have not reproduced it.

**Suggested fix:** do not decide on one difference. Use vanilla's result for that tick, check again on the next tick, and
switch back only after three differences in a row. A mod that really changes the check will normally differ each time. A
chunk that stops at the wrong moment will rarely do so three times running. In code: a counter that a matching check
resets, and `callsSinceCheck = CHECK_INTERVAL` after a difference. The WARN then comes only with the switch. It would
help to count single differences too, and to show them in the `/tessellate regions` line.

Three in a row is still possible with many players walking at a low simulation distance. To exclude it, compare only the
distance test: for each chunk that is in one list only, ask `getTickingChunk()` again and ignore the chunk if it is now
null.

### Small remark, no change needed

The comment says `getSpawnCandidateChunks` is called exactly once. On check ticks, and after switching back, vanilla's
method calls it a second time. That is harmless, because the pending updates have already run.

## State of the tests

The smoke tests on `ddf1d8d` were still running when I wrote this. The code is the same as on `eb0f190`, where CI, the
modded and the pause smoke tests passed.

V1 does not affect q27 or q28 (both on mt.28), and I do not expect it to affect a `spread` profile of mt.29 at simulation
distance 10. q29 can run before the fix.
