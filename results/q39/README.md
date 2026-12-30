# q39

Written by run_entry.py at 2026-12-30T10:15:01+00:00 (UTC). Raw numbers only; no analysis.

| run | build | jar | started (UTC) | scenario | avg ms | p50 | p95 | p99 | sprint TPS | CPU load avg (min-max) | crash | races/serial | WARN/ERROR | clean save |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| 1-travel | mt37 | 0b493f62fd39 | 2026-12-30T09:36 | travel | 14.78 | 13.15 | 24.4 | 74.67 | - | 77% (24-92) | no | 0 | 52 | True |
| 2-crowded | mt37 | 0b493f62fd39 | 2026-12-30T09:48 | crowded | 9.03 | 8.63 | 11.73 | 18.58 | 113 | 26% (18-40) | no | 0 | 8 | True |
| 3-travel | mt37 | 0b493f62fd39 | 2026-12-30T10:03 | travel | 15.12 | 13.36 | 24.63 | 78.64 | - | 76% (26-96) | no | 0 | 52 | True |

Notes from the PC:
- Heap 6 GB, content mods, `ownershipAudit = "demote"`, scripts at `e1cfb60`.
