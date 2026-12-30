# q42

Written by run_entry.py at 2026-12-30T12:03:20+00:00 (UTC). Raw numbers only; no analysis.

| run | build | jar | started (UTC) | scenario | avg ms | p50 | p95 | p99 | sprint TPS | CPU load avg (min-max) | crash | races/serial | WARN/ERROR | clean save |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| 1-spread-profile | mt37 | 0b493f62fd39 | 2026-12-30T11:49 | spread | 17.29 | 16.51 | 23.33 | 46.97 | - | 35% (15-79) | no | 0 | 13 | True |

Notes from the PC:
- Heap 6 GB, content mods, `ownershipAudit = "demote"`, scripts at `bc970d2`.
- The profiler was on for the whole measurement, so the tick times are not comparable with q40.
- This run started before the folder fix in `98196c6`, so I made `spark-summary-profile-2026-12-30_07.02.43.txt` afterwards with `tools/players/spark_summary.py` on the profile this run saved (its name and time are in the run's console log).
