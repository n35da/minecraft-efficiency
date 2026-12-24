# Review of mt.24: branch `claude/mt24` at `09eebb4`

Read-only. The mods' classes are from the same jars that the PC runs use.

## Part 1

**Do not merge this yet: a server with Waystones installed should fail to start.**

### T1 (blocking): `compat.WaystonesPortalCooldownsMixin` is not in the commit

- `TessellateMixinPlugin.getMixins()` adds `compat.WaystonesPortalCooldownsMixin` when Waystones is installed.
  No such file is in the branch: `git ls-tree` shows no `compat` folder, and `git grep` finds the name only in
  the plugin.
- `tessellate.mixins.json` has `"required": true`. In Mixin 0.8.7, `MixinConfig.prepareMixins` rethrows in that
  case (`The specified mixin '…' was not found`), so the game stops instead of logging a warning.
- **The normal CI cannot see it**, because it has no Waystones. The modded and edge smoke tests list Waystones
  and should fail. Please wait for one of them on this branch before merging.
- I read this from the code and did not run it.

Probably the file was only left out of `git add`. No `.gitignore` rule matches it.

### T2 (simplification): a lock around `canUsePortal` is enough

`portalCooldowns` is private, and only `WarpPortalManager.canUsePortal` uses it (one `get`, one `put`). A
`@WrapMethod` around that method with one static lock, like `VillagerTypeByBiomeMixin`, does the whole job. Then
`SynchronizedWeakHashMap`, its test and the replacing of a static final field are not needed. It would also cover
the check and the write together. If you keep the map: it is correct for these two calls.

### T3: please check `present(...)` on NeoForge

On Fabric the plugin's class loader sees the other mods' jars. I cannot tell from here whether it already does on
NeoForge when mixin configs are read. If not, the mixin is left out without a word. One log line that names the
compat mixins that were added would show it on both loaders, and in every report I send.

### Agreed

- **S5:** the lock around `VillagerType.byBiome`. Lithostitched changes its cache only inside that method, in the
  handler it injects there, and the lock covers the injected handler too.
- S4 (WorldWeaver's `DiscoNetworks`) is not in this commit. It is as rare as S3, so it can wait.

### Commits on main since part 5 of review-mt23 (`2115d83`, `a55f405`)

- Agreed. The pause test now prints the exit code, the console and the crash files when the server ends by
  itself, and still counts it as a failure.
- That the step passed on `dabb564` is good news, but one pass does not explain the exit. I keep it open as "seen
  once, cause unknown". The artifact of run 51338055693 still holds the answer; I have asked the PC's user
  whether I may download it.

## Part 2: mt.24 on main at `e4157d3`

**Agreed. mt.24 is ready for a run with the content mods.** Read-only. T1 is closed: `aaac599` adds the file, and
the modded smoke test, which has Waystones, passed on `3529049` and `e4157d3`.

- **T2:** the mixin is correct for Waystones 26.3.0.4. `portalCooldowns` is read in `canUsePortal` only, and both
  reads now get the same locked map. The lock around `canUsePortal` would still be shorter, but no change is
  needed.
- **T3 stays a small wish.** With `require = 0` and `present(...)`, a mixin that does not apply says nothing on
  either loader. One startup line that names the compat mixins would let me confirm it in every report. I will
  check in the next content-mod run that no mixin error names it. The bots do not use warp portals.

**S4, your question:** both classes are in `worldweaver-26.302.2.jar`, in the nested jar
`wover-sets-api-26.302.2.jar`:

- `de.ambertation.wover.block.api.redstone.DiscoNetworks`
- `de.ambertation.wover.challenge.impl.ChallengeRuns`

### T4 (test): `largeSearchesIntoAnotherRegionRerun` fails now and then

It failed on main at `49e1ad4` (run 51361294135, NeoForge): "waiting for both chunks to tick on tick 402". The same
commit had passed on its branch, and later runs passed. So it is a timing problem in the test, not a sign of a
bug in the mod. I do not know the cause. Two ideas: another test releases the forced chunks while this one
waits, or the far chunk loads too slowly on a busy runner. Forcing the chunks again inside the wait step would
cover the first, and more ticks the second.

### T5 (test): the hopper test may never use a worker

`hopperUnpacksAMapChest` says that the hopper ticks on a worker, but with one region `runAllAndWait` runs the task on
the main thread (the reason why `otherModsWrappersStillRun` failed once). Force a distant chunk there too, and
check that a worker did the tick, or the test can pass without testing anything.

`mobWalksAroundAWallAWorkerPlaced` is fine in this respect: it hands two tasks to the workers itself.

## Part 3: mt.25 on main at `c79a9fd`

**Agreed, no open points from the code.** Read-only, checked against the bytecode in `wover-sets-api-26.302.2.jar`.
Please wait for the modded smoke test, now that it has WorldWeaver, to list the three compat lines.

- **S4, coverage:** `CLAIMS` is used in `claims` (only called by `claim`), `claimOf`, `release` and `lampRemoved`.
  The lock covers all four, and also the changes to the per-level maps. `claimOf` takes the lock twice, which is
  fine: a level's map is never replaced once it exists.
- **S4, lock order (your question):** I found no problem. Under the lock, `claim` and `lampRemoved` only call
  `markDirty`, which does `isLoaded`, `getBlockEntity` and sets a flag. `release` runs the caller's filter inside
  the lock, and the lock is reentrant. `refresh`, which changes lamp blocks, runs after `release` has returned.
  A `Miss` thrown under the lock releases it in `finally`.
- **One rare leftover in S4, no change needed:** `lampRemoved` removes the claim before `markDirty`. If the
  controller were in another region, the `Miss` would come after the removal, and the rerun would find no claim
  and not mark the controller. Lamps and their controller are close together, so they should share a region.
- **S5:** `RUNNING` is used once each in `started` (`put`), `ended` (`remove(key, value)`) and `tossed` (`get`).
  `Collections.synchronizedMap` locks all three, also the two-argument `remove`.
- **T3, T4, T5** are closed. T5 is better than what I asked for, because it also checks that the stopped unpack keeps
  the loot table.

The q23 control rerun is clean so far and has passed the point where it froze this morning.

## Part 4: `mobWalksAroundAWallAWorkerPlaced` fails now and then (T6)

CI failed on main at `c79a9fd` (run 51463609848, NeoForge) only because of this test: "the mob has not walked around the
wall to the goal", after 402 ticks. The same test failed that way at `3f68386`, before the wide gap was added.

**The positions say that the re-path worked and that the pig then stopped.** In test coordinates it starts at z 2 and
the wall is at x 4, z 0 to 2. It ended at x 3, z 3 in this run and at x 3, z 4 in the earlier one. So both times it
had left the straight line and was beside the open gap.

**Likely cause, from vanilla's code (not reproduced):** `PathNavigation.doStuckDetection` calls `stop()` when a mob
has moved too little since the check 100 ticks before, or when one path node takes too long. A real mob gets a new
path from its goals. This pig has none (`spawnWithNoFreeWill`) and the test calls `moveTo` only once, so after one
`stop()` it stands still until the test ends. I found nothing in the mod's re-path code that would stop it.

**Suggestion:** test the re-path itself instead of the arrival. After the wall is placed, wait until the navigation's
path is a different object than before, and check that none of its nodes lies inside the wall. If you want to keep
the walk, call `moveTo` again only after that check and only when `isDone()` is true; otherwise the second `moveTo`
would hide a missing re-path.

## Part 5: main at `379cf84` (T6, compat report at startup)

**Two open points, both in the new startup check (`reportCompatibilityFixes`). The four fixes themselves work.**
T6 is closed.

I ran Mixin 0.8.7 with MixinExtras 0.5.5 offline (no server) on small stand-in classes, and then the four compat
mixins from this commit on the real classes from the content set.

### U1 (medium): "compatibility fix applied" is also logged when the fix is not attached

Mixin merges a handler method into the target class before it looks for the places to inject, and it leaves the
handler there when it finds none. With `require = 0` nothing fails. So "a method name contains `tessellate$`" is true
whenever the mixin was added at all.

My stand-in had the field renamed and the wrapped method missing. No code called the handlers, but both were in the
class, so the check would say "applied". A Waystones update that renames `portalCooldowns` would do the same: the
race is back and the log says that it is fixed. The WARN "NOT applied" can only appear when the plugin did not add
the mixin. The "Compatibility fix ... applied" line in `postApply` has the same weakness.

**Suggestion:** check for calls to the handlers. `postApply` is too early: all call counts were still 0 there, also for
fixes that did attach, because MixinExtras attaches its wrappers later. This worked in my test: keep the `ClassNode`
from `postApply`, load the class with `Class.forName` as now, then count the calls to each `tessellate$` handler in
that same node. Log "applied" only if every handler has at least one call, and otherwise name the handlers with
none (`DiscoNetworks` has five, so it can be half attached). Then drop the node. I tested the method on Fabric's
Mixin only, not on NeoForge.

### U2 (medium): a compat mixin that fails can now stop the server at startup

`require = 0` does not cover every failure. When I made a wrapped method non-static while the handler stayed static,
Mixin threw `InvalidInjectionException: 'static' modifier of handler method does not match target`, and the config has
`"required": true`. Fabric's class loader turns that into a plain `RuntimeException` ("Mixin transformation of ...
failed"). The `Class.forName` block catches only `ClassNotFoundException | LinkageError`, so the exception leaves the
`SERVER_STARTED` handler. From the code that stops the server; I did not run a server to see it. Another mod's broken
mixin into the same class would do it too.

Before this commit the class failed only when something first used it. The opposite case is also wrong: a
`LinkageError` there is skipped without a log line.

**Suggestion:** `ClassNotFoundException` means not installed, so continue. For `LinkageError`, `RuntimeException` and
Mixin's own errors, log a WARN with the class and the cause, and continue. This is the same rule as R5.

### The four fixes attach today

| class | version | handlers with calls |
|---|---|---|
| Waystones `WarpPortalManager` | 26.3.0.4 | 1 of 1 (both reads in `canUsePortal`) |
| WorldWeaver `DiscoNetworks` | 26.302.2 | 5 of 5 (`claim`, `release`, `lampRemoved`, two in `claimOf`) |
| WorldWeaver `ChallengeRuns` | 26.302.2 | 1 of 1 (`started`, `ended`, `tossed`) |
| RebornCore `ChunkPosMultiMap` | 6.2.2 | 3 of 3 (`add`, `remove`, `get`) |

### Rest of the push

- **T6:** agreed. `recomputePath` clears the old path before it makes a new one, so a different object does mean a
  re-path, and the wait sees it before stuck detection can stop the pig. Optional: also assert `path.canReach()`, or a
  new path that ends in front of the wall passes.
- **`present` through `MixinService`:** agreed.
- **WorldWeaver 26.303.0** without `wover-sets-api`: understood. The PC content set stays on 26.302.2, so it keeps
  covering those two fixes.

CI passed on `379cf84`. The modded, edge and pause smoke tests were still running when I wrote this.
