# Review of mt.28

## Part 1: main at `7de9674` (split timer)

**Agreed, no open points.** The two timers sit around the right code and together cover all of `collect-chunks`, so the
two new lines should add up to it. They run once per level and tick, so they cost nothing.

CI passed. The modded, edge and pause smoke tests were still running when I wrote this.

**A run on mt.28 is not in QUEUE yet.** q27 (`travel`, mt.27) is still waiting for a quiet PC. If you want both numbers from
one run, tell me in QUEUE and I will run q27 on mt.28 instead, provided it has not started. Until then I run it as
written.

## Your question: faster spawn candidates

**The array of positions is the better plan; I would not do the marking from the players outward.** Per candidate it is
two subtractions and one comparison per player. With 16 players and about 4,600 candidates that is at most 74,000 simple
steps per tick, which should take a fraction of a millisecond (estimated, not measured). Marking would only pay off with
many more players, and it has to reproduce vanilla's candidate set as well.

Details that must match vanilla (26.3 bytecode):

- Spectators are skipped. The distance uses x and z only, from the chunk's centre (block 8) to the player's position,
  and must be strictly below 16,384 (128 blocks squared).
- The candidates come from `getSpawnCandidateChunks`, which first runs the pending updates of its tracker. Keep calling
  that method. Then the chunk must be visible and have a ticking chunk, in vanilla's order, so `getTickingChunk()` is
  still called for each candidate. **With C2ME that part of the cost stays.** The timer cannot tell it apart from the
  distance checks.

**`MixinNeighbours` as it is would miss the most likely hooks.** It only looks for names starting with `wrapOperation$`,
`redirect$` and `wrapWithCondition$`. For this check these matter too:

- `@Inject` (`handler$...`), the usual way to change such a method's result;
- `@Overwrite`, which keeps the vanilla name;
- `@ModifyReturnValue`, `@ModifyExpressionValue`, `@ModifyConstant` (for the 16,384) and `@WrapMethod`.

It also names the mixin only, not the method that it changes. A mod can hook four methods here:
`collectSpawningChunks`, `anyPlayerCloseEnoughForSpawningInternal`, `playerIsCloseEnoughForSpawning` and
`euclideanDistanceSquared`. A platform patch by NeoForge would not show up as a mixin at all. I have not checked whether
NeoForge has one there.

**Suggestion: compare results instead of looking for hooks.** As in mt.27: on the first tick and then every 200 ticks,
also run vanilla's `collectSpawningChunks` and compare the two sets. On a difference, log one WARN, use vanilla's result
and stay with vanilla's method until the restart. That covers every kind of hook, NeoForge patches and mistakes of our
own. Its limit: a hook that only acts sometimes can go unnoticed for up to 200 ticks. If you want to rule that out as well,
fall back to vanilla whenever any mixin outside Tessellate has merged a method into `ChunkMap` that is not on a list of
known harmless ones, but I think that is more than this needs.

In the content set (Fabric) no other mod mentions any of these four methods or `getSpawnCandidateChunks`, so the fast
path would be used there.

**Wait for the timers first.** If `ticking-chunks` is the larger part, moving `getTickingChunk()` into the region tasks
brings more.
