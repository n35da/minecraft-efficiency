# q37

Written by run_entry.py at 2026-12-30T08:37:24+00:00 (UTC). Raw numbers only; no analysis.

| run | build | jar | started (UTC) | scenario | avg ms | p50 | p95 | p99 | sprint TPS | CPU load avg (min-max) | crash | races/serial | WARN/ERROR | clean save |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| 1-mt35 | mt35 | 642d46d5a621 | 2026-12-30T07:08 | crowded | 7.45 | 7.02 | 10.49 | 16.97 | 133 | 11% (4-64) | no | 0 | 8 | True |
| 2-mt36 | mt36 | 000918bda0e7 | 2026-12-30T07:23 | crowded | 8.85 | 8.46 | 11.63 | 19.43 | 124 | 21% (4-86) | no | 0 | 8 | True |
| 3-mt35 | mt35 | 642d46d5a621 | 2026-12-30T07:38 | crowded | 9.87 | 9.54 | 12.45 | 20.11 | 105 | 28% (12-81) | no | 0 | 8 | True |
| 4-mt36 | mt36 | 000918bda0e7 | 2026-12-30T07:52 | crowded | 10.06 | 9.8 | 12.44 | 20.03 | 110 | 29% (19-67) | no | 0 | 9 | True |
| 5-mt35 | mt35 | 642d46d5a621 | 2026-12-30T08:07 | crowded | 10.46 | 10.13 | 13.09 | 21.64 | 90 | 34% (20-77) | no | 0 | 8 | True |
| 6-mt36 | mt36 | 000918bda0e7 | 2026-12-30T08:22 | crowded | 8.37 | 8.21 | 10.3 | 13.55 | 111 | 23% (10-96) | no | 0 | 9 | True |

Notes from the PC:
- Heap 6 GB, content mods, `ownershipAudit = "demote"`, scripts at `933432a`.
- The PC's load differed a lot between runs (11% to 34% on average), and the tick times rise and fall with it.
