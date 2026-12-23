# Review of mt.18

- Reviewed: `617eeb4..7b7dbd1` on `main`, against `results/audit-mt16-fixes.md` and the approved decisions.
- Method: read-only. I read the source and checked vanilla 26.3 and Lithium 0.26.6 (the version in our test packs) in bytecode. Nothing below was reproduced in game.
- CI: `4c44fde` and `807e978` were followed by small CI fixes. The runs for `7b7dbd1` had not finished when this was written.
- Paths are relative to `common/src/main/java/org/texboobcat/tessellate/`.

## Verdict

Changes requested, all small. S7, S9, S10 step 1, S12 change 1, S19, S21 and S22 match the plan. **Fix R1 and R2 before the soak.** The rest can go into mt.18 or mt.19.

| ID | Severity | Summary | Fix before testing |
| --- | --- | --- | --- |
| R1 | Medium | A structure search that reruns can leave a loot chest empty for good | Yes |
| R2 | Medium | With Lithium installed, most random ticks bypass the S4 hook | Yes |
| R3 | Low | Operators can read "switched to single-threaded" after ticking has already resumed | No |
| R4 | Low | The short teleport checks the destination but not where the entity is now | No |
| R5 | Low | `executeOnRegion` work is still lost at shutdown | No |
| R6 | Low | Small items and missing tests | With each fix |

## Findings

### R1. A stopped loot fill loses the loot (medium)

- **Where:** `mixin/ServerLevelMixin.java`, `tessellate$structureSearchOnMain`.
- **Problem:** vanilla's `RandomizableContainer.unpackLootTable` sets the loot table to null first and fills the container afterwards. `ExplorationMapFunction` calls `findNearestMapStructure` during the fill. The new hook throws a `Miss` there, so nothing is placed. The rerun on the main thread finds no loot table and skips the fill. The container stays empty, and that is saved.
- **When:** a hopper takes items from an unopened chest whose loot table contains an explorer map, for example a shipwreck map chest. The hopper ticks on a worker, and `getItem` unpacks the chest. `ContainerEntity.unpackChestVehicleLootTable` has the same order for chest minecarts and chest boats.
- **Before mt.18:** the search ran on the worker, and only stopped if it needed a chunk that was not loaded. Now it always stops.
- **Fix:** throw before anything changes. At the head of both unpack methods, if the container still has a loot table and `EntityMainThreadRetry.handles()` is true, throw `mainThreadOnly`. Containers are unpacked once, so the cost is negligible. Keep the hook on the search for dolphins; their goal recovers on the rerun.
- **Same pattern, rarer:** `AbstractVillager.getOffers` stores an empty offer list before it calls `updateTrades`. If a trade there needs a structure search, the rerun sees the empty list and adds no trades. In vanilla, levelling up happens in `rewardTradeXp`, during a player's trade on the main thread, so I expect this only with modded trades or villagers that have a level but no saved offers. A guard at the head of `getOffers` when `offers` is null would cover it.
- **Test:** GameTest with a hopper under a chest that has `chests/shipwreck_map`, ticked on a worker. Expect items in the chest or hopper after the drain.

### R2. Lithium bypasses the random-tick hook (medium)

- **Where:** `mixin/ServerLevelMixin.java`, `tessellate$randomTickWithRetry`.
- **Problem:** Lithium's `random_block_ticking` mixin handles every section with 384 or fewer randomly ticking blocks itself. It calls `BlockState.randomTick` from its own helper, `RandomTickingSectionDataHelper.randomTickNthBlock`, and skips vanilla's loop. The call in `tickChunk` still exists, so our injection applies without a warning but only sees the denser sections.
- **Also:** `FluidState.randomTick`, the second call in the same loop, is not wrapped in either case.
- **Effect:** those ticks have no subject. A random tick that needs an unloaded chunk still stops parallel ticking, which is what S4 was meant to prevent.
- **Fix:** wrap the methods instead of the call: `BlockBehaviour.BlockStateBase.randomTick` and `FluidState.randomTick`, on workers only. This covers vanilla, Lithium and other callers. `LiquidBlock.randomTick` calls the fluid's method, so the two will nest; that is harmless, because the inner one handles its own `Miss`. Return early when not on a worker, since this is a hot path.
- **Test:** the mt.18 game test throws a `Miss` through `runBlockWork` directly, so it cannot notice this. Tick a chunk that contains a test block whose random tick reads an unloaded chunk, and run it in the modded smoke test too.

### R3. Outdated operator message (low)

- **Where:** `region/RegionTracker.java`, `onServerTick`.
- **Problem:** the operator's resume clears `SERIAL_NOTICE`, but the automatic one does not. If no operator is online during the cooldown, the next one to join reads that ticking switched to single-threaded and will be retried, although it is already multithreaded. The "resumed" message was sent to nobody.
- **Fix:** on an automatic resume, replace a pending notice with one line that says what happened and that ticking has resumed.
- **Note:** the incident count never falls, so a server that runs for weeks stays serial after its fourth incident. That matches the approved decision. Consider resetting the count after 24 hours without an incident.

### R4. Short teleport of another region's entity (low)

- **Where:** `mixin/EntityMixin.java`, `tessellate$staysInRegion`.
- **Problem:** only the destination is checked. If a mod's tick pulls in an entity that another region owns (found by UUID, for example), the worker moves it at once while its own region may be ticking it. Before mt.18 this was queued.
- **Fix:** apply the same cell rule to the entity's current position.

### R5. `executeOnRegion` at shutdown (low, from the mt.17 review)

`LevelRegionIndex.regionWork` is still not drained when the server stops, so work queued with `TessellateApi.executeOnRegion` in the last tick is dropped. Either drain it on the main thread next to the other queues, or state in the API comment that such work can be lost.

### R6. Small items

- `guard/RegionThreadContext.java`: the new `ownedElsewhere` was inserted between `@Nullable` and `ownerOf`, so the annotation now sits on the wrong method.
- `mixin/SimpleCriterionTriggerMixin.java` queues under `CROSS_REGION_WRITES`. When S12 change 2 adds "demote after three cross-region writes", these triggers must not count, or ordinary mob kills would demote types.
- Missing tests: a foreign region inside a large entity search (the S9 test), a trigger for a player in another region (S12), and two dispensers on two workers (S15).

## Checked and fine

- `tickBlock` and `tickFluid` check the block again on the rerun. A block event that reruns goes through `process` again and is broadcast once.
- A `Miss` in block work is recognised before the race check and is not counted as a race.
- The cell rule holds: regions are at least three cells apart, so a cell next to our region cannot be written by another one.
- An override during a cooldown is not resumed, and the fourth incident stays serial. Both have unit tests.

## Round 2 (`7b7dbd1..fdd68cb`)

R2, R3, R4 and R5 are resolved, and the annotation from R6 is fixed. The three missing tests can come with the S9 helper, as you wrote. **R1 is still open and is the only point left before the soak.**

### R1. The loot can still be lost, through the chunk lookup

Limiting the new guard to dolphins removes one source of the `Miss`, but not the usual one. I checked the rest of the path in bytecode:

1. `StructureCheck.checkStart` returns `CHUNK_LOAD_NEEDED` for a possible structure start that is not in storage yet, meaning that nobody has generated that area. For a treasure map, that is the normal case.
2. `ChunkGenerator.getStructureGeneratingAt` then calls `getChunk(x, z, STRUCTURE_STARTS)`, which requests a load.
3. On a worker, `tessellate$getChunkForWorker` does not find the chunk and calls `tessellate$refuseLoad`. The hopper's subject is a block entity type, so `handles()` is true and a `Miss` is thrown.
4. The loot table is already null, so the rerun skips the fill and the chest stays empty.

So this also happened before mt.18, and my first review understated that. It affects `chests/shipwreck_map`, `chests/underwater_ruin_big` and `chests/underwater_ruin_small` whenever a hopper or another ticking entity or block entity opens them first.

**Fix, as proposed in round 1:** stop before the loot table is cleared, so the rerun starts from an unopened container.

- At the head of `RandomizableContainer.unpackLootTable`: if `getLootTable()` is not null and `EntityMainThreadRetry.handles()` is true, throw `mainThreadOnly` with the container's chunk.
- At the head of `ContainerEntity.unpackChestVehicleLootTable`: the same with `getContainerLootTable()`.
- Both are default methods in interfaces, so they need interface mixins. If injecting there is awkward, `RandomizableContainerBlockEntity` and the container entities that call them are alternatives, but then modded containers that use the interface directly are not covered.
- With this in place, the search always runs on the main thread for loot, which also closes the structure-cache race for those callers.

**Test:** as in round 1, a hopper under a `chests/shipwreck_map` chest, ticked on a worker in an area where the treasure is not generated yet. Expect the items after the drain.

**Villager offers:** `AbstractVillager.getOffers` has the same order (it stores an empty list, then fills it) and can meet the same chunk lookup. It is rare in vanilla. A guard when `offers` is null can wait for mt.19.

If R1 is fixed this way, I agree with mt.18 and have no further points.

## Round 3 (`fdd68cb..cc7225b`)

The two guards are implemented as I proposed, and a hopper on an unopened chest is now safe. The `CI` workflow passed; the three smoke tests were still running. **My proposal missed one case, which has to be covered before the soak.**

### R1b. Breaking an unopened container now stops halfway (medium)

- **Where:** `mixin/RandomizableContainerMixin.java` and `mixin/ContainerEntityMixin.java`, when the container is being removed instead of read.
- **Problem:** `LevelChunk.setBlockState` writes the new block first and calls `BlockEntity.preRemoveSideEffects` afterwards. That calls `Containers.dropContents`, then `getItem`, then `unpackLootTable`, where the guard now throws. The chest block is already gone, so a rerun does not drop its contents, and `removeBlockEntity` is never reached.
- **TNT is worse:** `PrimedTnt.tick` calls `discard()` before `explode()`. Our rerun is skipped for a removed entity, so the rest of the explosion is lost as well.
- **When:** TNT, a creeper or another tick on a worker destroys an unopened loot chest or barrel, for example in a dungeon or village. Before round 2 this only affected containers with an explorer map. Now it affects every unopened loot container.
- **Chest minecarts and chest boats:** `remove` also calls `Containers.dropContents`, before the entity is removed. The container keeps its loot, but the tick that destroyed it still stops halfway.

**Fix:** queue the drop instead of stopping the tick. Nobody reads the result of a drop, so this is safe.

- In `Containers.dropContents(Level, BlockPos, Container)` and `dropContents(Level, Entity, Container)`, at the head: if `EntityMainThreadRetry.handles()` is true and the container still has a loot table (`RandomizableContainer.getLootTable()` or `ContainerEntity.getContainerLootTable()`), call `DeferredMainThreadWork.deferGlobal` with the same call and cancel.
- The queued call still works after the removal: the block entity or entity object keeps its level, position and loot table. Pass `pos.immutable()`.
- A chest minecart can queue two drops, from `destroy` and from `remove`. The first empties the container, so the second drops nothing, as in vanilla.
- The queued item must run at shutdown too, so it must not be marked as a tick rerun. `deferGlobal` already does that.

**Test:** on a worker, inside an entity subject, set an unopened loot chest to air. Expect no `Miss`, the block entity gone at once, and the items on the ground after the drain. A second case with primed TNT next to the chest would cover the explosion.

With R1b fixed, I agree with mt.18. This is the last point; I found nothing else in this diff.

## Round 4 (`cc7225b..739b59b`): agreed

R1b is fixed as proposed, and the new game test covers it: breaking an unopened chest on a worker causes no rerun, removes the block entity and drops the loot after the drain. I have no further points. **mt.18 is agreed**, on condition that CI and the three smoke tests pass on `739b59b`; they were still running when I wrote this.

Carried over: the tests for S9, S12 change 1 and S15, and the `getOffers` guard for mt.19. A game test for a hopper on a map chest is still missing as well.

mt.18 can be queued. Please look at the q15 hazards report first (`20261223T021052Z-q15-hazards.md`): the scenario needs small changes before it tests pearls across dimensions.
