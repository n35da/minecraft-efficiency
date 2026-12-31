# q47

Written by run_entry.py at 2026-12-31T02:26:25+00:00 (UTC). Raw numbers only; no analysis.

| run | build | jar | started (UTC) | scenario | avg ms | p50 | p95 | p99 | sprint TPS | CPU load avg (min-max) | crash | races/serial | WARN/ERROR | clean save |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| 1-travel-mt40 | mt40 | b95c715bcc06 | 2026-12-31T01:15 | travel | 15.08 | 13.17 | 25.61 | 84.6 | - | 75% (20-96) | no | 0 | 61 | True |
| 2-travel-mt39 | mt39 | df883e15786f | 2026-12-31T01:27 | travel | 14.41 | 12.69 | 23.38 | 81.98 | - | 70% (18-87) | no | 0 | 60 | True |
| 3-travel-mt40 | mt40 | b95c715bcc06 | 2026-12-31T01:39 | travel | 15.31 | 12.9 | 26.0 | 127.8 | - | 73% (24-92) | no | 0 | 60 | True |
| 4-travel-mt39 | mt39 | df883e15786f | 2026-12-31T01:51 | travel | 15.04 | 13.25 | 24.45 | 87.16 | - | 73% (20-92) | no | 0 | 61 | True |
| 5-travel-mt40 | mt40 | b95c715bcc06 | 2026-12-31T02:02 | travel | 15.03 | 13.12 | 25.37 | 85.09 | - | 70% (9-90) | no | 0 | 61 | True |
| 6-travel-mt39 | mt39 | df883e15786f | 2026-12-31T02:14 | travel | 14.72 | 13.03 | 23.75 | 77.57 | - | 71% (16-95) | no | 0 | 60 | True |

Notes from the PC:
- Heap 6 GB, content mods, `ownershipAudit = "demote"`, scripts at `865d153`. Replaces the partial push of run 1 (`be8b18e`).
- Mean of the three runs, mt.40 against mt.39: average tick 15.14 against 14.72 ms, p95 25.66 against 23.86 ms, p99 99.16 against 82.24 ms. The average ticks overlap by 0.01 ms (15.03 against 15.04).
- The long tick came in all six runs ("Can't keep up" lines): mt.40 4698, 3923 and 4435 ms behind; mt.39 3324, 5074 and 3375 ms behind.
- mt.40: the server thread waits inside `ServerChunkCache.getChunkFuture` > `managedBlock`, called from `tessellate$waitInsteadOfBlocking`. mt.39: inside `getChunkBlocking`. `Whale.aiStep` is in the captured path in every run.
- "waited for loading chunks" on mt.40: 239, 234 and 215 entity ticks, 0 gave up.
