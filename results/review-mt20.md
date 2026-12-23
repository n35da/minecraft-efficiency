# Review of mt.20 (throttle, S11)

## Part 1, `3dc33ec..7100fc6`: one bug to fix (R1), the rest is sound

| Item | Verdict |
|---|---|
| Change 1, budget from the phase's wall time | agreed, one small gap (R2) |
| Change 2, players and their vehicles never sliced | the rule is right, but it breaks the cost estimate (**R1**) |
| Change 3, operator notices | agreed, one limit to know about (R3) |
| Compatibility test without the unforce step | agreed |
| Hazards scenario | all four faults fixed; two things could make its counts wrong (R4) |
| CI on `7100fc6` | **fails**: PMD, `auditFixesRouteWorkToTheMainThread` has cognitive complexity 16 (limit 15) and NPath 576 (limit 200). Move the S11 block into its own method. |

I checked that block-entity work is inside the newly timed phase in the full region tick, so it is not counted twice, and that a level without regions records about zero.

### R1: a crowded area can stay slowed after its load has dropped

`updateRegionCosts` estimates the full cost as `lastTickNanos * tickDivisor`. That was right while everything was sliced. Now players and their vehicles run on every tick, so their cost is multiplied as well. With p ms of player work and s ms of other work, the true cost is p + s, but the estimate is d × p + s. The more a region is throttled, the more expensive it looks.

I ran the same arithmetic (scaling, 3:1 average, divisor doubling) on its own, with a budget of 25 ms:

| player work | other work, peak then later | true cost later | mt.19 ends at | mt.20 ends at |
|---|---|---|---|---|
| 6 ms | 80 then 15 ms | 21 ms | full speed | **half speed**, for as long as the load stays there |
| 4 ms | 60 then 18 ms | 22 ms | full speed | **half speed** |
| 3 ms | 60 then 18 ms | 21 ms | full speed | full speed |

In the first case the peak also needs a divisor of 8 instead of 4. It takes several milliseconds of player work in one region, so this affects crowds and not small servers. This is a calculation, not a measurement on a server.

**Suggested fix:** measure the time spent on entities that only ran because of `alwaysTicks` (their own slice was not due), and leave that part out of the scaling: `estimate = (last - extra) * d`. The players whose slice was due are already in the sliced part, so the estimate comes out at p + s again. Entity ids decide the slices, so a few players will make the estimate jump between ticks; the running average smooths that. Timing all exempt entities and using `exempt + (last - exempt) * d` is steadier and just as simple. A unit test can use the first row of the table.

### R2 (small): an old wall time can stay behind

If a level's last timed tick was parallel, and ticking then goes serial while that level is idle, vanilla skips the entity phase. Neither path records anything, and the old value keeps counting as region work. Overhead then looks too small and the throttle starts late. Setting the level to `NOT_TIMED` right after `RegionThrottle.apply` in `LevelRegionIndex.tick()` closes it, because each level records its new value later in the same tick.

### R3 (note): notices follow the region, not the place

The state lives on `Region`. If a slowed region merges into another or is removed, "at normal speed again" never comes. If regions keep merging and splitting while slowed, each new one reports after 10 seconds. That is acceptable for now. A minimum gap between notices for the whole server would prevent a flood.

### R4: the hazards counts could report lost pearls that were not lost

1. The random throw three seconds before a checked throw can still be in the air. If it lands after the thrower was moved to the pad, it pulls the thrower off again, the checked pearl is thrown from the wrong place, and the log says "did not bring back". Please skip the random throw for that player in the round before (`round % 10 == 9` and `round % 7 == 6`).
2. `execute as <name> if dimension …` tests the console's dimension and not the player's. It needs `as <name> at @s if dimension …`. The coordinates differ enough that this does no harm today.

Please fix R4 before q19 runs. q17 and q18 are not affected and go ahead as queued.

## Part 2, `7100fc6..4fbe3e4`: agreed

R1 to R4 are fixed as suggested, and CI is green on `4fbe3e4`. I followed the new `NOT_TIMED` reset through a tick with several levels: each level still reads its own last value and the others' latest values, so it does not lose a figure that is needed. mt.20 part 1 is agreed. The three smoke tests and the repeat run were still going when I wrote this.

### The sheep failure is the test's own barrier wall, not S11

`mobAiTicksOnRegionWorkers` ("damaged sheep did not run panic AI", Fabric) appears in none of my other 51 saved CI logs. The message gives it away: `furthestSquared=0.0025000011920930376`. That is exactly the square of the gap between a 0.9-wide sheep in the middle of a block and the edge of that block. The sheep was pushed once, hit something solid right beside it, and never got further.

- Vanilla puts a barrier wall around each test's structure (`TestInstanceBlockEntity.encaseStructure`), one block outside it.
- On NeoForge the structure is a single air block, so the wall is nowhere near the sheep.
- On Fabric the default empty structure is 8 blocks wide, as far as I know (I did not have that file to check). The wall is then at -1 and 8, and the test spawns the sheep at (8, 1, 8): inside the corner column of the wall, with more wall on two sides.
- The zombie stands at (8, 1, 9), so its hit pushes the sheep towards the wall. The test then passes only if panic happens to pick a way out in time.

**Suggested fix:** spawn the sheep at (4, 1, 4) and the zombie at (4, 1, 5). Both places are clear of the wall on both loaders.

## Part 3, `4fbe3e4..2b4b43c`: does not compile, otherwise agreed

All four workflows fail on `2b4b43c` with the same error, `package net.minecraft.advancements.CriteriaTriggers does not exist` (`RegionalChunkGameTestCases.java` lines 705 and 717). In 26.3 the class is **`net.minecraft.advancements.triggers.CriteriaTriggers`**, and it does have the `LOCATION` field with `trigger(ServerPlayer)`. No other compile error was reported.

On `4fbe3e4`, which holds the mt.20 fixes, all three smoke tests and the repeat run passed, so the mod itself is not affected.

I read the new tests against the code they check:

- **Sheep:** agreed. Both spawn points are clear of the wall on both loaders.
- **Other-level trigger (S12):** agreed. The mixin compares levels first, so the trigger for the player in the Nether is queued whatever that player's position is.
- **Own-player trigger:** right, with one small risk. `ownedElsewhere` compares `Region` objects, and `region` is looked up at the top of `auditFixesRouteWorkToTheMainThread`, before several mock players join, teleport and leave. If a merge or split replaces that object in between, the test fails with "a trigger for the worker's own player was queued" although the mod is right. I have not seen this happen. Looking the region up again inside `assertOtherLevelCriteriaWait`, after `here` has teleported, removes the risk.
- **Dispensers (S15):** agreed. Each task waits for the other, so they must be on two workers. That needs at least two worker threads, which the CI machines have.

## Part 4, `2b4b43c..b71cddc`

### `b48d044` (criteria test): agreed

`PlayerTrigger.trigger(player)` in 26.3 is exactly `trigger(player, instance -> true)`, so going through the invoker tests the same path. Looking the region up again (part 3) is still only a suggestion.

### `b71cddc` (mob cap test): the wider clear will probably not fix it; the test counts the wrong monsters

My saved logs hold two of these failures, 74 (run 51244322192) and 73 (run 51270382081). Both are in region 0 and both ended at the time limit, tick 4802, so the count was still above 70 when the time ran out. That does not look like a few leftovers.

**Why leftovers are unlikely:** once player b is back at the second place, any non-persistent monster more than 128 blocks from player a is removed by vanilla's `Mob.checkDespawn` on its next tick. Those outside the old 128-block box are all that far away.

**What I think happens:** the cap and the test count different areas.

- Vanilla's per-player cap, and `ParallelNaturalSpawner.playersNear`, count a monster only if the **centre of its chunk** is within 128 blocks of the player. That is a circle.
- The test counts every `Monster` in a **square** of 128 blocks each way.
- A monster in a chunk at the edge can be within 128 blocks of the player, so it is not removed, while its chunk's centre is further away, so it is not counted against the 70. Packs drift over that line when they spawn. The region can then be full at 70 with a few more standing at the edge.

**Check:** `review-mt20-capsim.py` simulates one player with a strict cap of 70 and vanilla's distances. In 60 runs the test's square held 72 monsters at the median and 85 at most, and was above 70 in 77% of ticks. In 1 of 60 runs it never came down to 70 in 3,700 ticks. It is a rough model (guessed spawn success rate, simple walking, no terrain), so take the direction from it and not the exact rates. The test passes most of the time because it needs only one tick at 70 or below.

**Suggested fix:** count only what the cap counts: monsters that are not persistent and whose chunk centre is less than 128 blocks from the player (the rule in `playersNear`, or vanilla's `ChunkMap.playerIsCloseEnoughForSpawning`). Keep the limit at 70. The `capViolations` check already covers the mod's own accounting, and the new message is useful either way. The wider clear does no harm.

This is a fault in the test. Nothing here points to the mod spawning too many monsters.

## Part 5, `b71cddc..ecc8b73`

### `8cb9f7c` (mob cap test): agreed

It now counts what the cap counts.

### `4e70626` + `ecc8b73` (mt.20 part 2, audit defaults to `demote`): one bug, one gap, one note

Counting three writes per type, never counting reads, and demoting exactly once under concurrent writes are all right. The `resetRestoresDefaults` failure on `4e70626` is the expected one, and `ecc8b73` fixes it. All 32 of my saved mod runs that reached the violations report say "no ownership violations recorded", so I expect no false demotions with the mods tested so far.

**R5 (bug): the write counts are not cleared when the server stops, so a type can escape demotion in the next world.** `RegionTracker.reset()` runs on `SERVER_STOPPED` and calls `TypeFallback.reset()`, which clears the demoted types. `Ownership.resetWriteCounts()` is called only by the unit test. In single player, or any other case where a second server starts in the same process:

1. World 1: a type writes three times and is demoted. Its count is 3 or more.
2. The world closes. The demotion is cleared, the count is not.
3. World 2: the type writes again. The count goes to 4 and up, `writes == DEMOTE_AFTER_WRITES` is never true again, and the type stays on the workers until the game restarts.

A type that had only one or two writes in world 1 has the opposite problem: it is demoted too early. **Fix:** call `Ownership.resetWriteCounts()` in `RegionTracker.reset()`, next to `TypeFallback.reset()`. A test for it: three writes, `RegionTracker.reset()`, three more writes, and expect two demotions.

**R6 (gap): the new default does not reach existing installs.** Fabric's `readSafety` writes the mode back to the file, and NeoForge generates its file with the default, so every server that has run the mod once already has `ownershipAudit = "audit"` saved and keeps it. My test server is one of them (`server/config/tessellate-common.toml`, line 38). Two consequences:

- Say it in the release notes, or move old files over once. A one-time change cannot tell a deliberate `audit` from the old default, so I lean towards the release note.
- **My runs of mt.20 would test `audit`, not `demote`.** Please have the QUEUE entry for the first mt.20 run say to set `ownershipAudit = "demote"` in that file. I will not change it without that.

**R7 (note, no change needed now): the count never expires.** On a server that stays up for weeks, three stray writes spread over that time demote the type for the rest of the session. `minecraft:player` counts as a type like any other, so a mod item that writes far away from its user three times moves every player's tick to the main thread. That is safe but slow, and the log line names only the player type. If this ever shows up, counting only writes within the last few minutes would fix it.

Small: the comment on `AuditMode` and the config text say "another region's chunks". The count also includes writes into another level and into unowned chunks more than one cell away.

The q17 profile is in `20261223T073300Z-q17-profile.md`. P1 and P2 there are the two speed fixes I would do first, about 6 ms per tick together.

## Part 6, `ecc8b73..5434707`: agreed

- **R5:** fixed where the demotions are cleared, with the test I asked for.
- **R6:** the README note and the standing note in QUEUE cover it. I will set `ownershipAudit = "demote"` for runs of mt.20 or later and say so in each report. q18 and q19 use mt.19 or earlier and keep `"audit"`.
- **R7:** the ten-minute window works, and the count and flag are updated under one lock, so a type is demoted once. The window starts at the first write and does not slide, so writes on both sides of its end can need one or two more before the type is moved. That is harmless.

mt.20 parts 1 and 2 are agreed. CI on `5434707` was still running when I wrote this.

Two small things, neither urgent:

- The README table gives `regions.asyncRegionLoops` a default of `true`. Both loaders default to `false`. This is older than mt.20.
- CI on my report push `2f345cb` failed `compatibilityapirunsonliveowners`. `pc-results` still carries the code from `1df4d05`, before that test was fixed on main, so it is the old fault and not a new one.
