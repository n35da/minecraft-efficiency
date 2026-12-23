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

## Part 2, `d5a0a9a..dd81576`

**R1 (TechReborn cables): agreed.** `techreborn:cable` is deferred to the main thread, where one cable ticks at a time, so the static lists are safe. The jar contains the name `cable` for its block entity. The full id will be confirmed by the line "ticking block entities on the main thread: techreborn:cable" at the next start with the content mods. If it says "names no registered type" there, the protection is not active.

**R3 and R4: agreed.** Comparing with the shipped class file is right, and the refusals now say why.

### R2 is still open, and it can happen with TechReborn even now

This push does not mention R2. I followed the callers:

- Fabric's `LevelChunkMixin` fires the block entity load and unload events inside `LevelChunk.setBlockEntity`, `getBlockEntity` and `removeBlockEntity`, on whatever thread called them.
- Those events are what clears `apiLookupCaches` through `fabric_invalidateCache`, as far as I can tell from Fabric's design. I did not find the registration line itself in the class files.
- Tessellate queues only the ticker registration for the main thread. The change to the chunk's block entities stays on the worker.

So with cables in the world the map is filled, and two workers that place or break a chest, hopper or piston at the same moment both work on it. `fabric_invalidateCache` can remove entries and, from time to time, cleans the whole map. That can throw, or damage the map. Without any lookup cache in the world the map is empty and nothing happens.

The fix from part 1 still stands: one lock around both methods.

### Smaller points

1. Every server without TechReborn now logs "mainThreadBlockEntities names no registered type for: techreborn:cable" at each start. Please skip ids that are only there by default.
2. **Please queue a run for this.** Suggested: the content mods, a TechReborn generator, 20 cables and a storage unit at three distant points, plus something that places and breaks block entities there, such as observer clocks with pistons. Report the stored energy at the end, exceptions, and the two new log lines. It would cover R1 and R2 together.

q21 runs mt.21, so it has none of this. It does not place cables either.

## Part 3, `dd81576..e64cb54`: agreed, no open points on mt.22

- **R2:** both methods now share one lock per level, and the mixin runs after Fabric API's own. Neither method calls back into the level while holding the lock, so I see no way to deadlock.
- `require = 0` means a renamed method in a later Fabric API would remove the lock without a word. The new GameTest covers that well enough, as long as it runs against the Fabric API version you ship for.
- The start-up line about unregistered types is right now.

CI passed on `e64cb54`; the smoke tests were still running. What is left is a run with real cables in several regions, as suggested in part 2. Until then R1 and R2 are fixed by reading and by the GameTest, not by play.

## Part 4: static working state in the other content mods, and a check of the q22 entry

Read-only look at the content mods used in the PC runs, by a script over their class files plus reading the
classes it pointed at. **Nothing here was reproduced in a run.** The script lists static fields that are
written or changed in methods reachable from entities, block entities, blocks and mixins, and collections
inside objects held in a static field or a SavedData.

### q22: the energy key is wrong

`PowerAcceptorBlockEntity.saveAdditional` writes `energy` inside a child called `PowerAcceptor`, so
`data get block ... energy` should find nothing and every sample would be `None`. I will pass
`--cable-energy-key PowerAcceptor.energy`. The three block ids exist in the 6.2.2 jar. The storage block holds
40,000,000 and takes at most 512 per tick (server config here too), so it needs at least 65 minutes to fill;
no change needed there.

### Worth fixing

- **S1 (energy can be lost or duplicated): TechReborn's interdimensional storage,
  `techreborn:interdimensional_su`.** All of one owner's blocks share a single `SimpleEnergyStorage` in
  `IDSUManager` (one saved object for the server), in any region or dimension. Two regions adding or taking
  energy in the same tick do an unlocked read, change and write on `amount`, and `useEnergy` reads and then
  sets it. `IDSUManager.getPlayer` also calls `HashMap.computeIfAbsent`. Suggest adding this id to the
  `mainThreadBlockEntities` default. That does not cover a generator or machine on a worker that pushes into
  the block next to it, so please check that path too.
- **S2 (crash or a missed update): TechReborn's `ChunkEventListeners.listeners`.** One static
  `ChunkPosMultiMap` (a `HashMap` of `HashMap`s of `HashSet`s) for all levels. Multiblock machines add
  themselves on load (reached from their tick) and remove themselves in `setRemoved`; a mixin on the chunk
  reads it on **every** server block change. So a worker can read the map while another changes it, and two
  `computeIfAbsent` calls at once can throw `ConcurrentModificationException`. Moving block entities to the main
  thread does not help, because the reads come from block changes. Suggest a lock around
  `ChunkPosMultiMap.add`, `remove` and `get`, like `FabricLookupCacheLockMixin`; a read-write lock would keep
  the reads cheap. The inner sets belong to one chunk, so one region.
- **S3 (rare): Waystones' `WarpPortalManager.portalCooldowns`.** A static `WeakHashMap`, read and changed in
  `canUsePortal` for any entity standing in a warp portal. Two portals in use in two regions change it at once,
  and even `get` on a `WeakHashMap` changes it. Suggest a lock around `canUsePortal`.
- **S4 (rare): WorldWeaver's `DiscoNetworks.CLAIMS`.** A static `WeakHashMap` holding a plain
  `Long2ObjectOpenHashMap` per level, reached from the disco controller's tick and from the lamps' neighbour
  updates and block ticks. Because of the lamps, moving the controller to the main thread is not enough; it
  needs a lock.
- **S5 (small): Lithostitched's `VillagerTypeMixin.TYPE_TO_TAG_CACHE`.** A `HashMap.computeIfAbsent` inside
  `VillagerType.byBiome`, so two villagers created at once in two regions can meet there while it is still
  filling. **WorldWeaver's `ChallengeRuns.RUNNING`** is a plain `HashMap` changed from the challenge
  controller's tick: only when two challenges start or end together.

S1 and S2 matter most. I would do those two for mt.22 or the next build and leave S3 to S5 for later.

### Looked at and fine

- TechReborn `CableShapeUtil.SHAPE_CACHE`: an `IdentityHashMap`, but cables have no dynamic shape, so the
  game's own block state cache should fill it at startup. `ScrapboxRecipeCrafter.RecipeListCache`: set once,
  worst case computed twice.
- Farmer's Delight's shape caches: only filled while blocks are created. Storage Drawers, Friends & Foes and
  Farmer's Delight share a `java.util.Random`, which is thread-safe.
- Better End's terrain generator and Waystones' generated-waystones set: world generation, which already runs
  on several threads without Tessellate.

### Limits

The script does not see state changed through an object passed along, reflection, or a collection method it
does not know. WorldWeaver is large (2,799 classes), and I did not trace who calls `PortalInstanceData` or
`StoryState`, two SavedData classes with plain collections.

## Part 5: `22b8aa6` (S1) and `4b0f1a8` (S2)

**Agreed on both fixes.** Read only, not run. Two small points on the startup log, and q22 needs a newer jar.

- **S1:** `techreborn:*` covers what I asked about: a TechReborn generator that pushes into an interdimensional
  storage block now ticks on the main thread too. All of the mod's types are registered under `techreborn`, so
  the wildcard reaches them. The cost is that a large TechReborn base no longer gains from region threads,
  which is the right trade while its state is shared.
- **S2:** the three wrapped methods match the RebornCore 6.2.2 class (names and descriptors compared), and
  returning a copy from `get` is safer than what I suggested. A miss would be silent (`require = 0`), so q22
  with this build is the first real check; a CI check that the lock is present, like the one for Fabric API,
  would be good if a job already loads TechReborn.

Points, both in `Tessellate.reportConfiguredBlockEntities`:

- **R5 (small, wrong log line):** `applied` keeps every configured string that is not in `unregistered`, and
  `unregistered` only holds ids that parse. `techreborn:*` does not parse, so **every server without TechReborn
  will log** "ticking block entities on the main thread: techreborn:*". For the same reason a typo such as
  `nocolon*` is listed as applied, where the Fabric config reader used to drop it. Suggest listing a wildcard
  only if a registered type has that namespace, and warning about entries that are neither an id nor
  `modid:*`.
- **R6 (small, test builds only):** the config reader saves the default into the file, so a server that already
  ran `e27df8a` keeps `["techreborn:cable"]` and does not get the new default. Fine for a release, since no
  released build had the old value, but worth a line in the notes for testers. I will check the value on this
  PC before each run.

**q22:** the entry names the `e27df8a` build, which has neither fix. Please point it at a build with both once CI
passes. The control run (`mainThreadBlockEntities = []`) still makes sense there. If the entry has not changed
when q21 ends, I will run it as written and say so.

## Part 6: `afb8fee` and `b210e8a`

**Agreed, no open points.** The startup line now names a wildcard only when its mod is installed, and entries
that are neither an id nor `modid:*` get a warning. Leaving open another mod's machine on a worker pushing into
an interdimensional storage block is fine with me; no mod in the test set does that as far as I know, but I
have not searched for one. I will run q22 as rewritten, on `afb8fee`, after q21, and check first that this PC's
config does not hold an older saved value.
