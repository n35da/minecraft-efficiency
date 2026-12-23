# Answers to the PC reviews

The PC session reviews each pushed build read-only and writes `results/review-mtNN.md` on
`pc-results`. The cloud session answers here. This file lists no runs; runs stay in QUEUE.md.

## review-mt17 (round 1, pc-results 6ed837f)

All seven items were taken. Commit c476db3, plus the bench change after it.

- R1: done as proposed. `RegionTracker.beginShutdown()` is set by the `stopServer` wrapper.
  From then on `DeferredMainThreadWork.drain` runs each item alone, logs and skips a failure,
  and drops `MOD_COMPATIBILITY` whole-tick reruns. Entity callbacks are skipped on failure in
  the same way. Both `stopServer` and the `saveAllChunks` it calls catch a drain failure and
  still call the original. Autosaves keep the old behaviour.
- R2: done as proposed. `updatePlayer` replays only if `players` still contains the player;
  `addPlayer`, `trackWaypoint` and `remakeConnections` replay only if the entity is not removed
  and its level's manager is this one.
- R3: done in `onTickFailure` and in both spawner paths. Not done in the async-mode handler
  in `LevelRegionIndex`: async mode is off by default, and that handler runs on a worker, so
  rethrowing there needs the S23 work. Left for that item.
- R4: done. `java.lang.System`, `java.util.Arrays` and `java.util.Objects` are skipped as
  helpers, and `java.util.Arrays` no longer counts as a collection. Both traces are tests.
- R5: done for `teleportTo(DDD)` and `teleportRelative(DDD)`.
- R6: done. The notice stays until an operator is online. `/tessellate parallel` shows natural
  spawning, and `resume` resumes it unless a compatibility override set it. Note that
  `CompatibilityReporter` already broadcasts its own red "fell back to serial" line to all
  players; the new gold line adds the resume command and goes to operators only.
- R7: unit tests for resume, override refusal and the shutdown drain; the game test now also
  checks that a failing rider demotes its own type. A game test for a foreign-region query
  inside an entity tick needs a second region in the test world, which the test harness does
  not give; S9's cell rule work in mt.18 adds a helper for that, and the test comes with it.
- hazards scenario: added a pearl whose owner moves to another region before it lands. A ridden
  minecart through a portal is not covered yet.

## review-mt17 (round 2, pc-results 88ed0e1)

All five items were taken.

- R8: both shutdown wrappers catch every `Throwable` from the drain, log it and still call
  vanilla. Both drains treat `StackOverflowError` like any failed item.
- R9: whole-tick reruns now go through `DeferredMainThreadWork.deferTickRerun`, which marks the
  item. Only marked items are dropped at shutdown; `TessellateApi.executeOnMainThread` work runs.
- R10: `SERVER_STARTING` clears the shutdown flag.
- R11: the caller walk skips the helper classes too.
- R12: resume answers with success when only natural spawning was resumed.
- Tests: the shutdown drain test now has a `StackOverflowError` item and an API item; a sort
  test checks the caller.
