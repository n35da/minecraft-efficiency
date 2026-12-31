# q49

Written by run_entry.py at 2026-12-31T05:52:39+00:00 (UTC). Raw numbers only; no analysis.

| run | build | jar | started (UTC) | scenario | avg ms | p50 | p95 | p99 | sprint TPS | CPU load avg (min-max) | crash | races/serial | WARN/ERROR | clean save |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| 1-spread-mt41 | mt41 | 7392da2cd6b4 | 2026-12-31T04:31 | spread | 29.85 | 26.69 | 54.32 | 106.01 | - | 77% (41-99) | no | 0 | 36 | True |
| 2-spread-mt39 | mt39 | df883e15786f | 2026-12-31T04:45 | spread | 30.02 | 26.11 | 57.91 | 121.43 | - | 76% (54-100) | no | 0 | 28 | True |
| 3-spread-mt41 | mt41 | 7392da2cd6b4 | 2026-12-31T04:58 | spread | 23.3 | 21.34 | 37.91 | 70.9 | - | 68% (41-99) | no | 0 | 44 | True |
| 4-spread-mt39 | mt39 | df883e15786f | 2026-12-31T05:12 | spread | 21.42 | 19.56 | 33.56 | 73.25 | - | 57% (32-96) | no | 0 | 17 | True |
| 5-spread-mt41 | mt41 | 7392da2cd6b4 | 2026-12-31T05:26 | spread | 25.04 | 21.97 | 44.72 | 96.34 | - | 61% (42-99) | no | 0 | 19 | True |
| 6-spread-mt39 | mt39 | df883e15786f | 2026-12-31T05:39 | spread | 28.12 | 23.22 | 54.71 | 184.09 | - | 67% (32-100) | no | 0 | 24 | True |

## Notes from the PC

- 6 GB heap, content mods, ownershipAudit = "demote". Runner scripts from main at `94de5a4`.
- **Background load:** a modded game client was open on this PC during all six runs (about 11 of 16 threads in a 10-second sample taken before this entry). The runs are not usable for speed. For the record, the means are 26.06 ms on mt.41 and 26.52 ms on mt.39, with single runs from 21.42 to 30.02 ms.
- **Longest tick, run 3 (mt.41):** "Running 19967ms or 399 ticks behind" at 00:00:19 local. The slow-tick lines from 23:59:55 to 23:59:58 show Naturalist's `Whale.aiStep` > `Whale.isPartAboveWater` > `Level.getFluidState` waiting in `ServerChunkCache.getChunkBlocking`. There are no slow-tick lines between 23:59:58 and 00:00:16, so what filled the rest of that time is not shown.
- "Can't keep up" lines per run, in order: 5, 3, 6, 0, 2, 4. Those in runs 1 and 3 come mostly in the first two minutes.
- "waited for loading chunks" lines on mt.41: run 1 20 entity ticks, 0 gave up; run 3 198, 2 gave up; run 5 47, 0 gave up.
- No crash, serial fallback, race or region worker error line in any console; all six saved cleanly.
