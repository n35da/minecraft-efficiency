# Proposed fixes for the mt.16 audit

- Companion to `results/audit-mt16.md`. The IDs (S1 to S24, E1 to E8) are the same.
- Based on `main` at 8a4eda6. Read-only: no source was changed, and none of the fixes below has been compiled or run.
- Vanilla behaviour was checked in the bytecode of the 26.3 server jar where this file says "checked".
- Paths are relative to `common/src/main/java/org/texboobcat/tessellate/` unless they start with another module name.
- Size: **small** is up to about 50 changed lines, **medium** about 50 to 200, **large** more than that. Tests are not counted.
- "PC soak" means the q13 setup: 90 minutes, content mods, spread bots. Pass criteria are at the end.

## Corrections to the audit

Working out the fixes changed some of the audit's own suggestions. Use these versions:

1. **S1:** there is a simpler and safer fix than splitting `onHit`: always tick ender pearls on the main thread.
2. **S5:** a worker must never wait for *another region's* tick scheduler lock. `RegionalLevelTicks.tick` holds that lock while it runs block ticks (line 121), so two workers that query each other would deadlock. Only the unowned scheduler can be queried, and only in the default mode.
3. **S7:** do not discard the work a stopped tick had queued. If a block entity removed an item and queued its drop before it stopped, discarding the drop loses the item.
4. **S12:** player statistics are already synchronised in vanilla (`Object2IntMaps.synchronize`, checked). Only advancement progress needs protection.
5. **E6:** do not run unowned spawning on the main thread while the workers run. A chunk request on the main thread can process chunk-system tasks and change shared state under the workers.

## Stability

### S1. Ender pearls (critical)

- **Change:** in `region/CompatibilityTicks.java`, `tickEntity`: if this is a worker and the entity is a `ThrownEnderpearl`, queue its tick with `DeferredMainThreadWork.deferGlobal`, exactly as `deferEntity` does for demoted types. Hard-code it. Adding it to `DEFAULT_MAIN_THREAD_ENTITIES` would not reach servers that already have a config file.
- **Second guard, for mods:** add a mixin on `ServerPlayer.teleport(TeleportTransition)`. On a worker, throw an `EntityMainThreadRetry.Miss` when `handles()` is true, so the whole tick reruns on the main thread. Otherwise defer it, log it once and return null.
- **Why it works:** the full vanilla `tick` and `onHit` run after the barrier, so the return value, fall-distance reset, damage, sound, endermite and chunk ticket all behave as in vanilla. It also fixes the `ServerPlayer.enderPearls` part of S15. The deferred tick is safe if the pearl was removed meanwhile, because vanilla's tick callback starts with an `isRemoved` check (checked).
- **Compatibility:** `instanceof` also covers modded pearls that extend the vanilla class.
- **Risk:** very low. Pearls are few. A pearl moves at the end of the region phase instead of in the middle.
- **Alternatives:** defer only the owner's part of `onHit` (more code, easy to get wrong), or defer only `ServerPlayer.teleport` (wrong, because `onHit` treats null as failure).
- **Test:** GameTest with a mock player and a pearl, calling `CompatibilityTicks.tickEntity` from two bound worker tasks. Check that the player has not moved before the drain and has moved after it, with 5 damage. Repeat with the owner in the Nether. PC run: a bot throws pearls, and a stasis pearl is triggered from another region and from another dimension.
- **Size:** small. **Depends on:** nothing. Do this first.

### S2. Locator bar (high)

- **Change:** new mixin on `ServerWaypointManager`. On a worker, `trackWaypoint`, `updateWaypoint`, `untrackWaypoint`, `remakeConnections`, `addPlayer`, `updatePlayer` and `removePlayer` queue themselves with `deferGlobal` and return.
- **Why it works:** the manager is then used by one thread only. The queue keeps the order of each worker's calls, so an update followed by an untrack still ends untracked. An update after an untrack does nothing, because `updateWaypoint` first checks membership (checked).
- **Compatibility:** no change for the client except that a rider's marker updates a few milliseconds later in the same tick.
- **Risk:** low. Extra queue items: a few per riding player and one per removed living entity.
- **Alternative:** a lock on the manager. Simpler to reason about, but packets are built while it is held, and connections still read the position of players that other workers are moving.
- **Test:** GameTest with two mock players in two regions, moved from two workers a few thousand times while entities are removed. Compare the connections with a serial run. PC run: bots riding boats or minecarts in at least two regions, 30 minutes.
- **Size:** small. **Depends on:** nothing.

### S3. One incident ends parallel ticking (high)

- **Change:** in `region/RegionTracker.java`, replace the one-way boolean with three states: parallel, cooling down until a given server tick, and serial.
  - A race or unattributed failure starts a cooldown of 1 minute, then 5, then 15. The fourth incident in a session is permanent.
  - `forceSerial` stays permanent, because it reports an incompatibility and not an incident.
  - Only the main thread changes cooling down back to parallel, at the start of a server tick.
  - Make the transition atomic (`compareAndSet` or `synchronized`), so an incident is reported once.
  - Tell operators in chat on each change, and add `/tessellate parallel status` and `/tessellate parallel resume`.
- **Why it works:** `usesFullRegionTick` already reads the flag every tick, so switching back needs no other machinery. The code already handles going from parallel to serial in the middle of a tick.
- **Risk:** a collection damaged by a race stays damaged, so resuming can fail again. The limit of three retries bounds that. This is a real trade-off with the original design, which chose one-way on purpose.
- **Alternatives:** keep it one-way and only add the chat message and the resume command (small, most conservative). Degrading per level, which the audit suggested, helps little, because most shared state is per server or per mod.
- **Test:** unit tests for the state machine with an injected tick counter. GameTest that throws a `ConcurrentModificationException` from a worker and checks cooldown, resume and the permanent state.
- **Size:** medium. **Depends on:** S4, S5 and S8 first, so harmless events no longer use up retries.

### S4. Block ticks have no retry (medium)

- **Change:** give the other kinds of work a subject and a retry.
  - Wrap `ServerLevel.tickBlock` and `tickFluid`. On a `Miss`, defer a call to the same method. Both begin by checking that the block or fluid is still there (checked), so a late rerun is safe.
  - Wrap the random-tick calls inside `ServerLevel.tickChunk`. Rerun only if the block state is unchanged.
  - In `region/RegionalBlockEvents.java`, `process`: on a `Miss`, defer `process` again, as the piston branch already does.
  - Add a small `BlockSubject(kind, block)` record. Accept it in `EntityMainThreadRetry.handles()` and `CompatibilityTicks.rethrowEntityChunkMiss`.
- **Side effect to expect:** foreign chunk reads by block ticks now also rerun on the main thread instead of only being logged. That is safer, but costs a little main-thread time at region edges.
- **Extension worth doing:** let `TypeFallback` demote a block, so a block whose tick throws moves to the main thread instead of ending parallel ticking.
- **Risk:** S7 applies: a stopped tick partly runs twice. Contraptions with many blocks at an edge could rerun often, so count reruns per block.
- **Alternative:** check the 3x3 chunks before each block tick, as `RedstoneUpdates.canRun` does. It avoids partial reruns but costs time on every tick and does not cover longer reach.
- **Test:** GameTest with a test block whose scheduled tick, random tick and block event read an unloaded chunk 40 blocks away. Expect the result to appear, and `parallelAllowed()` to stay true.
- **Size:** medium. **Depends on:** nothing. S5 and S9 benefit from it.

### S5. Scheduled-tick queries (medium)

- **Change:** in `region/RegionalLevelTicks.java`, replace `queryIsLocal` with three cases:
  - Own region: answer, as now.
  - Unowned, default mode: answer. The main thread is waiting, so nothing else uses that scheduler.
  - Another region, or unowned in async mode: if there is a subject, throw `EntityMainThreadRetry.foreign`. If not, return false and add an ownership violation. Do not degrade and do not take the lock (see correction 2).
  - `count()` on a worker: return the region's own count and log once.
- **Why it works:** the answer is exact for the common case and the tick reruns on the main thread for the rare one.
- **Risk:** low.
- **Test:** extend `scheduledTickRouterPreservesVanillaContainerSemantics`: query an unowned and a foreign container from a worker. Expect the right answer for the first, a `Miss` for the second, and parallel ticking still on. Add two workers that query each other's region while both drain, with a timeout to catch a deadlock.
- **Size:** small. **Depends on:** S4 for block ticks to have a subject; can ship before it.

### S6. Passengers (medium)

- **Change:** in `CompatibilityTicks.tickEntity`, when the root entity has passengers, run the routing checks (demoted type, API rule, S1 pearl rule, sticky, player near loading chunks) over the root and `getIndirectPassengers()`. If any entity needs the main thread, defer the whole stack.
- **Also:** wrap `ServerLevel.tickPassenger` so the passenger's type becomes the subject. An ordinary failure then demotes the passenger's type and not the vehicle's. A `Miss` must still pass through to the root, because the stack reruns together.
- **Why it works:** a vehicle and its riders are moved together and must stay on one thread. This keeps that and applies the owner's rules.
- **Risk:** low. More stacks tick on the main thread when a rider type is pinned, which is what the owner asked for. Entities without passengers pay for one check.
- **Test:** unit test for the routing decision. GameTest with a pinned type riding a minecart: record the thread name in its `tick`, as `compatibilityApiRunsOnLiveOwners` does. A second case where the passenger throws: expect its own type to be demoted.
- **Size:** small to medium. **Depends on:** after S1, same method.

### S7. Reruns repeat work (medium)

- **Change now:** give block entities a sticky period. In `EntityMainThreadRetry`, keep a second map from level and position to expiry time, set it in `recordBlockEntity`, and check it in the block-entity path of `mixin/LevelMixin.java` next to `deferBlockEntity`. A block entity at an edge then partly reruns once per 10 seconds instead of every tick.
- **Change later (optional, large):** park instead of rerun. A worker that needs an unloaded or foreign chunk waits. When every other worker has finished or is also waiting, the main thread loads the chunk and lets the waiting workers continue one at a time. Each tick then runs exactly once, so no partial reruns remain. It costs parallelism in the ticks where it happens, and needs careful work on ordering and failure handling.
- **Do not:** discard queued work before a rerun (see correction 3).
- **Risk:** low for the sticky period. The parking design needs its own review.
- **Test:** GameTest with a block entity that reads a missing chunk on every tick. Expect one rerun, then main-thread ticks, then parallel again after expiry. For parking, a counter that must increase by exactly one per tick.
- **Size:** small now, large later. **Depends on:** the later part shares its mechanism with S10.

### S8. Race classifier (medium)

- **Change:** in `region/SharedStateHandoff.java`, return a level of certainty instead of a string or null.
  - **Strong:** `ConcurrentModificationException`; array index or negative size errors thrown inside a collection; any failure whose top frame is `net.minecraft.util.ThreadingDetector` (vanilla's "multiple threads" check).
  - **Weak:** plain `IndexOutOfBoundsException`, null, class-cast and no-such-element errors inside a collection.
  - Strong goes to S3. Weak demotes the ticking type. If another type then fails at the same collection caller, treat it as strong.
- **Detail:** `ArrayList.get` throws through `jdk.internal...Preconditions` and then `java.util.Objects.checkIndex`. The frame walk must skip leading `java.util.Objects` frames, or it will still miss the common case. `Objects.requireNonNull` called directly by a mod must stay "not a race"; an existing test covers that.
- **Risk:** a real race that shows up as a null error first costs one wrongly demoted type. That is cheaper than losing parallel ticking for an ordinary bug.
- **Test:** extend `SharedStateHandoffTest` with real stack traces for each case, including a mod calling `next()` on an exhausted iterator.
- **Size:** small. **Depends on:** nothing. Ship before S3.

### S9. Large entity searches (medium)

- **Change:** in the multi-cell branch of `RegionShardedEntityStorage.forEachAccessibleNonEmptySection`, on a worker, check each non-empty cell before reading it. The cell is safe if the worker's region owns it or a cell next to it. Otherwise, if any other region owns the cell or a neighbour, throw `EntityMainThreadRetry.foreign` when there is a subject, or log a violation when there is none.
- **Why that rule is enough:** cells of different regions are at least three apart, so a buffer cell next to our region is at least two away from any other region and cannot be written by it.
- **Compatibility:** small searches use the single-cell path and pay nothing. Results stay identical, because the search reruns on the main thread.
- **Risk:** mobs with very long search ranges near other regions will tick on the main thread for 10 seconds at a time. Report them in `/tessellate demoted`.
- **Alternative:** clip the search to safe cells. Faster, but it silently changes what the mod finds.
- **Test:** unit test for the cell rule next to `RegionShardBoundsTest`. GameTest: an entity searches 200 blocks around itself with a second region inside the box. Expect the rerun and the same result as in serial mode.
- **Size:** small to medium. **Depends on:** S4 gives block ticks a subject.

### S10. Workers waiting for the main thread (medium)

- **Change, step 1:** wrap `BlockableEventLoop.executeBlocking`. On a worker, for the server's own loops, throw a `Miss` when `handles()` is true. On the rerun `isSameThread()` is true, so vanilla runs the task directly (checked). Without a subject, log the caller and queue the task.
- **Change, step 2:** in `RegionWorkers.await`, wait in steps of 250 ms. If the wait passes 5 seconds and every unfinished worker is parked in `CompletableFuture` or `LockSupport` in several samples, log the stack, demote the subject and run queued server tasks until a worker continues.
- **Why step 2 is acceptable:** it only runs when no worker is making progress, and the alternative is a hang that the vanilla watchdog ends by killing the server.
- **Risk:** step 1 low. Step 2 medium: it runs server tasks in the middle of a level tick. `submit(...).join()` cannot be recognised at the call, so step 2 is the only cover for it.
- **Alternative:** only make the existing `StallWatchdog` name the mod whose code is waiting. Small, but the server still hangs.
- **Test:** unit test with a fake task queue and a worker that joins on it. GameTest for `executeBlocking` from a worker, with a timeout.
- **Size:** small for step 1, medium for step 2. **Depends on:** nothing.

### S11. Throttle (medium)

- **Change 1 (bug):** measure the wall time of the region phase around `runAllAndWaitOrDegrade` per level, add the levels together, and pass that to `effectiveBudgetNanos` instead of the sum of all regions in `RegionTracker.regionWorkNanos`. Serial mode gives the same number as today.
- **Change 2:** never slice a player, or an entity that carries a player. Add that to the `run.includes(...)` test in `LevelRegionIndex.tickFullRegion` and `tickOneRegion`.
- **Change 3:** tell operators once when a region stays throttled for more than 10 seconds, and again when it recovers.
- **Not proposed:** slowing redstone to match. Scheduled ticks are tied to game time, so running them late changes circuit timing. Document the difference instead.
- **Decision for the owner:** keep `adaptiveThrottling` on by default, or turn it off so gameplay speed never changes silently. I would keep it on once changes 2 and 3 are in.
- **Risk:** the budget will now shrink when main-thread overhead is high, so some overloaded servers will throttle earlier than today. With q13's numbers (20.5 ms tick, 7.2 ms region phase) the budget would be about 32 ms and nothing would be throttled.
- **Test:** `RegionThrottleTest` cases for parallel overhead. GameTest that sets a divisor of 4 and checks that a mock player and its boat tick every tick. PC run: serial mode with 20 bots.
- **Size:** small to medium. **Depends on:** nothing.

### S12. Ownership audit (medium)

- **Change 1:** wrap `SimpleCriterionTrigger.trigger`. On a worker, if the player is in another level or not in the bound region, defer the call. That protects the player's advancement maps.
- **Change 2:** make `DEMOTE` the default for writes into another region, after one more soak with content mods and no false reports. Keep `AUDIT` as an option.
- **Risk:** change 1 evaluates the criterion a few milliseconds later, so conditions on the player's surroundings could in theory differ. Change 2 can move a mod's type to the main thread after a single harmless write; the log names it.
- **Alternative for change 2:** demote after three violations of the same type.
- **Not covered:** direct field writes to an entity in another region cannot be intercepted in general. Document this in the wiki for mod authors.
- **Test:** GameTest: a mob dies in region A with kill credit to a mock player in region B. Expect the trigger after the drain. For change 2, extend `OwnershipAuditTest`.
- **Size:** small each. **Depends on:** nothing.

### S13. Mod collections on the level (medium)

- **Change:** in `region/ModLevelState.java`, scan the non-static fields of the level once at load. Skip vanilla's own fields using a fixed list of names. For each remaining plain `java.util` or fastutil collection, log one line with the field name, which normally contains the mod's id.
- **Replacing:** keep the built-in list, and add a config list such as `compatibility.concurrentLevelFields`, so an owner can fix a new case without a mod update. Do not replace unknown fields automatically: iteration order, null values and identity semantics differ.
- **Risk:** very low, because it only logs. Static collections in mod classes remain invisible.
- **Test:** extend `ModLevelStateTest` with a fake class that has vanilla and mod fields. PC run: check the log with the content mods from q12.
- **Size:** small. **Depends on:** nothing.

### S14. Redirects (medium)

- **Change:** convert `@Redirect` to MixinExtras `@WrapOperation`, starting with `ServerLevelMixin` 250, 326 and 349 and the two redstone mixins, then the rest. The project already uses MixinExtras. Call the original in every branch that currently repeats vanilla's call.
- **Why it helps:** several mods can wrap the same call, and a mod that still uses `@Redirect` there no longer collides.
- **Risk:** where Tessellate does not call the original (the parallel branches), another mod's change at that point is skipped silently instead of failing at startup. Log once if another mod's mixin is found on those methods.
- **Test:** the existing game tests and the modded CI smoke run on both loaders.
- **Size:** medium, mechanical. **Depends on:** do it alone in one build, so a regression is easy to place.

### S15. Smaller shared state (low)

| State | Change |
| --- | --- |
| `StructureCheck` | Wrap `ServerLevel.findNearestMapStructure`. On a worker with a subject, throw a `Miss` at once, so the search never starts there. The dolphin treasure goal and the exploration-map loot function are the vanilla callers that can run in ticks (checked). |
| `SavedDataStorage` | `@WrapMethod` with `synchronized` on `get`, `computeIfAbsent` and `set`. |
| `ServerPlayer.enderPearls` | Covered by S1. |
| `OptionalDispenseItemBehavior.success` | Wrap `isSuccess` and `setSuccess` with a `ThreadLocal`. Mods that extend the class keep working, because they use the same methods. |

- **Risk:** low. The structure search moves one dolphin to the main thread for 10 seconds, where it would have ended up anyway after a missing chunk.
- **Test:** unit test for the thread-local flag. GameTest with two dispensers on two workers, one succeeding and one failing.
- **Size:** small. **Depends on:** nothing.

### S16. Teleport results (low)

- **Change:** in the `teleportTo(DDD)` hook of `mixin/EntityMixin.java`, run vanilla's method directly when the destination cell is owned by the worker's region or next to it. Defer only for longer distances. Leave the `TeleportTransition` hook as it is.
- **Why it works:** a teleport inside the region is an ordinary move, and ordinary moves already run on workers. Most enderman, shulker and pet teleports then behave exactly as in vanilla.
- **Risk:** low to medium: check that passengers and the async mode follow the same path. Use the direct path in the default mode only.
- **Test:** extend `mainThreadBoundaryHandoffs`: a short teleport is visible at once and a long one after the drain.
- **Size:** small. **Depends on:** uses the cell rule from S9.

### S17 and S18. Lost batches and hidden errors (low)

- **S17 change:** in `DeferredMainThreadWork.drain` and `DeferredEntityCallbacks.drain`, put the items that were not processed back into the queue in a `finally` block, and make `isEmpty()` look at both queues. When the drain is part of a save or shutdown, catch and log each failing item and continue, so one bad item cannot stop the world from saving.
- **S18 change:** in `RegionWorkers.runAllAndWaitOrDegrade`, look through the causes and suppressed failures. Rethrow a `VirtualMachineError` other than `StackOverflowError`. `runAsSubject` wraps errors too, so check the whole chain.
- **Risk:** low. S18 makes the server stop on out-of-memory instead of running on with a half-finished tick.
- **Test:** unit tests with three queued items where the second throws, and with a worker that throws a test `VirtualMachineError`.
- **Size:** small. **Depends on:** nothing.

### S19 to S24. Remaining low items

| ID | Change | Test | Size |
| --- | --- | --- | --- |
| S19 | Every 200 server ticks, remove expired entries from `STICKY` on the main thread. | Unit test with an injected clock | small |
| S20 | Add a separate "barrier active" flag for the diagnostic. Do not change `anyTaskInFlight()`, because other code uses it to decide whether to wait. Useful mainly together with S10 step 2. | Unit test | small |
| S21 | Pass the level and `ownerLookup` to `RegionThreadContext.enter` in `ServerChunkCacheMixin.java:405` and `RegionalTaskQueue.java:54`. | GameTest: a foreign read during spawning is logged | small |
| S22 | In `ChunkMapMixin`, if a status change arrives on a worker, log it once and defer it. Also empty `tessellate$workerUnsaved` at the start of each level tick. A full save does not use this set, so no data is at risk today. | GameTest calls `setChunkUnsaved` from a worker | small |
| S23 | Keep not-ready items in a separate main-thread list that is replayed before new items, and once a region or entity has a waiting item, hold back its later items too. In `submitClaimedRegion`, queue the broadcast before `release()`. | Unit test for order | small to medium |
| S24 | Correct the comment and the README distance (128 blocks guaranteed). | None | small |

S23 matters only for the async mode, which is off by default. It is required before that mode is recommended to anyone.

## Efficiency and concurrency

Gains are estimates for the q13 workload (20.5 ms per tick) unless they say "measured".

### E1. Profile first

- **Change:** none in the mod. PC run: the q13 setup with `spark profiler` on the server thread for 10 minutes after warm-up, and a second run on the worker threads.
- **Then:** if `ChunkMap.tick` is a large part, split it. Run `ServerEntity.sendChanges` per region on the workers after the region phase, and keep the adding and removing of tracked players on the main thread. This is where most of the remaining serial time may be, but it is also the code that network mods change most.
- **Risk:** none for the profile. High for parallel tracking, so it needs its own design and a config switch that is off by default.
- **Size:** small for the profile, large for the tracker. **Depends on:** the profile decides whether E2, E3 or the tracker comes first.

### E2. Spawn preparation

- **Change:**
  1. Build the entity list, vanilla's `SpawnState` input and `ParallelNaturalSpawner.State` in one pass over the entities.
  2. Keep the per-region chunk lists between ticks. Rebuild them when the topology version changes, or when a chunk gains or loses ticking status (`ChunkMapMixin` already sees full-status changes; block-ticking changes need the same hook).
  3. Later, count per region on the workers and merge.
- **Compatibility:** still call `NaturalSpawner.createState`, because other mods hook it. Pass it the shared list.
- **Risk:** step 2 is the delicate one: a stale list ticks an unloaded chunk or skips a loaded one. Compare it with a full rebuild every `verifyInterval`, as the regionizer does.
- **Expected gain:** 0.5 to 1.5 ms per tick. The profile from E1 will confirm it.
- **Test:** GameTest that loads and unloads chunks and compares the cached with a fresh list. The spawn counters in the PC soak must keep zero cap violations.
- **Size:** small for step 1, medium for 2 and 3. **Depends on:** E1.

### E3. Broadcasts

- **Step 1:** replace the loop over all ticking chunks with one pass over `chunkHoldersToBroadcast` after the drain, as vanilla's own `broadcastChangedChunks` does (checked). That removes about 7,000 map lookups and set removals per tick. Keep it inside `MainThreadBoundaries.measure`, so the timing stays visible. In async mode, keep the per-region pass, because other regions may still be running.
- **Step 2:** split the counter. The measured 1.48 ms per tick includes both this loop and 3.3 million replayed sounds and events (about 30 per tick), and the current numbers cannot separate them.
- **Step 3 (only if step 2 shows it matters):** build and send block-change packets at the end of each region task, then run the main-thread pass for whatever changed afterwards. The player tracking maps do not change during the barrier, so reading them is safe. Light sections need a check of the light engine's thread rules.
- **Risk:** step 1 low, because it matches vanilla. Step 3 medium: packet order relative to deferred writes, and Krypton's changes to sending.
- **Expected gain:** step 1 perhaps 0.3 to 1 ms.
- **Test:** GameTest with a mock connection: change blocks from a worker, from a deferred write and in an unowned chunk, and expect exactly one update for each. PC run with real clients looking at redstone and farms.
- **Size:** small, small, medium. **Depends on:** nothing for steps 1 and 2.

### E4. Statistics counters

- **Change:** take the time once per list in `tessellate$tickChunkList` and `tessellate$spawnTask`, instead of once per chunk. Add a `PhaseStats.addCalls(phase, n)` method, so the call counts in reports keep their meaning.
- **Why it is safe:** only measurement changes. `regionalChunkTicksAndNaturalSpawning` reads these counters, so check its expectations.
- **Expected gain:** about 10,000 calls per tick, each with two clock reads and three atomic updates on shared counters. Roughly 1 to 3 ms of worker time per tick, or 0.1 to 0.3 ms of wall time.
- **Test:** existing `PhaseStatsTest` and game test, and a before-and-after PC run.
- **Size:** small. **Depends on:** nothing. Do it before E1's worker profile, so the profile is not distorted.

### E5. Visibility lookups

- **Change 1:** in `tessellate$tickChunk`, test `spawnMobs && mobSpawning` before `canSpawnEntitiesInChunk`. This removes one lookup per chunk in the normal mode.
- **Change 2:** in `mixin/PersistentEntitySectionManagerMixin.java:85`, replace the synchronised map with a small subclass that locks writes and allows lock-free reads, for example a `Long2ObjectMap` backed by a `ConcurrentHashMap`. `ConcurrentInt2ObjectMap` already shows the pattern.
- **Risk:** change 1 none. Change 2 low: keep the map's default value, because vanilla relies on it for missing chunks.
- **Test:** unit test in the style of the existing concurrent map, including the default value.
- **Size:** small. **Depends on:** nothing.

### E6. The two barriers

- **Change 1:** submit region tasks in order of `costNanos`, largest first, in `prepareFullRegionTasks`. One sort. It helps only when there are more regions than workers.
- **Change 2:** move natural spawning into the region task, just before that region's chunk ticks, and drop the separate barrier. The cap reservations are already atomic, and one region per worker still holds.
  - New mobs would join the level after the region phase and tick first in the next server tick.
  - The fallback path must handle a spawn failure in the middle of the phase: mark spawning serial for later ticks and let the region continue.
- **Not proposed:** overlapping `tessellate$spawnUnowned` with the workers (see correction 5).
- **Risk:** change 1 none. Change 2 medium, because it touches the fallback logic.
- **Expected gain:** change 1 up to about 1 ms with 16 regions on 14 workers. Change 2 about 0.5 to 1 ms, from better packing and one barrier less.
- **Test:** `regionalChunkTicksAndNaturalSpawning`, plus a forced spawn failure. PC soak: compare spawn totals per category with q13.
- **Size:** small and medium. **Depends on:** change 2 after E2 and E4, which touch the same code.

### E7. Mob re-pathing

- **Change:** in `mixin/ServerLevelNavigationMixin.java`, replace the direct `navigation.recomputePath()` with setting the navigation's `hasDelayedRecomputation` flag through an accessor. `PathNavigation.tick` then computes the path on the mob's own region worker (checked).
- **Why it works:** it is vanilla's own mechanism for re-paths within 20 ticks of the last one. `shouldRecomputePath` returns false once the flag is set, so further changed positions cost almost nothing for that mob.
- **Risk:** low. A path updates up to one tick later. A modded navigation that overrides `tick` without vanilla's check would not re-path, so call `recomputePath()` directly for classes outside `net.minecraft`.
- **Expected gain:** small on average (measured cost 0.07 ms per tick), but it removes bursts during lava flows, explosions and large farms.
- **Test:** `pathfindingIsConcurrentOnRegionWorkers`, plus a mob whose path is blocked from a worker and must walk around it.
- **Size:** small. **Depends on:** nothing.

### E8. Locks and lookups

- **Point-of-interest storage:** in `mixin/SectionStorageMixin.java`, `getOrLoad`: look up under the lock; on a miss leave the lock, call `prefetch(chunk).join()`, then take the lock again and call vanilla's method. The disk wait then happens outside the lock, and vanilla reuses the prefetched result (checked). Small, low risk.
- **Region binding:** store the current binding in a field of `RegionWorkers.WorkerThread`, and use the `ThreadLocal` only for other threads. Small, low risk, and it speeds up every worker chunk read.
- **Callback readiness:** return true at once from `callbackReady` in the default mode. One line.
- **Not proposed yet:** splitting the point-of-interest lock by area, or a larger chunk cache per worker. Decide after E1's worker profile.
- **Test:** existing game tests, and a unit test for the binding on worker and main threads.
- **Size:** small. **Depends on:** nothing.

## Suggested order

Each step is one build, so a regression can be placed.

1. **mt.17, crash and race fixes:** S1, S2, S6, S5, S8, S17, S18. All small and nearly independent. Game tests for S1, S2 and S6 belong in the same build.
2. **mt.18, keep running in parallel:** S4, S9, S7 (sticky part), S10 step 1, S12 change 1, S15, S16, S19, S21, S22. Then S3, once the harmless triggers are gone.
3. **Measure:** E4, E5 change 1 and E3 step 2, then the E1 profile. These are small and make the profile trustworthy.
4. **mt.19, speed:** E3 step 1, E2 step 1, E5 change 2, E6 change 1, E7, E8.
5. **mt.20, throttle and compatibility:** S11, S12 change 2, S13, and S14 in a build of its own.
6. **Later, each with its own design:** E2 steps 2 and 3, E6 change 2, E3 step 3, parallel tracking from E1, S10 step 2 with S7's parking design, S23, S20.
7. S24 can go into any build.

If only one thing ships soon, it should be S1.

## Decisions for the owner

1. **S3:** automatic retry with a limit, or one-way as now with a chat message and a manual resume command?
2. **S11:** should throttling stay on by default?
3. **S12:** should a write into another region demote the type by default?
4. **S7 and S10:** is the larger "park and wait" design worth its cost, or is the sticky period enough?

## Pass criteria for a PC soak

- Parallel ticking stays on for the whole run, with 0 races, 0 ownership violations, 0 spawn cap violations and balanced queues.
- Average tick at or below q13's 20.47 ms for stability builds, and lower for speed builds. Use the same bots, mods, world and Java settings.
- New bot actions are needed, because no current run covers them: throwing pearls (also across dimensions), riding boats and minecarts in two regions, and tripwire or target blocks near a region edge.
