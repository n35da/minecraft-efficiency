# q51

Written by run_entry.py at 2026-12-31T07:53:48+00:00 (UTC). Raw numbers only; no analysis.

| run | build | jar | started (UTC) | scenario | avg ms | p50 | p95 | p99 | sprint TPS | CPU load avg (min-max) | crash | races/serial | WARN/ERROR | clean save |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| 1-travel-mt42 | mt42 | b5c5f5b68acb | 2026-12-31T06:08 | travel | - | - | - | - | - | 87% (55-100) | yes | 0 | 33 | False |
| 2-travel-mt42 | mt42 | b5c5f5b68acb | 2026-12-31T06:11 | travel | - | - | - | - | - | 89% (45-99) | yes | 0 | 32 | False |
| 3-travel-mt42 | mt42 | b5c5f5b68acb | 2026-12-31T06:13 | travel | - | - | - | - | - | 93% (57-100) | yes | 0 | 55 | False |
| 4-spread-soak-90 | mt42 | b5c5f5b68acb | 2026-12-31T06:18 | spread | 32.09 | 24.05 | 81.8 | 194.93 | 72 | 61% (9-100) | no | 0 | 101 | True |

## Notes from the PC

- **Travel runs:** jar `b5c5f5b68acb`, CI run 52896656125. 6 GB heap, content mods, ownershipAudit = "demote". Runner scripts from main at `57bde2a`. No averages exist, because no run finished its measuring time.
- **Background load, travel runs:** a modded game client was open on this PC (about 5 of 16 threads in a sample at 01:09, about 10 at 01:18). The mt.40 and mt.41 travel runs in q47 and q48 had no such load, and this entry has no other build to compare with. So these runs do not show whether mt.42 or the load caused the crashes.
- **What the server thread did:** in all three reports it is running the benchmark's queued teleport commands from `DedicatedServer.handleConsoleInputs`. In runs 2 and 3 it waits in `ServerChunkCache.getChunkBlocking` below `Entity.setOnGround` > `Level.findSupportingBlock` > Lithium's `ChunkAwareBlockCollisionSweeper`. In run 1 it is in `CommandResponseTracker.track`, between two teleports.
- **Not a full stop:** the C2ME chunk workers shown are running, mostly in terrain generation, and in runs 1 and 2 further teleports finished about 10 seconds after the watchdog's report.
- No `Whale` frame appears in any slow-tick line of these three runs. The lines are in `slow-ticks.txt` for each run; the server thread is in `crash-excerpt.txt`.
- No serial fallback, race or region worker error line in the three consoles.
- **90-minute spread run on mt.42:** finished with no crash, a clean save, and no serial fallback, race or region worker error line.
- **Background load, 90-minute run:** the game client stayed open for about the first hour and was closed by 02:22 local, when it was next checked. Tick samples: mean 43.43 ms before 02:14, 16.48 ms after 02:19 (239 samples, highest 19.5). The table's averages mix both parts, so they are not a speed result. Other programs used about 2 threads in the second part.
- "Can't keep up" lines in the 90-minute run: 46, all before 02:18. The longest are 29418 ms at 01:36:24 and 28549 ms at 01:41:22.
- Heap after young collections (`heap-after-gc.txt`): lowest per window 2.45 to 2.50 GB from minute 15 to the end, not rising. 0 full collections, 0 allocation evacuation failures.
- "waited for loading chunks" in the 90-minute run: 152 entity ticks, 0 gave up.
