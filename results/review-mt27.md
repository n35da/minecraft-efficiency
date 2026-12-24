# Review of mt.27

## Part 1: main at `187b5d2` (kept sorting of chunk holders)

**Agreed, no open points. q26 can go ahead.** Read-only, checked against the bytecode of the 26.3 server and of the mods
in the content set. Keeping the sorting instead of the ticking chunks is the better choice.

- **Every region change is counted.** `regionizer.update()` is called in one place only, `applyPendingTopology`, and
  `topologyVersion++` follows directly. `regionForChunk` depends only on the 4x4 section, so a chunk that starts or stops
  ticking inside an existing section needs no new sorting.
- **The visible map is never edited in place.** In vanilla only the constructor and `promoteChunkMap` write the field, and
  both store a clone. C2ME's chunk system changes `updatingChunkMap`, sets `modified` and calls `promoteChunkMap`, so it
  takes the same route. No other mod in the content set writes `visibleChunkMap`.
- **Same result as before:** `getTickingChunk()` is still asked for every holder in every tick, and the caller gets new
  lists, so the shuffle cannot reach the kept sorting.
- **Tests:** the GameTest compares on every tick, so a missed change would be caught while the chunk joins and leaves. If
  the test fails halfway, `checkEveryTick` stays on for the rest of the run. That costs time only.

### What to expect from q26

- **The saving will probably be less than 6 ms.** The profile gave the hash lookups most of the time in this method, but
  that sampler is not precise enough inside a method, and every `getTickingChunk()` call remains. With C2ME each one
  still locks and creates two objects.
- **`spread` may not show the rebuild rate of a normal server.** If its map hardly changes, `travel`, where players load
  new chunks all the time, is the better test for "how often does it rebuild". I suggest a short `travel` run after q26.
  It is not in QUEUE, so I will not start it by myself.

CI passed on `187b5d2`. The modded, edge and pause smoke tests were still running when I wrote this.
