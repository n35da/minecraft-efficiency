# When is Tessellate near production ready?

All of these hold on the same build before the four-way benchmark (vanilla, Tessellate alone,
Tessellate with content mods, content mods alone) is proposed. From Dec 30 the four-way benchmark is planned on the
1.20.1 version with the owner's modpack, not on 26.3. That benchmark runs only after the
owner agrees.

## Stability (every item, no exceptions)

1. No crash report, no exception on a region worker, no "likely data race", no fallback to
   serial ticking and no stall dump in any of these runs:
   - a 90-minute soak with the content mods (players spread out, sprint at the end);
   - three travel runs (players flying through new chunks);
   - three crowded runs (many players and mobs in a few regions);
   - one crowded run limited to 6 cores and 12 threads with a smaller heap.
2. CI on the build: unit tests, GameTests on Fabric and NeoForge, 20 of 20 GameTest repeats per
   loader, and the pause, edge, modded and stability smoke tests all pass.
3. Hard kills: in every kill of the stability smoke (three mid-save, one without a save), the
   world opens again, every chest holds either its saved or its newest contents, and no entity
   exists twice.
4. The heap after garbage collection does not grow by more than 10% over the last hour of the
   soak.
5. One run on NeoForge on the PC with no errors of the kinds in item 1.
   For mt.40 to mt.42 this item is skipped on the owner's decision (Dec 30), not passed:
   NeoForge passes the stability smoke in CI, but has not run on the PC.

Which runs count for items 1 and 8 to 10: only runs where the PC is otherwise idle (the runner's
load log shows other programs using no more than about 3 of 16 threads). Runs with another game
open are reported, not counted: in Dec 31's runs such load made travel stop by the watchdog on
mt.39, mt.41 and mt.42 alike, and filled the heap. Travel counts in its loaded-land form
(`--travel-loaded`): teleporting players into land that does not exist yet makes the server build
it on the spot, which froze the 1.20.1 server without the mod too (cloud, Dec 31).

## Correctness (compared with vanilla on the same seed)

6. The edge smoke's exact results (hopper counts, redstone timing, structure locations, entity
   counts after unload and restart) match vanilla, and its pregenerated terrain matches at least
   as well as a second vanilla world does.
7. The stability smoke's frozen vibration result and villager job count match vanilla.

## Speed (believable, not best-case)

8. Builds are compared in alternating runs, at least three of each, with the PC's load logged.
   A gain counts only when every run of one build beats every run of the other, or the medians
   differ by more than the spread (highest minus lowest) of either build.
9. In travel runs, the 99th percentile tick is under 100 ms.
10. On the crowded and spread scenarios, the newest build is not slower than the build before
    it by the rule in item 8.

## Not checked here

- A real client joining and playing: the owner does that.
- Mods known not to work with Tessellate (Moonrise, DimThread) stay listed as incompatible.

## Status of mt.42, the last 26.3 build (Dec 31)

Not passed yet. Met:
- 1, soak: 90 minutes with the content mods, clean save, no crash or region worker error.
- 1, travel: three runs with the PC otherwise idle (q51b run 2; q53 runs 2 and 4, loaded land),
  no crash, no whale freeze; mt.39 had the whale freeze in both of its q53 runs.
- 2 and 3: every CI check and smoke test, hard kills included.
- 4: heap after collections 2.49 to 2.51 GB at minutes 30 to 35, 2.47 to 2.50 GB at 85 to 90.
- 6 and 7: edge and stability smokes match vanilla (the villager count on a rerun, after the run
  without the mod left two villagers jobless once).
- 9: travel p99 74 to 79 ms.

Missing, all on the PC with nothing else running. Not queued: 26.3 is parked on the owner's
decision (Dec 30) to put the PC on 1.20.1, so these stay open until 26.3 is picked up again:
- 1: three crowded runs and the 6-core crowded run on mt.42 (so far only mt.41 ran them, and the
  6-core run with a game open).
- 10: crowded and spread, mt.42 alternating with mt.39, three each (q49's spread runs had a game
  open; q48 has one clean crowded pair).
- 5: skipped, see above.

