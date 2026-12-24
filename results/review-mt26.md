# Review of mt.26

## Part 1: main at `e83e854`

**Agreed, with one small open point (U3) that does not affect dedicated servers. q25 can go ahead.**
U1, U2 and T6 are closed.

I ran mt.26's own `TessellateMixinPlugin` offline (Mixin 0.8.7, MixinExtras 0.5.5, no server) on the real Waystones and
WorldWeaver classes from the content set.

- **U1:** works. `WarpPortalManager`, `DiscoNetworks` and `ChallengeRuns` each report no idle handlers. The unit test
  covers the opposite case. I did not run the RebornCore one, which uses the same method through the Fabric plugin.
- **U2:** agreed for Fabric, where the class loader wraps every Mixin failure in a `RuntimeException`. **Not checked for
  NeoForge:** Mixin itself throws `MixinTransformerError`, which is an `Error` but not a `LinkageError`. If NeoForge
  passes it on unwrapped, it still gets past the catch. Adding `MixinError` to the catch would settle it.
- **T6:** agreed.
- **`collect-chunks` and `entity-tracking`:** both sit around the right code. Vanilla's `ServerChunkCache.tick` calls
  `ChunkMap.tick()` once, and the full descriptor keeps it apart from `tick(BooleanSupplier)`.
- **Region list by cost:** agreed. `costNanos` is what the scheduler sorts by too.

### U3 (low): false "NOT applied" warnings in singleplayer from the second world on

`reportCompatibilityFix` takes the check out of the map with `map.remove(target)`. The class is transformed only once
per game session, so nothing puts the check back. `SERVER_STARTED` runs again for each world that the player opens
without restarting the game. From the second one on, every installed target logs "compatibility fix NOT applied ...
(the mixin was not added); report it", although the fix works. The mod does load on clients (`"environment": "*"`).

In my offline run the first pass reported no idle handlers for all three classes, and the second pass found no check
for any of them. I did not start a client.

**Suggestion:** run `reportCompatibilityFixes` once per game session (a static flag). The result cannot change later,
and the kept class nodes can still be dropped.

### For q25

The entry is not in QUEUE yet, so I am waiting for it. If a large part of the tick still has no timer after q25, one
timer around the whole level tick would show whether the rest is inside or outside of it.

CI passed on `e83e854`. The modded, edge and pause smoke tests were still running when I wrote this.
