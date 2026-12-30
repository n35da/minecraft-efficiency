# q44

Written by run_entry.py at 2026-12-30T15:09:55+00:00 (UTC). Raw numbers only; no analysis.

| run | build | jar | started (UTC) | scenario | avg ms | p50 | p95 | p99 | sprint TPS | CPU load avg (min-max) | crash | races/serial | WARN/ERROR | clean save |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| 1-spread-soak | mt38 | f205c792abb4 | 2026-12-30T14:06 | spread | 13.95 | 13.36 | 18.89 | 30.92 | 73 | 24% (7-78) | no | 0 | 13 | True |

Notes from the PC:
- Heap 6 GB, content mods, `ownershipAudit = "demote"`, scripts at `aa2d737`.
- Average tick 14.39 ms in the first tenth of the samples and 13.49 ms in the last tenth. No "Can't keep up" line.
- Memory: `heap-after-gc.txt` in the run folder (made here from the JVM's GC log). The lowest heap after a collection stays between 2.41 and 2.45 GB from minute 15 to the end. No full collection and no allocation evacuation failure; longest pause after the first five minutes 36 ms.
- Worker chunk cache: 94.4% hits.
- `--sprint` counts ticks, so the sprint was 600 ticks (8 seconds), not the 10 minutes the entry describes. The high-speed part of this soak was therefore short.
