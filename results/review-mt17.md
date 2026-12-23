# Review of mt.17

- Reviewed: `8a4eda6..11262cf` on `main`, against `results/audit-mt16-fixes.md` and the approved decisions.
- Method: read-only. I read the source and checked vanilla behaviour in the 26.3 server bytecode. Nothing below was reproduced in game.
- CI on `11262cf`: the `CI` workflow passed. The three smoke tests were still running when this was written.
- Paths are relative to `common/src/main/java/org/texboobcat/tessellate/`.

## Verdict

Changes requested. S1, S3 (part 1), S5, S6, S8 and S24 match the plan. **Fix R1, R2 and R3 before the soak**; they are small. R4 to R7 can go into mt.17 or mt.18.

| ID | Severity | Summary | Fix before testing |
| --- | --- | --- | --- |
| R1 | High | After a crash, the shutdown save can be skipped | Yes |
| R2 | Medium | A queued locator bar update can run after the player changed dimension | Yes |
| R3 | Medium | Out-of-memory in an entity or block-entity tick is still swallowed | Yes |
| R4 | Medium | The most typical `ArrayList` race is not recognised | Preferably |
| R5 | Low | Two other player teleport methods are not guarded | No |
| R6 | Low | Operators can miss the serial notice; the spawner's own fallback is not covered | No |
| R7 | Low | Missing tests | With each fix |

## Findings

### R1. After a crash, the shutdown save can be skipped (high, new in mt.17)

- **Where:** `region/DeferredMainThreadWork.java` 115-153, `region/DeferredEntityCallbacks.java` 84 and 108, `mixin/MinecraftServerMixin.java` `tessellate$runShutdownBoundary`.
- **Sequence:**
  1. A type is demoted, and two of its entities have queued ticks. The first one throws on the main thread, and the server crashes, as in vanilla.
  2. S17 now keeps the rest of the batch.
  3. Vanilla calls `stopServer`. Our wrapper runs `quiesceAndDrain()` first, which runs the second entity's tick, and it throws the same error.
  4. `original.call()` is never reached. Vanilla catches the exception and logs "Exception stopping the server" (checked), so players and chunks are **not saved**.
- **Why it is new:** mt.16 dropped the rest of the batch, so this drain normally had nothing left to fail on.
- **Fix:** at the shutdown boundary, drain item by item, log each failure and continue, and always call the original. Use the same tolerant drain for the `saveAllChunks` call made during shutdown, because it drains again. Autosaves can keep today's behaviour.
- **Optional:** skip whole-tick reruns (`MOD_COMPATIBILITY`) during shutdown. Only queued writes and lifecycle callbacks matter there.
- **Test:** queue three items where the first two throw, run the shutdown drain, and check that the third ran and the original was called.

### R2. A queued locator bar update can run after the player left (medium, new in mt.17)

- **Where:** `mixin/ServerWaypointManagerMixin.java`, `updatePlayer`.
- **Sequence:** a player rides a minecart or boat into a portal.
  1. The vehicle's tick queues the portal step first (`EntityMixin.tessellate$portalOnMain`).
  2. The same tick then moves the rider, which queues `updatePlayer(player)` on the old level's manager.
  3. The drain runs the portal step, and the old manager removes the player.
  4. The drain then runs `updatePlayer` on the old manager.
- **Effect:** vanilla's `updatePlayer` does not check that the player is still in its `players` set. It creates connections to every waypoint, and `makeWaypointConnectionWith` does not compare levels (both checked). The rider keeps seeing markers of players in the old dimension, and the old manager keeps a reference to the player, even after logout.
- **Also possible:** a pearl teleport queued before the owner's update, and `trackWaypoint` replayed after the entity was removed. Lifecycle callbacks drain before this queue, so the removal can overtake the add.
- **Fix:** check again when the queued call runs:
  - `updatePlayer`: only if `players` contains the player (`@Shadow` the set).
  - `addPlayer`: only if the player is not removed and its level's manager is this one.
  - `trackWaypoint` and `remakeConnections`: skip if the waypoint is an entity that is removed or now in another level.
- **Test:** on a worker, queue a cross-dimension teleport and then `updatePlayer` for the same player. After the drain, the old manager must have no connections for that player.

### R3. Out-of-memory in a tick is still swallowed (medium, S18 incomplete)

- **Where:** `region/CompatibilityTicks.java`, `onTickFailure`, line 184.
- **Problem:** vanilla's `guardEntityTick` and `BoundTickingBlockEntity.tick` catch every `Throwable` and wrap it in `ReportedException`, a `RuntimeException` (checked). So an `OutOfMemoryError` in a tick passes the `instanceof RuntimeException` test. The type is demoted, the failure is dropped, and `fatalError` in `RegionWorkers` never sees it.
- **Fix:** call `RegionWorkers.fatalError(failure)` first in `onTickFailure` and rethrow what it finds. The rest of the path already carries it to the main thread.
- **Same gap, smaller:** the async failure handler in `region/LevelRegionIndex.java` (about line 603) and the natural spawner's `catch (Throwable)` blocks in `mixin/ServerChunkCacheMixin.java`.
- **Test:** an entity tick that throws `ReportedException` around an `OutOfMemoryError`. Expect it to reach the caller, with no demotion.

### R4. The most typical `ArrayList` race is not recognised (medium, partly older)

- **Where:** `region/SharedStateHandoff.java`, `classifyOne`.
- **Problem:** when two threads damage an `ArrayList`, `remove` and `add(index, …)` fail inside `java.lang.System.arraycopy`. I ran this on JDK 25 with a list whose size was too large: the top frame is `java.lang.System.arraycopy`, then `java.util.ArrayList.fastRemove`. The classifier stops at the `System` frame and returns "not a race".
- **Opposite case:** `java.util.Arrays` counts as a collection. A plain mod bug such as `Arrays.fill(array, 0, 5, x)` on a shorter array has `Arrays.rangeCheck` as its top frame, so it is a strong race and ends parallel ticking.
- **Fix:** skip leading `java.lang.System` and `java.util.Arrays` frames in the same way as `java.util.Objects`, and require a real collection frame after them. That fixes both cases.
- **Test:** add both stack traces to `SharedStateHandoffTest`.

### R5. Two other player teleport methods are not guarded (low)

- **Where:** `mixin/ServerPlayerMixin.java`.
- **Problem:** `ServerPlayer.teleportTo(double, double, double)` and `teleportRelative` also override `Entity` without calling it and go straight to the connection (checked). `EntityMixin` does not see them. A mod that moves a player this way from a worker can move the player into another region.
- **Fix:** defer both on a worker. They return nothing, so no rerun is needed.

### R6. Serial notice and natural spawner (low)

- `takeSerialNotice` clears the message even if no operator is online, so an operator who joins later is not told. Keep it until at least one operator received it, or repeat it when an operator joins.
- `ParallelNaturalSpawner` has its own one-way fallback. `/tessellate parallel` does not show it and `resume` does not reset it, so after a resume spawning can stay serial without any hint. Show it in the status, and reset it on resume unless it was set by a compatibility override.

### R7. Missing tests (low)

- S6: a rider that throws must demote its own type and not the vehicle's.
- S5: a query for another region *inside* an entity tick must rerun that tick. The GameTest only accepts whatever owner the remote chunk happens to have.
- S3: `resumeParallel` after an incident, and its refusal after `forceSerial`.

## `hazards` bench scenario

- It covers pearls, a cross-dimension pearl, ridden minecarts and clocks at region edges.
- It does not cover a ridden vehicle going through a portal (R2), or a pearl whose owner is in another region of the same level. A `tp` of the thrower to another hazard point before the pearl lands would cover the second case.

## Checked and accepted

- S1: the pearl rule runs before the tick, uses the global queue and rechecks `isRemoved`. The `ServerPlayer.teleport` guard returns vanilla's real result on the rerun.
- S5: answering for the unowned scheduler is safe in barrier mode, and no path waits for another region's lock.
- S6: a `Miss` in a rider still reaches the root vehicle, so the stack reruns together.
- S8: weak and strong signs are separated as planned. Accepted trade-off: an ordinary bug in a base class shared by two mob types counts as a race when the second type hits it.
- S3 part 1: the switch is atomic and reported once, and a compatibility override cannot be resumed.
- `11262cf` only restructures the classifier. I found no behaviour change.

## Needs the owner

Nothing. R1 is a serious problem but has a small fix, and no design change is suggested.

---

# Round 2

- Reviewed: `11262cf..a70d6e5`, with the answers in `tools/players/REVIEWS.md`. Read-only again; nothing was reproduced in game.
- CI on `a70d6e5`: the `CI` workflow passed. The three smoke tests were still running.

## Verdict

R2 to R7 are resolved, and I accept both deferrals (the async-mode handler to S23, the foreign-query game test to S9). R1 is mostly resolved. **Fix R8 and R9, and I agree with mt.17**; both are changes of a few lines. R10 to R12 are optional.

## Findings

### R8. An `Error` during the shutdown drain still skips the save (medium, rest of R1)

- **Where:** `MinecraftServerMixin`, both new `catch (RuntimeException failure)` blocks; `DeferredMainThreadWork.replayDuringShutdown`; `DeferredEntityCallbacks.drain`.
- **Problem:** `replayDuringShutdown` rethrows every `VirtualMachineError`, and entity callbacks let every `Error` except `LinkageError` through. The wrappers catch only `RuntimeException`, so the error leaves the wrapper before `original.call()` and nothing is saved.
- **How it can happen:**
  - `StackOverflowError` is a `VirtualMachineError`. A queued block change that starts endless neighbour updates throws one.
  - Because of R3, an out-of-memory error now stops the server. The shutdown drain then runs with little memory left and can fail the same way. Vanilla would still try to save.
- **Fix:** during shutdown, catch `Throwable` in both wrappers, log it, and always call the original. In the two drains, treat `StackOverflowError` like any other failed item.
- **Test:** extend `shutdownDrainSkipsFailingItemsAndWholeTickReruns` with an item that throws `StackOverflowError`.

### R9. The shutdown drain drops work queued by other mods (medium, new)

- **Where:** `DeferredMainThreadWork.replayDuringShutdown`, `api/TessellateApi.java` `executeOnMainThread(Runnable)`.
- **Problem:** `MOD_COMPATIBILITY` is not only used for whole-tick reruns. The public `TessellateApi.executeOnMainThread(Runnable)` queues with the same boundary. A mod's queued write, such as giving back an item, is now dropped silently at every shutdown that finds one in the queue, including a normal `/stop`.
- **Fix:** give the API call its own boundary, or mark whole-tick reruns with a flag on `Deferred` and drop only those.
- **Test:** queue work through `TessellateApi.executeOnMainThread`, begin shutdown, drain, and check that it ran.

### R10. `shuttingDown` can stay set in single-player (low)

- `RegionTracker.reset()` runs on `SERVER_STOPPED`. If `stopServer` throws before that event, the flag stays true. The next world opened in the same game would then silently drop every deferred tick, including all ender pearls.
- **Fix:** also clear the flag when a server starts.

### R11. Sort failures share one caller (low)

- `java.util.Arrays` is no longer a collection class, so the walk to the caller stops at `java.util.Arrays.sort`. Two unrelated types that each fail inside a sort would then count as a repeated weak race and end parallel ticking.
- **Fix:** skip the helper classes in the caller walk too.

### R12. Resume message (cosmetic)

- If only natural spawning had fallen back, `/tessellate parallel resume` resumes it but answers with the failure "multithreaded ticking is already on".

## Needs the owner

Nothing.

---

# Round 3: agreed

- Reviewed: `a70d6e5..617eeb4`, with the round 2 answers in `tools/players/REVIEWS.md`. Read-only; nothing was reproduced in game.
- CI on `d3acdfd`: the `CI` workflow passed. Its three smoke tests were still running.

**I agree with mt.17.** R8 to R12 are fixed as described, and I found no new problem in the change. `q15-mt17-soak` starts now, with the build from `d3acdfd`.

## For mt.18 (older than mt.17, low)

- `TessellateApi.executeOnRegion` queues work in `LevelRegionIndex.regionWork`. That queue is drained only by region ticks and not by `quiesceAndDrain`, so a mod's work that is still waiting there when the server stops is lost. Drain it on the main thread during shutdown.

## Still open from this review

- The game test for a foreign-region query inside an entity tick (with S9).
- The async-mode out-of-memory handler (with S23).
- A bench run with a ridden vehicle going through a portal (R2).
