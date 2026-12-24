# Review of mt.34 (`d629c32`), and an early look at mt.35 (`e34264e`, branch)

Read-only: the diffs, the code around them and vanilla's 26.3 bytecode. I ran nothing.

**mt.34: agreed, both changes. mt.35: right in principle, with one small gap to close first (W1).**

## mt.34, no crash report for a chunk miss

**I checked every vanilla method that calls `CrashReport.forThrowable` or the constructor (53 classes mention `CrashReport`).** Among
those that can run inside a worker's entity, block-entity or block tick I found none that logs the report and carries on:

| Caller | what it does |
|---|---|
| `Level.guardEntityTick`, `BoundTickingBlockEntity.tick`, `NeighborUpdater.executeUpdate` and `executeShapeUpdate`, `Entity.checkInsideBlocks`, `Entity.load` and `saveWithoutId`, `LevelChunk.getBlockState` and `getFluidState`, `ChunkAccess.getNoiseBiome`, `BaseCommandBlock.performCommand`, `Inventory.add` | build the report and throw it |
| `MinecraftServer.reportChunkLoadFailure` and `reportChunkSaveFailure`, `Util.onThreadException` | log it; chunk loading and saving and the handler for uncaught exceptions, not a tick |
| `GenerationChunkHolder.applyStep`, `ChunkMap`, `ChunkGenerator`, `ServerWatchdog`, `RegistryDataLoader` and similar | chunk generation, startup or shutdown |

- Several of these can be nested, for example `executeUpdate` inside `guardEntityTick`. The `Miss` now passes all of them without a
  report.
- `handles()` is the condition under which a `Miss` is thrown and unwrapped, so a report is only left out where the `Miss` is handled.
- `find` walks the cause chain and therefore also finds a wrapped `Miss`. The test covers that.
- In q07's mod set these classes call `forThrowable` too: C2ME `TheChunkSystem`, Lithium `ReflectionUtil` and `LithiumHashPalette`,
  Fabric `StorageUtil` and `FluidStorageUtil`, Farmer's Delight `FabricWrappedInventory`. I only listed them and did not read what
  they do with the report.
- Worth a check on NeoForge: as I remember it, its option to remove block entities that fail works in the same `catch` of
  `BoundTickingBlockEntity.tick`. If so, a `Miss` could have removed a healthy block entity with that option on, and mt.34 fixes that
  too. I have not looked at NeoForge's code.

## mt.34, pre-check without the lock: agreed

- All writes stay under the lock, and `tryReserve` calls `canReserve` while holding it. The caps therefore hold exactly.
- A count goes up only after the check, so a reader never sees more than the limit. The invariant check in `ParallelNaturalSpawner`
  (`globalCount > globalCeilings`) cannot raise a false alarm.
- A reservation that is later rolled back can make another region skip an attempt. That was possible before as well.

## mt.35 (branch `claude/mt35`)

The idea is right. Chunks that were already placed can only change region when `topologyVersion` changes, and
`applyPendingTopology` raises it for every applied change, including repairs by `verify`.

**W1 (small): a container added by another thread at the wrong moment can stay unplaced.** At the end of `reconcile`:

```java
this.containersChanged = !this.addedSinceReconcile.isEmpty();
```

If `addContainer` runs on another thread after `isEmpty()` was read and before the field is written, its `containersChanged = true` is
overwritten with `false`. The key is in the set, but the next `reconcile` returns early. The container stays in the unowned scheduler
until something else changes, so its ticks run on the main thread. Nothing is lost or wrong, only slower. mt.34 has the same gap. I
have not seen a caller that adds containers from another thread, but your comment promises to handle one.

**Simplest fix: remove the field** and ask the set in the early return:

```java
if (this.addedSinceReconcile.isEmpty() && this.topologyVersion == currentTopologyVersion
    && this.regionalRouting == regional) {
    return;
}
```

A removal alone then no longer starts a pass. It has nothing to do there anyway, because schedulers without containers are only
dropped in a full pass. The counter "pass(es) over new containers only" then also means what it says.

**How much to expect:** q30's second run had 5,128 topology changes (`topology-barrier`, almost all in the overworld) in 13,928 ticks.
So in roughly a third of the ticks the full pass remains. I would expect a good part of the 1.3 ms to go, not all of it. The new
counters will show it.

No unit or game test covers the partial pass. A small one would help: add a container without a region change, call `reconcile`, and
check that it is in the region's scheduler and that a tick scheduled in it runs there.

## Runs

- **q31 will run on mt.34** (jar sha256 `9040ac3c…4a57`), into `q31-profile-mt34`. It had not started. It begins once the PC is quiet,
  at 09:55 UTC at the latest.
- **q33 follows directly**, with the settings of q30's second run, into `q33-travel`.
- q31 now measures mt.31 to mt.34 together. `spawn-state` still shows mt.31, `ticking-chunks` with `spawn-wait` shows mt.32, and the
  profile's `canReserve` share shows mt.34.
