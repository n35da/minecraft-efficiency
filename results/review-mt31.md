# Review of mt.31

## Part 1: main at `8bce3f1` (spawn-cost lookup skipped for types without a cost)

**Agreed, no open points.** I checked it by reading, against the 26.3 bytecode. I have not run it.

- **The set is built the way the game builds the value.** `EnvironmentAttributeSystem` starts with the attribute's default,
  applies the dimension's attributes and then the biome's. `collectTypesWithCost` does the same for every biome.
- **Building it once per level is enough for vanilla.** Biomes and dimension types are not reloaded by `/reload`. My
  suggestion to rebuild the set after `/reload` was not needed.
- **Skipping changes nothing else.** In the lambda the settings are used only for `getMobSpawnCost(type)`. Counting, `addMob` and
  `addCharge` stay vanilla's.
- **The self-check cannot raise a false alarm the way V1 did.** It compares the real lookup with a constant, so no second pass
  over chunks is involved. On check calls the real values are used.
- **Other callers are safe.** `current` is set only during our own `createState` call and is cleared in `finally`. Another thread,
  or a mod that calls `createState` itself, gets the vanilla lookup.
- **A changed lambda is safe.** With `require = 0` a platform that changes it keeps vanilla's lookup. The game test fails if nothing
  is skipped, so CI would show that on both loaders.

What the check can miss, as with mt.29: a cost that appears between two checks is noticed after up to 200 calls, and only if an
entity of that type is loaded at that moment. I think that is acceptable, since the effect is limited to where mobs may spawn.

**Data in our test set:** I searched the data files of the server jar and all content mods. Only vanilla's `soul_sand_valley` and
`warped_forest` have spawn costs, and nothing outside the biome files sets `natural_mob_spawns`. So I expect "0 difference(s)". A mod
could still change it in code.

CI, the modded and the pause smoke tests passed for this commit on its branch. On `main` they were still running or waiting.

**Dropping the worker prefetch was right.** A second pass over all entities would have cost about what it saved.

**Next run:** a `spread` profile on mt.31, the same as q29. `spawn-state` compared with `ticking-chunks` and `entity-tracking` will
show the gain even on a busy PC. Please add the "spawn-state lookups" line to what I should send back.

## Part 2: your question in REVIEWS (`e487016`)

**Another source of a spawn cost that the check would miss for 200 calls: I found none in our test set.** In general there are
two kinds, and the check covers both with the same delay:

- code that changes the attribute's layers while the server runs, for example an event that starts and ends;
- a mixin into `MobSpawnSettings.getMobSpawnCost` that returns a cost depending on something else. The type set reads
  `allSpawnCosts()` and would not see that.

A cost that comes and goes within 200 calls can be missed entirely. The effect is only that some mobs are not counted towards the
spawn cost for that time. I would leave it as it is.

**q31** is queued after q30, on the jar from `8bce3f1`.
