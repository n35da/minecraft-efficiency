# q48

Written by run_entry.py at 2026-12-31T04:31:14+00:00 (UTC). Raw numbers only; no analysis.

| run | build | jar | started (UTC) | scenario | avg ms | p50 | p95 | p99 | sprint TPS | CPU load avg (min-max) | crash | races/serial | WARN/ERROR | clean save |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| 1-travel-mt41 | mt41 | 7392da2cd6b4 | 2026-12-31T02:26 | travel | 14.37 | 12.82 | 22.86 | 77.29 | - | 73% (22-89) | no | 0 | 53 | True |
| 2-travel-mt41 | mt41 | 7392da2cd6b4 | 2026-12-31T02:38 | travel | 14.64 | 12.45 | 21.86 | 139.0 | - | 70% (18-89) | no | 0 | 61 | True |
| 3-travel-mt41 | mt41 | 7392da2cd6b4 | 2026-12-31T02:50 | travel | 14.65 | 12.83 | 23.64 | 85.57 | - | 73% (21-93) | no | 0 | 56 | True |
| 4-crowded-mt41 | mt41 | 7392da2cd6b4 | 2026-12-31T03:01 | crowded | 7.6 | 7.18 | 10.48 | 19.21 | 125 | 19% (14-55) | no | 0 | 9 | True |
| 5-crowded-mt39 | mt39 | df883e15786f | 2026-12-31T03:16 | crowded | 7.39 | 6.88 | 10.52 | 22.46 | 129 | 19% (12-71) | no | 0 | 9 | True |
| 6-crowded-mt41 | mt41 | 7392da2cd6b4 | 2026-12-31T03:31 | crowded | 8.98 | 8.53 | 11.8 | 27.51 | 124 | 23% (11-68) | no | 0 | 9 | True |
| 7-crowded-mt39 | mt39 | df883e15786f | 2026-12-31T03:46 | crowded | 10.02 | 9.57 | 13.07 | 27.4 | 110 | 30% (11-88) | no | 0 | 9 | True |
| 8-crowded-mt41 | mt41 | 7392da2cd6b4 | 2026-12-31T04:01 | crowded | 10.94 | 10.08 | 15.26 | 52.93 | 70 | 39% (16-96) | no | 0 | 11 | True |
| 9-crowded-mt39 | mt39 | df883e15786f | 2026-12-31T04:16 | crowded | 17.16 | 13.29 | 37.92 | 147.15 | 49 | 77% (31-99) | no | 0 | 12 | True |

## Notes from the PC

- 6 GB heap, content mods, ownershipAudit = "demote". Runner scripts from main at `4124ef8`. This replaces the partial results pushed in `0c24018`.
- **Background load:** a modded game client was started on this PC at 23:02 local (04:02 UTC), about one minute into run 8, and stayed open through run 9. A 10-second sample during run 9 showed it using about 11 of 16 threads. Runs 8 and 9 are not usable for speed. Runs 6 and 7 were also slower than 4 and 5, with a higher CPU load; no cause was found for those. Only runs 4 and 5 look undisturbed, one per build: 7.60 ms on mt.41, 7.39 ms on mt.39.
- **Long travel tick on mt.41:** gone in runs 1 and 3, still there in run 2 ("Running 5495ms or 109 ticks behind" at 21:39:48, about the same time after the start as in q47). The stack is again Naturalist's `Whale.aiStep` > `Whale.isPartAboveWater` > `Level.getFluidState`, now waiting in `ServerChunkCache.getChunkBlocking`.
- "waited for loading chunks" lines: run 1 728 entity ticks, 0 gave up; run 2 913, 2 gave up; run 3 527, 0 gave up; crowded runs on mt.41 0 and 0.
- Run 8 also had one "Running 2520ms or 50 ticks behind" at 23:12:20, with the game client open.
- Travel means on mt.41: 14.55 ms, p95 22.79, p99 100.62.
- No crash, serial fallback, race or region worker error line in any of the nine consoles; all nine saved cleanly.
