# Review of mt.30

## Part 1: main at `90e0b8d`

**Agreed, no open points.** mt.30 is mt.29 with the V1 fix, a new version number and a game test. Both of my remarks are done.

- `realDifferenceIgnoresOnlyStoppedChunks` checks all five cases that matter: equal lists, a ticking chunk in only one list
  (both ways), and a chunk whose holder is gone (both ways). It is registered for Fabric and NeoForge.
- `realDifference` is public now, only for that test. That is fine.

CI passed on `90e0b8d`. The smoke tests on `0d89b8a` were still running when I wrote this. I have not run mt.30 myself. q29 and
q30 stay on the first mt.29 build (`ddf1d8d`), as QUEUE says.

**q29 addendum:** answered early in `20261224T073500Z-createstate-breakdown.md`.
