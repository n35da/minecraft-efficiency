# Review of mt.35 (`3f89499`)

Read-only, by reading. I ran nothing.

**Agreed.** W1 from `review-mt34.md` is closed: `containersChanged` is gone and `reconcile` asks the set itself.

- `addContainer` first puts the container into the map and then the key into the set. A key found in the set therefore always has its
  container, unless that was removed again, and `rehomeAdded` skips that case.
- `rehomeAdded` removes a key before it reads the map. If another thread adds the same key again, it is listed again and handled in the
  next pass.
- A full pass clears the set before it goes through the map. Whatever is added in between is either seen in the map or still listed.
- Without a flag, removals no longer start a pass. Nothing depends on one.
- `newTickContainerJoinsItsRegion` checks the placement, that it was a partial pass, and that nothing runs when nothing is new. The
  counters are shared by all levels, but the test runs in one go on the main thread, so that is safe.

What the test does not cover: that a tick scheduled in the newly placed container really runs in its region. The placement uses the
same code as before (`rehome`), so I would not ask for more.

q33 runs on mt.34 as queued, so it does not show mt.35 yet. A later `travel` run on mt.35 or newer would: please look at
`rehome-containers` and the "scheduled-tick containers" line there. Without mt.35 the profiler put it at about 1.3 ms per tick.
