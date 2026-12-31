# q58, partial: runs 1 to 3, and a race in run 4

| run | avg ms | p95 ms | p99 ms | sprint TPS | crash | races |
|---|---|---|---|---|---|---|
| 1-spread | 42.3 | 53.97 | 60.5 | 22 | no | 0 |
| 2-crowded | 18.12 | 24.17 | 30.15 | 53 | no | 0 |
| 3-spread-profile | 44.47 | 60.88 | 72.75 | - | no | 0 |

## Notes from the PC

- **Run 4 (spread, mt.18) fell back to serial region ticking at 10:13:29 local**, about 45 s after the server started: `ConcurrentModificationException` in `HashMap.computeIfAbsent`, called from `com.telepathicgrunt.repurposedstructures.misc.fabric.lootmanager.StructureModdedLootImporterApplier.checkAndGetModifiedLoot`, on `tessellate-region-7`. The stack comes from flowing water breaking a block: `FlowableFluid.flow` > `WaterFluid.beforeBreakingBlock` > `Block.dropStacks` > `LootTable.generateLoot`. Mod: `repurposed_structures-7.1.25+1.20.1-fabric.jar`. Excerpt in `4-stop-spread/race-excerpt.txt`.
- It is the only such line in the 1.20.1 runs so far (q54 to q57 and runs 1 to 3 here have none).
- Runs 1 to 3 stopped cleanly, 5, 1 and 3 s from "Stopping the server" to "All dimensions are saved".
- Runs 4 to 7 follow. Scripts at `731fedf`; no game open, other programs at most 0.4 of 16 threads.
