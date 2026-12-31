# q51, partial: the three mt.42 travel runs all crashed

| run | result | clean save |
|---|---|---|
| 1-travel-mt42 | stopped by the server watchdog at 01:11:13 local, tick over 60 s | no |
| 2-travel-mt42 | stopped by the server watchdog at 01:13:47, tick over 60 s | no |
| 3-travel-mt42 | stopped by the server watchdog at 01:18:21, tick over 60 s | no |

## Notes from the PC

- Jar `b5c5f5b68acb`, CI run 52896656125. 6 GB heap, content mods, ownershipAudit = "demote". Runner scripts from main at `57bde2a`. No averages exist, because no run finished its measuring time.
- **Background load:** a modded game client was open on this PC (about 5 of 16 threads in a sample at 01:09, about 10 at 01:18). The mt.40 and mt.41 travel runs in q47 and q48 had no such load, and this entry has no other build to compare with. So these runs do not show whether mt.42 or the load caused the crashes.
- **What the server thread did:** in all three reports it is running the benchmark's queued teleport commands from `DedicatedServer.handleConsoleInputs`. In runs 2 and 3 it waits in `ServerChunkCache.getChunkBlocking` below `Entity.setOnGround` > `Level.findSupportingBlock` > Lithium's `ChunkAwareBlockCollisionSweeper`. In run 1 it is in `CommandResponseTracker.track`, between two teleports.
- **Not a full stop:** the C2ME chunk workers shown are running, mostly in terrain generation, and in runs 1 and 2 further teleports finished about 10 seconds after the watchdog's report.
- No `Whale` frame appears in any slow-tick line of these three runs. The lines are in `slow-ticks.txt` for each run; the server thread is in `crash-excerpt.txt`.
- No serial fallback, race or region worker error line in the three consoles.
- Run 4, the 90-minute spread run on mt.42, started at 01:18 with the game client still open.
