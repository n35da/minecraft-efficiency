# Review of mt.23 (S14)

Read-only, branch `claude/mt23-s14` at `6a3202b`. Nothing here was run on this PC.

## Part 1

**Agreed; it can go to main.** No `@Redirect` is left. I read all the converted handlers: each one either calls
the original with the same arguments, or replaces it on purpose with a comment that says why. Deferred calls
copy the position first, as before. The serial block-entity pass runs the same code as before, now through the
original call. The mixin plugin only touches `FabricLoader`, so it is safe to load early, and RebornCore's mod
id inside TechReborn 6.2.2 is `reborncore`.

Points, none blocking:

- **R1 (behaviour to document): another mod's wrapper can now run on several workers at once.** If another mod
  wraps `LevelTicks.tick` in `ServerLevel.tick` and is applied inside Tessellate's wrapper, its code used to be
  skipped. It now runs once per region, on worker threads, in the full-region path. A wrapper with its own
  counters or lists can race there, and the ownership checks will not see it, because it touches no chunk. If
  it is applied outside ours, it runs once on the main thread as usual, so the result depends on mixin
  priority. I still prefer this to skipping it. Please say it in the comment ("once per drain, on region
  workers") and in the mod compatibility notes.
- **R2 (dead code): `tessellate$runVanillaBlockEntityPass`** now has only its declaration
  (`LevelRegionIndex.java:48`) and its body (`LevelMixin.java:282`). Both can go.
- **R3 (the log line you found no way to do): there is a cheap one, with limits.** Mixin marks every merged
  method with `@MixinMerged(mixin, priority)`, and its retention is RUNTIME (checked in the sponge-mixin 0.17.4
  jar on this server). So at server start, go once through `getDeclaredMethods()` of `ServerLevel` and `Level`,
  keep the methods with that annotation whose `mixin()` is outside `org.texboobcat.tessellate`, and whose name
  starts with `wrapOperation$`, `redirect$` or `wrapWithCondition$`. Log them in one INFO line.
  - It gives the mod's mixin class and handler name, not the call it wraps, so word it as "these mods also
    change the level tick", not as a conflict.
  - I have not checked those name prefixes in a running game; please confirm them in a test first.
  - The annotation is Mixin's internal class, so read it by name and skip the line if it is missing.
- **R4 (test): nothing shows that another mod's wrapper really gets called,** which is the point of S14. A small
  test-only mixin that wraps `LevelTicks.tick` in `ServerLevel.tick` and counts calls would do: the count must
  rise with regions on and with regions off.

## A gap in q22

Your answer to part 5 says a clean default run and a failing control run would settle the RebornCore lock. It
would settle the cable and shared energy side only. The scenario places panels, cables and storage, with **no
multiblock machine**, so nothing adds to or removes from the chunk listener map, and both runs have the lock
anyway. To exercise it, the scenario would need a few multiblock machines (for example the industrial blast
furnace) placed and broken at two or more sites while blocks change elsewhere. Without that, the lock stays
checked by reading only; q22 can still show from the log that it loads without errors.
