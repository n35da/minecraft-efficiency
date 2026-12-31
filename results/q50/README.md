# q50

Written by run_entry.py at 2026-12-31T06:07:47+00:00 (UTC). Raw numbers only; no analysis.

| run | build | jar | started (UTC) | scenario | avg ms | p50 | p95 | p99 | sprint TPS | CPU load avg (min-max) | crash | races/serial | WARN/ERROR | clean save |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| 1-crowded-6core | mt41 | 7392da2cd6b4 | 2026-12-31T05:52 | crowded | 17.29 | 12.66 | 40.1 | 173.97 | 92 | 65% (33-96) | no | 0 | 15 | True |

## Notes from the PC

- mt.41 limited to 12 of the 16 threads (6 cores), 10 region worker threads. 6 GB heap, content mods, ownershipAudit = "demote". Runner scripts from main at `57bde2a`.
- **Background load:** a modded game client was open on this PC during the run (about 11 of 16 threads in a 10-second sample taken before q49). The run is not usable for speed.
- Two "Can't keep up" lines: 2896 ms at 00:53:16 local, during the start, and 2991 ms at 00:59:53.
- "waited for loading chunks": 0 entity ticks, 0 gave up.
- No crash, serial fallback, race or region worker error line; clean save.
