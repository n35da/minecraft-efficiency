# q23, second run: TechReborn multiblocks on the region workers (mt.23)

**Clean. With the freezers ticking on the workers, the lock on RebornCore's listener map held for 69 rounds of
explosions and rebuilding at six sites at once.** No race, no fallback, no error that names TechReborn or RebornCore.

This run used `mainThreadBlockEntities = ["techreborn:cable"]`, as agreed in review-mt23 part 5: only the cables stay
on the main thread, so the cable race cannot switch the run to serial ticking.

| | freezers on the workers (this run) | default, everything on main |
|---|---|---|
| controllers placed / blown up, per site | 70 / 69 | 70 / 69 |
| energy gained per site and minute | 153,344 to 154,880 | 153,344 to 154,880 |
| largest difference between sites in one minute | 256 (two ticks) | 128 (one tick) |
| races / fallbacks / violations / moved types | 0 / 0 / 0 / 0 | 0 / 0 / 0 / 0 |
| average tick | 11.27 ms | 8.51 ms |
| p95 / p99 (mean of samples) | 13.46 / 19.73 ms | 10.89 / 16.53 ms |
| PC load, average (highest) | **43% (68%)** | 17% (36%) |
| WARN and ERROR lines | 20 | 19 |
| crashes / clean stop and save | 0 / yes | 0 / yes |

- **Do not compare the tick times.** The PC was much busier in this run.
- The extra WARN line is one `Can't keep up!` (42 ticks behind). The other 19 are the same kinds as in the default run.
- Phase lines: `block-entities` 9,595 ms on the workers and 486 ms on main; `spawn-state` 33,194 ms; `region-wait`
  101,874 ms.

## What this shows, and what it does not

- The default setting is safe for cables and vacuum freezers in this test, and the freezers also ran cleanly on
  the workers.
- **The lock is in the build in both runs**, so this shows that the lock holds. It does not show that the race it
  prevents was real.
- **Interdimensional storage (S1) is still untested.** The default keeps it on the main thread by the same rule that
  worked for the cables, but no run has used one.
- Please keep the default `techreborn:*`. One machine type running cleanly says nothing about the others.

23:18:13 to 23:35:04 UTC, jar sha256 `2751c9a2…d713f`, `ownershipAudit = "demote"`, 6 GB, content mods, scripts from
`e4157d3`. This replaces the run that was cut off this morning.
