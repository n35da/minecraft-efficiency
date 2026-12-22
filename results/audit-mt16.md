# Static audit of Tessellate mt.16

- Source: `main` at 8a4eda6 (mt.16 code is f92d68c). Read-only: no source was changed and nothing was run for this audit.
- Target: Minecraft 26.3 on Fabric, default config (wait-for-all-regions mode, `asyncRegionLoops=false`).
- Method: read the region, guard, mixin and Fabric code, then checked claims about vanilla against the bytecode of the 26.3 server jar with `javap`. "Checked in bytecode" below means exactly that.
- Timings come from the 90-minute mt.16 soak (q13, 112,080 server ticks, 16 regions, 14 workers).
- Paths are relative to `common/src/main/java/org/texboobcat/tessellate/` unless they start with another module name.

None of the findings below was reproduced in a running game. "Confidence" says how sure the code reading is, and what is left to prove.

| Severity | Count | Findings |
| --- | ---: | --- |
| Critical | 1 | S1 |
| High | 2 | S2, S3 |
| Medium | 11 | S4 to S14 |
| Low | 10 | S15 to S24 |
| Efficiency | 8 | E1 to E8 |

Suggested order: S1, S2, S3 with S4 and S5, then S6 to S8. For speed, take a main-thread profile first (E1).

## Critical

### S1. An ender pearl teleports its player directly on a region worker

- **Where:** `mixin/EntityMixin.java:42-52` (the hook that does not apply), `region/LevelRegionIndex.java:389` (replay order), `mixin/EntityCallbacksMixin.java:101-121`.
- **What goes wrong:** the mod defers teleports by injecting into `Entity.teleport(TeleportTransition)`. `ServerPlayer` overrides that method and does not call `super`, so the injection never runs for players. `ThrownEnderpearl.onHit` calls `ServerPlayer.teleport(...)` from the pearl's own tick, which is on a worker.
- **Evidence (checked in bytecode):** `ServerPlayer.teleport` does the whole job inline: `connection.teleport`, or for another dimension `removePlayerImmediately`, `setServerLevel` and `addDuringTeleport`. `ThrownEnderpearl.isAllowedToTeleportOwner` has a branch for an owner in another dimension. No mixin in the mod targets `ServerPlayer`.
- **Case A, same dimension:** the pearl lands in region A while its owner is in region B (a stasis chamber, or the owner moved away). Worker A moves the player and edits region B's entity sections while worker B is iterating them. Likely result: a collection exception and permanent serial ticking, or a lost or duplicated section entry.
- **Case B, other dimension:** likely server crash.
  1. The pearl is in level A and the owner in level B. The worker removes the player from B and adds them to A.
  2. The tracking callbacks are deferred into two queues, one per level. A's queue is replayed first, right after A's region phase. That sets the player's `lastSectionPos` to the new position in A.
  3. When B's queue is replayed, `ChunkMap.updatePlayerStatus` calls `DistanceManager.removePlayer` with that position. The method looks up `playersPerChunk` and calls `remove` on the result with no null check, so it throws a `NullPointerException` on the main thread unless another player happens to stand in that chunk of B.
  4. The region membership hooks also look up the index through `entity.level()`, which is now A, so B keeps the player in its region state and A drops them.
- **When:** needs parallel ticking and at least two regions in the pearl's level (a single task runs on the main thread, `region/RegionWorkers.java:183`).
- **Fix:** defer the owner's part of `ThrownEnderpearl.onHit` as one unit with `deferGlobal`. Deferring only `ServerPlayer.teleport` and returning null is not enough: `onHit` treats null as failure and would skip the fall-distance reset, the 5 damage and the sound. Also add a guard on `ServerPlayer.teleport` for mods that call it from a worker. Add a game test for both cases; the current teleport test uses a non-player entity only (`gametest/RegionalChunkGameTestCases.java:77-105`).
- **Confidence:** high that the hook is bypassed. High for the race in case A. Medium-high for the exact crash in case B, which is derived from reading and not reproduced.

## High

### S2. The locator bar's waypoint manager is not protected

- **Where:** no mixin covers `net.minecraft.server.waypoints.ServerWaypointManager`; nothing in the repo mentions waypoints.
- **What goes wrong:** the manager holds two plain sets and a Guava table per level. `Entity.setPosRaw` calls `updateWaypoint` and `updatePlayer` for every player that moves. Walking is handled by packets on the main thread, but a player riding something is moved by `tickPassenger`, `rideTick` and `positionRider`, which run on the vehicle's region worker. Pistons that push a player and ender pearls (S1) do the same.
- **When:** two players ride boats, horses or minecarts in two regions at the same time, and one of them needs its connection created or replaced while the other iterates. It also applies to a single rider while another region removes any `LivingEntity`, because `LivingEntity.onRemoval` always calls `untrackWaypoint` (that path mostly reads).
- **Result:** `ConcurrentModificationException` or a corrupted table. The mod then classifies it as a race and ticks serially for the rest of the session.
- **Evidence (checked in bytecode):** the calls above, and the unsynchronised collections in the manager. `updatePlayer` and `updateWaypoint` both copy the table's entries and then may add connections.
- **Why the soaks missed it:** the test bots do not ride anything.
- **Fix:** on a worker, record the entity in a concurrent set and run one `updateWaypoint`/`updatePlayer` per entity on the main thread after the region phase. A lock on all public methods is simpler, but would hold it while packets are built.
- **Confidence:** high on the unprotected access, medium on how often it fails.

### S3. One incident ends parallel ticking for the whole session

- **Where:** `region/RegionTracker.java:179-206`, `region/CompatibilityTicks.java:119-125`, `region/RegionWorkers.java:202-210`.
- **What goes wrong:** `parallelAllowed` is set to false once and only a restart sets it back. Any single unattributed exception, race-shaped exception, scheduled-tick query (S5) or missing chunk (S4) triggers it, in every level.
- **Evidence:** this happened in q12: one `ConcurrentModificationException` in Naturalist took the average tick from 22.2 ms to 45.9 ms for the rest of the run. The only signal is one log line, so an owner sees a slow server and not the reason.
- **Trade-off:** the one-way switch is deliberate (the comment at line 179 says a recurring fault would flap). That is right for real corruption, but too strong for events that are known to be harmless.
- **Fix:** split the triggers. Harmless ones (S4, S5) should rerun the work on the main thread and never degrade. For real races, degrade only the affected level, or allow a limited number of retries with a growing delay, and stay serial after the last one. Tell operators in chat when it happens, and repeat it in the log.
- **Side note:** the check and the write at lines 199-200 are not atomic, so two workers can both report.
- **Confidence:** high.

## Medium

### S4. A block tick that touches an unloaded chunk is treated as fatal

- **Where:** `region/EntityMainThreadRetry.java:66-72`, `mixin/ServerChunkCacheMixin.java:625-632`, `region/RegionTracker.java:220-231`, `mixin/LevelMixin.java:158-160`.
- **What goes wrong:** the retry mechanism only knows entities and block entities. Scheduled ticks, random ticks and block events have no subject, so a chunk request that misses goes to permanent serial. `LevelMixin` then throws, which also drops the rest of that region's tick.
- **When:** vanilla guarantees the direct neighbours of a ticking chunk are loaded, so vanilla blocks should rarely reach this. A modded block that reads or writes more than 16 blocks away can. The soaks recorded 0 such events.
- **Fix:** give block ticks, fluid ticks, random ticks and block events a subject, and rerun the single tick on the main thread as entities do.
- **Confidence:** high on the path, low on frequency.

### S5. Asking whether a tick is scheduled can end parallel ticking

- **Where:** `region/RegionalLevelTicks.java:250-262` (also `count()` at 190-197).
- **What goes wrong:** a worker that calls `hasScheduledTick` or `willTickThisTick` for a chunk its region does not own degrades the whole session and gets the answer `false`. Neighbour updates are protected by `RedstoneUpdates.canRun`, but other callers are not: `TripWireBlock.entityInside`, `TargetBlock.onProjectileHit` and several `onPlace` methods (callers checked in bytecode).
- **When:** an arrow hits a target block, or an entity touches a tripwire, just across the edge of a region.
- **Fix:** the unowned scheduler only ticks on the main thread after the barrier, and the query already takes its lock, so in barrier mode answer the query. For a chunk owned by another region, throw `EntityMainThreadRetry.foreign` when there is a subject.
- **Confidence:** high on the behaviour, low on frequency.

### S6. Passengers skip every main-thread rule

- **Where:** `region/CompatibilityTicks.java:23-34`.
- **What goes wrong:** the checks for demoted types, `mainThreadEntities`, sticky entities and players in loading chunks look only at the root entity. Vanilla's `tickNonPassenger` then ticks passengers through the private `tickPassenger` (checked in bytecode), and no mixin covers it.
- **Result:** a type an owner has pinned to the main thread still ticks on a worker while it rides something. If the passenger throws, the vehicle's type is blamed and demoted. A `Miss` from the passenger reruns both.
- **Fix:** before ticking a root entity on a worker, check it and all its indirect passengers, and defer the whole stack if any of them needs the main thread. Set the subject around `tickPassenger` so failures name the right type.
- **Confidence:** high.

### S7. A retried tick repeats what it had already done

- **Where:** `region/EntityMainThreadRetry.java:29-31`, `region/CompatibilityTicks.java:35-46` and `217-226`.
- **What goes wrong:** when a tick stops on a `Miss`, it is run again from the start on the main thread. Changes already made, and work already queued (spawned entities, sounds, block writes), are not undone. The code comments accept this.
- **Risk:** a block entity that takes items out of one container and then looks up a distant one can take them twice, or spawn a drop twice. Block entities have no sticky period, so the same one can do this every tick. The q13 run had 162 reruns.
- **Fix:** give block entities a sticky period by position, as entities have. Discard the work this tick queued before rerunning it. Where possible check the chunk before starting the tick.
- **Confidence:** high on the mechanism. Item duplication is speculation: no real mod was found that does it.

### S8. The race detector is wrong in both directions

- **Where:** `region/SharedStateHandoff.java:66-107`.
- **Missed races:** a plain `IndexOutOfBoundsException`, which is what a raced `ArrayList` usually throws, is not in the list. It is blamed on the ticking type, which is then demoted. `PalettedContainer`'s "accessing from multiple threads" error is not recognised either.
- **False races:** ordinary mod bugs are thrown from `java.util` too: `next()` on an exhausted list iterator, `removeFirst()` or `add(null)` on an `ArrayDeque`, or changing a list inside its own loop. Each ends parallel ticking instead of demoting one type.
- **Fix:** treat `ConcurrentModificationException` and index errors inside a collection as races. For null, cast and no-such-element errors, demote the type first and degrade only if the same call site fails again.
- **Confidence:** high.

### S9. Very large entity searches read other regions while they change

- **Where:** `region/RegionShardedEntityStorage.java:299-349`; reads are unchecked by design (`guard/Ownership.java:250-251`).
- **What goes wrong:** separate regions have at least 128 blocks between their cells, but nothing stops a search box from being larger. A query that reaches another region walks its section tree and lists while that worker edits them. The buffer cell next to a region can also be written by that region, so the margin is 64 blocks there.
- **When:** mostly mods with long-range searches. The largest vanilla query I know of is a full conduit (96 blocks), which can reach only the buffer cell.
- **Fix:** in the multi-cell branch only, check whether a cell belongs to, or borders, another region. If it does and there is a subject, throw `EntityMainThreadRetry.foreign`. The common single-cell path stays free.
- **Confidence:** high on the gap, medium on real use.

### S10. A worker that waits for the main thread hangs the server

- **Where:** `region/RegionWorkers.java:242-249`.
- **What goes wrong:** during the region phase the main thread waits on a latch with no timeout and runs no queued tasks. Mod code on a worker that does `server.submit(...).join()` or `executeBlocking(...)` never finishes. `StallWatchdog` writes a thread dump after 30 seconds but does not free anything.
- **Fix:** wait in short steps and run the server's queued tasks only when a worker is found blocked, or make blocking submits from a worker fail with a clear message that names the mod. Running all queued tasks during the phase would be unsafe.
- **Confidence:** high on the mechanism. No tested mod does this, so real cases are speculation.

### S11. The throttle miscalculates in parallel mode, and its effects are hard to see

- **Where:** `region/RegionTracker.java:43-51`, `region/RegionThrottle.java:55-63`, `region/LevelRegionIndex.java:645-646`, `655-658` and `1207`.
- **Wrong input:** `regionWorkNanos` adds up the time of all regions, which is CPU time across workers. It is subtracted from the wall time of the tick to get "overhead". In q13 that is about 20 ms minus about 59 ms, so overhead is always 0 and the budget is always the full 45 ms. The throttle therefore does not react when main-thread work is what makes the tick late.
- **Effect when it does act** (mostly after a fallback to serial): entities, block entities and random ticks run at a fraction of the rate, including players and vehicles. Scheduled ticks keep full speed until 32,768 per tick, so redstone and hoppers drift apart. In q12, four regions ran at 10 TPS while the server reported 20.
- **Fix:** use the makespan estimate that `projectedTickNanos` already computes instead of the sum. Never slice players or what they ride. Tell operators when a region is throttled.
- **Confidence:** high.

### S12. The ownership audit reports races but lets them happen, and it does not see entities

- **Where:** `guard/Ownership.java:26-33`, `mixin/LevelMixin.java:211-246`.
- **What goes wrong:** in the default `AUDIT` mode a write into another region or level is logged and still made. This is a known choice. Not documented: the audit covers chunk access only. Code that holds a reference to an entity in another region (owner, attacker, target) can change it with no check. One vanilla example is a kill credited to a player who has since moved to another region: their statistics and advancements are updated from the wrong worker.
- **Fix:** consider `DEMOTE` as the default now that the soaks show no violations. Defer kill credit, statistics and advancement awards when the player belongs to another region.
- **Confidence:** high for the policy, medium for the entity example.

### S13. Mod-added collections on the level are fixed one mod at a time

- **Where:** `region/ModLevelState.java:29-32`.
- **What goes wrong:** only Naturalist's set is made concurrent. Any other mod that adds a plain collection to `Level` and changes it from entity ticks fails the same way as in q12 and ends parallel ticking.
- **Fix:** at level load, scan for non-vanilla instance fields that hold a plain `HashSet`, `HashMap`, `ArrayList` or fastutil collection, and log the owning mod. Replace only the ones that are safe to replace (declared as `Set` or `Map`), behind a config switch.
- **Confidence:** high that the gap exists. Which other mods hit it is unknown.

### S14. Fifteen `@Redirect`s make mod conflicts a startup crash

- **Where:** 11 in `common`, 3 in `neoforge`, 1 in `fabric`. The riskiest are `mixin/ServerLevelMixin.java:250`, `326` and `349` (tick loop), `mixin/RedStoneWireBlockMixin.java:19` and `25`, and `mixin/RedstoneTorchBlockMixin.java:30`.
- **What goes wrong:** two mods cannot redirect the same call, and `defaultRequire: 1` turns the loser into a crash at launch. Mods that replace redstone wire or the tick loop are the likely ones. A mod that replaces entity section storage is already refused with a clear message (`mixin/PersistentEntitySectionManagerMixin.java:74-79`).
- **Fix:** use `@WrapOperation` where the original call can still be made. Keep a list of known incompatible mods in the metadata.
- **Confidence:** medium. Speculative for specific mods: Lithium, C2ME, Krypton, ScalableLux and Carpet all start and run.

## Low

- **S15. Smaller unprotected vanilla state.** `StructureCheck` (plain maps, reached by treasure-map and structure searches from a worker), `SavedDataStorage.cache` (a map written on a miss), `ServerPlayer.enderPearls` (pearls of one player ticking in two regions) and `OptionalDispenseItemBehavior.success` (one flag shared by all dispensers, so the wrong sound can play). Fields checked in bytecode; reachability is only partly checked. Fix: a lock on the first two, deferral for the third, a `ThreadLocal` for the last.
- **S16. Teleports report a wrong result to their caller.** On a worker, `teleport` returns null and `teleportTo(x, y, z)` leaves the position unchanged until later (`mixin/EntityMixin.java:42-79`). Callers then treat it as a failure or play the arrival sound at the old place. Vanilla's `randomTeleport` checks the destination before moving in 26.3, so endermen do not end up inside blocks.
- **S17. An exception while replaying deferred work loses the rest of the batch.** `region/DeferredMainThreadWork.java:110-132` keeps the batch in a local queue; `region/DeferredEntityCallbacks.java:105-129` leaves it in `draining`, which `isEmpty()` ignores. This is normally followed by a crash, so it matters only when something catches the exception. Fix: put the unprocessed items back in `finally`.
- **S18. Serious errors are hidden.** `RegionWorkers.throwFailures` wraps an `Error` such as `OutOfMemoryError` in an `IllegalStateException`, which `runAllAndWaitOrDegrade` catches (lines 202-210 and 251-261). The server continues after a half-finished tick. Fix: rethrow `Error`.
- **S19. The sticky map never forgets removed entities.** `region/EntityMainThreadRetry.java:98-117` removes an entry only when that entity is asked about again. The leak is tiny, but it also turns off the `isEmpty()` fast path for good. Fix: remove expired entries every few hundred ticks.
- **S20. The section race diagnostic cannot fire in the default mode.** `RegionWorkers.anyTaskInFlight()` reads a counter that only async tasks update (lines 130-132 against 227-240).
- **S21. Natural spawning and queued region work run without an owner lookup.** They bind a region but not a level (`mixin/ServerChunkCacheMixin.java:405`, `region/RegionalTaskQueue.java:54`), so reads of another region's chunks are not detected there.
- **S22. Main-thread assumptions are not asserted.** `mixin/ChunkMapMixin.java:80-84` relies on chunk status changes arriving on the main thread. `tessellate$workerUnsaved` is emptied only in `saveChunksEagerly` (71-78), so it grows without limit if a mod replaces that method. Speculative: the soaks with C2ME showed no drift.
- **S23. Async mode can reorder work** (off by default). Items that are not ready go to the back of the queue behind later items for the same region or entity (`DeferredMainThreadWork.java:115-118`, `DeferredEntityCallbacks.java:113-117`). A region is released before its final broadcast is queued (`LevelRegionIndex.java:594-600`). Fix both before recommending async mode.
- **S24. Comments and README.** The `EntityLookupMixin` comment (27-29) says `chunkVisibility` is not converted, but `PersistentEntitySectionManagerMixin.java:85` synchronises it. The README says separate regions are at least 192 blocks apart; the guaranteed empty gap is two cells, 128 blocks.

## Efficiency and concurrency

Where a tick went in q13 (average tick 20.47 ms, 112,080 ticks):

| Work | Sum over workers, ms per tick | Ideal on 14 workers, ms |
| --- | ---: | ---: |
| Entities | 47.3 | 3.4 |
| Natural spawning | 18.0 | 1.3 |
| Chunk and random ticks | 10.3 | 0.7 |
| Block entities | 0.9 | 0.1 |
| Scheduled ticks | 0.2 | 0.0 |

The overworld's whole region phase took 7.2 ms of wall time in the one sample available, including broadcasts and replay on the main thread. With about 1.3 to 2 ms for spawning, **about 11 ms per tick, roughly half, is main-thread work outside the region phase.** That is an estimate from one sample, not a profile.

- **E1. Profile the main thread first (largest potential).** Take a spark profile of the server thread during a spread run. Likely parts are entity tracking in `ChunkMap.tick`, the spawn preparation in E2, and networking. `ChunkMap.tick` with thousands of entities is a candidate to run per region, because each tracked entity belongs to one region and the players are only read. Confidence: high that the serial share dominates, low on the split.
- **E2. Spawn preparation walks the whole level several times each tick.** `mixin/ServerChunkCacheMixin.java:177-187` copies all entities to a list, builds vanilla's spawn state from them, and then builds the parallel state from them again. Lines 219-243 rebuild the chunk lists and a set for about 7,000 chunks. Fix: collect both states in one pass, count per region on the workers and merge, and keep the chunk lists while the topology version is unchanged. Confidence: high.
- **E3. Broadcast block changes from the workers.** `chunk-player-broadcasts` costs the main thread 1.48 ms per tick, the largest measured boundary. `tessellate$broadcast` (543-556) runs after the barrier, region by region. Each chunk holder belongs to one region, so building and sending those packets could be the last step of the region task. Check light-update handling and Krypton first. Confidence: medium.
- **E4. The statistics counters are a point of contention.** `PhaseStats.measure` runs once per chunk: 790 million times for chunk ticks and 360 million for spawning in q13, about 10,000 per tick. Every call reads the clock twice and updates shared atomics three times (`region/PhaseStats.java:50-71`), and all workers hit the same counters. An average chunk tick is only 1.46 µs, so the measurement is probably a visible part of it. Fix: measure once per region task. Small, safe change. Confidence: high on the contention, the gain is not measured.
- **E5. A synchronised map is read for every chunk by every worker.** `canSpawnEntitiesInChunk` reads `chunkVisibility` (checked in bytecode), which the mod wraps in a synchronised map. `ServerChunkCacheMixin.java:336` calls it even when spawning has already been done elsewhere. Fix: test `spawnMobs` first, which removes that call in the normal mode, and replace the map with one that has lock-free reads. Confidence: high.
- **E6. Combine or reorder the two barriers.** Spawning has its own barrier before the region phase, and `tessellate$spawnUnowned` runs on the main thread before the spawn tasks are submitted (372-374), so the workers are idle meanwhile. Submit first, then do the unowned chunks. Submitting the most expensive regions first (`LevelRegionIndex.java:400-423`, using `costNanos`) helps when there are more regions than workers; with 16 regions the gain is at most about 1 ms. Confidence: high for the first, medium for the second.
- **E7. Mob re-pathing is done one block at a time.** Each changed position scans every navigating mob and then recomputes paths on the main thread (`mixin/ServerLevelNavigationMixin.java:78-97`). In q13 that was 60,750 passes and 8.2 s: small on average, but it comes in bursts. Fix: handle all positions of a tick in one pass, or hand each mob's re-path to its own region at its next tick. Confidence: high.
- **E8. Locks and lookups that matter less.** One lock per level covers all points of interest, and a cache miss waits for disk while holding it (`mixin/SectionStorageMixin.java:26-32`; vanilla's `unpackChunk` joins a future). Worker chunk reads do several `ThreadLocal` lookups with a one-entry cache (`ServerChunkCacheMixin.java:599-622`, `guard/RegionThreadContext.java:34-78`); store the binding on the worker thread object. The scan over all regions per callback (`LevelRegionIndex.java:1025-1045`) is unnecessary in barrier mode, but at about 10 callbacks per tick it hardly matters.

A structural limit remains: one large merged region still runs on one worker, and the levels tick one after another. Ticking levels in parallel would need a new review of all server-wide state and is not recommended yet.

## Checked and found sound

- Loot random sequences, redstone wire and torch state, the neighbour updater, chunk tickets, the unsaved-chunk set, the broadcast set, path-type cache, block-event queues and scoreboard criteria all have working protection.
- Advancement triggers keep their listeners per player in 26.3, so two players earning advancements in different regions do not share a map.
- Environment attributes use a map that is read-only after construction, and their cached value is safe to compute twice.
- Two regions cannot write the same entity shard through normal movement: the gap is two cells and movement spills one.
- Saving and chunk unloading run on the main thread outside the region phase in the default mode.
- Reporting to outside servers is off by default in this fork.

## Not covered

- The NeoForge module was read but not compared with NeoForge's own code. The client overlay, network payload and commands were not reviewed.
- Mod interaction was judged from the mod's side only; the source of Lithium, C2ME, Krypton and other mods was not read.
- The `Failed to fetch mob spawner entity` line from q13 is still unexplained.
