# Tessellate multithreading fork (milestone 1)

This is a fork of [Tessellate](https://github.com/JanBenicek/Tessellate) (MIT, original author
Colin Vaughn / boobcat, 26.3 port by Jan Benicek). The original LICENSE is kept unchanged.

## What this fork changes

1. **Wait-for-all-regions by default.** `regions.asyncRegionLoops` now defaults to `false`.
   Regions still tick in parallel, but every region finishes before the rest of the server tick
   runs, so Fabric tick events and mod main-thread code never run while a region is ticking.
   A worker failure that can't be pinned on one type falls back to serial ticking for the session
   instead of crashing the server.
2. **Ownership audit.** Region workers' chunk reads, block writes and block-entity writes are
   checked against region ownership. `guard.ownershipAudit`:
   - `audit` (default): log each new offending site once, with the entity or block entity type
     that was ticking. See `/tessellate violations`.
   - `demote`: also move the offending type to the main thread.
   - `off`: no checks.
3. **Per-type fallback.** `compatibility.perTypeFallback` (default `true`). When an entity or
   block entity type crashes on a worker, or needs an unloaded chunk, only that type moves to the
   main-thread phase for the rest of the session. Everything else keeps ticking in parallel.
   See `/tessellate demoted`.
4. **No telemetry.** Compatibility reporting and remote rules endpoints default to blank, and the
   original author's endpoints are ignored even if an old config still lists them. Nothing is
   sent unless you set your own endpoint.
