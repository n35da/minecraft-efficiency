# q62

Written by run_entry.py at 2026-12-31T21:21:25+00:00 (UTC). Raw numbers only; no analysis.

| run | build | jar | started (UTC) | scenario | avg ms | p50 | p95 | p99 | sprint TPS | CPU load avg (min-max) | crash | races/serial | WARN/ERROR | clean save |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| 1-crowded-without | mt21 | 15567843b211 | 2026-12-31T20:42 | crowded | 19.43 | 19.02 | 26.81 | 33.46 | - | 18% (8-44) | no | 0 | 343 | True |
| 2-spread-without | mt21 | 15567843b211 | 2026-12-31T20:52 | spread | 97.01 | 92.4 | 127.71 | 138.53 | - | 20% (10-63) | no | 0 | 358 | True |
| 3-travel-without | mt21 | 15567843b211 | 2026-12-31T21:06 | travel | 19.18 | 18.01 | 28.37 | 38.7 | - | 50% (2-91) | no | 0 | 424 | False |

## Notes from the PC

- The owner said yes on the PC to this one baseline. Scripts at `2923ed3`. No game open; other programs used at most 0.5 of 16 threads (`other-programs-load.txt`).
- **Tessellate was not loaded in any run:** it is not in the three mod lists (302 mods each), and the word does not occur in the three consoles. The table shows build `mt21` only because the runner wants a name.
- **Run 2 (spread) could not keep 20 TPS without the mod:** 97.01 ms average, about 10.3 TPS, 26 "Can't keep up" lines.
- **Run 3 (travel): the server froze for good at 16:17:39 local and was killed after `stop`; the world was not saved.** The last console line from the game is `Skipped emitting ENTITY_MOUNT game event for entity ZombieNautilus[...] x=-11775.14, y=7.00, z=246.98 ... as it would cause deadlock`. In q59's run 4 (mt.19) that line, with the same position, came one second before the freeze, and q60 reported the same chunk (-736 15) as asked for while it was being made. So the pack freezes there without Tessellate too. There is no thread dump for this run: the stall file is made by Tessellate, and this Java has no `jstack`. See `3-travel-without/freeze-excerpt.txt`.
- Run 3's tick times are from before the freeze.
- Runs 1 and 2 stopped cleanly, 0 and 20 s from "Stopping the server" to "All dimensions are saved". No `OutOfMemoryError`.
- For comparison, same scripts, world, players and Java options, other times of the day:

| scenario | without Tessellate (q62) | mt.21 (q60, q61) |
|---|---|---|
| spread | 97.01 ms | 43.71, 42.08, 43.42 ms |
| travel | 19.18 ms, then froze | 10.83, 10.93, 11.17 ms, no freeze |
| crowded | 19.43 ms | not measured; mt.22 19.10 ms (q61) |

- One run per scenario without the mod.
