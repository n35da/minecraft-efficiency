# q64

Written by run_entry.py at 2026-12-31T23:36:38+00:00 (UTC). Raw numbers only; no analysis.

| run | build | jar | started (UTC) | scenario | avg ms | p50 | p95 | p99 | sprint TPS | CPU load avg (min-max) | crash | races/serial | WARN/ERROR | clean save |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| 1-spread-soak | mt23 | d7ef7254dd5a | 2026-12-31T22:02 | spread | 38.54 | 37.48 | 49.26 | 55.45 | - | 51% (19-89) | no | 0 | 409 | True |

## Notes from the PC

- Scripts at `518647e`. No game open; other programs used at most 0.7 of 16 threads (`other-programs-load.txt`).
- The run went to its end: 17:02 to 18:36 local. No race, serial fallback, `OutOfMemoryError`, freeze or stall file, and no answered self-wait line.
- Stop: 5 s from "Stopping the server" to "All dimensions are saved", clean save, exit code 0.
- Tick time: 35.58 ms in the first tenth of the measured time, 35.24 ms in the last tenth.
- Heap: the lowest value after a young collection was 4.2 GB in minutes 10 to 20 and stayed between 4.9 and 5.0 GB in every 10 minutes from minute 20 to the end (limit 8 GB). The only full collection is a `System.gc()` at 5624 s, during the stop: 5667 MB to 4021 MB, 759 ms. The longest other pause was 58 ms.
- "Can't keep up" lines: 5, all between 17:03:35 and 17:05:10. The stall watchdog's slow-tick lines are from the first two minutes and from the stop only.
- `Detected setBlock in a far chunk` lines: 15. Each line names the feature being generated; causes were not looked into.

| local time | chunk | feature | lines |
|---|---|---|---|
| 17:21:52 | [14, 124] | `minecraft:trees_jungle` | 1 |
| 17:21:52 | [15, 126] | `minecraft:trees_jungle` | 7 |
| 17:22:32 | [-79, -40] | `spelunkery:large_lapis_vein` | 4 |
| 18:29:46 | [139, 4] | `minecraft:trees_jungle_extra` | 2 |
| 18:36:08 | [121, 3] | `minecraft:trees_jungle` | 1 |

- q64 had no crash, freeze or race, so q65 was started right after it.
