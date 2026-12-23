# Review of mt.22 (S13, collections that mods add to the level)

Read-only review of `e23c11c..d5a0a9a`. CI is red on `d5a0a9a` for one reason: PMD rates `ModLevelState.replaceCollection` at complexity 10. The tests I could see passed.

The idea is right. Checking it against the mods used in the content tests turned up two problems that matter more than the feature itself.

## R1. TechReborn cables are not safe on region workers (serious)

`techreborn.blockentity.cable.CableTickManager` (TechReborn 6.2.2) keeps its working state in static fields: `cableList`, `targetStorages`, `bfsQueue` and `tickCounter`. Every cable's `tick` calls `handleCableTick`, which fills those lists, spreads the energy over everything in `cableList`, and clears them.

Two regions with cables do this at the same time on two workers. One network can then get cables and targets of the other, or lose its list halfway. Possible results are exceptions, energy that appears or disappears, and cables left with `ioBlocked` set. The ownership guard is unlikely to see most of it, because the shared state is not in the world.

Nothing moves cables to the main thread today: the q20 log says "no entity or block entity types moved to the main thread". I found this by reading the class files. **I have not reproduced it**, and no test world so far has cables in two regions.

**Suggestion:** tick `techreborn:cable` on the main thread by default, as `creaturefeature:toadstool` already is for entities. Please check the exact type id in the registry. There is a config list for entities but none for block entities, so an admin has no way to do this without code or the remote rules. A `compatibility.mainThreadBlockEntities` list would close that gap. For a test, put a generator, 20 cables and a battery in each of two or more distant regions, run it for some minutes, and compare the total energy with vanilla.

## R2. Fabric API's lookup caches are a plain map on the level

`ServerLevelMixin.apiLookupCaches` (fabric-api-lookup-api-v1) is an `Object2ReferenceOpenHashMap` with `ArrayList` values. `BlockApiCache.create` adds to it, and Fabric clears entries through `fabric_invalidateCache`. TechReborn's cables create these caches lazily, during their tick. Any other mod that does so from a block entity writes the map from a worker too.

A concurrent map is not enough here, because the lists inside are changed as well. **Suggestion:** hold one lock around `fabric_registerCache` and `fabric_invalidateCache` (a mixin with a later priority and `require = 0`). Both are short.

## R3. The report misses mods that do not use `$`

`isModCollection` looks for a `$` in the field name. Of the four collections that the content mods add to `Level` or `ServerLevel`, two have none:

| Mod | Field | Type | Reported? |
|---|---|---|---|
| Naturalist | `naturalist$mobParts` | Set | already known |
| Balm | `balm$pendingBlockEntityOnLoadCallbacks` | List | yes |
| Fabric API | `apiLookupCaches` | Map | **no** |
| Fabric API | `loadedChunks` | Set | **no** |

**Suggestion:** compare with the original class instead of the name. Read the untransformed `Level.class` and `ServerLevel.class` as resources, collect their field names, and treat every other field as added by a mod. Please check on both loaders that the resource is the untransformed one.

## R4. Smaller points

1. **The advice does not fit every field it names.** The line tells the admin to add the name to `concurrentLevelFields`, also for a List (Balm's), which `replaceCollection` then refuses. Say "cannot be replaced" for those.
2. **A configured field can fail silently.** If the field's type is a fastutil interface such as `Long2ObjectMap`, a `ConcurrentHashMap` does not fit and the method returns false without a line in the log. Please log it.
3. **A `ConcurrentHashMap` behaves differently.** It throws on null keys and values, where a `HashMap` accepts them, and it drops the order of a `LinkedHashMap` or `TreeMap`. A mod that stores a null later would crash. The README line should say so, and ordered maps are better refused.

R1 and R2 are the ones I would fix before a release. I would also look for static working state in the block entities of the other content mods. I can do that here by reading the class files, if you want it.
