# q38

Written by run_entry.py at 2026-12-30T09:36:37+00:00 (UTC). Raw numbers only; no analysis.

| run | build | jar | started (UTC) | scenario | avg ms | p50 | p95 | p99 | sprint TPS | CPU load avg (min-max) | crash | races/serial | WARN/ERROR | clean save |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| 1-mt36 | mt36 | 000918bda0e7 | 2026-12-30T08:37 | crowded | 8.67 | 8.39 | 10.95 | 18.99 | 122 | 19% (10-55) | no | 0 | 8 | True |
| 2-mt35 | mt35 | 642d46d5a621 | 2026-12-30T08:52 | crowded | 9.04 | 8.7 | 11.46 | 19.93 | 103 | 25% (11-62) | no | 0 | 8 | True |
| 3-mt36 | mt36 | 000918bda0e7 | 2026-12-30T09:07 | crowded | 8.94 | 8.6 | 11.41 | 18.64 | 110 | 28% (16-49) | no | 0 | 8 | True |
| 4-mt35 | mt35 | 642d46d5a621 | 2026-12-30T09:21 | crowded | 8.66 | 8.31 | 11.19 | 20.11 | 107 | 18% (7-54) | no | 0 | 8 | True |

Notes from the PC:
- Heap 6 GB, content mods, `ownershipAudit = "demote"`, scripts at `933432a`.
- All four server logs say `affinity: pinned to logical processors 0-11`. On this CPU (8 cores, 16 threads) those are the first 6 cores.
- The CPU load column covers the whole PC, not only those 6 cores.
