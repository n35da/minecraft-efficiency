# q36

Written by run_entry.py at 2026-12-30T07:08:11+00:00 (UTC). Raw numbers only; no analysis.

| run | build | jar | started (UTC) | scenario | avg ms | p50 | p95 | p99 | sprint TPS | CPU load avg (min-max) | crash | races/serial | WARN/ERROR | clean save |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| 1-mt35 | mt35 | 642d46d5a621 | 2026-12-30T05:34 | spread | 17.29 | 16.79 | 22.47 | 35.56 | 61 | 30% (12-90) | no | 0 | 13 | True |

Notes from the PC:
- Run with `run_entry.py` through a local runner block holding q36's parameters. Heap 6 GB, content mods, `ownershipAudit = "demote"`, scripts at `a4bf1a9`.
- `heap-after-gc.txt` is added from the JVM's GC log, because the entry asks for memory over time.
