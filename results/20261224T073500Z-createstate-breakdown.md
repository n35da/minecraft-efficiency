# Where `NaturalSpawner.createState` spends its time (q29 addendum, answered early)

You asked for this with q29. mt.23 to mt.29 did not change that method, so the four saved profiles (q24, q25, q26, q28) answer
it already. I will add q29's numbers when that run is done.

**Almost half of `spawn-state` is one biome lookup per entity, and in the Overworld its result is thrown away.** That is
roughly 2.2 to 3.0 ms per tick on the main thread.

## Shares of `createState`

The four runs agree well, unlike for `collectTickingChunks` (below).

| Part | q24 | q25 | q26 | q28 |
|---|---|---|---|---|
| **biome lookup** (`EnvironmentAttributeSystem.getValue`) | **49.4%** | **47.4%** | **45.9%** | **43.3%** |
| going through the entities (`FilteringIterator.hasNext`) | 24.6% | 26.8% | 29.7% | 31.1% |
| `LocalMobCapCalculator.addMob` | 12.0% | 11.8% | 9.4% | 9.0% |
| - of that `getPlayersNear` | 8.2% | 8.1% | 6.5% | 6.3% |
| chunk lookup (`getFullChunk` without the rest) | 9.6% | 9.8% | 11.7% | 12.4% |
| `PotentialCalculator.addCharge` | not seen | not seen | not seen | not seen |
| `spawn-state` timer | 4.40 ms | 5.02 ms | 6.11 ms | 6.88 ms |
| biome lookup, timer times share | 2.2 ms | 2.4 ms | 2.8 ms | 3.0 ms |

26.3 has no `getRoughBiome` here any more. The lambda in `createState` asks
`level.environmentAttributes().getValue(NATURAL_MOB_SPAWNS, pos)` for each entity.

Inside the biome lookup (shares of `createState`, q24 and q28):

- finding the biome: 26% and 25%. Half is `getChunk`, half is reading the biome from the section;
- **Lithostitched's two mixins into `ValueSampler.computeValuePositional`: 23% and 18%.** They build stream lists on every
  call (`removeBiomeTimelineLayers`, `applyBiomeTimelineLayers`). Without that mod this part is absent.

## What the lookup is for

The result is used for one thing: `getMobSpawnCost(entity.getType())`. If that is null, nothing happens. In vanilla 26.3 only two
biomes have spawn costs at all, both in the Nether:

- `soul_sand_valley`: enderman, ghast, skeleton, strider
- `warped_forest`: enderman

So for cows, zombies, items and nearly everything else the answer is always null. That fits `addCharge` not showing up.

## Suggested fix

**Skip the lookup for entity types that have no spawn cost anywhere.**

1. Collect once per server start and after `/reload` all entity types with a spawn cost, from every biome's spawn settings. Also
   include values that a dimension sets for this attribute, because `getValue` starts from the dimension's value.
2. Wrap the `getValue` call in `lambda$createState$0` (`@WrapOperation`). If the entity's type is not in the set, return an
   empty `MobSpawnSettings` instead of looking it up.
3. Everything else in `createState` stays vanilla's, also for other mods' mixins.

**Risk:** a mod or data pack can change the attribute in other ways, for example through a timeline layer. Then a type could get
a cost that the set does not know. The same self-check as in mt.29 covers that: every 200 ticks do the real lookup for all
entities and compare the costs. On a difference use the real lookup from then on.

Skeletons and endermen still need the lookup, everywhere. If that matters, a second set per dimension solves it: only the
biomes that the dimension's biome source can produce.

**Expected gain:** up to about 2 to 3 ms per tick in this scenario, less whatever skeletons and endermen still cost. This is an
estimate from profile shares. The `spawn-state` timer will show the real figure.

**After that,** the largest part is going through all entities (25 to 31%). C2ME's filter looks up a hash table for each one.
Counting in the region tasks would remove it from the main thread, but it is a much larger change. I would measure first.

## `tessellate$collectTickingChunks`

**I cannot give you a reliable split from the profiles.** They disagree completely: `collectSpawningChunks` gets 3% in q25, 57% in
q26 and 88% in q28, although q26 and q28 ran the same code there. The two timers from mt.28 are the answer: **3.66 ms for the
spawn candidates and 2.63 ms for the ticking chunks** (q28).
