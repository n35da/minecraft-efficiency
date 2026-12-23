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
