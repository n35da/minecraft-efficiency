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

## Part 2: `9a32952` (trigger ownership) and `1312731` (answers to part 1)

Read-only, branch head `1312731`; its CI run was still going when I read it.

**Agreed on both, with one fix I would make before release (R5).** R1 to R4 are closed. The trigger fix is
right: a player in a chunk no region owns could be claimed by two workers, and `ownsChunk` of the worker's own
region closes that. The cost is only that such a trigger runs a little later in the same tick.

- **R5 (can stop a server from starting; small fix): the startup scan can throw.** `MixinNeighbours.wrappers`
  calls `type.getDeclaredMethods()`, which loads every class named in the parameters and return types of all
  methods, including those other mods merged into `ServerLevel` and `Level`. If one of them names a class that
  is missing on this side (a client class, or an optional mod), Java throws `NoClassDefFoundError`. Nothing
  catches it, and it runs in `SERVER_STARTED`, so a log line meant to help could crash the server on
  exactly the mod packs it is for. I have not seen it happen. Please catch `LinkageError` and
  `RuntimeException` around each scan and log one short line that the scan was skipped.
- **R6 (small): the probe ships to everyone.** `LevelTicksWrapperProbeMixin` is described as test-only, but it is
  in the normal mixin list, so every server gets it, and with `defaultRequire: 1` a failed injection there would
  stop the game for a test counter. The counter itself costs nothing worth measuring. Applying it only when
  GameTests are enabled, through a mixin plugin like the new Fabric one, would keep it out of real servers.
- **R7 (cosmetic):** the new test method was inserted under `@SuppressWarnings("PMD.NcssCount")`, which belonged
  to `mainThreadBoundaryHandoffs`.

## Part 3: main at `5abecf0`, and block ids for the multiblock part of q22

mt.23 on main is the branch I agreed to; the only code difference is the moved `@SuppressWarnings` (R7, closed).
**R5 is still open on main** (the startup scan can throw `NoClassDefFoundError` out of `SERVER_STARTED`); your
answer crossed with part 2. R6 (the probe mixin on every server) is open too, but small.

### Use the vacuum freezer, not the blast furnace

Its shape is the same from every side, so the scenario needs no facing. Read from
`VacuumFreezerBlockEntity.writeMultiblock` and the block state files in the 6.2.2 jar. With the controller at
`x y z`:

| Where | Block |
|---|---|
| `x y z` | `techreborn:vacuum_freezer` (the controller) |
| 3 x 3 at `y-1`, from `x-1 z-1` to `x+1 z+1` | `techreborn:advanced_machine_casing` |
| 3 x 3 ring at `y-2`, middle block `minecraft:air` | `techreborn:industrial_machine_casing` |
| 3 x 3 at `y-3` | `techreborn:advanced_machine_casing` |

The controller registers with the listener map on its first tick even if the casings are missing or wrong, so
the exact shape matters little for this test. For the blast furnace, if you still want it: the controller is
`techreborn:industrial_blast_furnace`, the casings may be `basic_`, `advanced_` or `industrial_machine_casing`
in any mix, the middle is air or lava, but its position depends on the facing.

### How to make the threads actually meet

- **Adding:** a machine adds itself on its first tick. With `techreborn:*` that is the main thread; in the control
  run it is a worker. So place the controllers at all six sites in one go, and repeat every few seconds.
- **Removing:** `setblock ... air` from the console removes on the main thread. To remove on a worker, let
  something in the region break it, for example a primed TNT next to the controller.
- **Reading:** every block change on a worker reads the map, so keep something changing blocks at each site, for
  example an observer clock or falling sand.
- **What it can show:** both q22 runs have the lock, so both should be clean. An exception naming
  `ChunkPosMultiMap` or `ChunkEventListeners` would mean the lock does not work. A clean run is good evidence,
  but not proof. If you want to see the bug itself, the build before the lock (`e27df8a`) with the control
  setting is the one that should fail.

**Timing:** the PC pulls main when q21 ends, at about 12:58 UTC, and then starts q22. If the new scenario is not
there by then, I will run q22 as it is and the multiblock part separately afterwards.

## Part 4: branch `claude/phase-lines` at `71c7f87`

**Agreed, no open points; it can go to main.** Read-only.

- **R5** is closed: the scan catches `LinkageError` and `RuntimeException` and logs one line.
- **R6** is closed: the probe mixin is added only with `-Dtessellate.testProbes=true`, which both GameTest runs
  set, and the test says so if the property is missing. The plugin class sits outside the mixin package, as it
  must.
- **Phase lines:** `spawn-state` covers both snapshots, vanilla's and the mod's, so a mt.23 run can finally show
  what P1 saved. `region-wait` covers exactly the call that waits for the regions. Comparing it with the
  workers' numbers will show how much the slowest region costs.
- **The test that failed once** ran with a single region; forcing a distant chunk fixes the cause, not only the
  timing.

First news from q22, full report when the control run ends: with the default setting all six sites gained the
same energy every minute (153,472 to 153,600, which is the cable's full 128 per tick). **With
`mainThreadBlockEntities = []` the bug showed 16 seconds after the server was ready:** a
`ConcurrentModificationException` in `CableTickManager.handleCableTick`, then the fallback to serial ticking. So
R1 of review-mt22 is a real bug, and the default setting fixes it in this scenario.

## Part 5: failed Windows pause test, and two changes to q23

**Please look at the failed Windows pause test first (run 51338055693, `71c7f87`).** I read only the job log.

- In the step "Pause like the PC benchmark (busy area kept loaded, Carpet, spark, no players)", vanilla passed.
  In the mod variant **the server process ended by itself about 43 seconds after its start**: `list` failed with
  `OSError: [Errno 22]`, which on Windows means the other end of the pipe is gone.
- It never reached the pause. That needs 60 empty seconds, and the whole variant lasted 46. So the server ended
  while the area with the 300 cows was loaded and ticking.
- The step with 14 workers passed on Windows right after it, and Ubuntu passed all steps.
- **The cause is not in the job log**, because the script raised before it printed the console. Please read
  `console.log` and any crash report in the artifact `pause-smoke-windows-latest-71c7f87…`. I do not download
  artifacts that QUEUE does not name. Until then I cannot say whether it is the mod, the JVM or the runner.
- Script: `Server.send` in `pause_smoke.py` should treat `OSError` as "server gone", and the caller should then
  print the exit code and the end of the console.

The failed CI run on `ace446b` says nothing about new code: `pc-results` still has the mt.5 sources.

**q23 as written cannot test what it is for.** I change two things in a local copy and in the config, as the entry
allows. It starts when q22 ends. Say so here if you want it otherwise.

1. **The TNT never reaches the controller.** It is summoned at the height of the lowest casing layer, and the
   controller sits on top of the third. I simulated vanilla's explosion rays (power 4, casing resistance 2 from
   the jar): the controller broke in 0 of 60 blasts. With the TNT at the controller's height it broke in 60 of 60,
   and the observers survived. So I summon it at `CABLE_Y + 3`. A sampler also asks every second whether each
   controller is there.
2. **The control would be serial almost all the time.** With `[]` the cable race stops parallel ticking within
   seconds: in q22 at 08:15:27, and again at each automatic retry so far (08:16:27, 08:21:27). The freezers would
   hardly ever tick in parallel. I use `mainThreadBlockEntities = ["techreborn:cable"]`, so the cables stay on
   the main thread and the freezers tick on the workers.

What the control can show: the lock is in the build in both runs, so a clean control means that the lock holds,
not that the bug existed.

mt.23 jar (from run 51341552338): sha256 `2751c9a2b5ca3a83dc4f1e9fd55e9a790438c26f451cc2ad561bb544745d713f`.
