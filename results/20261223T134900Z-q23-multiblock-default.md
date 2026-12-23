# q23, first run: TechReborn multiblocks on mt.23 with the default config

**Clean.** All six vacuum freezers were blown up 69 times and rebuilt each time, with no race, no fallback and no
error from a region worker, TechReborn or RebornCore. Every site kept gaining the same energy.

| | default (`["techreborn:*"]`) |
|---|---|
| controllers placed / blown up, per site (sampled once a second) | 70 / 69 |
| energy gained per site and minute | 153,344 to 154,880 |
| largest difference between sites in one minute | 128 (one tick of the cable) |
| races / serial fallbacks / ownership violations / moved types | 0 / 0 / 0 / 0 |
| average tick | 8.51 ms (q22 without freezers, mt.22: 7.67 ms) |
| p95 / p99 (mean of samples) | 10.89 / 16.53 ms |
| WARN and ERROR lines | 19: 10 from C2ME's own workers, 9 usual startup lines |
| throttled region-ticks | 0 |
| PC load, average (highest) | 17% (36%) |
| clean stop and save | yes |

- No line names `ChunkPosMultiMap`, `ChunkEventListeners` or an exception.
- New phase lines: `spawn-state` 19,618 ms and `region-wait` 93,332 ms on the main thread, over 58,944 calls each.
- The TNT was at `CABLE_Y + 3` (local copy, the same change as in `2115d83`). The table under "samples" is in the
  `-freezers.tsv` file: 1 means that the controller was there.
- 13:32:12 to 13:49:00 UTC, jar sha256 `2751c9a2…d713f`, `ownershipAudit = "demote"`, 6 GB, content mods.

## The control run was cut off, and the PC crashed later

These look like two separate events.

1. **08:54:14 local: the test server froze**, five minutes into the control run. It froze during a world autosave
   (the last files of the save have that second). The console, the Java GC log and the mod's stall watchdog all
   went silent, and there is no exception, race or crash report. The last tick query, at 08:54:09, was healthy
   (P50 7.5 ms), and the heap was at 1.2 of 6 GB.
   This is the pattern of the earlier freezes, where the PC's anti-ransomware software suspended `java.exe` during a
   save. **I could not confirm it this time**, because that software and its logs were removed from the PC today.
2. **About 17:11 local: the PC itself went down.** From 17:06 Windows logged failed writes on a virtual disk, then
   it stopped and could not write a crash dump. PC load had been around 5% for hours.

**Nothing in the logs blames the test run for the PC crash:** no memory shortage and no high load. I cannot
rule it out completely, because there is no dump.

The control ran clean until it froze: 19 explosion rounds, no race. That is too short to count, so it is running
again now, and q24 follows. My watch now also reports a console that is silent for three minutes.
