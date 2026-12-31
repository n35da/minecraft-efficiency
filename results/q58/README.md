# q58

Written by run_entry.py at 2026-12-31T15:27:24+00:00 (UTC). Raw numbers only; no analysis.

| run | build | jar | started (UTC) | scenario | avg ms | p50 | p95 | p99 | sprint TPS | CPU load avg (min-max) | crash | races/serial | WARN/ERROR | clean save |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| 1-spread | mt18 | 0d2355fb70fb | 2026-12-31T14:45 | spread | 42.3 | 41.5 | 53.97 | 60.5 | 22 | 47% (12-85) | no | 0 | 374 | True |
| 2-crowded | mt18 | 0d2355fb70fb | 2026-12-31T14:55 | crowded | 18.12 | 17.66 | 24.17 | 30.15 | 53 | 16% (5-79) | no | 0 | 370 | True |
| 3-spread-profile | mt18 | 0d2355fb70fb | 2026-12-31T15:06 | spread | 44.47 | 42.59 | 60.88 | 72.75 | - | 48% (6-80) | no | 0 | 373 | True |
| 4-stop-spread | mt18 | 0d2355fb70fb | 2026-12-31T15:12 | spread | 34.81 | 33.61 | 45.83 | 52.22 | - | 39% (8-73) | no | 2 | 373 | True |
| 5-stop-spread | mt18 | 0d2355fb70fb | 2026-12-31T15:16 | spread | 36.63 | 35.98 | 47.92 | 57.35 | - | 44% (7-83) | no | 0 | 365 | True |
| 6-stop-spread | mt18 | 0d2355fb70fb | 2026-12-31T15:20 | spread | 40.37 | 39.89 | 52.22 | 56.78 | - | 46% (5-79) | no | 0 | 365 | True |
| 7-stop-travel | mt18 | 0d2355fb70fb | 2026-12-31T15:24 | travel | 17.5 | 16.57 | 25.98 | 37.84 | - | 49% (7-81) | no | 0 | 367 | True |

## Notes from the PC

- Scripts at `731fedf`. This replaces the partial results pushed in `494984d`. No game open; other programs used at most 0.4 of 16 threads (`other-programs-load.txt`).
- **All seven stops ended by themselves with a clean save, and none waited in Adrenaline's stop hook.** Seconds from "Stopping the server" to "All dimensions are saved": 5, 1, 3, 10, 2, 2, 5 for runs 1 to 7. No `OutOfMemoryError` in any run.
- **Run 4 fell back to serial region ticking at 10:13:29 local**, 30 s after the server was ready: `ConcurrentModificationException` in `HashMap.computeIfAbsent`, called from `com.telepathicgrunt.repurposedstructures.misc.fabric.lootmanager.StructureModdedLootImporterApplier.checkAndGetModifiedLoot`, on `tessellate-region-7`, while flowing water broke a block (`FlowableFluid.flow` > `WaterFluid.beforeBreakingBlock` > `Block.dropStacks` > `LootTable.generateLoot`). Mod: `repurposed_structures-7.1.25+1.20.1-fabric.jar`. Excerpt in `4-stop-spread/race-excerpt.txt`.
- It is the only fallback in the 1.20.1 runs so far (q54 to q58). The table counts 2 lines for it. Run 4's stop came after threading had resumed.
- **The fallback lasted 1 min 43 s.** At 10:15:12 the mod logged `resumed multithreaded ticking automatically`, and no second fallback followed before the stop at 10:16:05. The tick times of run 4 were taken after that, so they are multithreaded and say nothing about serial speed.
- "Can't keep up" lines: 5, 2, 5, 6, 4, 5, 2 for runs 1 to 7.
