# q66

Written by run_entry.py at 2027-01-01T01:11:01+00:00 (UTC). Raw numbers only; no analysis.

| run | build | jar | started (UTC) | scenario | avg ms | p50 | p95 | p99 | sprint TPS | CPU load avg (min-max) | crash | races/serial | WARN/ERROR | clean save |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| 1-spread-six-cores | mt23 | d7ef7254dd5a | 2027-01-01T00:43 | spread | 40.65 | 39.38 | 53.61 | 60.65 | - | 50% (16-72) | no | 0 | 374 | True |
| 2-spread-six-cores | mt23 | d7ef7254dd5a | 2027-01-01T00:57 | spread | 41.01 | 39.82 | 54.07 | 60.76 | - | 51% (14-74) | no | 0 | 378 | True |

## Notes from the PC

- Scripts at `518647e`. No game open; other programs used at most 0.4 of 16 threads (`other-programs-load.txt`). Both runs used `--cpus 12 --xmx 6G`.
- Both runs ended by themselves with a clean save and exit code 0, 6 s each from "Stopping the server" to "All dimensions are saved". No race, serial fallback, `OutOfMemoryError`, freeze or stall file, and no `Detected setBlock in a far chunk` or answered self-wait line.
- Tick time in the first and last tenth of the measured time: 39.24 and 43.47 ms in run 1, 39.66 and 42.81 ms in run 2.
- Same build with 8 cores and 8 GB (q63): 35.63 and 36.68 ms.
- "Can't keep up" lines: 5 and 7, all in the first 2 min 5 s after the server was ready.
- Heap (limit 6 GB), lowest value after a young collection in each 2 minutes from minute 2 to minute 14: run 1 2759, 3661, 3960, 4108, 4154, 4467 MB; run 2 2710, 3569, 3889, 4128, 4239, 4448 MB. It was still rising when the runs ended. In q64 (8 GB) it levelled off at about 5.0 GB after 20 minutes. No 6 GB run of this 1.20.1 pack has been longer than 14 minutes.
- The only full collection in each run is the `System.gc()` that is the last line of the GC log (710 and 716 ms). The longest other pause was 76 ms (run 1).
