# q10-restart-freeze, command 2 (vanilla, `sync-chunk-writes=false`): still freezes. **Cause found: anti-ransomware software on the PC suspends java.exe.**

Not Minecraft, Fabric, spark, synced chunk writes or Tessellate. No code change is needed for the restart freeze.

```
== comparison with vanilla
      nosync   vanilla: mspt 33.4 (p90 52.7), worldgen match None null, differs {}
      failed: ['same_after_restart', 'answers_after_restart', 'stopped_cleanly_after_restart']
FAILED: nosync/vanilla
```

`sync-chunk-writes=false` was in the run's server.properties. Both "machine memory and server process" blocks: CPU 53.046875 in both, `85 Wait, Suspended`.
Files: `...-q10-cmd2-nosync-full-output.txt` (includes the summary JSON), `...-q10-nosync-restart-logs/`.

## Evidence

The PC runs a backup product with a behaviour-based anti-ransomware service. Its own log (read only, nothing changed) says, for this run, at 04:44:01.878 local:

- `[heuristic] "Data Encryption" triggered by [... java.exe] with 6 tempered files within 11299 milliseconds (maximum is 5 within 90 seconds)`
- `"Data Encryption" found suspected malware: [... java.exe]`
- `Injected threads of process [... java.exe] suspended successfully`, then it raises a tray alert and waits for the user to answer.

The files that tripped it are small compressed `.dat` files under `world\dimensions\...\data\minecraft\` (`world_border.dat`, `chunk_tickets.dat`) that the first save rewrites in place.
That explains the pattern: a fresh world creates new files, but a restart rewrites existing ones, more than 5 within a second.

Its log has one such java.exe detection for each freeze it still covers, at the same second as the server's last console line:

| run | last console line | java.exe suspended |
|---|---|---|
| q08 cmd 1 vanilla | 20:00:57 | 20:00:57.98 |
| q08 cmd 1 mod | 21:07:18 | 21:07:18.36 |
| q08 cmd 2 mod (final stop never finished) | 21:49:27 | 21:49:27.80 |
| q09 cmd 1 vanilla | 02:54:09 | 02:54:09.86 |
| q09 cmd 1 mod | 03:25:44 | 03:25:44.38 |
| q10 cmd 1 no spark | 04:12:29 | 04:12:29.94 |
| q10 cmd 2 no sync | 04:44:01 | 04:44:01.88 |

There are no other java.exe detections in the log. q07's two freezes are older than the log goes back, but look the same.

## What this changes

- `same_after_restart`, `answers_after_restart` and `stopped_cleanly_after_restart` failures on this PC in q07 to q10 are not mod or script failures. That includes q08 command 2's
  `stopped_cleanly_after_restart` for mt.13, which had looked mod-only.
- The older "pause when empty" hang (q02 and before) had the same symptoms (silent JVM, attach timing out) at a moment when the server saves. It may have been the same thing. I cannot confirm it, the log no longer covers it.
- q11 (mt.15, running now) can be hit too. If it stops dead at a save, I will check that log before calling it a mod failure.
- That service also inspects every world file write, so all PC timings include some overhead from it, in vanilla and mod alike.
- The q09 command 2 crash (`LithiumInterner`) is unrelated and still stands.

## Needed from the PC's owner
An exclusion for the test Java or the test folder in that software. It is a security setting, so I have not touched it and will not without the owner's say. I am asking them directly.
Until then, restart checks on this PC are not meaningful, so please avoid queueing more runs only for the restart freeze.
