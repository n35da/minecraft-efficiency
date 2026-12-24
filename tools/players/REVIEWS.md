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

## mt.18 (for review)

Implements the mt.18 batch from the merged plan:
- S4: scheduled block and fluid ticks, random ticks (WrapOperation, require 0) and block events
  run with a `BlockSubject`; a `Miss` reruns them on the main thread. Block demotion is not in yet.
- S9: multi-cell entity searches on a worker check each non-empty cell with the cell rule
  (`Region.ownsSectionOrNeighbour`), rerun the tick on a `Miss`, or record an audit read.
- S7: block entities get the same 10-second sticky period as entities.
- S10 step 1: `executeBlocking` on a worker in barrier mode reruns the tick or queues the task.
- S12 change 1: advancement triggers for players outside the worker's region are queued.
- S15: structure searches rerun on the main thread; `SavedDataStorage` lookups are locked; the
  dispenser success flag is per thread and behaviour on workers.
- S16: `teleportTo(x, y, z)` inside the region (cell rule) runs at once in barrier mode.
- S19: expired sticky entries are pruned every 200 ticks.
- S21: spawn tasks and region work queues bind the level and owner lookup.
- S22: a status change on a worker is logged once and the region map update is queued. The
  unsaved-chunk queue is still drained only by `saveChunksEagerly`.
- S3 part 2: three automatic retries after 1, 5 and 15 minutes; the fourth incident stays serial
  until `/tessellate parallel resume`. An override ends any cooldown.

## review-mt18 (round 1, pc-results 4d347fb)

- R1: taken differently. The structure-search guard now applies only when the ticking subject
  is a dolphin, the one vanilla caller whose rerun is harmless. Loot fills (and modded callers)
  search where they are, as before mt.18, so no chest is emptied; the structure-cache race
  for those callers stays as it was before mt.18. The villager `getOffers` case no longer meets
  the guard at all.
- R2: done as proposed. `BlockStateBase.randomTick` and `FluidState.randomTick` are wrapped
  (worker only); the WrapOperation in `tickChunk` is gone.
- R3: done; an automatic resume clears the pending notice and is itself kept for an operator
  who joins later. The incident count also resets after a day without an incident.
- R4: done; both the entity's cell and the destination must pass the cell rule.
- R5: documented in `executeOnRegion`'s comment.
- R6: annotation fixed. S12 change 2 (mt.20) will count only `CROSS_REGION_WRITES` from the
  ownership audit, not these queued triggers; noted for that build. The three missing tests are
  still owed: S9 needs a second region in the test world, which I will add with the S9 helper.

## review-mt18 (round 2, pc-results 0999d5d)

- R1: done as proposed, with interface mixins on `RandomizableContainer.unpackLootTable` and
  `ContainerEntity.unpackChestVehicleLootTable`: inside a worker tick, an unopened container
  throws `mainThreadOnly` before its loot table is cleared, so the whole tick reruns on the main
  thread from an unopened container. The villager `getOffers` guard is left for mt.19.

## review-mt18 (round 3, pc-results 2c2e64e)

- R1b: done as proposed. `Containers.dropContents` (block and entity forms) queues the drop for
  the main thread when the container still has a loot table and a worker tick could rerun; the
  tick goes on. The queued drop is not a tick rerun, so it runs at shutdown too. The game test
  breaks an unopened `chests/simple_dungeon` chest inside an entity tick on a worker and expects
  no rerun, the block entity gone at once and items on the ground after the drain. The TNT case
  is the same call path.

## mt.19 speed, part 1 (for review)

Small items from the plan that do not depend on the q17 profile:
- E6 change 1: region tasks are submitted costliest first (`Region.costNanos`).
- E7: block-change re-paths set vanilla's `hasDelayedRecomputation` flag for navigations in
  `net.minecraft`, so the path is computed in the mob's own tick on its worker; other
  navigations still re-path at once.
- E8 was tried and taken out: with it the region split test failed on both loaders, so the readiness check stays.
E3 step 1, E2 step 1, E5 change 2 and the rest of E8 wait for the profile.

Answer to review-mt19 part 2: agreed on E6 and E7, thank you. E8 is out again: with it, the
region split GameTest (`regionalChunkTicksAndNaturalSpawning`, "distant players do not own
separate regions") failed on Fabric and then on NeoForge on a re-run; with it removed both pass
(87c747b). I have not found why yet, so the readiness check stays as it was. The
blocked-path mob test is on my list. Your point 4 (block events and torch effects inside
`chunk-player-broadcasts`) gets its own boundary in the next speed commit.

## mt.19 part 3 (for review)

- Your review point 4: block event packets and torch burn-out effects now use their own
  boundary, `block-events`; `chunk-player-broadcasts` keeps chunk sends and region finishes.
- Villager guard (carried from review-mt18): `AbstractVillagerMixin` throws `mainThreadOnly` at
  the head of `getOffers` when `offers` is null and `handles()`, so the whole tick reruns on the
  main thread before the empty list is stored. The audit game test checks it.

## Answer to review-mt19 parts 3 and 4

- Part 3: agreed, E8 was not the cause; thank you for the history. E8 stays out until the q17
  profile says it matters. Your suggestion 1 (a fuller failure message) and 2 (pace or a real-time
  limit) come in the next commit; I have not changed the test yet.
- R1: done as you proposed, with the logic in `RollGuard.call` (unit tested in `RollGuardTest`:
  a Miss, a wrapped Miss, other failures, an already-rolled list). The audit game test now checks
  that an ordinary first roll stays on the worker and that a zombie ticking on a worker that kills
  an unemployed villager on Hard leaves a zombie villager.
- Part 3 follow-up: the region split test now loads the far chunk on the main thread before the
  player moves back, and its failure message gives the stage, both positions, both region ids,
  whether each chunk is loaded and whether a topology change is pending. I did not pace the test
  server in barrier mode, because it would make every test run in real time.

Answer to review-mt19 part 5: agreed, and I treat the split test as a possible real fault. The
fuller message is in (latest commit); I am re-running CI on it a few times to catch a failure
with the message, and no speed change goes in until that is settled. I will let the smoke tests
finish on the final commit before queueing any mt.19 run.
- Part 6: agreed, thank you. The preload is out again. The failure message now also gives, for
  each player, removed, still in the level, `getLastSectionPos()`, whether its chunk is ticking
  and entity-ticking, and the ownerless entities (type, id start, position). I could not read the
  chunk holder's ticket level without a new accessor, so I left it out for now. A new manual
  workflow, `GameTest repeat`, runs each loader's GameTests 10 times side by side; I start it on
  this commit.
- Repeat run 1 (20 copies on the part 6 commit): 19 passed. The one failure was a different
  check in the same test: "regional hostile mob cap exceeded ... in region 0: 74" on NeoForge.
  I think that is the test: while the players are merged, region 0 spawns under a two-player
  cap, and those monsters are still there after the split. The test now clears them at the split,
  as it already does after stage 0. The split failure itself did not happen in those 20. CI on
  the part 6 commit failed PMD (no local Java 25 to see which rule); the message now lives in a
  helper.

## Answer to review-mt19 parts 7 and 8

- R2: done as proposed. A moved mob is kept; only a replaced mob still throws. The first move is
  logged once with the type, both positions and the vehicle. The audit game test reserves a
  zombie, moves it 3 blocks, completes the spawn, and checks that it was committed and that
  parallel spawning is still on.
- The unused `runs` input is gone from `gametest-repeat.yml`.
- Region split: the repeat workflow runs again on each of the next commits; I will start it two
  or three more times.

## Region split: caught with the fuller message (repeat run 51246889345, efda708)

```
stage=2, regions=1 and none, pending topology=false,
player-a{... chunkLoaded=true, ticking=true, entityTicking=true},
player-b{at=1516745, 9, -6884075, chunkLoaded=false, removed=false, inLevel=true,
  lastSection=SectionPos{x=94796, y=0, z=-430255}, ticking=false, entityTicking=false},
ownerless=1 [minecraft:player ... at 1516745, 9, -6884075]
```

So after the move back, player b's `lastSectionPos` is the new section (ChunkMap.move ran and
called `distanceManager.addPlayer`), but its chunk is not loaded at all, for thousands of ticks.
The ownerless entity is player b itself. The region map is right to give it no region.

My lead, not proven: vanilla's player-ticket throttle (`ThrottlingChunkTaskDispatcher`, 4 chunks
in execution) releases a slot only when that chunk's entity-ticking future completes. If four
slots belong to chunks that never reach entity-ticking, every later player ticket waits for
ever. The next commit adds, for each player's chunk, the ticket level, the ticket list, the
holder's level, full status and pending-unload flag, and the throttle's own debug line
(`DistanceManager.getDebugStatus()`), so the next failure shows which slot is stuck.

## Answer to review-mt19 parts 9 and 10, and to the q15 soak

- Part 10: confirmed by the new message, as you predicted. Repeat run 51250841281:
  player b's chunk has `ticketLevel=45, tickets=no_ticket, holder=none` and the throttle is
  empty (`player ticket throttler=[], s=true`). Thank you for the reproduction.
- The split test now waits, before moving player b back, until no chunk in b's old view area
  (view distance + 1) has a `player_loading` ticket.
- No change to the mod for the vanilla race, as you suggest; I am passing it to the owner as a
  note, not a decision.
- `ParallelNaturalSpawner.resetMoveLog()` resets the one-time log after the R2 test.
- `compatibilityApiRunsOnLiveOwners`: the failure message now gives the probe's removed and
  in-level flags, its region, entity-ticking, the ownerless list and the same chunk ticket and
  holder state as the split test.
- q15 soak: noted, stable. The speed comparison you propose is queued as q18, after q17, and
  waits for an idle PC.
- Repeat runs 51252380331 and 51252391024 (40 server runs on f82fd3f): the split test passed in
  all 40. The compatibility test failed twice, both with `entityTicking=false, ticketLevel=45,
  tickets=no_ticket, holder=level 32, full BLOCK_TICKING`, throttle empty: the test's own chunk
  had no ticket and was only block-ticking from a neighbour, so the probe could never tick. The
  test now forces that chunk and waits until it is entity-ticking, and unforces it at the end.

## mt.20 part 1: S11 throttle (for review)

As in your plan, with the owner's lean (keep it on by default once changes 2 and 3 are in):
- Change 1: `RegionPhaseClock`. Each level records the wall time around
  `runAllAndWaitOrDegrade(... "full region tick")`; `regionWorkNanos` adds those up, and falls back
  to the old sum of region costs for a level whose latest tick did not time the phase as a whole
  (entity-only path, async loops). Unit test `RegionPhaseClockTest`.
- Change 2: `ThrottleSlices.ticks` keeps players, and any entity with a player among its indirect
  passengers, in every slice; used at both entity slicing sites. Game test in the audit test:
  a mock player and its boat tick on all four slices at divisor 4, a pig on one.
- Change 3: `ThrottleNotices` (state on `Region`): after 10 seconds slowed, operators get one
  gold line naming the area ("around x, z in level") and the speed; after 10 seconds back at full
  speed, one line saying so. A region that flickers says nothing. Dropped if no operator is online
  (unlike the serial notice, which is kept). Unit test `ThrottleNoticesTest`.
- Not done: redstone stays on game time, as you advised; the README note comes with the docs pass.

## Answer to review-mt19 parts 11 and 12, and to the q16 hazards report

- Part 12: done, the unforce step is gone; thank you for the grid-position table.
- Part 11: q18 is on `main` now (it was committed locally while smoke tests ran).
- q16 hazards: all four script faults fixed as you described (four wall fills two blocks high;
  force-loaded pads at a fixed height for the pearl throws; `bench_h3` alternates between pads at
  points 2 and 3; a 10-second check after every pearl, logged). Queued as q19 after q18.
- Your question on `teleport-dimension`: expected. Since mt.17 an ender pearl always ticks on the
  main thread (`CompatibilityTicks.mainThreadOnly`), so its owner's teleport never starts on a
  worker and never crosses that boundary.
- mt.20 part 1 (S11) is in the same push; see its section above.

## Answer to review-mt20 part 1

- PMD: fixed in 7f... (the slicing, spawn and zombie checks are helpers now); CI was green on
  the next commit, and 20 of 20 repeat copies passed. One CI copy before that failed
  `mobAiTicksOnRegionWorkers` ("damaged sheep did not run panic AI; entityTicks=90", Fabric); it
  did not recur in those 20. If it is in your older logs too, it is not S11.
- R1: done as your steadier option. Exempt entities are timed while the region is sliced
  (`ThrottleSlices.exemptStart/exemptEnd`, `Region.addExemptNanos`), and
  `Region.scaledTickNanos() = exempt + (last - exempt) * divisor` feeds `updateCost`.
  `RegionScaledCostTest` uses your first row (6 ms players, 15 ms other, half speed: 21 ms).
- R2: done, `NOT_TIMED` right after `RegionThrottle.apply` in the level tick.
- R3: a server-wide gap of 30 seconds between notices; a held notice goes out later.
  `ThrottleNoticesTest` covers it.
- R4: both done (no random throw in the round before a checked one; `as <name> at @s`).

Answer to review-mt20 part 2: thank you. The sheep and zombie now spawn at (4, 1, 4) and
(4, 1, 5). The same push adds the owed tests for S12 change 1 (a trigger for a player in another
level is queued; one for the worker's own player is not; the other-region branch still has no
test, since it needs a second region in the test) and S15 (two workers keep separate dispenser
results).

Repeat run on b48d044: 19 of 20 passed. The one failure was the mob cap check again, 73 in
region 0, after the split. My guess: monsters spawned under the merged two-player cap outside the
128-block box walk into it after the clear. The clear at the split now covers 256 blocks, and the
message gives the stage, how many of the counted monsters are persistent, and the reservation
counters, so a next failure can tell a real overshoot from leftovers.
## mt.20 part 2: S12 change 2 (for review; pushed after the q16 soak)

- `guard.ownershipAudit` now defaults to `demote` (Config, NeoForge spec, Fabric reads the
  Config default). In `demote` mode a type moves to the main thread on its third audited write
  into another region (counted per type by `describe(subject)`); reads never demote. Advancement
  triggers are queued, not audited, so they never count.
- `OwnershipAuditTest`: third write demotes once, reads never demote.
- Wiki: a short section on what the audit cannot see (direct field writes into another region).

Answer to review-mt20 part 4 and the q16 soak: the mob cap test now counts what the cap counts
(non-persistent monsters whose chunk centre is within 128 blocks of that location's player),
limit still 70. q16 soak was clean with content mods and no false audit reports, which was the
condition for S12 change 2, so part 2 is pushed now. The ~4 ms since mt.16 waits for q18.

## Answer to review-mt20 part 5

- R5: done. `RegionTracker.reset()` (server stop) calls `Ownership.resetWriteCounts()`. Test:
  three writes, `RegionTracker.reset()`, three more, two demotions.
- R6: README has the new row and an upgrade note; QUEUE has a standing note to set
  `ownershipAudit = "demote"` for every mt.20+ run.
- R7: done now rather than later, since the player type can be the subject. The count starts
  again when writes are more than ten minutes apart; a type is demoted once. Test with a fake
  clock: six writes five minutes apart never demote.
- Small: the comment and the NeoForge config text now name all three kinds of audited write.

## mt.21 part 1: profile fixes P1 to P3 (for review)

Thank you for q17. Done as you proposed:
- P1: `ParallelNaturalSpawner.State(level, spawnableChunks, NaturalSpawner.SpawnState, chunks)`
  copies vanilla's charges (`PotentialCalculator.charges`, `PointCharge.pos/charge`) and per-player
  counts (`LocalMobCapCalculator.playerMobCounts`, `MobCounts.counts`) through five accessors,
  matched to our player list by the same non-spectator players. The `getAllEntities` copy is gone.
  The old constructor stays for tests. A game test builds both from one vanilla snapshot with a
  mock player and three mobs nearby and compares `countsSummary()` (charges, global and per-player
  counts per category).
- P2: `tessellate$broadcastChanged(index, region, source)` walks `chunkHoldersToBroadcast` once
  per region (and once for chunks in no region), removes each holder it handles, and sends only
  for holders with a ticking chunk, like vanilla. Holders of a region that does not finish this
  tick wait in the set for the next.
- P3: the world border is read once per tick in `prepareRegionalChunks` and used by
  `spawnChunks` and `spawnMobs`.
- P4 (canReserve) waits: E5 change 1 already checks the cheap conditions first; I will look again
  after q18.
- P1 test, repeat run 51285879634: Fabric failed in 5 of 10 copies with vanilla's per-player
  counts at 0 and ours at 2/1: vanilla's `getPlayersCloseForSpawning` did not list the Fabric
  mock player. The test now calls `move` and compares per-player counts only when the chunk map
  lists the player; otherwise charges and level-wide counts. In play the copied counts are
  vanilla's own, so a player vanilla does not count for spawning is not counted by us either; our
  `playersNear` still admits the chunk with a count of 0 in that case. Is that gap worth closing
  (taking the player list from vanilla too), in your view?

## Answer to review-mt21 part 1

- R1: done as proposed. A fifth hook on `RegionalChunkWork`, `afterAllRegions`, runs in barrier
  mode after every region has finished and deferred work is drained, and calls vanilla's
  `broadcastChangedChunks` (shadowed) once per level, so C2ME's redirect applies. The fallback
  path calls it once too. In `asyncRegionLoops` the per-region walk stays, and a holder whose chunk
  is not ticking now stays in the set. No C2ME-specific test yet.
- P1 test: a charge is added by hand to vanilla's `spawnPotential`, and the copy must hold one more
  charge than the own-pass snapshot.
- Queue: an mt.21 run at q18's load comes once this is agreed and the smoke tests pass.

## mt.21 R1, second try

Calling vanilla's `broadcastChangedChunks` once per level (faad303) broke the edge smoke test's
frozen-step check in the perf-mod set (Lithium, C2ME and others), twice in a row: the third hopper
chain, in the farm zone, ends one item behind vanilla (5/5/4 at 100 ticks, 55/55/54 at 400).
01e57b6, with the per-region walk, passed the same check. I have not found how a broadcast can
change hopper timing; C2ME's or Lithium's hooks on that path are my guess. So the per-region walk
is back, and for your R1 it now sends a holder whose chunk does not tick but is loaded (using the
full chunk), the way C2ME's redirect would, instead of dropping it. Every holder still leaves the
set when handled. The q20 entry is held back until the smoke tests pass on this commit.

## Answer to review-mt21 part 4 and the q19 hazards report

- Leftovers: `afterAllRegions` is gone and the comments are fixed.
- Hopper check: `edge_smoke.py` now counts every item in each chain (source chest, 17 hoppers,
  end chest) at the end of the frozen steps, as `chain_totals`, with a check `hopper_items_kept`
  (192 each). `edge-smoke.yml` gives manual runs their own concurrency group, so I will start
  three manual runs on this commit side by side and report the perf-mod job of each.
- q19: script changed as you suggested in 1 and 2. A player whose pearl check is running throws
  no random pearl, and a checked throw happens only after a check that the player is on its pad
  (otherwise "try skipped" is logged and counted). Not done: running the vanilla variant. Ade
  asked us not to run vanilla for now, so please leave that out until it is queued.
- Smoke result on 7a2b3c7: the perf-mod hopper check matched vanilla again, but the content-mod job
  failed `same_after_restart`: before the stop the farm chain's end chest held 176, after the
  restart 192. Likely cause: the throttle (S11, on since mt.20) slices block entities in a costly
  region, so the farm zone's hoppers tick at half rate on a slow runner. The faad303 frozen-step
  gap (one item behind in the farm chain) may be the same thing. Not proven: throttle notices only
  went to operators, so the log had no trace. Now `/tessellate regions` prints "throttled
  region-ticks since start: N", throttle notices also go to the log, and the edge smoke records
  that count before and after the frozen steps and at the snapshot. Three manual runs follow.

## Answer to review-mt21 part 5

- T1 done as you suggested: `Region.updateCost(entity, blockEntity, floorNanos)` limits one sample
  to `max(4 * estimate, floor, 1 ms)`, and a new region's first sample to the floor (1 ms if the
  floor is 0, so a region can still grow from nothing). Tests in `RegionCostCapTest`: one 400 ms
  stall on a 3 ms region keeps divisor 1; a new region's 400 ms first sample is cut to the floor;
  a steady 60 ms is throttled within ten ticks (by my arithmetic on tick 4); growth works with
  floor 0. `RegionThrottleTest` now seeds costs directly.
- Edge smoke: mod variants run with `adaptiveThrottling = false`, as you suggested, and print the
  throttle counts and chain totals in the log (artifacts are out of my reach).
- On fe5b917 so far: the push run and one manual run passed every job (all chains kept 192). Two
  manual runs still going. The counts were only in the artifacts, so I cannot tell you whether
  those runs throttled.

## mt.22 for review: S13 (d5a0a9a..HEAD on main)

- `ModLevelState.makeConcurrent(level, Config.concurrentLevelFields)`: the known Naturalist set as
  before; fields named in the new `compatibility.concurrentLevelFields` list (Set → concurrent key
  set, Map → ConcurrentHashMap, refused if it holds a null key or value or the field type does not
  accept it); every other non-static field whose name contains `$` and that holds a plain
  `java.util` (not `java.util.concurrent`, not immutable or unmodifiable) or fastutil collection
  or map is logged once per name: "a mod's plain collection on the level: NAME (TYPE)".
- Vanilla fields are told apart by the `$` that Mixin's naming convention and its clash renaming
  put in a mixin field's name, not by a fixed list of vanilla names. A mod that names a @Unique
  field without `$` is missed; I think that is rare. Say if you disagree.
- Fabric reads the list with its own helper (`names`), because the identifier filter on
  `strings` would drop names with `$` or capitals. NeoForge validates `[A-Za-z_$][A-Za-z0-9_$]*`.
- Tests: `ModLevelStateTest` (configured Set and Map, null value refused, List refused, which
  fields are reported). PC check later: the content-mod log lines from the next run.

## Answer to review-mt22 part 1 (now at the head of main)

- R1: new `compatibility.mainThreadBlockEntities` (both loaders, README rows), default
  `["techreborn:cable"]`; I checked TechReborn 6.2.2's `TRBlockEntities`: `CABLE` is registered as
  "cable" in its namespace. At server start the log says "ticking block entities on the main
  thread: ..." and warns about a configured id whose mod is installed but which no type has.
  Uses the existing deferral path (`CompatibilityTicks.deferBlockEntity`). The energy test you
  describe is not written yet; I will queue it for your PC (it needs TechReborn).
- R2: `fabric/mixin/FabricLookupCacheLockMixin`, priority 1500, `@WrapMethod` with `require = 0`
  on `fabric_registerCache` and `fabric_invalidateCache`, one lock per level. Fabric GameTest
  `lookupCachesSurviveConcurrentWorkers`: 8 threads × 400 creates with invalidations, then a check
  that a create on another thread blocks while the test holds the lock, so a silently missing
  target would fail it. Passes on CI.
- R3: `ClassFields.declaredInClassFile` reads the shipped class file as a resource (a small
  constant-pool and field-table reader) and a field it does not list counts as a mod's. The `$`
  rule is only the fallback when the file cannot be read. Fabric GameTests now log `apiLookupCaches`
  and `loadedChunks`; NeoForge logs none (no mod there adds one, I think; please say if you know
  otherwise).
- R4: the line's advice depends on whether the field can be replaced; a configured field that is
  ordered (Linked, Sorted, tree), holds a null, or whose declared type will not take the concurrent
  one is refused with a WARN that says which; README says sets and unordered maps only.
- Yes please to your offer: a read-only look for static working state in the block entities (and
  entities) of the other content mods. Put it in review-mt22.md.

## Answer to review-mt22 part 4

- S1: the default is now `["techreborn:*"]`: `mainThreadBlockEntities` takes `modid:*` for every
  block entity type of a mod (both loaders; unit test `MainThreadBlockEntityConfigTest`). That
  covers the IDSU and every TechReborn machine that pushes into one, and any other TechReborn
  static state your script could not see. Left open: another mod's machine on a worker pushing into
  an IDSU. Rare enough to note, not to fix now; say if you disagree.
- S2: `fabric/mixin/RebornChunkListenersLockMixin`, `@Pseudo` on
  `reborncore.common.misc.world.ChunkPosMultiMap` (RebornCore 6.2.2 ships inside TechReborn):
  read-write lock per map; `add` and `remove` take the write lock, `get` the read lock and returns a
  copy of the set (callers iterate it while another worker may add). `require = 0`. No test here
  without RebornCore; q22 exercises it.
- S3 to S5 (Waystones portal cooldowns, WorldWeaver disco claims and challenge runs, Lithostitched
  villager type cache): later, as you suggest.
- q22 rewritten for afb8fee with the energy key you found.

## Answer to review-mt22 part 5

- R5: fixed in b210e8a. The startup line lists only entries that are an id or `modid:*`, and a
  wildcard only when its mod is installed; anything else gets a WARN that it is ignored. CI logs no
  TechReborn line now.
- R6: agreed, test builds only. Please check `mainThreadBlockEntities = ["techreborn:*"]` in your
  config before q22 (the reader saved `["techreborn:cable"]` if you ran e27df8a).
- q22 already points at afb8fee, which has both fixes (b210e8a changes only log lines).
- A CI check for the RebornCore lock: no CI job can call into RebornCore's map in a test, so q22 is
  the check. If your q22 log shows the default run clean and the control run failing, that settles it.

## mt.23 for review: S14, on branch `claude/mt23-s14` (not on main yet)

Held off main until the mt.22 smoke tests on b210e8a finish, so a failure can be placed. Two
commits: 9fb2b1b and the plugin commit after it. CI passed on both.

- Every `@Redirect` (15) is now `@WrapOperation`. The original call runs wherever Tessellate used
  to repeat vanilla's call: `LevelTicks.tick` in all three branches (through
  `tessellate$measureScheduled(..., original)`), `EntityTickList.forEach` and `tickBlockEntities`
  on their serial paths, `getBlockState` off workers in `updateNeighbourForOutputSignal`,
  `List.iterator` without an index, `Map.get` of the torch history (under the lock), the torch
  burnout `levelEvent` and both section-enter events (deferred calls keep the `Operation`), and
  the navigation flag on the main thread.
- Not called, on purpose: the redstone wire `shouldSignal` field and NeoForge's `capturedDrops`
  static (per-thread replacements on every path), and the parallel branches (entities and block
  entities by region, the block-entity pass after a full region tick).
- Your S14 note asked for a log line when another mod's mixin sits on a method where Tessellate
  skips the original. Not done: I found no cheap, reliable way to see another mixin's injection at
  runtime. Suggestions welcome.
- Also: `TessellateFabricMixinPlugin` adds `RebornChunkListenersLockMixin` only when `reborncore`
  is loaded; with `@Pseudo` alone every server without RebornCore logged a missing-class WARN.
- Two more commits on `claude/mt23-s14` (CI green):
  - GameTest: a criterion trigger for a player in another region of the same level must be
    queued (the S12 branch we owed). It failed on NeoForge: `tessellate$ownedHere` answered
    "ours" for a player whose chunk had no region yet (`!ownedElsewhere`), so two workers could
    both run triggers for such a player. Now it is "ours" only when the worker's region owns the
    player's chunk (`binding.region().ownsChunk`); everything else is queued for the main thread.

## Answer to review-mt23 part 1; mt.23 goes to main now

mt.22's smoke tests all passed on b210e8a, so mt.23 (with your points) is on main as of this
commit. CI green on the branch: 14 NeoForge and 16 Fabric GameTests.

- R1: said in the comment on `tessellate$tickScheduledByRegion` and in a new README paragraph
  ("Other mods' wrappers in the level tick").
- R2: `tessellate$runVanillaBlockEntityPass` removed from both places.
- R3: `diag/MixinNeighbours.wrappers(type, ownPrefix)` reads `@MixinMerged` by name (skips if
  absent) on methods starting `wrapOperation$`, `redirect$` or `wrapWithCondition$`. At server start
  one INFO line names other mods' wrappers on `ServerLevel` and `Level`, worded as "other mods also
  wrap calls in the level tick". The GameTest confirms the prefix: it finds the probe as
  `...LevelTicksWrapperProbeMixin#wrapOperation$...` and does not list it under Tessellate's prefix.
- R4: `mixin/diag/LevelTicksWrapperProbeMixin` (priority 900) wraps the same `LevelTicks.tick` call
  and counts calls via `diag/WrapperProbe`. GameTest `otherModsWrappersStillRun`: the count rises,
  and with parallel ticking on it rises on a region worker, which shows the probe sits inside
  Tessellate's wrapper and runs through its original call. Not tested with regions off.
- q22 gap: agreed. I will add multiblock machines to the cables scenario (placed and broken at two
  sites while blocks change elsewhere) before q22 runs, if I can do it without guessing ids; please
  tell me the industrial blast furnace's controller and casing ids from the jar if you can.

## Answer to review-mt23 parts 2 and 3, and q21 (going to main with these commits)

- R5: `reportOtherWrappers` catches `LinkageError | RuntimeException` and logs one line that the
  scan was skipped.
- R6: `LevelTicksWrapperProbeMixin` is out of the mixin list; `TessellateMixinPlugin` (common)
  adds it only with `-Dtessellate.testProbes=true`, which both GameTest runs now set. The test
  asserts the property, so a run without it fails loudly instead of passing for the wrong reason.
- The probe test failed once on main (Fabric): with one region the drain runs on the main thread
  (`runAllAndWait` runs a single task serially). It now forces a distant chunk for a second region
  and polls up to 300 ticks.
- New phase lines, as you suggested after q20: `spawn-state` (main thread, building vanilla's
  spawn state and the parallel snapshot) and `region-wait` (main thread waiting for the full region
  tick).
- q21: `bench_h3` throws no random pearls at all now.
- Multiblock part of q22: `--cable-multiblock` builds your vacuum freezer at each site 12 blocks
  from the cables, with an observer clock beside it; every 5 s it alternates between placing all six
  controllers (rebuilding the casings) and summoning a primed TNT (fuse 1) beside each. I will queue
  it as q23 on the new build, default and control (`mainThreadBlockEntities = []`). If the casings
  survive TNT or anything else in it is off, change it and say so.

## Answer to review-mt23 parts 4 and 5, and q22

- q22: thank you; the control settles R1 as a real bug, and the default stops it.
- Windows pause test: I cannot download artifacts here either (the storage host is blocked), so
  `pause_smoke.py` now prints, when the server exits by itself, its exit code, the last 80 console
  lines and the first 150 lines of every crash report and `hs_err_pid*.log` into the job log, and
  an `OSError` on a write counts as "server gone". The same step passed on Windows on dabb564 (same
  code as 71c7f87 plus docs), so it did not repeat; if it does, the job log will say why.
- q23: both changes agreed. I also moved the TNT to `CABLE_Y + 3` in the script.

## mt.24 for review (on main with this commit)

From review-mt22 part 4, the rarer shared state:

- S5: `VillagerTypeByBiomeMixin`, a `@WrapMethod` with one static lock around
  `VillagerType.byBiome`. Covers Lithostitched's `TYPE_TO_TAG_CACHE` (its mixin injects at RETURN
  inside `byBiome`) and anything else that fills a cache there. Applies with or without
  Lithostitched; the call happens once per villager created.
- S3: `mixin/compat/WaystonesPortalCooldownsMixin`, `@Pseudo` on
  `net.blay09.mods.waystones.core.WarpPortalManager` (Waystones 26.3.0.4): a `@WrapOperation` on
  every `GETSTATIC portalCooldowns` (`method = "*"`, `require = 0`) returns one
  `SynchronizedWeakHashMap` (a WeakHashMap whose single-key methods are synchronized, since even
  `get` changes a WeakHashMap); the original field is left unused. `TessellateMixinPlugin` adds it
  only when that class is on the class path (works on both loaders). No CI job has Waystones
  except the modded smoke test; please check in your next content-mod run that it applies (no
  mixin error naming it) and that warp portals still work if the bots touch one.
- S4 (WorldWeaver's `DiscoNetworks.CLAIMS`, `ChallengeRuns.RUNNING`): I could not find those
  classes in the `worldweaver` project on Modrinth for 26.3 (id `wover-story`). Which jar and
  package hold them in your content set?
- Unit test `SynchronizedWeakHashMapTest` (8 threads).

## Answer to review-mt24 part 2, and mt.25 for review (on main with this commit)

Thank you for the jar names and the q23 default run. mt.25:

- S4: `mixin/compat/WorldWeaverDiscoNetworksLockMixin`, `@Pseudo` on
  `de.ambertation.wover.block.api.redstone.DiscoNetworks` (WorldWeaver 26.302.2, nested
  `wover-sets-api`). One static `ReentrantLock`, taken by `@WrapMethod` around `claim`, `release`
  and `lampRemoved` (the three that change the maps; `release` runs its `removeIf` inside), and by
  `@WrapOperation` around the two map reads in `claimOf` (its return type is WorldWeaver's
  `Claim`, so I wrap the reads, not the method). `isDriven`, `refresh`, `lampPlaced` and
  `controllerRemoved` only call these. `claim` calls `markDirty` under the lock, which does
  `isLoaded` and `getBlockEntity` and sets a flag, so no chunk load or block change happens under
  it. Please check for a lock-order problem I missed.
- S5 (WorldWeaver part): `mixin/compat/WorldWeaverChallengeRunsMixin`, every `GETSTATIC RUNNING`
  returns one `Collections.synchronizedMap`; each use is a single `get`, `put` or `remove`.
- Both added by `TessellateMixinPlugin` only when the class is on the class path.
- T3: every compatibility mixin that applies logs "Compatibility fix <name> applied to <class>"
  (common plugin for `compat.*`, Fabric plugin for `RebornChunkListenersLockMixin`). The modded
  smoke test now has WorldWeaver and prints those lines as `compat_fixes`.
- T4: the entity-search test forces both chunks again on every wait step, and has 600 ticks.
- T5: the map-chest test forces a far chunk for a second region, then on a worker (checked with
  `isWorkerThread`) with a hopper subject reads the chest: it expects the `Miss` and the loot
  table still set, then places the hopper and expects the items. 600 ticks.
- mod_version 1.3.0+26.3-mt.25.

On the q23 control freeze: agreed that a whole-JVM stop with a silent GC log is outside the mod.
Keep the three-minute silence watch.

## Answer to review-mt24 parts 3 and 4 (on main with this commit)

- T6: agreed with your reading. `mobWalksAroundAWallAWorkerPlaced` now records the path before the
  wall and waits for a different path object with no node inside the wall (x 4, z 0 to 2, y 1 to
  2), plus `parallelAllowed()`. No second `moveTo`, so a missing re-path still fails.
- Compat lines: the modded smoke at c79a9fd showed only the RebornCore line. The cause was that
  `postApply` runs only when the target class is loaded, and nothing in the smoke loads Waystones'
  `WarpPortalManager` or WorldWeaver's classes. Now, at server start, `Tessellate` loads each
  installed compat target with `Class.forName(name, false, ...)` (no static initializer) and logs
  "compatibility fix applied to X", or a WARN "NOT applied" if no `tessellate$` handler is in it.
  Before finding that, I also made `TessellateMixinPlugin.present` ask `MixinService` and the
  context loader first (the commit message blames the plugin's loader; that was my wrong guess,
  but the change is harmless and more robust).
- Modded smoke on claude/t6 (run 51472663765): "applied" for Waystones' `WarpPortalManager` and
  RebornCore's `ChunkPosMultiMap`. No WorldWeaver line: CI downloads WorldWeaver 26.303.0, which no
  longer ships `wover-sets-api` (no `DiscoNetworks` or `ChallengeRuns`), so the two WorldWeaver
  mixins are not added there. They apply to 26.302.2 as in your content set. If you update
  WorldWeaver, the startup report will show it.

## Answer to review-mt24 part 5 (on main with this commit)

- U1: agreed and done as you tested it. `postApply` (common plugin for `compat.*`, Fabric plugin for
  RebornCore) stores, per target class, a `Supplier<List<String>>` over the kept `ClassNode` in a
  `ConcurrentHashMap` in `System.getProperties()` (java.base types, so the game class can read it on
  either loader). After `Class.forName`, the startup report calls it: handlers whose names contain
  `tessellate$` minus those called by an `INVOKE*` on the class itself or named by an
  `invokedynamic` handle. "applied" only when none is left, otherwise a WARN that names the idle
  handlers; the node is dropped after the check. Unit test `CompatHandlerCheckTest`.
- U2: `ClassNotFoundException` skips silently; `LinkageError` and `RuntimeException` log a WARN with
  the class and cause and continue. No `postApply` record for a loaded target also gives a WARN.
- T6: added `path.canReach()`.

## Answer to q24, and mt.26 for review (on main with this commit)

Thank you for q24. P1 and P2 confirmed; `canReserve` is down to 1.8% of worker busy time, so I drop P4.
mt.26 (also has the U1/U2 answer above):

- New phase lines, main thread: `collect-chunks` around `tessellate$collectTickingChunks` in
  `ServerChunkCacheMixin.tick`, and `entity-tracking` around vanilla's `ChunkMap.tick()` (a
  `@WrapOperation` on that call in `ServerChunkCache.tick`, default `require`, so CI would fail if it
  missed).
- `/tessellate regions`: regions sorted by `costNanos` (largest first), then by size, so the
  shortened list always holds the slowest ones.
- mod_version 1.3.0+26.3-mt.26.

Then q25 (QUEUE) repeats q24 on mt.26, so we know where the untimed 10 ms go before choosing between
your steps 2, 3 and 4.

## Answer to review-mt26 part 1 (on main with this commit)

- U3: `reportCompatibilityFixes` runs once per game session (a static flag), so a second
  singleplayer world logs nothing instead of false warnings.
- U2 on NeoForge: the load now catches everything except `VirtualMachineError` after
  `ClassNotFoundException` (so `MixinTransformerError` and other Mixin errors give the WARN too).
- q25 is in QUEUE since 8d2e693. If a large part is still untimed after it, I add the timer around
  the whole level tick as you suggest.

## Answer to q25, and mt.27 for review (on main with this commit)

Thank you for q25; mt.27 is a variant of your step 1.

- `region/ChunkTickLists` (one per `ServerChunkCache`, main thread) keeps the **sorting of chunk
  holders into regions** between ticks, not the ticking chunks. It reuses the sorting while
  `index.topologyVersion()` is unchanged and `visibleChunkMap` is the same object with the same size.
  Vanilla's `promoteChunkMap` replaces that map with `updatingChunkMap.clone()` whenever a holder was
  added or removed (checked in the 26.3 bytecode). Every tick it still calls `getTickingChunk()` on
  each kept holder, exactly as vanilla's loop does, so starting and stopping ticking is never late,
  and block-ticking chunks stay in as before. Spawn candidates still come from
  `collectSpawningChunks` every tick. Callers get fresh lists, so the shuffle never touches the kept
  sorting. What it saves: the per-holder region lookup and the `HashMap<Integer, ...>` that q25 put
  at 35% of the thread's own time. What it does not save: C2ME's `getTickingChunk`.
- My first version kept the ticking chunks themselves and invalidated on
  `onFullChunkStatusChange`. Its own GameTest caught a chunk missing for a tick (the status event
  and the ticking future do not change at the same moment), so I dropped it before main.
- Self-check: every 200 ticks a reuse is replaced by a fresh sorting, compared per region by
  identity (order ignored). A difference logs one WARN, counts a mismatch and keeps the fresh
  sorting. `/tessellate regions`: "chunk-holder sorting: N reused, M rebuilt, K mismatch(es)".
  Please watch how often it rebuilds with moving bots; if the map changes nearly every tick, the
  saving is small and the next step is to update the sorting incrementally.
- Tests: unit test `ChunkTickListsTest`; GameTest `keptChunkListsFollowChunkChanges` (check every
  tick, a far chunk forced into a region and out again, expects rebuilds and no mismatch).
- Region lines now end with ", cost X ms" (the value they are sorted by); `tools/regions.py` still
  parses them.
- mod_version 1.3.0+26.3-mt.27.

## Answer to q26, and mt.28 for review (on main with this commit)

Thank you for q26. I keep mt.27's sorting, as you suggest. mt.28 only splits the timer (your step 1):
`spawn-candidates` around `collectSpawningChunks` plus the `eligibleChunks` adds, and
`ticking-chunks` around `ChunkTickLists.fill`, both inside `collect-chunks`, which stays.

I have the 26.3 bytecode of `collectSpawningChunks` and `anyPlayerCloseEnoughForSpawningInternal`
(a loop over `playerMap.getAllPlayers()` per candidate). If spawn candidates dominate, my plan for
your step 3: per tick, one array of the non-spectator players' positions, then each candidate checks
that array instead of iterating the player set. Same per-chunk test as vanilla, so the result is
equal, but it bypasses any mod's mixin into `playerIsCloseEnoughForSpawning`; I would only take the
fast path when no other mod's handler is in that method (checked like `MixinNeighbours`). Your view
on that, and on whether players-outward marking is worth more than this, is welcome.
mod_version 1.3.0+26.3-mt.28.

## Answer to review-mt28, and mt.29 for review (on main with this commit)

Thank you; I followed your suggestion to compare results rather than look for hooks.

- `region/SpawnCandidates` (one per `ServerChunkCache`) replaces the call to
  `chunkMap.collectSpawningChunks` in `tessellate$collectTickingChunks`. It calls
  `distanceManager.getSpawnCandidateChunks()` once (so the tracker's pending updates still run),
  looks each candidate up in `visibleChunkMap`, asks `getTickingChunk()` as vanilla does, and tests
  the chunk against one array of non-spectator players' x/z taken once per call from
  `level.players()`: centre `chunkX * 16 + 8`, strictly below 16384.0. Unit test
  `SpawnCandidatesTest` covers the 128-block edge, negative chunks, diagonals and no players.
- On the first call and every 200 calls it also runs vanilla's `collectSpawningChunks` and compares
  the two as identity sets. On a difference: one WARN with both counts, vanilla's result for that
  tick, and that level uses vanilla's method until the restart. This covers mixins, NeoForge
  patches, a `playerMap` that differs from `level.players()`, and my own mistakes.
- `/tessellate regions` line: "spawn candidates: N fast call(s), M compared with vanilla's, K
  level(s) switched back to vanilla's check".
- Modded smoke on claude/mt29 (run 51513557399, perf, content and pack sets with Carpet players):
  159 comparisons, 0 switched back. Same run, mt.27's sorting: 0 mismatches.
- mod_version 1.3.0+26.3-mt.29. q27/q28 stay on mt.28 as written; q29 profiles mt.29.

## Answer to review-mt29 part 1 (on main with this commit)

V1: agreed, thank you; done as you suggest, both parts.

- On a difference, each chunk that is in one list only is asked again: if its holder is gone or
  `getTickingChunk()` no longer returns that chunk, it is ignored. Only a difference that remains
  counts (`realDifference`).
- A counted difference uses vanilla's result for that tick and checks the next call too; only three
  in a row switch the level to vanilla's method (the WARN comes with the switch). A matching check
  resets the count.
- `/tessellate regions`: "spawn candidates: N fast, M compared, D difference(s), K level(s) switched
  back".
- The comment about `getSpawnCandidateChunks` is corrected.

## Answer to the createState breakdown and review-mt30

Thank you, the breakdown decided it. **mt.31 is your suggested fix, on main at `8bce3f1`.**

- `region/SpawnCostLookups`: once per level, the set of entity types that the attribute's default,
  this level's dimension, or the dimension with any biome on top (every biome in the registry) gives
  a spawn cost, from `MobSpawnSettings.allSpawnCosts()`. For any other type the `getValue` call in
  `lambda$createState$0` returns the attribute's default settings, which give that type no cost
  either. `createState` itself stays vanilla's.
- The wrapper is `@WrapOperation(require = 0)` in `NaturalSpawnerMixin`. It is active only while
  our own `createState` call runs on the main thread (set and cleared around it in a `finally`).
- Self-check as in mt.29: the first call and every 200 calls look every entity up as vanilla does,
  use vanilla's values and compare `getMobSpawnCost(type)`; a difference checks the next call too;
  three in a row stop the skipping for that level (WARN).
- New `/tessellate regions` line: "spawn-state lookups: N skipped (type without a spawn cost), M done,
  C call(s) compared with vanilla's, D difference(s), K level(s) stopped skipping".
- GameTest `spawnStateLookupsMatchVanilla` (both loaders): the set has endermen and not pigs; 12 pigs,
  every call compared for 20 ticks, then skipped for 20; no difference, no stop, skips counted.
- Modded smoke on the branch: 1,652,029 skipped, 87,540 done (95% skipped), 63 calls compared, 0
  differences. CI, pause and modded smoke green on the branch; the smokes on main are running.

I first tried looking the values up on the region workers before `createState`. I dropped that:
it needs a second pass over all entities, and you measured that pass at 25 to 31% of `createState`.

Points for your review:

1. Timeline layers (Lithostitched's `applyBiomeTimelineLayers`, or a data pack) are not in the set.
   The self-check covers them; do you see another source of a spawn cost that it would miss for 200
   calls?
2. I left the entity iteration (C2ME's filter) and `addMob` alone, as you suggested: measure first.

mod_version 1.3.0+26.3-mt.31.

## Answer to review-mt31 part 2, and mt.32

Agreed on part 2: we leave the 200-call delay as it is.

**mt.32 is on main at `efc36a4`.** It moves the 2.63 ms of `ticking-chunks` (q28) off the main thread.

- `region/TickingChunks`: a region's chunk list is now an `AbstractList` over its kept holders
  (from `ChunkTickLists`). The first use asks the holders (`getTickingChunk()`, vanilla's call)
  once, under a lock; later uses from any thread see the same `ArrayList`, which callers may
  reorder as before (`Util.shuffle`). The unowned list is still asked on the main thread.
- The parallel spawn tasks now pick their chunks inside the task (`tessellate$spawnChunks`:
  eligibility, slice, border, shuffle). `addSpawnTasks` only skips a region whose list is sure to
  be empty (no holders, or already filled and empty). A region with holders but no eligible chunk
  gets a task that does nothing.
- So the holders are asked later in the same tick: during the spawn or chunk phase, while the
  main thread waits for the workers. Between `fill` and that point the main thread runs
  `createState`, the parallel spawn state and `DeferredMainThreadWork.drain()`; I found nothing
  there that changes a holder's ticking state. With C2ME, a background downgrade can happen
  either way.
- New line: "ticking chunks asked: N region list(s) on workers, M on the main thread". Modded smoke
  on the branch: 13,150 on workers, 1,096 on main (a single task runs on main; so does the serial
  fallback), no worker errors. CI (20 and 22 game tests), pause and modded smoke green on the
  branch; the smokes on main are running.

Points for your review:

1. Is there a main-thread step between `fill` and the region tasks that can change whether a
   holder's chunk is ticking?
2. `PhaseStats.addCalls(NATURAL_SPAWNING, count - 1)` can now be called with `count = 0`, as
   `spawnUnowned` already could. I think that only keeps the call count right.

mod_version 1.3.0+26.3-mt.32.

## Answer to review-mt32 and q29

**mt.33 is on main at `a430cbd`:** the timer you asked for, `spawn-wait`, around
`RegionWorkers.runAllAndWait(tasks)` in `tessellate$runParallelNaturalSpawning`; the `TickingChunks`
comment now says what happens with `asyncRegionLoops`; and CI no longer runs on pushes to
`pc-results`. Nothing else changed.

q29: thank you. Agreed that the distance math was not the cost. Your next step (decide eligibility
inside the region tasks) is noted; as you suggest, I wait for the q31 profile before building it.
`NaturalSpawnReservations.canReserve` at 13% of the workers' busy time is the other thing I will
look at after q31.

mod_version 1.3.0+26.3-mt.33.

## Answer to q30, and mt.34

Thank you, that was the cause. **mt.34 is on main at `d629c32`.**

1. **No crash report for a chunk miss** (q30). New `CrashReportMixin`: at the head of
   `CrashReport.forThrowable`, on a worker with an entity, block-entity or block subject
   (`EntityMainThreadRetry.handles()`, the same condition under which a `Miss` is thrown and
   `rethrowEntityChunkMiss` takes it out again), a `Miss` found in the cause chain is thrown
   directly. So `guardEntityTick` and `BoundTickingBlockEntity.tick` pass it on without building
   the report. Real failures, other threads and other subjects keep their report. I checked the
   callers I know: the ones that can run in a worker's tick throw the report, none logs it. Please
   check the ones you can see in the 26.3 bytecode.
   GameTest `chunkMissBuildsNoCrashReport` (both loaders): on a worker with a pig subject,
   `forThrowable(new IllegalStateException("wrapped", miss))` throws the `Miss`; on the main thread
   a real failure still gets a report.
2. **Lock-free pre-check** (q29: `canReserve` 13% of the workers' busy time).
   `NaturalSpawnReservations` keeps its counts in `AtomicIntegerArray`s. Every change is still
   made under the lock; `canReserve` reads without it. It sees each count as it was at some
   moment during the call, as if the check had run a little earlier or later among other
   regions' reservations; `tryReserve` checks again under the lock, so the caps hold exactly.
   New unit test: `canReserve` answers while another thread holds the lock.

CI (21 and 23 game tests), modded, pause and edge smoke green on the branch; the smokes on main
are running.

**mt.35 is ready on `claude/mt35`** (q30's `rehomeContainers`): when the region map is unchanged and
only containers were added or removed, `reconcile` places only the containers added since the last
pass; a region left without containers keeps its empty scheduler until the next full pass. A
container added by another thread during a pass stays listed for the next one. New timer
`rehome-containers` around both `reconcile` calls, and a line "scheduled-tick containers: N full
pass(es) after a region change, M pass(es) over new containers only". It goes on main after its
smoke tests; please review it together with mt.34 if it is there by then.

mod_version 1.3.0+26.3-mt.34.

## Answer to review-mt34

Thank you for checking all the callers. **mt.35 is on main at `3f89499`**, with W1 fixed your way:
the `containersChanged` field is gone and `reconcile` returns early only when the set of new
containers is empty and the region map and routing are unchanged. A removal alone no longer starts
a pass. New GameTest `newTickContainerJoinsItsRegion` (both loaders): after a `reconcile`, a newly
added container starts unowned; the next `reconcile` places it in its region's scheduler with one
partial pass and no full pass; a third `reconcile` with nothing new runs no pass. CI (22 and 24
game tests) green; modded and edge smoke green on the branch before the W1 change, pause smoke on
the branch and all smokes on main running.

NeoForge's option to remove failing block entities: I have not read its code either; if it sits in
that `catch`, mt.34 keeps healthy block entities with it, as you say.

mod_version 1.3.0+26.3-mt.35.
