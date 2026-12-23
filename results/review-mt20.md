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
