# q41

Written by run_entry.py at 2026-12-30T11:49:34+00:00 (UTC). Raw numbers only; no analysis.

| run | build | jar | started (UTC) | scenario | avg ms | p50 | p95 | p99 | sprint TPS | CPU load avg (min-max) | crash | races/serial | WARN/ERROR | clean save |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| 1-travel-profile | mt37 | 0b493f62fd39 | 2026-12-30T11:37 | travel | 15.29 | 13.36 | 24.94 | 85.65 | - | 73% (19-99) | no | 0 | 55 | True |

Notes from the PC:
- Heap 6 GB, content mods, `ownershipAudit = "demote"`, scripts at `bc970d2` for the profile summary and `83a8a4f` for the run.
- The profiler was on for the whole measurement, so the tick times are not comparable with q39.
- `run_entry.py` did not write the profile summary: it looks in `<server_dir>/spark`, but spark saves to `<server_dir>/config/spark` here. I made `spark-summary-profile-2026-12-30_06.49.00.txt` afterwards with `tools/players/spark_summary.py` on the profile this run saved (its name and time are in the run's console log). The same will happen to q42 and later profile runs until the folder is changed.
- spark logged that async-profiler is not supported on Windows, so this profile comes from its built-in Java sampler.
