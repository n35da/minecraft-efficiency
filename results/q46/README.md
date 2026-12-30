# q46

Written by run_entry.py at 2026-12-30T17:25:55+00:00 (UTC). Raw numbers only; no analysis.

| run | build | jar | started (UTC) | scenario | avg ms | p50 | p95 | p99 | sprint TPS | CPU load avg (min-max) | crash | races/serial | WARN/ERROR | clean save |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| 1-spread-soak-90 | mt39 | df883e15786f | 2026-12-30T15:52 | spread | 13.96 | 13.39 | 18.78 | 30.76 | 72 | 24% (6-77) | no | 0 | 16 | True |

Notes from the PC:
- Heap 6 GB, content mods, `ownershipAudit = "demote"`, scripts at `56afe98`. Ran 10:52 to 12:26 local time.
- Average tick 14.67 ms in the first tenth of the samples and 13.75 ms in the last tenth. Sprint of 1200 ticks at 72 ticks per second. No "Can't keep up" line.
- Memory: `heap-after-gc.txt` in the run folder (made here from the JVM's GC log). The lowest heap after a collection stays between 2.41 and 2.44 GB from minute 20 to the end. No full collection. One allocation evacuation failure, a 53 ms pause, during the save at shutdown (12:25:53); q36 had one at the same point.
- Two "slow tick" lines: 1.0 s during setup (blocking chunk load) and 1.2 s during the save at shutdown. None during the measurement.
- Worker chunk cache: 94.3% hits.
