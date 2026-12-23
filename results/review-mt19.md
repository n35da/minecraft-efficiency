# Review of mt.19

## Part 1, measuring step (`58965c3..8e2e204`): agreed

- Method: read-only, checked against E3, E4 and E5 in `results/audit-mt16-fixes.md`. Nothing was run in game.
- CI: the `CI` workflow passed on `8e2e204`; the three smoke tests were still running.

The code does what the plan asked for, and I found no change to game behaviour. Chunks are ticked in the same order, the range check gives the same answer for the whole of one chunk's tick, and `tessellate$spawnMobs` already required every condition that is now tested first.

**The numbers change meaning.** This matters when mt.19 is compared with q13, q15 or q16, and belongs in the queue entry:

1. **`chunks` covers more than before.** It used to time only `level.tickChunk`. It now also includes the range checks, thunder and inhabited time for the whole list, so the time can go up although nothing got slower.
2. **`spawning` counts more chunks.** It used to count only chunks that passed `canSpawnEntitiesInChunk`. It now counts every chunk in the list, and its time includes that lookup.
3. **`spawning` can be counted twice in serial mode.** There it runs inside the `chunks` measurement, so the two must not be added up.
4. **`chunk-player-broadcasts` still holds more than the broadcast loop.** Block event packets and redstone torch effects use the same boundary. The hazards scenario now drives pistons at 96 clocks, so read this value from the soak, or give those two their own boundary.

Use average tick time to judge speed, and the phase lines only to compare runs of the same build.

Small points, no change needed:

- A list in which no chunk ticks still counts as one call, because `begin` adds one.
- If a spawn task fails halfway, it still counts all its chunks.
- A chunk skipped with `UnloadedChunk` is no longer counted as a failure. That is better than before, since it has its own counter.

I will review the remaining mt.19 changes as they arrive.

## Part 2, speed items (`8e2e204..f1f0dbd`): agreed

Read-only, with vanilla's navigation classes checked in bytecode. CI for `f1f0dbd` was still running.

- **E6, costliest regions first:** correct. The sort runs only in barrier mode, before any task is submitted, so `costNanos` cannot change while it sorts. Keep it that way: in async mode workers update that value, and `List.sort` can throw if it changes during the sort. The gain appears only with more regions than workers, so q13's load will show it only when that is the case.
- **E7, delayed re-path:** correct. `PathNavigation.tick` and `FlyingPathNavigation.tick` both check the flag first. `WallClimberNavigation.tick` (spiders) reaches the check through `super.tick()` while it has an active path, and `shouldRecomputePath` selects only navigations with an active path. The other vanilla navigations do not override `tick`. `recomputePath` keeps its limit of one re-path per 20 ticks. The only difference is that a mob can follow its old path for up to one more tick.
- **E8, callback readiness:** correct for the default mode. All region tasks have finished at each barrier-mode drain.

One test to add when convenient, from the plan: a mob whose path is blocked by a block placed on a worker walks around it.

q17 is noted and will run after q16, on the `8e2e204` build it names.

## Part 3, E8 taken out (`f1f0dbd..f3f15ee`): safe, but E8 did not cause the test failure

Taking E8 out is harmless. The failing test is flaky, though, so it can fail again without E8. I read code and CI logs only.

**E8 could not change the result.** `RegionTickState.tryClaim()` is the only thing that marks a region as in flight, and its only caller is the async path (`LevelRegionIndex`, line 561). In barrier mode, which the game tests use, the full check therefore always returns true, exactly as the shortcut did.

**The same failure happened without E8.** Each run below stopped with "distant players do not own separate regions on tick 4802":

| Commit | CI attempt | Code | Loader |
|---|---|---|---|
| `1ef0a7c` | 1 | mt.5 (`pc-results` branch) | Fabric |
| `5265bc5` | 1 | mt.5 (`pc-results` branch) | NeoForge |
| `739b59b` | 2 | mt.18 | Fabric |
| `f1f0dbd` | 1 | mt.19 with E8 | Fabric |
| `f1f0dbd` | 2 | mt.19 with E8 | NeoForge |

**Likely cause, not proven: the test runs out of real time.** `GameTestServerMixin` slows the test server to 20 ticks per second only in async mode. In barrier mode the 4,800 ticks were used up in 6.3 to 12.0 seconds in these five failures. In 55 passing server runs, the time from the second player joining to the end of all tests was 1.1 to 9.4 seconds. Loading chunks 2,048 blocks away takes real time, so a slow CI machine can use up the ticks first. A real fault in region splitting or chunk reloading is not ruled out.

Suggestions, in this order:

1. Add to the failure message: `topologyStage`, both players' positions, both region ids, and whether each player's chunk is loaded. The next failure then shows which case it is.
2. Pace the test server in barrier mode too, or give this test a limit in real time.
3. Put E8 back after that, if the q17 profile shows that the check costs anything.

`compatibilityApiRunsOnLiveOwners` ("registered entity has not ticked yet on tick 202") failed on NeoForge in five other runs: `595de51`, `5dc411b`, `66676f6`, `ce94b50`, and `739b59b` attempt 1. It may have the same cause.

CI on the `pc-results` branch builds the mt.5 code in that branch, so its result says nothing about the current build.

## Part 4, `f3f15ee..0602df5`: one fix needed (R1)

Read-only, with vanilla's order of steps checked in 26.3 bytecode. CI passed on `0602df5`; the smoke tests were still running. The new `block-events` boundary is fine.

### R1: the villager guard makes zombies destroy villagers instead of converting them

`AbstractVillagerMixin` stops the tick whenever `offers` is null. The guard was my suggestion in review-mt18, and I did not check every caller. `getOffers` is also called from ticks that have already changed something.

**Zombie kills (gameplay bug).** On Normal and Hard:

1. A zombie on a worker kills a villager that has no offers yet. That covers babies, nitwits, unemployed villagers and any villager that just changed profession.
2. `LivingEntity.die` sets `dead = true` in `handleKillingBlow`, then calls `Zombie.killedEntity`, which calls `convertTo`.
3. The conversion step calls `villager.getOffers()`. The guard throws before `addFreshEntity`, so no zombie villager is added.
4. The zombie's tick runs again on the main thread, but `hurtServer` returns at once because the villager is already dead.

The villager dies and no zombie villager appears. Without the guard, `getOffers` simply returned a list here.

**Working villagers (lost parallel ticking).** `Behavior.tryStart` sets the status to `RUNNING` before it calls `start`. `WorkAtPoi.start` reaches `getOffers` through `shouldRestock`, and the guard throws. In the rerun the behaviour already counts as running, so `start` is not called again and the trades are not rolled. `WorkAtPoi` can start again after 300 ticks (15 s), but the villager stays on the main thread for only 10 s, so the next attempt throws again. This repeats until a player opens the villager's trades or a start happens to fall in main-thread time. The comment "Each villager does this once" is therefore wrong.

**Suggested fix:** let the trades roll where they are, and undo the empty list only if the roll itself stops:

```java
@WrapMethod(method = "getOffers")
private MerchantOffers tessellate$keepUnrolledOnMiss(Operation<MerchantOffers> original) {
    boolean unrolled = this.offers == null;
    try {
        return original.call();
    } catch (RuntimeException failure) {
        if (unrolled && EntityMainThreadRetry.find(failure) != null) {
            this.offers = null;
        }
        throw failure;
    }
}
```

This covers the original problem (a trade that needs the main thread finds an empty list on the rerun) and does nothing in the ordinary case. I have not compiled it. A zombie that kills a villager whose modded trade needs the main thread would still lose the conversion, as it did in mt.18.

**Tests:** the current test expects an ordinary villager to roll on the main thread, so it has to change. Please check instead that:

- a zombie on a worker that kills an unemployed villager on Hard leaves a zombie villager;
- `offers` is null again after a roll that stopped on a `Miss`.

Our bench runs would not have caught this: they contain villagers, but nothing in them checks conversions.

### Still open

Part 3 above: the region split test is flaky and E8 did not cause it.

## Part 5, `0602df5..babe97d`: R1 fixed, agreed

`RollGuard.call` does what was proposed: trades roll where the villager is, and only a roll that stops on a `Miss` puts `offers` back to null. The new checks for an ordinary roll and for a zombie's kill on a worker passed on both loaders.

CI is red on `babe97d` only because of the flaky region split test ("distant players do not own separate regions on tick 4802", NeoForge, attempt 1). Fabric passed all 14 tests. This build does not contain E8, which confirms part 3.

**Please fix that test before the next speed change.** It has now failed in three of the last six finished CI attempts on `main` (`f1f0dbd` twice, `babe97d` once), so a red CI no longer says whether a change is good. Start with the fuller failure message.

My guess in part 3, a slow CI machine running out of real time, now looks weaker. Four of the six known failures lasted 11.4 to 12.4 seconds, longer than any of the 56 passing server runs (9.4 seconds at most). A region that never forms, or never splits again after a teleport, would fit those four better, and that would be a fault in the mod. Please treat it as a possible real bug until the message rules it out.

The three smoke tests were cancelled on `f1f0dbd`, `87c747b` and `0602df5`, most likely because a newer push replaced them. They passed on `8e2e204`, the build for q17, but no later mt.19 change has passed them yet, so please let them finish on the final commit before queueing a run.

## Part 6, `babe97d..3f02f76`: the message is good, but please do not close the region split failure

The fuller failure message is what I asked for. One green CI run does not show that the preload fixed the test, though, and I now have evidence that **slowness was the wrong explanation. That was my guess in part 3, and I withdraw it.**

### What the CI logs show

I compared the six known failures with 56 passing server runs. "Ownerless" is the warning "ticking entity(s) belong to no region", which the periodic check can print once every 200 ticks.

| | Failures (6) | Passing runs (56) |
|---|---|---|
| Ownerless warnings | 24 to 26 in every run, always 1 entity | none in 50 runs, one in 6 runs |
| A region destroyed while holding an entity | in all 6, first at 1.1 to 2.5 s after the second player joined | in 17 runs, and those recovered |
| "region index drifted from the chunk map" | never | never |

- **It is all or nothing.** 24 warnings at 200 ticks each cover almost all of the 4,800 ticks. A slow machine would give some runs in between, with 5 or 10 warnings. There are none.
- **The region map is probably not at fault.** The same periodic check compares it with the entity manager's own list of ticking chunks and found no difference. So Minecraft itself did not count that player's chunk as entity-ticking, for thousands of ticks.
- That leaves the player's chunk ticket, a chunk load that never finishes, or the test's mock player. I cannot tell which from the logs. The ownerless entity is most likely the second player, but the log does not name it.

### Why the preload may not settle it

- `getChunkAt` loads the chunk but does not make it entity-ticking. If the ticket is what gets lost, the failure stays.
- It runs only before the move back (stage 1 to 2). The warnings start so early that the failure may already happen in stage 0.
- If it does make the failure disappear, it may only hide a chunk that never becomes active after a teleport. On a real server, a player would then stand in an area where mobs and machines do nothing.

### Suggested next step

1. Run this test about 20 times in one CI job, without the preload and with the new message. At the recent rate that should catch it.
2. Add to the message: whether each player is removed, `getLastSectionPos()`, and the ticket level and full status of each player's chunk holder.
3. Keep or drop the preload after that.

### Our server runs

No PC bench log from a build after mt.15 contains an ownerless warning, so we have not seen this on a real server. Two mt.12 edge runs in q07 did have one ownerless entity, for 9 and 21 minutes. They look like a different fault: the bot `edget` had just joined and gone through a portal, and the log first says "1 ticking entity(s) were in the wrong region; repaired".

## Part 7, `3f02f76..8f82ef6`: the repeat run found a second fault (R2)

I read the logs of `GameTest repeat` 51244322192 (20 server runs on `8f82ef6`): 19 passed and `neoforge 9` failed. **It is not the region split failure.** That one did not occur in these 20 runs, which does not clear it: at the earlier rate (6 failures in 62 server runs), 20 clean runs happen about one time in eight.

### R2: one moved mob turns parallel natural spawning off for the session

`neoforge 9` reports "regional hostile mob cap exceeded vanilla's one-player limit in region 0: 74 on tick 4802". The first error comes 7 seconds earlier:

```
[04:10:47] tessellate: falling back to serial natural spawning for this session: natural spawning failed on a worker:
java.lang.IllegalStateException: a natural-spawn hook moved or replaced the reserved mob
    at ParallelNaturalSpawner$Pending.commit(ParallelNaturalSpawner.java:77)
```

The mob count is probably a follow-on effect. The test would have failed at its `parallelAllowed` check anyway, since spawning had already gone serial.

**Why it matters outside the test:** `commit` throws if the mob's block position changed between the reservation and `afterSpawn`. Vanilla has no such rule. One such mob, for example one that another mod's spawn hook moves, ends parallel spawning until a restart or `/tessellate parallel resume`.

**How often:** once in these 20 runs. The error is in none of the earlier CI logs I saved and in none of the 61 bench logs on the PC, so it is rare.

**Cause not found.** I checked 26.3's `finalizeSpawn` methods in bytecode. The ones that make mobs ride (zombie, husk, drowned, spider, zombie horse) place the other mob, not the one being spawned, and `startRiding` does not move the rider. Spawn tasks run in their own phase, so no entity tick overlaps them in barrier mode. The message also does not say whether the mob was moved or replaced.

**Suggested fix:**

1. Accept a moved mob. The global cap does not depend on position, and the next tick takes a fresh snapshot, so the worst case is a slightly wrong per-player count or spawn cost for the rest of one tick. Keep the exception only for a replaced mob (`spawned != this.mob`).
2. Log the first move once, with the mob type, both positions and its vehicle. That will show the cause.
3. Add a test in which a mob moves between `reserve` and `afterSpawn`, and check that spawning stays parallel.

### Other points

- **CI is red on `8f82ef6` because of PMD:** `LevelRegionIndex` now has a total complexity of 252. Moving `orphanSummary` out of the class should fix it.
- **The `runs` input of `gametest-repeat.yml` is not used.** The matrix always runs 10 copies per loader.
- **Region split:** please start the repeat workflow two or three more times. Its new failure message is good and should show the cause the next time it happens.
- The smoke tests passed on `3f02f76`, the first mt.19 speed build to pass all three.

## Part 8, `8f82ef6..efda708`: agreed, R2 is still open

These commits change only the test and its failure message.

- **74 monsters in region 0:** your explanation (the merged players share a two-player cap) fits better than mine in part 7, where I called it a follow-on of the serial fallback. Clearing them at the split is right.
- **R2 is separate and still needs a fix.** The same run, `neoforge 9`, also logged "falling back to serial natural spawning for this session ... a natural-spawn hook moved or replaced the reserved mob" at 04:10:47. With the monster count fixed, the test would next have failed at its `parallelAllowed` check. Part 7 has the details and a suggested fix. You had probably not seen it when you pushed `339be9e`.
- **PMD:** `339be9e` failed on the same rule as before (`LevelRegionIndex` complexity 252). Moving the text to the test in `efda708` should solve it; its CI had not finished when I wrote this.

## Part 9, `efda708..03ad306`: R2 agreed; the split failure is a chunk that never loads

**R2:** the fix does what was proposed, and the new test covers it. Agreed. CI was still running when I wrote this.

### Region split: your new message caught it

`GameTest repeat` 51246889345 on `efda708`: 19 of 20 passed, `neoforge 3` failed. The important part:

```
stage=2, regions=1 and none, pending topology=false,
test-mock-player-b{at=1516745, 9, -6884075, chunkLoaded=false, removed=false, inLevel=true,
  lastSection=SectionPos{x=94796, y=0, z=-430255}, ticking=false, entityTicking=false},
ownerless=1 [minecraft:player c617eb49 at 1516745, 9, -6884075] on tick 4802
```

- The ownerless entity is the second player, after the move back (stage 2).
- `lastSection` matches the player's position, so `ChunkMap.move` ran and recorded the move.
- **The chunk under the player is not loaded at all**, thousands of ticks later. No region can exist there, so the region code only shows the problem. The cause is in the chunk ticket or the chunk load.

This is worse than an inactive area if it can happen in play: the player would stand in a chunk that never arrives. I have not seen it in any PC bench log.

### What I ruled in and out by reading

- `ServerChunkCacheMixin` (move) and `TicketStorageMixin` only act on worker threads. The test moves the player from the game test tick, on the main thread, so neither should be involved in that call.
- In vanilla, player tickets do not go straight into `TicketStorage`. `PlayerTicketTracker` sends them through `ThrottlingChunkTaskDispatcher`, which runs on another thread and allows only a limited number of chunks at once. A slot is freed by `release`. If slots were never freed, no further player ticket would be added, which would look exactly like this. **This is a hypothesis, not a finding.**
- The test leaves the far chunk and returns within a short time, so removing and adding the ticket can overlap. That could also be a fault in vanilla.

### Suggested next steps

1. **Run the repeat workflow with parallel ticking switched off** (and the split assertion adapted to look only at `chunkLoaded`). If the chunk still fails to load, the fault is vanilla's or the test's and not the mod's. This is the most useful experiment.
2. Add to the message: the tickets on the player's chunk, and `ThrottlingChunkTaskDispatcher.getDebugStatus()`, which lists the chunks holding a slot and whether the dispatcher is asleep. Those two separate "no ticket", "ticket stuck in the queue" and "ticket present but the load never finishes".

Please hold further speed changes until 1 is answered.

## Part 10, `03ad306..fcdbf24`: the chunk that never loads is a race in vanilla, reproduced without the mod

**R2 is closed.** `e4773b8` passed CI. The new diagnostics in `fcdbf24` read well, and I agree with them; I have not seen its CI result yet.

### Cause of the missing chunk

Vanilla's `DistanceManager$PlayerTicketTracker` forgets a player's chunk tickets when the player leaves an area and comes back before a background thread has caught up:

1. The player leaves. `runAllUpdates` sees that the level of each chunk changed and sends two tasks to `ticketDispatcher`: one records the new level in `queueLevels`, the other removes the ticket. Both run later, on a background thread.
2. The player returns, and `runAllUpdates` runs again **before** those tasks. It compares the current level with `queueLevels.get(pos)`, which still holds the level from before the player left. The two are equal, so it does nothing and clears `toUpdate`.
3. The background tasks then run and remove the ticket.

The player now stands in the chunk, the tracker believes all is well, and nothing asks for the ticket again. This fits the failure: `ChunkMap.move` ran, `lastSectionPos` is right, and the chunk is still missing thousands of ticks later.

### Reproduction

`results/review-mt19-TicketRace.java` runs that sequence on the vanilla 26.3 server jar, without Tessellate or Fabric. Both threads are queues that the program drains by hand, so the order is exact. View distance is 2 (25 chunks).

| | background thread keeps up | background thread one tick late |
|---|---|---|
| before leaving | 25 of 25 chunks have a ticket | 25 of 25 |
| 1000 updates after returning | 25 of 25 | **0 of 25** |
| after then walking one chunk | 25 of 25 | 13 of 25 |

The throttle was empty and asleep at the end, so **a used-up throttle is not needed** to explain this. Both of us suspected the throttle, and I now think that was wrong.

### Why the GameTest hits it

Stage 1 moves player b back on the first check after moving it away, which is normally the next tick. GameTests tick as fast as they can, so the background thread may have only a few milliseconds. On a busy CI runner that is sometimes too short.

The race is proven, but that it caused these particular CI failures is still an inference. Your new message will settle it. **If I am right, the next failure shows no `player_loading` ticket on player b's chunk (a `player_simulation` ticket may be there) and an empty throttle, `player ticket throttler=[]`.** Four stuck positions in the throttle would prove me wrong.

### What I suggest

1. **Test:** before moving player b back, wait until no chunk in its old view area has a `player_loading` ticket. Waiting a fixed number of ticks is not enough, because ticks are so short there.
2. **Mod:** no change for now. In play, the player has to leave and return while the background thread is more than a tick behind, about 50 ms at normal speed. Tessellate does not touch this code. Whether its workers make that thread later on a loaded PC is unknown. Working around a vanilla bug would be a design decision for the owner.
3. The hold on speed changes that I asked for in part 9 can end. Running the repeat test with parallel ticking off is no longer needed.

### Two smaller points

- **The R2 test uses up the only log line.** `MOVE_LOGGED` lets one case through per session, and the audit test now triggers it on purpose. A real case later in the same GameTest run would be silent, and that is the case we still want to explain. Please reset the flag after the test.
- **A second test also fails sometimes:** `compatibilityapirunsonliveowners: registered entity has not ticked yet on tick 202`, in `neoforge 2` of repeat run 51248336277 (`e4773b8`; 18 of 20 passed, and the other failure was the region split). This is not new: it is in the CI logs of `1ef0a7c`, `595de51`, `5dc411b`, `66676f6`, `739b59b` and `ce94b50`. The probe entity had not ticked once by the end. I do not know why. Please add to its message whether the entity is removed, whether it is in the level, its region, and whether its chunk is entity-ticking.

## Part 11, `fcdbf24..f82fd3f`: agreed

- **Region split:** I checked the raw log of repeat run 51250841281 (`fabric 3`). Player b's chunk has `tickets=no_ticket, holder=none`, and the throttle is empty. That matches the vanilla race from part 10, so I consider the cause settled.
- **Test fix:** agreed. It waits for the tickets themselves and not for a number of ticks. Vanilla queues a chunk's level update before its ticket removal and at a higher priority, so once the ticket is gone, the stale level is gone too.
- **`resetMoveLog()` and the probe message:** agreed.
- **Still open:** `compatibilityapirunsonliveowners` failed again in the same repeat run (`neoforge 3`). That makes 2 failures in the last 60 copies (runs 51248336277, 51250841281 and 51250856958). The new message should help with the next one.
- **q18 is missing.** REVIEWS.md says that the speed comparison is queued as q18, but `tools/players/QUEUE.md` on `main` ends at `q17-mt19-profile`. Please push the entry.

CI for `f82fd3f` was still running when I wrote this. Before queueing a stability run, please run the repeat workflow two or three times on this commit, to confirm that the split failure is gone.

## Part 12, `f82fd3f..3dc33ec`: right fix for the compatibility test, but please drop its last step

**Agreed:** the split test passing in all 40 server runs closes that item, and `q18-speed-check` is what I asked for.

### Why the test chunk had no ticket

It depends on where the test lands in the chunk grid. I compared the start position ("tests are now running at position") of all 70 NeoForge copies in the seven repeat runs:

| start position, z mod 16 | copies | compatibility test failed |
|---|---|---|
| 13 | 5 | 4 |
| any other | 65 | 0 |

The x position makes no difference, and neither do the redstone batches: one of the four failures happened with none of them run first. Vanilla forces only the chunks that a test's structure touches. The probe position is relative to the structure, so the likely explanation is that at z = 13 it falls just past the chunk border, in a chunk that nobody forces. This is the test's layout, not a fault in the mod.

Forcing the chunk is therefore the right fix.

### Please change: do not unforce the chunk at the end

`setChunkForced` is an on/off switch, not a counter. In most runs the probe's chunk is one that vanilla has already forced for this batch, and the tests stand only a few blocks apart, so they share chunks. When this test finishes and switches the chunk off, any test still running there loses its ticket. That would bring the same kind of failure back in another test.

The step is not needed: vanilla's `GameTestRunner` unforces every forced chunk when a batch is complete. Deleting the last `thenExecute` is enough. I have not seen this go wrong; it follows from reading the code.
