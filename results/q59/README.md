# q59

Written by run_entry.py at 2026-12-31T17:51:13+00:00 (UTC). Raw numbers only; no analysis.

| run | build | jar | started (UTC) | scenario | avg ms | p50 | p95 | p99 | sprint TPS | CPU load avg (min-max) | crash | races/serial | WARN/ERROR | clean save |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| 1-spread | mt19 | 5fa88466a712 | 2026-12-31T16:48 | spread | 43.19 | 42.18 | 55.23 | 61.52 | - | 49% (9-76) | no | 0 | 383 | True |
| 2-crowded | mt19 | 5fa88466a712 | 2026-12-31T17:07 | crowded | 17.58 | 17.14 | 23.33 | 29.79 | - | 15% (4-50) | no | 0 | 371 | True |
| 3-spread | mt19 | 5fa88466a712 | 2026-12-31T17:17 | spread | 43.21 | 42.37 | 54.92 | 61.2 | - | 49% (4-72) | no | 0 | 376 | True |
| 4-travel | mt19 | 5fa88466a712 | 2026-12-31T17:35 | travel | 10.42 | 9.14 | 18.56 | 28.73 | - | 49% (2-86) | no | 0 | 481 | False |

## Notes from the PC

- Scripts at `a7b86b8`. No game open; other programs used at most 0.9 of 16 threads, 0.2 or less during run 4's freeze (`other-programs-load.txt`).
- No race, serial fallback or `OutOfMemoryError` in any run. Runs 1 to 3 stopped cleanly, 6, 0 and 5 s from "Stopping the server" to "All dimensions are saved".
- **Run 4 (travel, mt.19): the server froze for good at about 12:47:58 local, before `stop` was sent, and was killed.** The measurement had just ended (10.42 ms average). The server thread's last console line is from 12:47:56. It never took the `stop` command: "Stopping the server" and "Saving worlds" are not in the console, so the world was not saved. The script killed it after 180 s.
- Where it waited, 30 s in (`4-travel/tessellate-stall-20261231-124828.txt`): the server thread is in `ServerChunkCache.getChunkBlocking` (`class_3215`), called from `lithium$lambda$getChunkOffThread$0`, a chunk request that another thread handed to the server thread, run from the main chunk task queue between ticks. The slow-tick lines at 12:47:59 to 12:48:02 show the same wait.
- In that file the 14 `tessellate-region` threads, the `Worker-Main` threads and both ForkJoinPools (5 and 6) are all idle, so no thread shown was working on the chunk. The file does not say which thread asked for it.
- One second before the freeze a terrain thread logged `Skipped emitting ENTITY_MOUNT game event for entity ZombieNautilus[...] as it would cause deadlock` (`4-travel/freeze-excerpt.txt`). **Correction after q60: this was the right lead.** Its position is in chunk -736 15, the chunk that q60's runs report as asked for while it was being made. The first version of this note called it a weak lead, because the same kind of line is in every 1.20.1 travel run so far (6 to 26 times each in q54 and q56 to q58, 45 times here), and none of those froze.
- The new thread dump on slow stops did not work here: `no jstack next to ...\java.exe; skipping thread dumps`. The Java 17 download is a JRE, which has no `jstack`, so the 30 s stall file is the only dump.
- "Can't keep up" lines: 7, 2, 7, 3 for runs 1 to 4.
