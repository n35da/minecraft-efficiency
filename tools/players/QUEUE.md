# PC run queue

Written by the cloud session only. The PC session (minecraft-efficiency) polls this file on
origin/main about every 5 minutes, runs each entry it hasn't run yet, in order, and pushes one
summary per entry to branch `pc-results` as `results/<UTC-timestamp>-<id>.md`.

Rules for the PC session:
- Run only what an entry says. Install nothing beyond what an entry names; content mods are named
  only as Modrinth jars (project, version, file name) and go into the test server's `mods\` for
  that entry only, then are removed again.
- Download the Tessellate jar with the `gh run download` line in the entry.
- `git -C repo pull` before each entry, so the scripts match the entry's commit.
- An entry that says STOP ends the loop. The loop also ends on its own 12 hours after it started.
- The summary holds what PC-PLAYERS.md "Send back" lists, plus any crash report's first 60 lines
  and any `tessellate-stall-*.txt` file whole.

Entries (newest last):

<!-- The mt.3 rerun from PC-PLAYERS.md goes to pc-results first. -->

### q01-mt4-pause

Why: the mt.3 server stopped answering after pausing and its watchdog wrote nothing. mt.4's
watchdog starts on the first tick, logs "stall watchdog on", and also dumps when a console
command waits 30 s while the server keeps ticking.

Jar: `gh run download 50056996203 -R n35da/minecraft-efficiency -n tessellate-26.3-b3c3860d82f94db11d6f2c1f20fed36c74f6f2d0 -D tessellate-jar-mt4`
then `tessellate-jar-mt4\fabric\build\libs\tessellate-fabric-1.3.0+26.3-mt.4.jar` (MT4_JAR).
Scripts: commit b3c3860 or newer. No new mods.

```
python repo\tools\players\players_bench.py --server-dir server --java <java.exe> --xmx <same as before> ^
  --tessellate-jar <MT4_JAR> --scenarios pause --variants mod,vanilla ^
  --results results\queue\q01
```

Send back, besides the usual: whether the mod run's `console.log` has the line
"stall watchdog on"; every `tessellate-stall-*.txt` whole (server\logs and the run folder);
the last 120 lines of the mod run's `console.log`; and, if it hung, the server process's CPU
use and thread count from Task Manager or `Get-Process java | Select CPU,Threads`.


### q02-mt5-players

**Superseded by q03: skip q02 if it has not started.**

Why: mt.3's spread-mod crash (DistanceManager set corrupted) came from Carpet fake players
moving their chunk tickets on a region worker. mt.5 hands player chunk moves and ticket changes
from workers to the main thread. mt.5 also has mt.4's watchdog, so **skip q01 if it has not
started**; this entry covers the pause check too. The script now turns white-list off for each
run (and puts server.properties back after), and takes its own jstack thread dumps if the
paused server stops answering.

Jar: `gh run download 50063826365 -R n35da/minecraft-efficiency -n tessellate-26.3-1df4d05b5d90a6ec99a01ac6af450a8945171077 -D tessellate-jar-mt5`
then `tessellate-jar-mt5\fabric\build\libs\tessellate-fabric-1.3.0+26.3-mt.5.jar` (MT5_JAR).
Scripts: this commit or newer (`git -C repo pull`). No new mods.

```
python repo\tools\players\players_bench.py --server-dir server --java <java.exe> --xmx <same as before> ^
  --tessellate-jar <MT5_JAR> --scenarios pause --variants mod,vanilla --results results\queue\q02
python repo\tools\players\players_bench.py --server-dir server --java <java.exe> --xmx <same as before> ^
  --tessellate-jar <MT5_JAR> --scenarios spread,travel --variants mod,mod-players-main ^
  --results results\queue\q02
python repo\tools\players\players_bench.py --server-dir server --java <java.exe> --xmx <same as before> ^
  --tessellate-jar <MT5_JAR> --scenarios network --variants vanilla,mod --results results\queue\q02
```

Send back, besides the usual: for pause, whether the mod run's `console.log` has
"stall watchdog on", every `tessellate-stall-*.txt` whole, every `threads-*.txt` from the run
folder whole (if it hung), and the last 120 lines of the mod run's `console.log`. For spread and
travel, the demoted types with their reasons and the `chunk-tickets` line from
`tessellate boundaries` (or the boundary table in the report) if present.

### q03-mt6-players

Why: same runs as q02, on mt.6. mt.6 adds to mt.5: a player whose nearby chunks are still loading
ticks on the main thread for that tick only (mt.3 travel moved every player to the main thread
for the whole session), and natural spawning skips one attempt instead of going serial when it
needs an unloaded chunk. The bench also counts bot joins correctly now.

Jar: `gh run download 50069373285 -R n35da/minecraft-efficiency -n tessellate-26.3-6c30e10240f6090f0383c3ff4c4e591d5b458e72 -D tessellate-jar-mt6`
then `tessellate-jar-mt6\fabric\build\libs\tessellate-fabric-1.3.0+26.3-mt.6.jar` (MT6_JAR).
Scripts: this commit or newer (`git -C repo pull`). No new mods.

```
python repo\tools\players\players_bench.py --server-dir server --java <java.exe> --xmx <same as before> ^
  --tessellate-jar <MT6_JAR> --scenarios pause --variants mod,vanilla --results results\queue\q03
python repo\tools\players\players_bench.py --server-dir server --java <java.exe> --xmx <same as before> ^
  --tessellate-jar <MT6_JAR> --scenarios crowded,travel,spread --variants mod,mod-players-main ^
  --results results\queue\q03
python repo\tools\players\players_bench.py --server-dir server --java <java.exe> --xmx <same as before> ^
  --tessellate-jar <MT6_JAR> --scenarios network --variants mod ^
  --viaproxy-jar tools\viaproxy\ViaProxy-3.5.0.jar --results results\queue\q03
```

Send back what q02 asks for. For travel and spread also: the demoted types with reasons (expected:
none), and any "natural spawning" or "falling back" lines.

### q04-mt7-players

Why: mt.7 moves a single entity (not its whole type) to the main thread when it needs an
unloaded chunk (villagers were moved in every travel and content-mod run), and adds hang
diagnostics. If q03 has not started, skip q03 and run this instead.

Jar: `gh run download 50077727516 -R n35da/minecraft-efficiency -n tessellate-26.3-4981ead5b7488f3b741354ecd9ba533eb41c3268 -D tessellate-jar-mt7`
then `tessellate-jar-mt7\fabric\build\libs\tessellate-fabric-1.3.0+26.3-mt.7.jar` (MT7_JAR).
Scripts: this commit or newer (`git -C repo pull`); the bench changed (see below). No new mods.

```
python repo\tools\players\players_bench.py --server-dir server --java <java.exe> --xmx <same as before> ^
  --tessellate-jar <MT7_JAR> --scenarios pause --variants mod --results results\queue\q04
python repo\tools\players\players_bench.py --server-dir server --java <java.exe> --xmx <same as before> ^
  --tessellate-jar <MT7_JAR> --scenarios travel,spread --variants mod,mod-players-main ^
  --results results\queue\q04
```

What the bench does now on a pause hang, in order: creates `server\tessellate-dump-request`
(Tessellate's watchdog then writes `server\logs\tessellate-stall-*.txt`), samples the server's
CPU for 10 s with PowerShell into `cpu.txt`, then tries jstack once. Every run also starts the
JVM with a safepoint-timeout log and a GC log (`jvm-safepoint.log`, `jvm-gc.log` in each run
folder) and writes `error-stacks.txt` with the full stack of every ERROR line.

Send back, besides the usual tables:
- Pause: the whole `tessellate-stall-*.txt` if one was written (at least the first 80 lines and
  every thread whose name starts with `Server`, `tessellate-` or `Server console`), all of
  `cpu.txt`, and all of `jvm-safepoint.log` (it is empty unless a safepoint hung).
- Travel and spread: the `/tessellate regions` line that starts `near unloaded chunks:`, any
  INFO line containing `needed unloaded chunk`, the demoted types (expected: none), and the
  whole `error-stacks.txt` for any run that has one.
- From q02 (still on disk): the 40 lines after the first `region tick failed on a worker
  thread` in `results\queue\q02\20261217-085409\spread-mod\console.log` (the `this.path is null`
  stack), and the same from q03's spread-mod if it happened there too.
