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
   For mt.40 to mt.42 (mt.41 and mt.42 fix freezes found in the runs before them; mt.42 is not
   passed yet: its three PC travel runs were stopped by the watchdog, cause being checked), this
   item is skipped on the owner's decision (Dec 30), not passed: NeoForge passes the stability smoke in CI, but has not run on the PC.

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
