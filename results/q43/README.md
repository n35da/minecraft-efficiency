# q43

Written by run_entry.py at 2026-12-30T14:03:52+00:00 (UTC). Raw numbers only; no analysis.

| run | build | jar | started (UTC) | scenario | avg ms | p50 | p95 | p99 | sprint TPS | CPU load avg (min-max) | crash | races/serial | WARN/ERROR | clean save |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| 1-travel-mt38 | mt38 | f205c792abb4 | 2026-12-30T12:24 | travel | 15.55 | 13.31 | 24.55 | 127.4 | - | 71% (9-87) | no | 0 | 59 | True |
| 2-travel-mt37 | mt37 | 0b493f62fd39 | 2026-12-30T12:36 | travel | 15.28 | 13.38 | 25.92 | 80.49 | - | 65% (6-82) | no | 0 | 59 | True |
| 3-travel-mt38 | mt38 | f205c792abb4 | 2026-12-30T12:47 | travel | 14.8 | 13.02 | 24.02 | 82.55 | - | 67% (9-84) | no | 0 | 59 | True |
| 4-travel-mt37 | mt37 | 0b493f62fd39 | 2026-12-30T12:59 | travel | 15.82 | 13.36 | 26.88 | 128.56 | - | 70% (16-85) | no | 0 | 55 | True |
| 5-spread-mt38 | mt38 | f205c792abb4 | 2026-12-30T13:11 | spread | 14.59 | 13.84 | 20.25 | 40.17 | - | 27% (10-78) | no | 0 | 13 | True |
| 6-spread-mt37 | mt37 | 0b493f62fd39 | 2026-12-30T13:24 | spread | 14.59 | 13.87 | 20.04 | 36.43 | - | 27% (9-84) | no | 0 | 13 | True |
| 7-spread-mt38 | mt38 | f205c792abb4 | 2026-12-30T13:37 | spread | 14.22 | 13.45 | 19.85 | 38.15 | - | 27% (8-98) | no | 0 | 13 | True |
| 8-spread-mt37 | mt37 | 0b493f62fd39 | 2026-12-30T13:50 | spread | 14.46 | 13.68 | 20.16 | 35.91 | - | 28% (8-84) | no | 0 | 13 | True |

Notes from the PC:
- Heap 6 GB, content mods, `ownershipAudit = "demote"`, scripts at `124f26b`. All eight runs finished before noon; none was skipped.
- Mean of the two runs, mt.38 against mt.37. Travel: average tick 15.18 against 15.55 ms, p95 24.29 against 26.40 ms. Spread: average tick 14.41 against 14.53 ms, p95 20.05 against 20.10 ms, p99 39.16 against 36.17 ms. The average ticks of the two builds overlap in both scenarios.
- The "worker chunk cache" line is in `reports.txt` of all four mt.38 runs: 94% hits in each.
- Each travel run logged one "Can't keep up" line 1 to 2 minutes after its start (3.1 to 4.5 s behind), on both builds. No spread run did.
- mt.37 spread is 14.46 and 14.59 ms here against 17.31 to 18.13 ms in q40 with the same jar. CPU load was lower (27-28% against 37-40%), and q40 also had a sprint after the measurement. Compare builds only within one entry.
