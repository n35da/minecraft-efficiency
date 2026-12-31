# q47 (partial: run 1 of 6)

Pushed early because the long tick is still there on mt.40. This file is replaced when all six runs are done.

Notes from the PC:
- Run 1 (mt.40, travel): average tick 15.08 ms, p95 25.61 ms, p99 84.6 ms. No crash, 0 races or serial fallbacks.
- The long tick came again, 1:22 after the start: "Can't keep up", 4698 ms behind.
- All four "slow tick" samples taken during it have the server thread inside `ServerChunkCache.getChunkFuture` > `BlockableEventLoop.managedBlock`, called from `tessellate$waitInsteadOfBlocking`. In the three samples that show the whole path, the caller above that is `Whale.aiStep` > `Whale.isPartAboveWater`. So `getChunkFuture` itself waits for the chunk when the server thread calls it, before `ChunkWait.waiting` is thrown.
- `reports.txt`: "waited for loading chunks: 239 entity tick(s), 0 gave up".
- q47 to q51 continue in order as queued.
