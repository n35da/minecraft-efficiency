# q54

Written by run_entry.py at 2026-12-31T10:33:50+00:00 (UTC). Raw numbers only; no analysis.

| run | build | jar | started (UTC) | scenario | avg ms | p50 | p95 | p99 | sprint TPS | CPU load avg (min-max) | crash | races/serial | WARN/ERROR | clean save |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| 1-crowded | mt2 | 3f94aa01c84d | 2026-12-31T10:03 | crowded | 20.4 | 19.86 | 26.73 | 32.3 | 50 | 26% (16-50) | no | 0 | 370 | True |
| 2-spread | mt2 | 3f94aa01c84d | 2026-12-31T10:13 | spread | 45.13 | 43.95 | 60.03 | 68.89 | 16 | 47% (11-88) | no | 0 | 381 | False |
| 3-travel | mt2 | 3f94aa01c84d | 2026-12-31T10:26 | travel | 14.03 | 12.6 | 23.5 | 34.53 | - | 69% (17-94) | no | 0 | 435 | True |

## Notes from the PC

- Setup: scripts at `87a3894`, worked on the first try, 04:50 to 05:03 local. One download timed out twice and then succeeded; the cut-short twigs jar was fetched again. The terrain was ready around all 17 places. 299 server mods from the pack, 303 jars in each run. Main lines in `setup-lines.txt`.
- Java 17.0.21.1, 8 GB heap, jar `3f94aa01c84d`. No game was open; other programs used about 1 to 3 of 16 threads (`other-programs-load.txt`). Mod only, so these numbers do not show whether the mod helps.
- **Run 2 (spread) failed while stopping, after its measurements were done.** `stop` was sent at 05:23:19. At 05:23:25, during "Saving worlds", two `Worker-Main` threads threw `java.lang.OutOfMemoryError: Java heap space` in the lighting code. The server thread then waited in `MinecraftServer.method_16208` for over 30 s, the stop timed out, and the server was killed, so the world was not saved cleanly. The table's "crash: no" does not cover this.
- Right before each of those errors the JVM printed "Retried waiting for GCLocker too often allocating 262147 words". The last full collection freed the heap from 8150 to 3823 MB, so the heap was not full of live data. Excerpt in `out-of-memory-excerpt.txt`, all threads in the stall file.
- Before the stop, the heap in run 2 never held more than 5.3 GB after a young collection; it rose to 8.15 GB within seconds during the shutdown save. Runs 1 and 3 have no such error and saved cleanly.
- **Speed of spread:** 45.13 ms average, close to the 50 ms limit, p95 60.03; the 600-tick sprint ran at 16 TPS.
- "Can't keep up" lines: 1, 9 and 5 for runs 1 to 3; the longest is 5251 ms.
- Throttled region ticks: 0 in all three runs, also in travel, where throttling was on.
- No serial fallback, race or region worker error line in any of the three consoles.
