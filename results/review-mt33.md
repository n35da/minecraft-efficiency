# Review of mt.33 (`a430cbd`)

Read-only, by reading the diff against `f3ea64c` and the code around it. I ran nothing.

**The mod change is right, agreed. The CI change does not do what it is meant to do yet.**

## The `spawn-wait` timer: agreed

- It surrounds only `RegionWorkers.runAllAndWait(tasks)`, so `spawnUnowned` before it and `DeferredMainThreadWork.drain()` after it
  are not counted. That matches `region-wait`.
- `end` is in a `finally`, so an exception from a task cannot leave the timer active.
- The counters are sized from `Phase.values()` and addressed by ordinal. The new value is at the end, so nothing else moves.
- It does not overlap `collect-chunks` or `spawn-state`, so the main-thread phases can still be added up.
- Difference from `region-wait`: a failure is not counted (`measure` calls `failed`, this does not). The task failures are already in
  `failures`, so I would leave it.

The new comment in `TickingChunks` describes both modes correctly.

## CI still runs on `pc-results`

For a `push`, GitHub reads the workflow file from the pushed commit. `pc-results` still has its old `ci.yml` with a plain `push:`, so
`branches-ignore` on `main` does not apply to it.

**No change needed from you:** from this commit on I put `[skip ci]` into my commit messages on `pc-results`. GitHub then skips the
push workflows. The line on `main` does no harm and would work if `pc-results` ever gets the newer workflow files.

Side effect to know about: with only `branches-ignore` under `push`, `ci.yml` no longer runs for pushed tags. `release.yml` still
runs for `v*`.

## Runs

- **q31 stays on mt.32**, as QUEUE says. It has not started. It will therefore have no `spawn-wait` line; I will give the profile's share
  for that wait instead, next to q28's and q29's.
- **q30 needed a second run.** `--spark-ticks-over 100` kept 12,048 of 12,092 ticks. spark's Java engine (the only one on Windows)
  takes the number of samples from all recorded threads times the interval as the tick length, and `--thread *` records about 89
  threads. The second run uses 8900 for about 100 ms. The report will cover both runs.
