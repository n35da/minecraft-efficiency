# q35

Written by run_entry.py at 2026-12-30T05:34:24+00:00 (UTC). Raw numbers only; no analysis.

| run | build | jar | started (UTC) | scenario | avg ms | p50 | p95 | p99 | sprint TPS | CPU load avg (min-max) | crash | races/serial | WARN/ERROR | clean save |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| 1-mt34 | mt34 | 9040ac3cfab2 | 2026-12-30T03:30 | travel | 16.53 | 14.62 | 28.17 | 82.89 | - | 80% (16-97) | no | 0 | 51 | True |
| 2-mt35 | mt35 | 642d46d5a621 | 2026-12-30T03:42 | travel | 15.97 | 14.2 | 25.19 | 78.87 | - | 79% (22-98) | no | 0 | 54 | True |
| 3-mt34 | mt34 | 9040ac3cfab2 | 2026-12-30T03:54 | travel | 16.36 | 14.44 | 26.94 | 81.84 | - | 79% (25-98) | no | 0 | 54 | True |
| 4-mt35 | mt35 | 642d46d5a621 | 2026-12-30T04:06 | travel | 15.18 | 13.41 | 24.86 | 78.47 | - | 82% (12-98) | no | 0 | 51 | True |
| 5-mt34 | mt34 | 9040ac3cfab2 | 2026-12-30T04:17 | travel | 16.33 | 14.37 | 26.73 | 83.53 | - | 81% (18-100) | no | 0 | 57 | True |
| 6-mt35 | mt35 | 642d46d5a621 | 2026-12-30T05:22 | travel | 15.9 | 14.1 | 26.07 | 81.63 | - | 73% (25-92) | no | 0 | 61 | True |

Notes from the PC:
- Run with `run_entry.py` through a local runner block holding q35's parameters. Heap 6 GB, content mods, `ownershipAudit = "demote"`, scripts at `a4bf1a9`.
- Run 6 was stopped about 3 minutes in for a requested pause and restarted from the beginning 50 minutes later. The table shows only the full run. Runs 1 to 5 were not affected.
