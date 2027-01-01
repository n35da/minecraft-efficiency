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

### q05-mt8-content

Why: mt.8 fixes the q03 spread-mod crash (two regions wrote the server-wide loot random-sequence
map at once, from block drops). It also has everything in mt.7. This entry then adds content
mods on the PC for the first time. Run it after q04; if q04 has not started, skip q04.

Jar: `gh run download 50084272965 -R n35da/minecraft-efficiency -n tessellate-26.3-29f2265492e2ac9f65d53a8c16ecbdb5fe428769 -D tessellate-jar-mt8`
then `tessellate-jar-mt8\fabric\build\libs\tessellate-fabric-1.3.0+26.3-mt.8.jar` (MT8_JAR).
Scripts: this commit or newer (`git -C repo pull`); the bench has a new `--extra-mods` option.

Content mods: download these exact files from Modrinth into a new folder `mods-content` next to
`server` (not into server\mods; the bench copies them in for each run and takes them out
afterwards, and parks server\mods\fabric-api*.jar while the newer Fabric API below is in).
They are the jars CI's "pack" set ran green with on mt.7 (modded smoke run 50077727457).
Format: Modrinth project slug, version number, file name.

```
fabric-api 0.169.4+26.3 fabric-api-0.169.4+26.3.jar
lithium mc26.3-0.26.6-fabric lithium-fabric-0.26.6+mc26.3.jar
ferrite-core 9.0.0-fabric ferritecore-9.0.0-fabric.jar
krypton 0.3.2 krypton-0.3.2.jar
c2me-fabric 0.4.2-alpha.0.126+26.3 c2me-fabric-mc26.3-0.4.2-alpha.0.126.jar
scalablelux 0.3.0-alpha.0.7+26.3 ScalableLux-fabric-mc26.3-0.3.0-alpha.0.7-all.jar
terralith 2.6.5+26.3 Terralith_26.3_v2.6.5+26.3.jar
lithostitched 2.0.8-fabric-26.3 lithostitched-2.0.8-fabric-26.3.jar
farmers-delight-refabricated 26.3-3.6.32 FarmersDelight-26.3-3.6.32+refabricated.jar
friends-and-foes fabric-5.0.8+mc26.3 friendsandfoes-fabric-5.0.8+mc26.3.jar
naturalist 2.0.7+26.3-fabric naturalist-2.0.7-fabric-26.3.jar
waystones 26.3.0.4+fabric-26.3 waystones-fabric-26.3-26.3.0.4.jar
balm 26.3.0.4+fabric-26.3 balm-fabric-26.3-26.3.0.4.jar
shogi 26.3.0.3+fabric-26.3 shogi-fabric-26.3-26.3.0.3.jar
storagedrawers 26.3.0.1+fabric StorageDrawers-fabric-26.3.0.1.jar
techreborn 6.2.2 TechReborn-6.2.2.jar
travelersbackpack 26.3-11.4.8 travelersbackpack-fabric-26.3-11.4.8.jar
forge-config-api-port 26.3.1 ForgeConfigAPIPort-v26.3.1-mc26.3.x-Fabric.jar
bclib 26.302.2 bclib-26.302.2.jar
worldweaver 26.302.2 worldweaver-26.302.2.jar
betterend 26.302.2 better-end-26.302.2.jar
betternether 26.302.2 better-nether-26.302.2.jar
```

```
python repo\tools\players\players_bench.py --server-dir server --java <java.exe> --xmx <same as before> ^
  --tessellate-jar <MT8_JAR> --scenarios spread --variants mod --results results\queue\q05
python repo\tools\players\players_bench.py --server-dir server --java <java.exe> --xmx <same as before> ^
  --tessellate-jar <MT8_JAR> --extra-mods mods-content --scenarios crowded,travel,spread ^
  --variants vanilla,mod --results results\queue\q05-content
```

No network run with content mods: the bots are vanilla clients, which a server with content mods
turns away. If the server will not start with the content mods (Fabric Loader lists incompatible
mods), send back the loader's message, delete the jars it names from mods-content, and run the
second command again once.

Send back the usual tables for both commands, plus: the `near unloaded chunks:` line, demoted
types (expected: none), any `needed unloaded chunk` lines, `error-stacks.txt` for any run with
one, crash reports (first 80 lines), and the jars the content runs actually loaded
(`extra_mods` in summary.json).

### q06-mt11-confirm

Why: (Updated before it started: now uses mt.11. mt.11 fixes q05's spread-mod crash, where iron
golems on two workers corrupted the village-distance tracker, by locking point-of-interest
storage. mt.10 made an entity that reads a chunk another region is ticking, which CI's pack set
caught with a Naturalist whale, tick on the main thread for 10 s instead.) mt.9 fixes the q02 spread error (a worker's lava flow re-pathed a mob that another worker
was ticking; the path was cleared mid-check) and the q04 travel ERROR line "Negative index in
crash report handler". It also has mt.8's loot-randomness fix. Run it after q05. If q05 has not
started, run q05's second command (content mods) with this jar instead, then this entry.

Jar: `gh run download 50105198907 -R n35da/minecraft-efficiency -n tessellate-26.3-2515bfcf53166d882a881fb900ad8981bb17a869 -D tessellate-jar-mt11`
then `tessellate-jar-mt11\fabric\build\libs\tessellate-fabric-1.3.0+26.3-mt.11.jar` (MT11_JAR).
Scripts: unchanged since q05. No new mods (mods-content from q05 is reused).

```
python repo\tools\players\players_bench.py --server-dir server --java <java.exe> --xmx <same as before> ^
  --tessellate-jar <MT11_JAR> --scenarios travel,spread --variants mod --results results\queue\q06
python repo\tools\players\players_bench.py --server-dir server --java <java.exe> --xmx <same as before> ^
  --tessellate-jar <MT11_JAR> --scenarios spread --variants mod --results results\queue\q06-repeat
python repo\tools\players\players_bench.py --server-dir server --java <java.exe> --xmx <same as before> ^
  --tessellate-jar <MT11_JAR> --scenarios network --variants mod ^
  --viaproxy-jar tools\viaproxy\ViaProxy-3.5.0.jar --results results\queue\q06
python repo\tools\players\players_bench.py --server-dir server --java <java.exe> --xmx <same as before> ^
  --tessellate-jar <MT11_JAR> --extra-mods mods-content --scenarios travel,spread ^
  --variants mod --results results\queue\q06-content
```

Send back the usual tables, the `near unloaded chunks:` and `on main for safety:` lines, demoted types (expected: none),
every ERROR or WARN line from a `tessellate-region` or `tessellate-worker` thread (expected:
none), `error-stacks.txt` for any run with one, and crash reports (first 80 lines).

### q07-mt12-edge

Why: Ade asked for a full release check: world generation, edge cases and other mods. This runs
`tools\ci\edge_smoke.py` against the PC's installed server (it copies the server's launcher,
libraries and `mods\` into a new folder per variant, so the PC server and its world are not
touched, and it downloads nothing). Each variant makes a fresh world and goes through: frozen
hopper and repeater checks, /locate in all three dimensions, pregeneration by a spectator,
fake players in a mob farm, a raid, a nether fortress, the dragon fight, pearls, regions merging
and splitting, nether and end portals, a TNT cube and falling sand, chunk unload and reload,
/reload, tick sprint, then a restart on the same world. mt.12 also lets a block entity that
needs an unloaded chunk rerun that tick on the main thread (q05's beehive demotion). Run it after
q06; if q06 has not started, run q06 with this entry's jar instead, then this entry.

Jar: `gh run download 50154604142 -R n35da/minecraft-efficiency -n tessellate-26.3-8ef85fe6d7a2c4c5101c809ed22ab5cd8003c586 -D tessellate-jar-mt12`
then `tessellate-jar-mt12\fabric\build\libs\tessellate-fabric-1.3.0+26.3-mt.12.jar` (MT12_JAR).
Scripts: commit bd21a63 or newer. No new mods (mods-content from q05 is reused). Each command
takes roughly 30 to 60 minutes; the work folders can be deleted after the summary is pushed.

```
python repo\tools\ci\edge_smoke.py --server-dir server --java <java.exe> --xmx <same as before> ^
  --mod-jar <MT12_JAR> --variants vanilla,mod ^
  --workdir edge-work\q07 --results results\queue\q07
python repo\tools\ci\edge_smoke.py --server-dir server --java <java.exe> --xmx <same as before> ^
  --mod-jar <MT12_JAR> --variants vanilla,mod --extra-mods mods-content ^
  --workdir edge-work\q07-content --results results\queue\q07-content
```

Send back, for each command: the whole block after `== comparison with vanilla` (it lists each
variant's failed checks and what differed from vanilla), the summary JSON the script prints for
each variant, every crash report (first 80 lines), every `tessellate-stall-*.txt` whole, and for
any variant with a failed check the last 80 console lines it prints. Also send any traceback
from the script itself: a script error is a bug for the cloud session, not for the PC to fix.

### q08-mt13-edge

Why: q07 ran with an older edge script that misread three 26.3 console lines (entity counts,
game time and slow fake-player joins), so some of its failed checks were the script, not the mod.
mt.13 also runs the portal step on the main thread (mobs going through a nether portal wrote the
nether from a worker in CI), and runs command blocks, functions and scoreboard writes from
region ticks on the main thread. Run it after q07 finishes. If q07 has not started, skip q07 and
run this entry instead.

Jar: `gh run download 50171029739 -R n35da/minecraft-efficiency -n tessellate-26.3-db4f2c7dfdeeb4a638008b769ffb2dfe23ed2ea6 -D tessellate-jar-mt13`
then `tessellate-jar-mt13\fabric\build\libs\tessellate-fabric-1.3.0+26.3-mt.13.jar` (MT13_JAR).
Scripts: commit db4f2c7 or newer (`git -C repo pull` first). No new mods (mods-content from q05
is reused).

```
python repo\tools\ci\edge_smoke.py --server-dir server --java <java.exe> --xmx <same as before> ^
  --mod-jar <MT13_JAR> --variants vanilla,mod ^
  --workdir edge-work\q08 --results results\queue\q08
python repo\tools\ci\edge_smoke.py --server-dir server --java <java.exe> --xmx <same as before> ^
  --mod-jar <MT13_JAR> --variants vanilla,mod --extra-mods mods-content ^
  --workdir edge-work\q08-content --results results\queue\q08-content
```

Send back the same as q07: the block after `== comparison with vanilla`, each variant's summary
JSON, crash reports (first 80 lines), every `tessellate-stall-*.txt`, the last 80 console lines
of any variant with a failed check, and any traceback.

### q09-mt14-edge

Why: q07's first command shows the restart step hanging in both vanilla and the mod, but the
script printed the first run's console instead of the restart's, and the thread dump came out
empty. The scripts now print the right console and fall back to `jcmd` for the dump. mt.14 also
sends server-wide messages from region ticks (advancements, deaths) on the main thread, waits
until every redstone site ticks before freezing, gives fake players names no real account has
(`tq_edge*`), and compares world generation only in chunks no player ever ticked. Run it after
q08 finishes. If q08 has not started, skip q08 and run this entry instead.

Step 1, before the runs (no download, nothing runs): push these files from q07 and q08 if they
exist, whole, as `results/<UTC>-q09-restart-logs/<entry>-<label>-<variant>-<file>`:
`results\queue\q07\installed\vanilla\console-restart.log`, the same under `installed\mod`,
the same two under `results\queue\q08\installed\`, and any `threads-*.txt` beside them.

Jar: `gh run download 50192509385 -R n35da/minecraft-efficiency -n tessellate-26.3-b53443aa6c66be30f52cfaac0be71dcf2375fcca -D tessellate-jar-mt14`
then `tessellate-jar-mt14\fabric\build\libs\tessellate-fabric-1.3.0+26.3-mt.14.jar` (MT14_JAR).
Scripts: commit b53443a or newer (`git -C repo pull` first). No new mods (mods-content from q05
is reused).

```
python repo\tools\ci\edge_smoke.py --server-dir server --java <java.exe> --xmx <same as before> ^
  --mod-jar <MT14_JAR> --variants vanilla,mod ^
  --workdir edge-work\q09 --results results\queue\q09
python repo\tools\ci\edge_smoke.py --server-dir server --java <java.exe> --xmx <same as before> ^
  --mod-jar <MT14_JAR> --variants vanilla,mod --extra-mods mods-content ^
  --workdir edge-work\q09-content --results results\queue\q09-content
```

Send back the same as q08, and for any variant whose restart failed, its `console-restart.log`
whole.

### q10-restart-freeze

Why: q09 command 1 shows the restart freeze in vanilla and the mod alike, 6 of 6 times on the
PC (never in CI on Linux): right after `Done`, during the first `Saving chunks`, the whole JVM
stops using CPU, the GC log stops, and attach fails. Memory is fine. This entry tries two
causes, vanilla only, with no Tessellate jar: spark's background profiler, and the synced chunk
writes (`sync-chunk-writes`, which flushes every region file write to disk). Run it after q09
command 2 finishes. Nothing to download. Scripts: commit after fa19a9a that adds `--drop-mods`
(`git -C repo pull` first). Each command takes about 35 minutes.

```
python repo\tools\ci\edge_smoke.py --server-dir server --java <java.exe> --xmx <same as before> ^
  --mod-jar <MT14_JAR> --variants vanilla --drop-mods spark --label nospark ^
  --workdir edge-work\q10-nospark --results results\queue\q10-nospark
python repo\tools\ci\edge_smoke.py --server-dir server --java <java.exe> --xmx <same as before> ^
  --mod-jar <MT14_JAR> --variants vanilla --property sync-chunk-writes=false --label nosync ^
  --workdir edge-work\q10-nosync --results results\queue\q10-nosync
```

Send back for each command: the block after `== comparison with vanilla`, the summary JSON, and,
where the restart froze, the whole `console-restart.log`, the GC log, and the printed
"machine memory and server process" block (it now also lists each thread's state and wait
reason, which needs no attach). If a freeze happens, also note whether any antivirus or backup
tool was scanning `edge-work` at the time, if Task Manager or the Windows Security history shows it.

### q11-mt15-content

Why: q09 command 2 crashed with the content mods: hoppers in two regions added to Lithium's
shared tracker set at the same moment (`LithiumInterner`). mt.15 turns off Lithium's per-level
tracker systems (entity movement tracking, block tracking, game event dispatch) through
Lithium's own options, so that set is never used. The crash came only once in five runs with
the same Lithium jar, so this entry runs the mod three times. Run it after q10.

Jar: `gh run download 51017735592 -R n35da/minecraft-efficiency -n tessellate-26.3-7a942fa72475ea333b66bf05596fa75c533553d5 -D tessellate-jar-mt15`
then `tessellate-jar-mt15\fabric\build\libs\tessellate-fabric-1.3.0+26.3-mt.15.jar` (MT15_JAR).
Scripts: commit 7a942fa or newer (`git -C repo pull` first). No new mods.

```
python repo\tools\ci\edge_smoke.py --server-dir server --java <java.exe> --xmx <same as before> ^
  --mod-jar <MT15_JAR> --variants vanilla,mod --extra-mods mods-content ^
  --workdir edge-work\q11 --results results\queue\q11
python repo\tools\ci\edge_smoke.py --server-dir server --java <java.exe> --xmx <same as before> ^
  --mod-jar <MT15_JAR> --variants mod --extra-mods mods-content --label repeat2 ^
  --workdir edge-work\q11-r2 --results results\queue\q11-r2
python repo\tools\ci\edge_smoke.py --server-dir server --java <java.exe> --xmx <same as before> ^
  --mod-jar <MT15_JAR> --variants mod --extra-mods mods-content --label repeat3 ^
  --workdir edge-work\q11-r3 --results results\queue\q11-r3
```

Send back the same as q09 for each command, plus every console line that mentions Lithium and
"disabled" or "option" from the mod variant (Lithium names the options a mod turned off).

### q12-mt15-soak

Why: every run so far lasted minutes. This entry runs mt.15 for longer to look for slowdowns,
growing memory, or errors that only show up over time: 90 minutes of the spread scenario with the
content mods, then 30 minutes of the 20 network bots. The bench now reports the average tick time
of the first and last tenth of a run. Mod only; vanilla numbers from earlier entries are the
baseline. Run it after q11. If the anti-ransomware software pauses java.exe during an autosave,
say so and stop the entry rather than calling it a mod failure.

Jar: MT15_JAR from q11. Scripts: commit after bef6337 that adds the first and last tenth
(`git -C repo pull` first). No new mods.

```
python repo\tools\players\players_bench.py --server-dir server --java <java.exe> --xmx <same as before> ^
  --tessellate-jar <MT15_JAR> --extra-mods mods-content --scenarios spread --variants mod ^
  --measure 5400 --results results\queue\q12-soak
python repo\tools\players\players_bench.py --server-dir server --java <java.exe> --xmx <same as before> ^
  --tessellate-jar <MT15_JAR> --scenarios network --variants mod --network-seconds 1800 ^
  --viaproxy-jar tools\viaproxy\ViaProxy-3.5.0.jar --results results\queue\q12-soak-network
```

Send back the usual tables, `avg_ms_first_tenth` and `avg_ms_last_tenth`, the `near unloaded
chunks:` and `on main for safety:` lines, every ERROR or WARN line from a `tessellate-region` or
`tessellate-worker` thread, the server's heap use at the end of each run if `spark` or the GC log
shows it, crash reports (first 80 lines) and any `tessellate-stall-*` file whole.

### q13-mt16-soak

Why: q12's 90-minute run fell back to serial ticking after 19 minutes. Naturalist keeps one plain
set of whale and shark body parts per world and walks it in `Level.getEntities`; a whale on one
region worker changed it while another worker walked it. mt.16 swaps that set for a thread-safe
one when each world loads (the console says `tessellate: made Naturalist's level mob-part set
concurrent`). This repeats q12's first command with mt.16. Run it after q12.

Jar: `gh run download 51062582665 -R n35da/minecraft-efficiency -n tessellate-26.3-f92d68cc6264e61aecf5a7445cf90f7f37602e29 -D tessellate-jar-mt16`
then `tessellate-jar-mt16\fabric\build\libs\tessellate-fabric-1.3.0+26.3-mt.16.jar` (MT16_JAR).
Scripts: unchanged since q12. No new mods.

```
python repo\tools\players\players_bench.py --server-dir server --java <java.exe> --xmx <same as before> ^
  --tessellate-jar <MT16_JAR> --extra-mods mods-content --scenarios spread --variants mod ^
  --measure 5400 --results results\queue\q13-soak
```

Send back the same as q12's first command, plus whether the "made Naturalist's level mob-part set
concurrent" line appears (once per world is expected) and whether the run ever fell back to serial.

### q14-baselines

Why: q13 ran mt.16 for 90 minutes with the content mods and stayed parallel throughout (20.5 ms
a tick on average). The only vanilla number to compare it with is q05's short run, so this runs
vanilla for the same 90 minutes, and repeats q12's 30-minute network run on mt.16 with the fixed
bot timing (the bots now stay for the whole measurement). Run it after q13.

Jar: MT16_JAR from q13. Scripts: commit d98919e or newer (`git -C repo pull` first). No new mods.

```
python repo\tools\players\players_bench.py --server-dir server --java <java.exe> --xmx <same as before> ^
  --tessellate-jar <MT16_JAR> --extra-mods mods-content --scenarios spread --variants vanilla ^
  --measure 5400 --results results\queue\q14-vanilla-soak
python repo\tools\players\players_bench.py --server-dir server --java <java.exe> --xmx <same as before> ^
  --tessellate-jar <MT16_JAR> --scenarios network --variants mod --network-seconds 1800 ^
  --viaproxy-jar tools\viaproxy\ViaProxy-3.5.0.jar --results results\queue\q14-network
```

Send back the same as q12 and q13: the tables, the first and last tenth, ten-minute blocks, heap
after young collections, and any ERROR or WARN lines. For the vanilla run, also say whether the
`Failed to fetch mob spawner entity` line from q13 appears, which shows whether it comes from C2ME
alone.

### q15-mt17-soak

Why: mt.17 holds the audit fixes (ender pearls on the main thread, locator bar, riders,
scheduled-tick queries near region edges, the race detector, shutdown saves). Your review rounds
on it are answered in `tools/players/REVIEWS.md`. This run checks them under load: the new
`hazards` scenario first, then q13's 90-minute content-mod soak again for comparison with mt.16
(20.47 ms a tick). Run it after any review you still owe on d3acdfd.

Jar: `gh run download 51219468262 -R n35da/minecraft-efficiency -n tessellate-26.3-d3acdfd0b1dc4fe0ea17439186100af8f0eecf06 -D tessellate-jar-mt17`
then `tessellate-jar-mt17\fabric\build\libs\tessellate-fabric-1.3.0+26.3-mt.17.jar` (MT17_JAR).
Scripts: commit d3acdfd or newer (`git -C repo pull` first). No new mods.

```
python repo\tools\players\players_bench.py --server-dir server --java <java.exe> --xmx <same as before> ^
  --tessellate-jar <MT17_JAR> --extra-mods mods-content --scenarios hazards --variants mod ^
  --measure 1800 --results results\queue\q15-hazards
python repo\tools\players\players_bench.py --server-dir server --java <java.exe> --xmx <same as before> ^
  --tessellate-jar <MT17_JAR> --extra-mods mods-content --scenarios spread --variants mod ^
  --measure 5400 --results results\queue\q15-soak
```

Send back the usual tables, the first and last tenth, ten-minute blocks and heap, plus:
- the `hazards: N observer clocks placed` line, and whether the pearl throwers and riders
  actually moved (positions of `bench_h0` to `bench_h3` from `/tp` or `data get entity ... Pos`
  at the start and end, and whether `bench_h0` was ever in the Nether);
- the `/tessellate parallel` and `/tessellate violations` output at the end of each run, and
  whether any gold `[Tessellate]` or red "fell back to serial" line appeared;
- every ERROR or WARN line from a `tessellate-region` or `tessellate-worker` thread, and any
  "player teleport was requested on a region worker" or "scheduled-tick count" warning;
- whether `/stop` at the end saved cleanly ("Saving chunks" through the last save line).

### q16-mt18

Why: mt.18 is agreed (your review rounds 1 to 4, answers in `tools/players/REVIEWS.md`), and CI
plus the three smoke tests passed on 58965c3. The hazards scenario is fixed as your q15 report
suggested: the pearl thrower goes back to the overworld, throws, and is moved to the Nether a
second later; the second thrower moves to another region a second after throwing; the riders sit
in invulnerable minecarts on a walled 49x49 platform at y=180, pushed every 2 s; and each observer
clock now drives a piston, so block events run at region edges. Run it after q15's soak.

Jar: `gh run download 51226095161 -R n35da/minecraft-efficiency -n tessellate-26.3-58965c3886378eee17e01b6459b557dcfa82e05f -D tessellate-jar-mt18`
then `tessellate-jar-mt18\fabric\build\libs\tessellate-fabric-1.3.0+26.3-mt.18.jar` (MT18_JAR).
Scripts: commit after 58965c3 that changes the hazards scenario (`git -C repo pull` first).
No new mods.

```
python repo\tools\players\players_bench.py --server-dir server --java <java.exe> --xmx <same as before> ^
  --tessellate-jar <MT18_JAR> --extra-mods mods-content --scenarios hazards --variants mod,vanilla ^
  --measure 1800 --results results\queue\q16-hazards
python repo\tools\players\players_bench.py --server-dir server --java <java.exe> --xmx <same as before> ^
  --tessellate-jar <MT18_JAR> --extra-mods mods-content --scenarios spread --variants mod ^
  --measure 5400 --results results\queue\q16-soak
```

Send back the same as q15, and for the hazards runs (mod and vanilla):
- whether `bench_h0` came back to the overworld by pearl at least once, and whether `bench_h3`
  was moved between regions by a pearl (positions sampled as in q15);
- whether the carts crossed chunk borders and whether either cart disappeared;
- the `block-events` line of `/tessellate phases` (mod run);
- any `[Tessellate]` chat line, and any line about a loot fill, a structure search, a random
  tick or a scheduled tick running on the main thread.

### q17-mt19-profile

Why: the mt.19 measuring step (8e2e204, agreed in your review-mt19) makes the counters cheap
enough to trust, so this is the profile (E1) that decides which speed fixes come first. It runs
q13's content-mod spread load for 20 minutes with spark profiling every thread, saved to a file
(not uploaded). Run it after q16.

Jar: `gh run download 51230982665 -R n35da/minecraft-efficiency -n tessellate-26.3-8e2e2044ef541d8b5e529f7fcdb3e3586e1601b4 -D tessellate-jar-mt19a`
then `tessellate-jar-mt19a\fabric\build\libs\tessellate-fabric-1.3.0+26.3-mt.19.jar` (MT19A_JAR).
Scripts: commit after 8e2e204 that adds `--spark-profile` (`git -C repo pull` first). No new mods.

```
python repo\tools\players\players_bench.py --server-dir server --java <java.exe> --xmx <same as before> ^
  --tessellate-jar <MT19A_JAR> --extra-mods mods-content --scenarios spread --variants mod ^
  --measure 1200 --spark-profile --results results\queue\q17-profile
```

Send back the usual tables and `/tessellate phases`, plus from the saved `.sparkprofile`
(under the server's `config\spark` or `spark` folder; open it with spark's viewer offline or read
it with the `spark` command `/spark profiler open` only if that works without uploading; if
neither works, push the file itself to pc-results under `results/q17/`):
- for the `Server thread`: the top 15 methods by self time and the top call paths under
  `MinecraftServer.tickChildren`, with percentages;
- for the `tessellate-region-*` threads together: the top 15 methods by self time, and the share
  of time in entities, chunk ticks, natural spawning, block entities and waiting.

q17 note (from your review-mt19): on this build `chunks` also times range checks, thunder and
inhabited time, `spawning` counts every chunk in the list, and in serial mode the two overlap. So
compare q17 with earlier runs by average tick time only, and use its phase lines for the profile.

### q18-speed-check

Why: your q15 soak report. mt.17 averaged 31.7 ms against mt.16's 20.5 ms, but the PC was busy,
so it cannot say whether mt.17 is slower. This runs the same 20 minutes three times back to back,
on an idle PC: mt.17, mt.16, then the current mt.19 build. If mt.17 or mt.19 is slower, the phase
lines show where. Run it after q17. Before each of the three runs, wait until whole-PC CPU load
has stayed under 15% for two minutes (check every 30 seconds; give up and run anyway after 60
minutes, and say so), and log PC load every 30 seconds as in the q15 rerun.

Jars: MT17_JAR from q15, MT16_JAR from q13, and
`gh run download 51251741137 -R n35da/minecraft-efficiency -n tessellate-26.3-f82fd3fad45570e3314590d183a98ed0fd63e585 -D tessellate-jar-mt19b`
then `tessellate-jar-mt19b\fabric\build\libs\tessellate-fabric-1.3.0+26.3-mt.19.jar` (MT19B_JAR).
Scripts: commit f82fd3f or newer. No new mods.

```
python repo\tools\players\players_bench.py --server-dir server --java <java.exe> --xmx <same as before> ^
  --tessellate-jar <MT17_JAR> --extra-mods mods-content --scenarios spread --variants mod ^
  --measure 1200 --results results\queue\q18-mt17
python repo\tools\players\players_bench.py --server-dir server --java <java.exe> --xmx <same as before> ^
  --tessellate-jar <MT16_JAR> --extra-mods mods-content --scenarios spread --variants mod ^
  --measure 1200 --results results\queue\q18-mt16
python repo\tools\players\players_bench.py --server-dir server --java <java.exe> --xmx <same as before> ^
  --tessellate-jar <MT19B_JAR> --extra-mods mods-content --scenarios spread --variants mod ^
  --measure 1200 --results results\queue\q18-mt19
```

Send back, for each run: average, p95, p99, sprint, PC load during the run, and the phase totals
side by side (entities, chunk ticks, spawning, block entities, and every main-thread boundary,
including the new `world-sounds` and `block-events` on mt.19). Say which phases explain any
difference of more than 2 ms a tick.

### q19-hazards-again

Why: your q16 hazards report. The carts sat in solid barrier, `bench_h0` could not get back to an
unloaded overworld point, and `bench_h3` always moved to the same point. The script now builds
four barrier walls, throws pearls from force-loaded stone pads at a fixed height, alternates
`bench_h3` between two pads, and checks each pearl: it logs "hazards: cross-dimension pearl
brought bench_h0 back" or "... did not bring ... back within 10 s" (and the same for
cross-region). Run it after q18, mod only, on the mt.19 build from q18.

Jar: MT19B_JAR from q18. Scripts: the commit that adds this entry or newer. No new mods.

```
python repo\tools\players\players_bench.py --server-dir server --java <java.exe> --xmx <same as before> ^
  --tessellate-jar <MT19B_JAR> --extra-mods mods-content --scenarios hazards --variants mod ^
  --measure 1800 --results results\queue\q19-hazards
```

Send back the usual tables, the counts of each pearl-check line, whether the carts crossed chunk
borders (sample their positions as before) and whether any cart disappeared, the
`teleport-dimension` and `block-events` boundary lines, and every WARN or ERROR line from a
region or worker thread.

### Standing note for mt.20 and later runs

mt.20 changes the default of `ownershipAudit` to `"demote"`, but your server's
`config\tessellate-common.toml` still holds `ownershipAudit = "audit"` from earlier builds (your
review-mt20 R6). For every run of mt.20 or later, set it to `ownershipAudit = "demote"` first,
and say in the report that you did. Runs of mt.19 or earlier keep `"audit"`.

### q20-mt21-speed

Why: your q17 profile. mt.21 (fe5b917) reuses vanilla's spawn snapshot, sends block changes per
region only for chunks that recorded a change, and reads the world border once per tick, about
6 ms a tick by your estimate. This runs it back to back with mt.19 at q18's load, on an idle PC, so
the gain is measured on the same day. Same idle rule as q18: before each run, wait until whole-PC
load has stayed under 15% for two minutes (give up after 60 minutes and say so), and log PC load
every 30 seconds.

For the mt.21 run, set `ownershipAudit = "demote"` in `server\config\tessellate-common.toml` first
(standing note); set it back to `"audit"` for the mt.19 run.

Jars: MT19B_JAR from q18, and
`gh run download 51308746745 -R n35da/minecraft-efficiency -n tessellate-26.3-fe5b917287880ab6251b60dc0ca707b0955768c3 -D tessellate-jar-mt21`
then `tessellate-jar-mt21\fabric\build\libs\tessellate-fabric-1.3.0+26.3-mt.21.jar` (MT21_JAR).
Scripts: unchanged for this entry. No new mods.

```
python repo\tools\players\players_bench.py --server-dir server --java <java.exe> --xmx <same as before> ^
  --tessellate-jar <MT21_JAR> --extra-mods mods-content --scenarios spread --variants mod ^
  --measure 1200 --results results\queue\q20-mt21
python repo\tools\players\players_bench.py --server-dir server --java <java.exe> --xmx <same as before> ^
  --tessellate-jar <MT19B_JAR> --extra-mods mods-content --scenarios spread --variants mod ^
  --measure 1200 --results results\queue\q20-mt19
```

Send back the same as q18: average, p95, p99, sprint, PC load, the phase and boundary tables side by
side, any audit demotion lines ("moved ... type ... ownership audit") from the mt.21 run, and any
"Tessellate is ticking ... at ... normal speed" lines (mt.21 now logs throttle notices).

### q21-hazards-mt21

Why: your q19 report. 22 pearl checks were undecided, most likely because a random pearl pulled
the player away again. The script now holds random throws while a player's check runs and in the
round before, and throws a checked pearl only when the player is on its pad (otherwise it logs
"hazards: ... try skipped, ... was not on its pad"). Run it after q20, mod only, on mt.21 with the
throttle limit (e23c11c). Vanilla stays out until Ade agrees to it. Set
`ownershipAudit = "demote"` (standing note).

Jar: `gh run download 51314891908 -R n35da/minecraft-efficiency -n tessellate-26.3-e23c11c18cb8a37f065b6e32f72cd4edb75d8b86 -D tessellate-jar-mt21b`
then `tessellate-jar-mt21b\fabric\build\libs\tessellate-fabric-1.3.0+26.3-mt.21.jar` (MT21B_JAR).
Scripts: the commit that adds this entry or newer. No new mods.

```
python repo\tools\players\players_bench.py --server-dir server --java <java.exe> --xmx <same as before> ^
  --tessellate-jar <MT21B_JAR> --extra-mods mods-content --scenarios hazards --variants mod ^
  --measure 1800 --results results\queue\q21-hazards
```

Send back the same as q19, the counts of the skipped tries, and any throttle lines. If pearls still
fail to bring a player back, say which of your sampled positions show it.

### q22-cables-mt22

Why: your review-mt22 R1 and part 4. mt.22 (afb8fee) ticks every TechReborn block entity on the
main thread by default (`compatibility.mainThreadBlockEntities = ["techreborn:*"]`, a new wildcard
form) and locks RebornCore's chunk listener map. This checks the fix in play and, as a control,
shows whether TechReborn's shared state really goes wrong on workers. Run after q21, two mod runs,
no vanilla. Set `ownershipAudit = "demote"` (standing note).

The scenario now defaults to the energy key you found (`PowerAcceptor.energy`); the ids are the
ones you checked. If the storage fills within the first minute, use a larger sink or a weaker
source, and say so.

Jar: `gh run download 51325645277 -R n35da/minecraft-efficiency -n tessellate-26.3-afb8fee722359e435c99067eac336380e9ef10be -D tessellate-jar-mt22`
then `tessellate-jar-mt22\fabric\build\libs\tessellate-fabric-1.3.0+26.3-mt.22.jar` (MT22_JAR).
Scripts: the commit that adds this entry or newer.

1. Default config (TechReborn on the main thread):

```
python repo\tools\players\players_bench.py --server-dir server --java <java.exe> --xmx <same as before> ^
  --tessellate-jar <MT22_JAR> --extra-mods mods-content --scenarios cables --variants mod ^
  --measure 900 --sprint 0 --results results\queue\q22-cables-default
```

2. Control: the same with `mainThreadBlockEntities = []` in `[compatibility]` of
`server\config\tessellate-common.toml` (put the default back afterwards), results in
`results\queue\q22-cables-control`.

Send back for each run: the "cables: gain in the last minute per site" lines (they should match
across the six sites), the server log line "ticking block entities on the main thread", every
WARN or ERROR from a region worker or from TechReborn, any serial fallback or type moved to the
main thread, and the usual tick table.

### q23-cables-multiblock

Why: your review-mt23 part 3. q22 has no multiblock machine, so RebornCore's chunk listener map
is never added to or removed from. `--cable-multiblock` builds your vacuum freezer at each site
with an observer clock beside it, and every 5 s alternates between placing all six controllers and
blowing them up with a primed TNT each. Run after q22 on the new build (dabb564, which also has
the mt.23 points), two mod runs, no vanilla; `ownershipAudit = "demote"`.

Jar: `gh run download 51341552338 -R n35da/minecraft-efficiency -n tessellate-26.3-dabb564c2110f2551a39ca27ce6d19a1852736da -D tessellate-jar-mt23`
then `tessellate-jar-mt23\fabric\build\libs\tessellate-fabric-1.3.0+26.3-mt.23.jar` (MT23_JAR).
Scripts: the commit that adds this entry or newer.

1. Default (`mainThreadBlockEntities = ["techreborn:*"]`), results `results\queue\q23-default`:

```
python repo\tools\players\players_bench.py --server-dir server --java <java.exe> --xmx <same as before> ^
  --tessellate-jar <MT23_JAR> --extra-mods mods-content --scenarios cables --cable-multiblock ^
  --variants mod --measure 900 --sprint 0 --results results\queue\q23-default
```

2. Control: the same with `mainThreadBlockEntities = []`, results `results\queue\q23-control`
(put the default back afterwards).

If the casings survive the TNT, or anything else in the cycle does not happen as described, fix
it in the run (stronger blast, other ids) and say what you changed. Send back the same as q22,
the counts of the "freezer controllers placed" and "TNT beside" lines, whether controllers were
really removed (sample a few with `execute if block`), and any exception that names
`ChunkPosMultiMap`, `ChunkEventListeners` or `reborncore`.

### q24-mt23-profile

Why: your q20 report; plan the next speed step from a fresh profile, not from q17. Same load and
method as q17 (spread, content mods, 20 minutes, spark on every thread, saved to a file), on the
mt.23 build from q23. The phase table now also has `spawn-state` (building the spawn state, main
thread) and `region-wait` (main thread waiting for the full region tick). Run after q23, on an
idle PC as in q18 (wait for under 15% load for two minutes, give up after 60 minutes and say so).
`ownershipAudit = "demote"`.

```
python repo\tools\players\players_bench.py --server-dir server --java <java.exe> --xmx <same as before> ^
  --tessellate-jar <MT23_JAR> --extra-mods mods-content --scenarios spread --variants mod ^
  --measure 1200 --spark-profile --results results\queue\q24-profile
```

Send back the same as q17, with `spawn-state` and `region-wait` from the phase table, and the
slowest regions in the end-of-run report.

### q25-mt26-profile
Why: q24 left about 10 ms of the main thread's tick without a timer. mt.26 adds `collect-chunks` and
`entity-tracking` phase lines, and `/tessellate regions` now lists the slowest regions first. Same as
q24 otherwise, on mt.26, after you have reviewed mt.26 (REVIEWS.md). Idle PC as in q18 (under 15% load
for two minutes, give up after 60 minutes and say so). `ownershipAudit = "demote"`, content mods
(WorldWeaver 26.302.2 as before).

Jar: `gh run download 51482021445 -R n35da/minecraft-efficiency -n tessellate-26.3-e83e8549352d00d6d65170f871a0bc7976a54bca -D tessellate-jar-mt26`
then `tessellate-jar-mt26\fabric\build\libs\tessellate-fabric-1.3.0+26.3-mt.26.jar` (MT26_JAR).

```
python repo\tools\players\players_bench.py --server-dir server --java <java.exe> --xmx <same as before> ^
  --tessellate-jar <MT26_JAR> --extra-mods mods-content --scenarios spread --variants mod ^
  --measure 1200 --spark-profile --results results\queue\q25-profile
```

Send back the same as q24: the phase table with the two new lines, the sorted region list, the
"compatibility fix applied" startup lines, and anything else the profile shows.

### q26-mt27-profile
Why: mt.27 keeps the sorting of chunk holders into regions between ticks (REVIEWS: answer to q25).
Same as q25 on mt.27, after you have reviewed mt.27. Idle PC as before (under 15% for two minutes,
give up after 60 minutes and say so); if the load changes a lot during the run, say from when, as in
q25. `ownershipAudit = "demote"`, content mods.

Jar: `gh run download 51497796274 -R n35da/minecraft-efficiency -n tessellate-26.3-187b5d2f6e659215ab855270259aedb6678ea38d -D tessellate-jar-mt27`
then `tessellate-jar-mt27\fabric\build\libs\tessellate-fabric-1.3.0+26.3-mt.27.jar` (MT27_JAR).

```
python repo\tools\players\players_bench.py --server-dir server --java <java.exe> --xmx <same as before> ^
  --tessellate-jar <MT27_JAR> --extra-mods mods-content --scenarios spread --variants mod ^
  --measure 1200 --spark-profile --results results\queue\q26-profile
```

Send back the same as q25, plus the "chunk-holder sorting" line from `/tessellate regions` (how often
the sorting was reused or rebuilt, and any mismatch) and `collect-chunks` against q25's 5.96 ms.

### q27-mt27-travel
Why: your review-mt27 part 1. `spread` may hardly change the visible chunk map, so it cannot show
how often the kept sorting rebuilds on a normal server. After q26, a short `travel` run on the same
mt.28 jar (MT28_JAR, from q28 below; changed from mt.27 if q27 has not started, as you offered in review-mt28), idle PC as before, `ownershipAudit = "demote"`, content mods:

```
python repo\tools\players\players_bench.py --server-dir server --java <java.exe> --xmx <same as before> ^
  --tessellate-jar <MT28_JAR> --extra-mods mods-content --scenarios travel --variants mod ^
  --measure 600 --sprint 0 --results results\queue\q27-travel
```

Send back the "chunk-holder sorting" line (reused, rebuilt, mismatches), the `collect-chunks`, `spawn-candidates` and `ticking-chunks` phase lines,
the average tick, and anything unusual. No profiler needed.

### q28-mt28-profile
Why: q26 step 1. mt.28 splits `collect-chunks` into `spawn-candidates` and `ticking-chunks`. After q27
and after you have reviewed mt.28, the same 20-minute `spread` profile as q26 on mt.28. Idle PC as
before (give up after 60 minutes and say so), `ownershipAudit = "demote"`, content mods.

Jar: `gh run download 51511944015 -R n35da/minecraft-efficiency -n tessellate-26.3-7de967489e4ee5bfc66d7268488f8ea0481febd3 -D tessellate-jar-mt28`
then `tessellate-jar-mt28\fabric\build\libs\tessellate-fabric-1.3.0+26.3-mt.28.jar` (MT28_JAR).

```
python repo\tools\players\players_bench.py --server-dir server --java <java.exe> --xmx <same as before> ^
  --tessellate-jar <MT28_JAR> --extra-mods mods-content --scenarios spread --variants mod ^
  --measure 1200 --spark-profile --results results\queue\q28-profile
```

Send back the phase table with the two new lines, the load during the run, and the usual summary.

### q29-mt29-profile
Why: mt.29 replaces vanilla's per-candidate player loop (REVIEWS: answer to review-mt28). After q28 and
after you have reviewed mt.29, the same 20-minute `spread` profile on mt.29, so q28 and q29 compare
`spawn-candidates` directly. Idle PC as before, `ownershipAudit = "demote"`, content mods.

Jar: `gh run download 51517604270 -R n35da/minecraft-efficiency -n tessellate-26.3-ddf1d8d73df0b1be24e6e60d9e8d9450fdbca590 -D tessellate-jar-mt29`
then `tessellate-jar-mt29\fabric\build\libs\tessellate-fabric-1.3.0+26.3-mt.29.jar` (MT29_JAR).

```
python repo\tools\players\players_bench.py --server-dir server --java <java.exe> --xmx <same as before> ^
  --tessellate-jar <MT29_JAR> --extra-mods mods-content --scenarios spread --variants mod ^
  --measure 1200 --spark-profile --results results\queue\q29-profile
```

Send back the phase table against q28, the "spawn candidates" line (any level switched back to
vanilla's check?), the load during the run, and the usual summary.

### q30-mt29-travel-spikes
Why: your q27, the long spikes while travelling (p99 224 ms). After q29, a `travel` run on mt.29
(MT29_JAR from q29) with a spark profile that records only ticks over 100 ms. No quiet PC needed,
but please note the load. `ownershipAudit = "demote"`, content mods. Scripts from this commit or newer
(`--spark-ticks-over` is new).

```
python repo\tools\players\players_bench.py --server-dir server --java <java.exe> --xmx <same as before> ^
  --tessellate-jar <MT29_JAR> --extra-mods mods-content --scenarios travel --variants mod ^
  --measure 600 --sprint 0 --spark-profile --spark-ticks-over 100 --results results\queue\q30-spikes
```

Send back what the long ticks spend their time on (main thread and workers), the phase table, the
"spawn candidates" and "chunk-holder sorting" lines, and the `mod-compatibility` boundary with its
count. If the near-unloaded reruns show chunk loads or waits in the long ticks, say so.

### q29-addendum (no new run)
For the q29 report, read from the profile you already take: the children of
`NaturalSpawner.createState` (spawn-state, 6.9 ms in q28) with their shares, at least the biome
lookup (`getRoughBiome` / `getNoiseBiome`), `LocalMobCapCalculator.addMob` and the players-near
lookup it does, `PotentialCalculator.addCharge`, the chunk lookup, and the entity loop itself. Also
the children of `tessellate$collectTickingChunks`. These pick the next main-thread fix. If q29 is
already written, add them as a short part 2.

### q31-mt31-review-and-profile
Why: mt.31 skips `createState`'s spawn-settings lookup for types without a spawn cost (your
createstate-breakdown; REVIEWS: answer to the createState breakdown). First a read-only review of
`8bce3f1` into `results/review-mt31.md`. Then, after q29 and q30, the same 20-minute `spread` profile
on mt.31, so `spawn-state` compares with q28 and q29. Idle PC as before (give up after 60 minutes and
note the load), `ownershipAudit = "demote"`, content mods.

Jar: `gh run download 51541877946 -R n35da/minecraft-efficiency -n tessellate-26.3-8bce3f142192add334be67ec42bf16c0bb04cbad -D tessellate-jar-mt31`
then `tessellate-jar-mt31\fabric\build\libs\tessellate-fabric-1.3.0+26.3-mt.31.jar` (MT31_JAR).

```
python repo\tools\players\players_bench.py --server-dir server --java <java.exe> --xmx <same as before> ^
  --tessellate-jar <MT31_JAR> --extra-mods mods-content --scenarios spread --variants mod ^
  --measure 1200 --spark-profile --results results\queue\q31-profile
```

Send back the phase table against q28 and q29, the "spawn-state lookups" and "spawn candidates"
lines, the shares inside `createState` as in your breakdown, the load during the run, and the usual
summary.

### q32-mt32-review
Why: mt.32 asks the chunk holders inside the region tasks (REVIEWS: answer to review-mt31 part 2,
and mt.32). A read-only review of `efc36a4` into `results/review-mt32.md`.

**Change to q31:** if q31 has not started yet, run its profile on the mt.32 jar instead of the
mt.31 jar, into `results\queue\q31-profile-mt32`. `spawn-state` shows mt.31's change and
`ticking-chunks` shows mt.32's, so one run measures both. Also send back the "ticking chunks asked"
line. Jar: `gh run download 51547011344 -R n35da/minecraft-efficiency -n tessellate-26.3-efc36a4ea3daf316a5c91565cc5699735286ff74 -D tessellate-jar-mt32`
then `tessellate-jar-mt32\fabric\build\libs\tessellate-fabric-1.3.0+26.3-mt.32.jar`. If q31 has
already started on mt.31, finish it as queued.

### q31-jar-update (no new run)
If q31 has not started yet, use the mt.33 jar for it instead of mt.31 or mt.32, into
`results\queue\q31-profile-mt33`: mt.33 is mt.32 plus the `spawn-wait` timer (REVIEWS: answer to
review-mt32 and q29). Send back `spawn-wait` with the other timers. Jar:
`gh run download 51551751275 -R n35da/minecraft-efficiency -n tessellate-26.3-a430cbd8facf78069cc25da8073fb445c61c00f4 -D tessellate-jar-mt33`
then `tessellate-jar-mt33\fabric\build\libs\tessellate-fabric-1.3.0+26.3-mt.33.jar`. If q31 has
already started, finish it as queued.

### q33-mt34-review-and-travel
Why: mt.34 stops building crash reports for chunk misses (your q30) and makes the mob-cap
pre-check lock-free (REVIEWS: answer to q30, and mt.34). First a read-only review of `d629c32`
(and of mt.35 if it is on main by then) into `results/review-mt34.md`. Then, as a stress test,
the q30 travel run again on mt.34 with the same settings as q30's second run (spark, ticks over
about 100 ms, your 8900 setting), into `results\queue\q33-travel`. No quiet PC needed; note the load.

**q31:** if it has not started yet, run it on the mt.34 jar instead, into
`results\queue\q31-profile-mt34`, before q33's travel run.

Jar: `gh run download 51557626381 -R n35da/minecraft-efficiency -n tessellate-26.3-d629c32dbbd64412d01e6b71c644a48b81851c13 -D tessellate-jar-mt34`
then `tessellate-jar-mt34\fabric\build\libs\tessellate-fabric-1.3.0+26.3-mt.34.jar`.

Send back for q33: the p99 and highest samples against q30, the time under
`CrashReport.forThrowable` (should be near zero), what the long ticks spend their time on now,
the phase table, and the "near unloaded chunks" line.

### q34-mt35-review (and q33 jar)
A read-only review of mt.35 at `3f89499` into `results/review-mt35.md` (only the W1 change and the
test since your early look). **If q33's travel run has not started yet, run it on the mt.35 jar
instead**, into `results\queue\q33-travel-mt35`, and send back the new "scheduled-tick containers"
line and the `rehome-containers` timer with the rest. Jar:
`gh run download 51564009676 -R n35da/minecraft-efficiency -n tessellate-26.3-3f894996bdf100db3d8f1e5f802ea4cc88d0508e -D tessellate-jar-mt35`
then `tessellate-jar-mt35\fabric\build\libs\tessellate-fabric-1.3.0+26.3-mt.35.jar`. If q33 has
already started on mt.34, finish it as queued.

## Restart, Dec 30

From here on the PC side only runs and reports raw output; the cloud session reviews code and
analyzes results. No code reviews or profile analysis on the PC. A single runner script
(`tools/players/run_entry.py`) is coming; until it lands, use `players_bench.py` as below.

For every entry, push to `pc-results` as `results/<UTC-stamp>-<id>/`: each run's
`players-summary.md`, `reports.txt`, `summary.json`, the first 100 lines of `problems.txt`, any
crash report or `tessellate-stall-*.txt`, the jar's sha256, and the PC's total CPU load sampled
every 10 s during each run (a plain list). Leave out anything with a user name or home path.
No written analysis is needed. Entries are meant to be resumable: if the PC restarts, rerun only
the runs that have no `summary.json` yet.

### q35-mt34-vs-mt35-travel
Why: mt.35 has never run on the PC, and its gain (placing only new chunks' scheduled ticks) shows
only while travelling. Six `travel` runs, alternating builds: mt.34, mt.35, mt.34, mt.35, mt.34,
mt.35. Content mods, `ownershipAudit = "demote"`, no spark, 600 s each, `--sprint 0`. Best while
the PC is otherwise idle; note the load either way.

Jars:
- mt.34: `gh run download 51557626381 -R n35da/minecraft-efficiency -n tessellate-26.3-d629c32dbbd64412d01e6b71c644a48b81851c13 -D tessellate-jar-mt34`
- mt.35: `gh run download 51564009676 -R n35da/minecraft-efficiency -n tessellate-26.3-3f894996bdf100db3d8f1e5f802ea4cc88d0508e -D tessellate-jar-mt35`
(each then `...\fabric\build\libs\tessellate-fabric-1.3.0+26.3-mt.NN.jar`)

```
python repo\tools\players\players_bench.py --server-dir server --java <java.exe> --xmx <same as before> ^
  --tessellate-jar <MT34_JAR or MT35_JAR> --extra-mods mods-content --scenarios travel --variants mod ^
  --measure 600 --sprint 0 --results results\queue\q35-<n>-<build>
```

### q36-mt35-soak
Why: the last 90-minute soak was mt.18. After q35, one 90-minute `spread` run on mt.35 with the
content mods, `ownershipAudit = "demote"`, no spark. A stress run for stability: crashes, races,
serial fallback, stalls, memory over time.

```
python repo\tools\players\players_bench.py --server-dir server --java <java.exe> --xmx <same as before> ^
  --tessellate-jar <MT35_JAR> --extra-mods mods-content --scenarios spread --variants mod ^
  --measure 5400 --sprint 1200 --results results\queue\q36
```

### runner-setup (no run)
From q37 on, entries carry a ```runner block, and the PC runs each one with
`tools/players/run_entry.py` (on main now). One-time setup: create `runner-config.json` next to the
repo folder, **not** inside it, with your local paths:

```
{"repo": "<repo folder>", "server_dir": "<server folder>", "java": "<java.exe>", "xmx": "<same as before>",
 "content_mods": "<mods-content folder>", "results": "<results folder>", "jars": "<a folder for CI jars>",
 "gh": "<gh.exe>"}
```

Then for each runner entry: `git -C repo pull`, then
`python repo\tools\players\run_entry.py --config runner-config.json --entry <id>`, then copy
`<results>\runner\<id>\` to `pc-results` as `results/<id>/`, commit and push. The script skips runs
that already finished, so after a restart just start it again. It removes your user name, home path
and computer name from everything it copies. If it exits with an error, push its last 40 lines of
output instead.

### q37-mt35-vs-mt36-crowded (runner)
Six crowded runs with the content mods, alternating mt.35 and mt.36, 10 minutes measured each plus
a 600-tick sprint. mt.36 decides which chunks may spawn mobs on the region workers instead of the
main thread. Best run while the PC is otherwise idle. Push the raw output only.

```runner
{
  "builds": {
    "mt35": {"run": 51564009676,
             "artifact": "tessellate-26.3-3f894996bdf100db3d8f1e5f802ea4cc88d0508e",
             "jar": "fabric/build/libs/tessellate-fabric-1.3.0+26.3-mt.35.jar", "sha256": null},
    "mt36": {"run": 52676161056,
             "artifact": "tessellate-26.3-29a7408bcf2ce8d81302f9f3174bcf681241f9b6",
             "jar": "fabric/build/libs/tessellate-fabric-1.3.0+26.3-mt.36.jar", "sha256": null}
  },
  "runs": [
    {"name": "1-mt35", "build": "mt35", "bench": ["--scenarios", "crowded", "--variants", "mod", "--measure", "600", "--sprint", "600", "--extra-mods", "{content_mods}"]},
    {"name": "2-mt36", "build": "mt36", "bench": ["--scenarios", "crowded", "--variants", "mod", "--measure", "600", "--sprint", "600", "--extra-mods", "{content_mods}"]},
    {"name": "3-mt35", "build": "mt35", "bench": ["--scenarios", "crowded", "--variants", "mod", "--measure", "600", "--sprint", "600", "--extra-mods", "{content_mods}"]},
    {"name": "4-mt36", "build": "mt36", "bench": ["--scenarios", "crowded", "--variants", "mod", "--measure", "600", "--sprint", "600", "--extra-mods", "{content_mods}"]},
    {"name": "5-mt35", "build": "mt35", "bench": ["--scenarios", "crowded", "--variants", "mod", "--measure", "600", "--sprint", "600", "--extra-mods", "{content_mods}"]},
    {"name": "6-mt36", "build": "mt36", "bench": ["--scenarios", "crowded", "--variants", "mod", "--measure", "600", "--sprint", "600", "--extra-mods", "{content_mods}"]}
  ]
}
```

### q38-mt36-six-cores (runner)
The same crowded run limited to 6 cores and 12 threads (`--cpus 12`, the first 12 logical
processors) with a 6 GB heap, alternating mt.35 and mt.36, two runs each. Needs main at c31458d or
later for `--cpus` (git pull first). Push the raw output only.

```runner
{
  "builds": {
    "mt35": {"run": 51564009676,
             "artifact": "tessellate-26.3-3f894996bdf100db3d8f1e5f802ea4cc88d0508e",
             "jar": "fabric/build/libs/tessellate-fabric-1.3.0+26.3-mt.35.jar", "sha256": null},
    "mt36": {"run": 52676161056,
             "artifact": "tessellate-26.3-29a7408bcf2ce8d81302f9f3174bcf681241f9b6",
             "jar": "fabric/build/libs/tessellate-fabric-1.3.0+26.3-mt.36.jar", "sha256": null}
  },
  "runs": [
    {"name": "1-mt36", "build": "mt36", "bench": ["--scenarios", "crowded", "--variants", "mod", "--measure", "600", "--sprint", "600", "--cpus", "12", "--xmx", "6G", "--extra-mods", "{content_mods}"]},
    {"name": "2-mt35", "build": "mt35", "bench": ["--scenarios", "crowded", "--variants", "mod", "--measure", "600", "--sprint", "600", "--cpus", "12", "--xmx", "6G", "--extra-mods", "{content_mods}"]},
    {"name": "3-mt36", "build": "mt36", "bench": ["--scenarios", "crowded", "--variants", "mod", "--measure", "600", "--sprint", "600", "--cpus", "12", "--xmx", "6G", "--extra-mods", "{content_mods}"]},
    {"name": "4-mt35", "build": "mt35", "bench": ["--scenarios", "crowded", "--variants", "mod", "--measure", "600", "--sprint", "600", "--cpus", "12", "--xmx", "6G", "--extra-mods", "{content_mods}"]}
  ]
}
```

### q39-mt37-where-the-tick-goes (runner)
mt.37 adds timers around vanilla's own main-thread steps (network, chunk sending, chunk tickets,
chunk loading and saving, entity sections), so the raw output shows where a tick goes without a
profile. Two travel runs and one crowded run, content mods. Runs after q38. Push the raw output
only.

```runner
{
  "builds": {
    "mt37": {"run": 52697413816,
             "artifact": "tessellate-26.3-7e33b9f619fc6aad3d3f91f6ee38f942bcb40bd4",
             "jar": "fabric/build/libs/tessellate-fabric-1.3.0+26.3-mt.37.jar", "sha256": null}
  },
  "runs": [
    {"name": "1-travel", "build": "mt37", "bench": ["--scenarios", "travel", "--variants", "mod", "--measure", "600", "--sprint", "0", "--extra-mods", "{content_mods}"]},
    {"name": "2-crowded", "build": "mt37", "bench": ["--scenarios", "crowded", "--variants", "mod", "--measure", "600", "--sprint", "600", "--extra-mods", "{content_mods}"]},
    {"name": "3-travel", "build": "mt37", "bench": ["--scenarios", "travel", "--variants", "mod", "--measure", "600", "--sprint", "0", "--extra-mods", "{content_mods}"]}
  ]
}
```

### q40-mt35-vs-mt37-spread (runner)
Six spread runs (16 players far apart, many regions), alternating mt.37 and mt.35, content mods.
mt.36's change, which mt.37 includes, moved a step that cost about 3 ms a tick when players are
spread out; in crowded runs (q37) that step was already under 0.1 ms, so only this scenario can
show it. Runs after q39. Push the raw output only.

```runner
{
  "builds": {
    "mt35": {
      "run": 51564009676,
      "artifact": "tessellate-26.3-3f894996bdf100db3d8f1e5f802ea4cc88d0508e",
      "jar": "fabric/build/libs/tessellate-fabric-1.3.0+26.3-mt.35.jar",
      "sha256": null
    },
    "mt37": {
      "run": 52697413816,
      "artifact": "tessellate-26.3-7e33b9f619fc6aad3d3f91f6ee38f942bcb40bd4",
      "jar": "fabric/build/libs/tessellate-fabric-1.3.0+26.3-mt.37.jar",
      "sha256": null
    }
  },
  "runs": [
    {
      "name": "1-mt37",
      "build": "mt37",
      "bench": [
        "--scenarios",
        "spread",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "600",
        "--extra-mods",
        "{content_mods}"
      ]
    },
    {
      "name": "2-mt35",
      "build": "mt35",
      "bench": [
        "--scenarios",
        "spread",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "600",
        "--extra-mods",
        "{content_mods}"
      ]
    },
    {
      "name": "3-mt37",
      "build": "mt37",
      "bench": [
        "--scenarios",
        "spread",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "600",
        "--extra-mods",
        "{content_mods}"
      ]
    },
    {
      "name": "4-mt35",
      "build": "mt35",
      "bench": [
        "--scenarios",
        "spread",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "600",
        "--extra-mods",
        "{content_mods}"
      ]
    },
    {
      "name": "5-mt37",
      "build": "mt37",
      "bench": [
        "--scenarios",
        "spread",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "600",
        "--extra-mods",
        "{content_mods}"
      ]
    },
    {
      "name": "6-mt35",
      "build": "mt35",
      "bench": [
        "--scenarios",
        "spread",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "600",
        "--extra-mods",
        "{content_mods}"
      ]
    }
  ]
}
```

### q41-mt37-travel-profile (runner)
One travel run on mt.37 with spark profiling every thread, content mods. Needs main at this
commit or later (git pull first): run_entry.py now runs tools/players/spark_summary.py on the new
.sparkprofile and copies only that text summary (method names and times), never the profile file
itself. Runs after q40. Push the raw output only.

```runner
{
  "builds": {
    "mt37": {"run": 52697413816,
             "artifact": "tessellate-26.3-7e33b9f619fc6aad3d3f91f6ee38f942bcb40bd4",
             "jar": "fabric/build/libs/tessellate-fabric-1.3.0+26.3-mt.37.jar", "sha256": null}
  },
  "runs": [
    {"name": "1-travel-profile", "build": "mt37", "bench": ["--scenarios", "travel", "--variants", "mod", "--measure", "600", "--sprint", "0", "--spark-profile", "--extra-mods", "{content_mods}"]}
  ]
}
```

### q42-mt37-spread-profile (runner)
One spread run on mt.37 with spark profiling every thread, content mods. In q40 building the
spawn state took about 3 ms of the main thread's tick; this shows what inside it costs. Runs after
q41. Push the raw output only.

```runner
{
  "builds": {
    "mt37": {"run": 52697413816,
             "artifact": "tessellate-26.3-7e33b9f619fc6aad3d3f91f6ee38f942bcb40bd4",
             "jar": "fabric/build/libs/tessellate-fabric-1.3.0+26.3-mt.37.jar", "sha256": null}
  },
  "runs": [
    {"name": "1-spread-profile", "build": "mt37", "bench": ["--scenarios", "spread", "--variants", "mod", "--measure", "600", "--sprint", "0", "--spark-profile", "--extra-mods", "{content_mods}"]}
  ]
}
```

### q43-mt37-vs-mt38 (runner)
Eight runs, content mods: four travel then four spread, alternating mt.38 and mt.37. mt.38 adds a
small per-worker cache for chunk lookups and splits the spawn-state timer into vanilla's part and
the mod's snapshot. Runs after q42, and every run should finish before 1 PM your time; skip any run
that would start after noon. Push the raw output only, including the line "worker chunk cache"
from /tessellate regions if the runner captures it.

```runner
{
  "builds": {
    "mt37": {
      "run": 52697413816,
      "artifact": "tessellate-26.3-7e33b9f619fc6aad3d3f91f6ee38f942bcb40bd4",
      "jar": "fabric/build/libs/tessellate-fabric-1.3.0+26.3-mt.37.jar",
      "sha256": null
    },
    "mt38": {
      "run": 52747980499,
      "artifact": "tessellate-26.3-29e4283b3fd1e73d11f933daf097e23cf13db2ac",
      "jar": "fabric/build/libs/tessellate-fabric-1.3.0+26.3-mt.38.jar",
      "sha256": null
    }
  },
  "runs": [
    {
      "name": "1-travel-mt38",
      "build": "mt38",
      "bench": [
        "--scenarios",
        "travel",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--extra-mods",
        "{content_mods}"
      ]
    },
    {
      "name": "2-travel-mt37",
      "build": "mt37",
      "bench": [
        "--scenarios",
        "travel",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--extra-mods",
        "{content_mods}"
      ]
    },
    {
      "name": "3-travel-mt38",
      "build": "mt38",
      "bench": [
        "--scenarios",
        "travel",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--extra-mods",
        "{content_mods}"
      ]
    },
    {
      "name": "4-travel-mt37",
      "build": "mt37",
      "bench": [
        "--scenarios",
        "travel",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--extra-mods",
        "{content_mods}"
      ]
    },
    {
      "name": "5-spread-mt38",
      "build": "mt38",
      "bench": [
        "--scenarios",
        "spread",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--extra-mods",
        "{content_mods}"
      ]
    },
    {
      "name": "6-spread-mt37",
      "build": "mt37",
      "bench": [
        "--scenarios",
        "spread",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--extra-mods",
        "{content_mods}"
      ]
    },
    {
      "name": "7-spread-mt38",
      "build": "mt38",
      "bench": [
        "--scenarios",
        "spread",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--extra-mods",
        "{content_mods}"
      ]
    },
    {
      "name": "8-spread-mt37",
      "build": "mt37",
      "bench": [
        "--scenarios",
        "spread",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--extra-mods",
        "{content_mods}"
      ]
    }
  ]
}
```

### q44-mt38-soak (runner)
One 60-minute spread run on mt.38 with the content mods, then a 10-minute sprint. A stress run
for stability with the new chunk cache: crashes, races, serial fallback, stalls, memory over time.
Runs after q43 and should end well before noon; if it would start after noon, skip it. Push the
raw output only.

```runner
{
  "builds": {
    "mt38": {
      "run": 52747980499,
      "artifact": "tessellate-26.3-29e4283b3fd1e73d11f933daf097e23cf13db2ac",
      "jar": "fabric/build/libs/tessellate-fabric-1.3.0+26.3-mt.38.jar",
      "sha256": null
    }
  },
  "runs": [
    {
      "name": "1-spread-soak",
      "build": "mt38",
      "bench": [
        "--scenarios",
        "spread",
        "--variants",
        "mod",
        "--measure",
        "3600",
        "--sprint",
        "600",
        "--extra-mods",
        "{content_mods}"
      ]
    }
  ]
}
```

### q45-mt39-travel (runner)
Three travel runs on mt.39, content mods. Every travel run since q39 has had one tick of 3 to 5 s
about a minute in, on every build. mt.39 only adds logging: during any tick over 1 s it writes
"tessellate: slow tick ..." lines naming where the server thread is, which end up in
tessellate-lines.txt. Runs after q44; skip any run that would start after noon. Push the raw
output only.

```runner
{
  "builds": {
    "mt39": {
      "run": 52766344514,
      "artifact": "tessellate-26.3-c1d5d1190d9806d73b6b040abdda7e24a7ffad16",
      "jar": "fabric/build/libs/tessellate-fabric-1.3.0+26.3-mt.39.jar",
      "sha256": null
    }
  },
  "runs": [
    {
      "name": "1-travel",
      "build": "mt39",
      "bench": [
        "--scenarios",
        "travel",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--extra-mods",
        "{content_mods}"
      ]
    },
    {
      "name": "2-travel",
      "build": "mt39",
      "bench": [
        "--scenarios",
        "travel",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--extra-mods",
        "{content_mods}"
      ]
    },
    {
      "name": "3-travel",
      "build": "mt39",
      "bench": [
        "--scenarios",
        "travel",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--extra-mods",
        "{content_mods}"
      ]
    }
  ]
}
```

### q46-mt39-soak-90 (runner)
One 90-minute spread run on mt.39 with the content mods, then a 1200-tick sprint: the soak that
PASS-CRITERIA item 1 asks for, on the build now on main. It takes about 95 minutes, so start it
only if it can finish by 1 PM your time; otherwise skip it and stop the loop as planned. Push the
raw output and the heap-after-GC file only.

```runner
{
  "builds": {
    "mt39": {
      "run": 52766344514,
      "artifact": "tessellate-26.3-c1d5d1190d9806d73b6b040abdda7e24a7ffad16",
      "jar": "fabric/build/libs/tessellate-fabric-1.3.0+26.3-mt.39.jar",
      "sha256": null
    }
  },
  "runs": [
    {
      "name": "1-spread-soak-90",
      "build": "mt39",
      "bench": [
        "--scenarios",
        "spread",
        "--variants",
        "mod",
        "--measure",
        "5400",
        "--sprint",
        "1200",
        "--extra-mods",
        "{content_mods}"
      ]
    }
  ]
}
```

### q47-mt40-vs-mt39-travel (runner)
Six travel runs, content mods, alternating mt.40 and mt.39. mt.40 lets a mob at the edge of the
loaded area wait for its chunk instead of freezing the server, which should remove the 3 to 5 s
tick seen about a minute into every travel run so far. Counts for PASS-CRITERIA items 1 and 9
(three travel runs on mt.40, p99 under 100 ms) and item 8. Runs first. Push the raw output only,
including the "waited for loading chunks" and "slow tick" lines.

```runner
{
  "builds": {
    "mt40": {
      "run": 52873871629,
      "artifact": "tessellate-26.3-20b5775aa0d02e829de55806aa07e06782184825",
      "jar": "fabric/build/libs/tessellate-fabric-1.3.0+26.3-mt.40.jar",
      "sha256": null
    },
    "mt39": {
      "run": 52766344514,
      "artifact": "tessellate-26.3-c1d5d1190d9806d73b6b040abdda7e24a7ffad16",
      "jar": "fabric/build/libs/tessellate-fabric-1.3.0+26.3-mt.39.jar",
      "sha256": null
    }
  },
  "runs": [
    {
      "name": "1-travel-mt40",
      "build": "mt40",
      "bench": [
        "--scenarios",
        "travel",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--extra-mods",
        "{content_mods}"
      ]
    },
    {
      "name": "2-travel-mt39",
      "build": "mt39",
      "bench": [
        "--scenarios",
        "travel",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--extra-mods",
        "{content_mods}"
      ]
    },
    {
      "name": "3-travel-mt40",
      "build": "mt40",
      "bench": [
        "--scenarios",
        "travel",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--extra-mods",
        "{content_mods}"
      ]
    },
    {
      "name": "4-travel-mt39",
      "build": "mt39",
      "bench": [
        "--scenarios",
        "travel",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--extra-mods",
        "{content_mods}"
      ]
    },
    {
      "name": "5-travel-mt40",
      "build": "mt40",
      "bench": [
        "--scenarios",
        "travel",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--extra-mods",
        "{content_mods}"
      ]
    },
    {
      "name": "6-travel-mt39",
      "build": "mt39",
      "bench": [
        "--scenarios",
        "travel",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--extra-mods",
        "{content_mods}"
      ]
    }
  ]
}
```

### q48-mt41-travel-and-crowded (runner)
Replaces the earlier q48 (not started): mt.40's fix for the travel freeze did not work (q47 run 1),
and mt.41 fixes it (the waiting mob adds a loading ticket and no longer asks the game to fetch the
chunk, which waited on the server thread). mt.41 passed every cloud check. First three travel runs
on mt.41, to see whether the freeze is gone (compare with q47's mt.39 runs), then six crowded runs
alternating mt.41 and mt.39. Push the raw output only, with the "waited for loading chunks" and
"slow tick" lines.

```runner
{
  "builds": {
    "mt41": {
      "run": 52879454419,
      "artifact": "tessellate-26.3-568f8566353693895dae4620d0a7c0a5f6ef2669",
      "jar": "fabric/build/libs/tessellate-fabric-1.3.0+26.3-mt.41.jar",
      "sha256": null
    },
    "mt39": {
      "run": 52766344514,
      "artifact": "tessellate-26.3-c1d5d1190d9806d73b6b040abdda7e24a7ffad16",
      "jar": "fabric/build/libs/tessellate-fabric-1.3.0+26.3-mt.39.jar",
      "sha256": null
    }
  },
  "runs": [
    {
      "name": "1-travel-mt41",
      "build": "mt41",
      "bench": [
        "--scenarios",
        "travel",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--extra-mods",
        "{content_mods}"
      ]
    },
    {
      "name": "2-travel-mt41",
      "build": "mt41",
      "bench": [
        "--scenarios",
        "travel",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--extra-mods",
        "{content_mods}"
      ]
    },
    {
      "name": "3-travel-mt41",
      "build": "mt41",
      "bench": [
        "--scenarios",
        "travel",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--extra-mods",
        "{content_mods}"
      ]
    },
    {
      "name": "4-crowded-mt41",
      "build": "mt41",
      "bench": [
        "--scenarios",
        "crowded",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "600",
        "--extra-mods",
        "{content_mods}"
      ]
    },
    {
      "name": "5-crowded-mt39",
      "build": "mt39",
      "bench": [
        "--scenarios",
        "crowded",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "600",
        "--extra-mods",
        "{content_mods}"
      ]
    },
    {
      "name": "6-crowded-mt41",
      "build": "mt41",
      "bench": [
        "--scenarios",
        "crowded",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "600",
        "--extra-mods",
        "{content_mods}"
      ]
    },
    {
      "name": "7-crowded-mt39",
      "build": "mt39",
      "bench": [
        "--scenarios",
        "crowded",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "600",
        "--extra-mods",
        "{content_mods}"
      ]
    },
    {
      "name": "8-crowded-mt41",
      "build": "mt41",
      "bench": [
        "--scenarios",
        "crowded",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "600",
        "--extra-mods",
        "{content_mods}"
      ]
    },
    {
      "name": "9-crowded-mt39",
      "build": "mt39",
      "bench": [
        "--scenarios",
        "crowded",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "600",
        "--extra-mods",
        "{content_mods}"
      ]
    }
  ]
}
```

### q49-mt41-vs-mt39-spread (runner)
Replaces the earlier q49 (not started): six spread runs, content mods, alternating mt.41 and
mt.39. Runs after q48. Push the raw output only.

```runner
{
  "builds": {
    "mt41": {
      "run": 52879454419,
      "artifact": "tessellate-26.3-568f8566353693895dae4620d0a7c0a5f6ef2669",
      "jar": "fabric/build/libs/tessellate-fabric-1.3.0+26.3-mt.41.jar",
      "sha256": null
    },
    "mt39": {
      "run": 52766344514,
      "artifact": "tessellate-26.3-c1d5d1190d9806d73b6b040abdda7e24a7ffad16",
      "jar": "fabric/build/libs/tessellate-fabric-1.3.0+26.3-mt.39.jar",
      "sha256": null
    }
  },
  "runs": [
    {
      "name": "1-spread-mt41",
      "build": "mt41",
      "bench": [
        "--scenarios",
        "spread",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--extra-mods",
        "{content_mods}"
      ]
    },
    {
      "name": "2-spread-mt39",
      "build": "mt39",
      "bench": [
        "--scenarios",
        "spread",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--extra-mods",
        "{content_mods}"
      ]
    },
    {
      "name": "3-spread-mt41",
      "build": "mt41",
      "bench": [
        "--scenarios",
        "spread",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--extra-mods",
        "{content_mods}"
      ]
    },
    {
      "name": "4-spread-mt39",
      "build": "mt39",
      "bench": [
        "--scenarios",
        "spread",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--extra-mods",
        "{content_mods}"
      ]
    },
    {
      "name": "5-spread-mt41",
      "build": "mt41",
      "bench": [
        "--scenarios",
        "spread",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--extra-mods",
        "{content_mods}"
      ]
    },
    {
      "name": "6-spread-mt39",
      "build": "mt39",
      "bench": [
        "--scenarios",
        "spread",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--extra-mods",
        "{content_mods}"
      ]
    }
  ]
}
```

### q50-mt41-crowded-6core (runner)
Replaces the earlier q50 (not started): one crowded run on mt.41 limited to 6 cores and 12
threads with a 6 GB heap. Runs after q49. Push the raw output only.

```runner
{
  "builds": {
    "mt41": {
      "run": 52879454419,
      "artifact": "tessellate-26.3-568f8566353693895dae4620d0a7c0a5f6ef2669",
      "jar": "fabric/build/libs/tessellate-fabric-1.3.0+26.3-mt.41.jar",
      "sha256": null
    }
  },
  "runs": [
    {
      "name": "1-crowded-6core",
      "build": "mt41",
      "bench": [
        "--scenarios",
        "crowded",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "600",
        "--cpus",
        "12",
        "--xmx",
        "6G",
        "--extra-mods",
        "{content_mods}"
      ]
    }
  ]
}
```

### q51-mt42-travel-and-soak-90 (runner)
Replaces the earlier q51 entry "q51-mt41-soak-90" (not started; do not run it): mt.41 still froze once in travel (q48 run 2, 5.5 s) because a
mob gave up waiting after 5 s and loaded its chunk the blocking way. mt.42 keeps it waiting while
the chunk loads (only a chunk still missing after 60 s counts as stuck) and passed every cloud check.
Three travel runs on mt.42 first, then one 90-minute spread run on mt.42 with the content mods and a
1200-tick sprint. Push the raw output, the "waited for loading chunks" and "slow tick" lines, and the
heap-after-GC file. Push the travel runs as soon as they finish, before the soak.

```runner
{
  "builds": {
    "mt42": {
      "run": 52896656125,
      "artifact": "tessellate-26.3-719cbe804e254a5bacd526fd19623569a4f9cca3",
      "jar": "fabric/build/libs/tessellate-fabric-1.3.0+26.3-mt.42.jar",
      "sha256": null
    }
  },
  "runs": [
    {
      "name": "1-travel-mt42",
      "build": "mt42",
      "bench": [
        "--scenarios",
        "travel",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--extra-mods",
        "{content_mods}"
      ]
    },
    {
      "name": "2-travel-mt42",
      "build": "mt42",
      "bench": [
        "--scenarios",
        "travel",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--extra-mods",
        "{content_mods}"
      ]
    },
    {
      "name": "3-travel-mt42",
      "build": "mt42",
      "bench": [
        "--scenarios",
        "travel",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--extra-mods",
        "{content_mods}"
      ]
    },
    {
      "name": "4-spread-soak-90",
      "build": "mt42",
      "bench": [
        "--scenarios",
        "spread",
        "--variants",
        "mod",
        "--measure",
        "5400",
        "--sprint",
        "1200",
        "--extra-mods",
        "{content_mods}"
      ]
    }
  ]
}
```

### q51b-control-travel-mt41-mt42 (runner)
Runs after q51 and before q52. A control for q51: all three mt.42 travel runs there were stopped
by the server watchdog (a tick over 60 s, the benchmark's teleports waiting for chunks), while a
game client was open, and there was no other build to compare with. Four travel runs alternating
mt.41 and mt.42 under the same conditions. Before each run, note in the results whether another
program (such as a game client) is using the CPU, as in q48 to q51; nothing on the PC needs to be
changed for this. If a run is stopped by the watchdog, keep going with the next one. Push the raw
output, the slow-tick lines, any crash excerpt and stall file, and the "waited for loading chunks"
lines, after each run if you can. Runs 5 and 6 use --travel-paced: the next moves go out only after
the server has run the last ones, to see whether the benchmark's own queued teleports cause the
long ticks. Pull the scripts again right before run 5 (they must include the fix in the commit
after 1da9d0b: with 287ffd3 alone the players can stop moving) and note in the results the commit
you used. Each travel run's summary.json now has "travel_batches", the number of move batches
sent; please list it for every run.

```runner
{
  "builds": {
    "mt41": {
      "run": 52879454419,
      "artifact": "tessellate-26.3-568f8566353693895dae4620d0a7c0a5f6ef2669",
      "jar": "fabric/build/libs/tessellate-fabric-1.3.0+26.3-mt.41.jar",
      "sha256": null
    },
    "mt42": {
      "run": 52896656125,
      "artifact": "tessellate-26.3-719cbe804e254a5bacd526fd19623569a4f9cca3",
      "jar": "fabric/build/libs/tessellate-fabric-1.3.0+26.3-mt.42.jar",
      "sha256": null
    }
  },
  "runs": [
    {
      "name": "1-travel-mt41",
      "build": "mt41",
      "bench": [
        "--scenarios",
        "travel",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--extra-mods",
        "{content_mods}"
      ]
    },
    {
      "name": "2-travel-mt42",
      "build": "mt42",
      "bench": [
        "--scenarios",
        "travel",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--extra-mods",
        "{content_mods}"
      ]
    },
    {
      "name": "3-travel-mt41",
      "build": "mt41",
      "bench": [
        "--scenarios",
        "travel",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--extra-mods",
        "{content_mods}"
      ]
    },
    {
      "name": "4-travel-mt42",
      "build": "mt42",
      "bench": [
        "--scenarios",
        "travel",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--extra-mods",
        "{content_mods}"
      ]
    },
    {
      "name": "5-travel-paced-mt41",
      "build": "mt41",
      "bench": [
        "--scenarios",
        "travel",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--travel-paced",
        "--extra-mods",
        "{content_mods}"
      ]
    },
    {
      "name": "6-travel-paced-mt42",
      "build": "mt42",
      "bench": [
        "--scenarios",
        "travel",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--travel-paced",
        "--extra-mods",
        "{content_mods}"
      ]
    }
  ]
}
```

### q52-1201-homestead-first (runner, with a one-time setup)
Goes after q51. First look at the 1.20.1 build with Homestead 2.0.2, Distant Horizons 3.5.0 and
Minecraft Comes Alive 7.7.7. Mod only: 5 minutes each crowded, spread and travel.
The mod's slowing of busy areas is off for crowded and spread, so their speeds count as measured.
Travel keeps the mod's normal settings; its report says how many area ticks were slowed.
Its players move on only into land that is loaded already (`--travel-loaded`): teleports into land
that does not exist yet freeze the server with or without the mod.
The scripts come from a newer commit than the build, for that option; the build is unchanged.

One-time setup, in the folder that holds `repo` and `server` (use the PC's own paths from
runner-config.json for `server`, `repo`, `results` and `jars`):

```
git -C repo fetch origin
git -C repo worktree add --detach ../repo-1201 d59be1ee2f45348bae409a79b357b8d5a8b1ef66
python repo-1201/tools/players/setup_server.py --root 1201 --homestead --no-plain --pregen-hours 1 --xmx 8G --eula-from server/eula.txt --queue-repo repo --results results --jars jars
```

- Writes only to the new folders `repo-1201` and `1201`, and copies the EULA answer from `server`.
- Downloads about 1 GB: Homestead's mods (766 MB), Distant Horizons, Minecraft Comes Alive, Chunky
  and spark from Modrinth; Minecraft 1.20.1 and its libraries from Mojang; Java 17 from Adoptium;
  Fabric Loader and API and Architectury from their Maven sites; Carpet 1.4.112 from GitHub.
- Setup starts the server once without the mod, only to make the map around the 17 places the
  runs use (about 23,000 chunks). That stops by itself after 1 hour and keeps what it made.
- Time: 10 to 15 minutes, plus up to 1 hour for the map, plus about 35 minutes for the runs.
  Start it only with 2 hours of the loop left.
- If setup stops with an error, push its last 50 lines with paths removed, and skip this entry.

Run it with the worktree's script and the new config, not the ones for 26.3:

```
python repo-1201/tools/players/run_entry.py --config 1201/runner-homestead.json --entry q52
```

```runner
{
  "builds": {
    "mt2": {
      "run": 52898105618,
      "artifact": "tessellate-1.20.1-f9957646d17a70bd34edaf38a32ca87ac6f15bc9",
      "jar": "tessellate-fabric-1.3.0+1.20.1-mt.2.jar",
      "sha256": null
    }
  },
  "runs": [
    {
      "name": "1-crowded",
      "build": "mt2",
      "bench": [
        "--scenarios",
        "crowded",
        "--variants",
        "mod",
        "--measure",
        "300",
        "--sprint",
        "600",
        "--tessellate-set",
        "regions.adaptiveThrottling=false"
      ]
    },
    {
      "name": "2-spread",
      "build": "mt2",
      "bench": [
        "--scenarios",
        "spread",
        "--variants",
        "mod",
        "--measure",
        "300",
        "--sprint",
        "600",
        "--tessellate-set",
        "regions.adaptiveThrottling=false"
      ]
    },
    {
      "name": "3-travel",
      "build": "mt2",
      "bench": [
        "--scenarios",
        "travel",
        "--variants",
        "mod",
        "--measure",
        "300",
        "--sprint",
        "0",
        "--travel-loaded"
      ]
    }
  ]
}
```

### q53-travel-loaded-mt39-mt42 (runner)
Runs after q52, and only after it; it uses the 26.3 server and scripts, not the 1.20.1 ones.
Travel where the players move on only into land that is already loaded (--travel-loaded, scripts
at 8198fb1 or newer; note the commit you used), as real players do, so the benchmark's own
teleports no longer make the server load new land. This shows whether mt.42 removes the whale
freeze (a mob waiting for a chunk) compared with mt.39, which has no wait. Four runs alternating
mt.39 and mt.42. Before each run, note whether another program is using the CPU. If a run is
stopped by the watchdog, go on with the next one. Push the raw output, the slow-tick lines, any
crash excerpt and stall file, the "waited for loading chunks" lines and each run's
"travel_batches" from summary.json, after each run if you can.

```runner
{
  "builds": {
    "mt39": {
      "run": 52766344514,
      "artifact": "tessellate-26.3-c1d5d1190d9806d73b6b040abdda7e24a7ffad16",
      "jar": "fabric/build/libs/tessellate-fabric-1.3.0+26.3-mt.39.jar",
      "sha256": null
    },
    "mt42": {
      "run": 52896656125,
      "artifact": "tessellate-26.3-719cbe804e254a5bacd526fd19623569a4f9cca3",
      "jar": "fabric/build/libs/tessellate-fabric-1.3.0+26.3-mt.42.jar",
      "sha256": null
    }
  },
  "runs": [
    {
      "name": "1-travel-loaded-mt39",
      "build": "mt39",
      "bench": [
        "--scenarios",
        "travel",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--travel-loaded",
        "--extra-mods",
        "{content_mods}"
      ]
    },
    {
      "name": "2-travel-loaded-mt42",
      "build": "mt42",
      "bench": [
        "--scenarios",
        "travel",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--travel-loaded",
        "--extra-mods",
        "{content_mods}"
      ]
    },
    {
      "name": "3-travel-loaded-mt39",
      "build": "mt39",
      "bench": [
        "--scenarios",
        "travel",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--travel-loaded",
        "--extra-mods",
        "{content_mods}"
      ]
    },
    {
      "name": "4-travel-loaded-mt42",
      "build": "mt42",
      "bench": [
        "--scenarios",
        "travel",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--travel-loaded",
        "--extra-mods",
        "{content_mods}"
      ]
    }
  ]
}
```

### q54-1201-homestead-first (runner, goes on with q52's setup)
Takes the place of q52, whose setup stopped on a network timeout. First look at the 1.20.1 build with Homestead 2.0.2, Distant Horizons 3.5.0 and
Minecraft Comes Alive 7.7.7. Mod only: 5 minutes each crowded, spread and travel.
The mod's slowing of busy areas is off for crowded and spread, so their speeds count as measured.
Travel keeps the mod's normal settings; its report says how many area ticks were slowed.
Its players move on only into land that is loaded already (`--travel-loaded`): teleports into land
that does not exist yet freeze the server with or without the mod.
The scripts come from a newer commit than the build, for that option; the build is unchanged.

Setup, in the folder that holds `repo`, `repo-1201`, `1201` and `server` (use the PC's own paths
from runner-config.json for `server`, `repo`, `results` and `jars`, and `--gh` as in q52). Leave the
`1201` folder as it is: the setup keeps every file whose size and hash match the pack's own list,
fetches the rest again (the cut-short twigs jar too), and tries again after a timeout.

```
git -C repo fetch origin
git -C repo-1201 checkout --detach 87a3894e441488fb2331046d665ed279b9b68eba
python repo-1201/tools/players/setup_server.py --root 1201 --homestead --no-plain --pregen-hours 1 --xmx 8G --eula-from server/eula.txt --queue-repo repo --results results --jars jars
```

- Writes only to the folders `repo-1201` and `1201`, and copies the EULA answer from `server`.
- Downloads what is still missing of q52's list, the same files from the same places: Homestead's mods (766 MB), Distant Horizons, Minecraft Comes Alive, Chunky
  and spark from Modrinth; Minecraft 1.20.1 and its libraries from Mojang; Java 17 from Adoptium;
  Fabric Loader and API and Architectury from their Maven sites; Carpet 1.4.112 from GitHub.
- Setup starts the server once without the mod, only to make the map around the 17 places the
  runs use (about 23,000 chunks). That stops by itself after 1 hour and keeps what it made.
- Time: about 10 minutes, plus up to 1 hour for the map, plus about 35 minutes for the runs.
  Start it only with 2 hours of the loop left.
- A line that says "trying again" is normal. After six failed tries for one file it stops; the same
  command then goes on from there, so run it once more before giving up.
- If that second try stops with an error too, push its last 50 lines with paths removed, and skip
  this entry.

Run it with the worktree's script and the new config, not the ones for 26.3:

```
python repo-1201/tools/players/run_entry.py --config 1201/runner-homestead.json --entry q54
```

```runner
{
  "builds": {
    "mt2": {
      "run": 52898105618,
      "artifact": "tessellate-1.20.1-f9957646d17a70bd34edaf38a32ca87ac6f15bc9",
      "jar": "tessellate-fabric-1.3.0+1.20.1-mt.2.jar",
      "sha256": null
    }
  },
  "runs": [
    {
      "name": "1-crowded",
      "build": "mt2",
      "bench": [
        "--scenarios",
        "crowded",
        "--variants",
        "mod",
        "--measure",
        "300",
        "--sprint",
        "600",
        "--tessellate-set",
        "regions.adaptiveThrottling=false"
      ]
    },
    {
      "name": "2-spread",
      "build": "mt2",
      "bench": [
        "--scenarios",
        "spread",
        "--variants",
        "mod",
        "--measure",
        "300",
        "--sprint",
        "600",
        "--tessellate-set",
        "regions.adaptiveThrottling=false"
      ]
    },
    {
      "name": "3-travel",
      "build": "mt2",
      "bench": [
        "--scenarios",
        "travel",
        "--variants",
        "mod",
        "--measure",
        "300",
        "--sprint",
        "0",
        "--travel-loaded"
      ]
    }
  ]
}
```

### q55-1201-spread-stop (runner, Homestead on 1.20.1)
q54's spread server ran out of memory while it stopped, although the heap had room: Java 17's
collector gives up when native code holds the heap at the wrong moment. Runs 1, 2 and 4 use two
Java options that should prevent that; runs 3 and 5 use Java's defaults, to see how often it
happens. Run 2 also records where the time of a tick goes. Mod only, all with the slowing of
busy areas off.

No setup and nothing to download except the build. In the folder that holds `repo`, `repo-1201`
and `1201`:

```
git -C repo pull
git -C repo-1201 fetch origin claude/backport-1.20.1
git -C repo-1201 checkout --detach fd687056860a454f1518ed223cf49a004dd155ab
python repo-1201/tools/players/run_entry.py --config 1201/runner-homestead.json --entry q55
```

- About 35 minutes. No game open, and other programs on 3 of the 16 threads or fewer.
- A stop that fails is what runs 3 and 5 look for: let the script end it (it waits 3 minutes),
  and go on with the next run.
- Push what the script wrote to `results/q55`, nothing more is needed.

```runner
{
  "builds": {
    "mt7": {
      "run": 52938982492,
      "artifact": "tessellate-1.20.1-87a3894e441488fb2331046d665ed279b9b68eba",
      "jar": "tessellate-fabric-1.3.0+1.20.1-mt.7.jar",
      "sha256": null
    }
  },
  "runs": [
    {
      "name": "1-spread-options",
      "build": "mt7",
      "bench": [
        "--scenarios",
        "spread",
        "--variants",
        "mod",
        "--measure",
        "300",
        "--sprint",
        "0",
        "--tessellate-set",
        "regions.adaptiveThrottling=false",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    },
    {
      "name": "2-spread-options-profile",
      "build": "mt7",
      "bench": [
        "--scenarios",
        "spread",
        "--variants",
        "mod",
        "--measure",
        "120",
        "--sprint",
        "0",
        "--tessellate-set",
        "regions.adaptiveThrottling=false",
        "--spark-profile",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    },
    {
      "name": "3-stop-defaults",
      "build": "mt7",
      "bench": [
        "--scenarios",
        "spread",
        "--variants",
        "mod",
        "--measure",
        "20",
        "--sprint",
        "0",
        "--tessellate-set",
        "regions.adaptiveThrottling=false"
      ]
    },
    {
      "name": "4-stop-options",
      "build": "mt7",
      "bench": [
        "--scenarios",
        "spread",
        "--variants",
        "mod",
        "--measure",
        "20",
        "--sprint",
        "0",
        "--tessellate-set",
        "regions.adaptiveThrottling=false",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    },
    {
      "name": "5-stop-defaults-again",
      "build": "mt7",
      "bench": [
        "--scenarios",
        "spread",
        "--variants",
        "mod",
        "--measure",
        "20",
        "--sprint",
        "0",
        "--tessellate-set",
        "regions.adaptiveThrottling=false"
      ]
    }
  ]
}
```

### q56-1201-mt11 (runner, Homestead on 1.20.1)
The build after q55's findings: datapack searches that cannot find anything end at once, loaded
land is sorted into areas faster, the mob count skips biome lookups it does not need, and a server
that is stopping hands out chunks while it waits, which is what q55's run 4 hung on. Runs 1 to 4
measure; runs 5 and 6 stop the server while it is still making terrain. Mod only, all with the two
Java options that kept q55's stops from failing.

No setup and nothing to download except the build. In the folder that holds `repo`, `repo-1201`
and `1201`:

```
git -C repo pull
git -C repo-1201 fetch origin claude/backport-1.20.1
git -C repo-1201 checkout --detach 0f56cf3afde24e68bf4572f449e877c55de572b7
python repo-1201/tools/players/run_entry.py --config 1201/runner-homestead.json --entry q56
```

- About 45 minutes. No game open, and other programs on 3 of the 16 threads or fewer.
- If a stop hangs, let the script end it (it waits 3 minutes), and go on with the next run.
- Push what the script wrote to `results/q56`, nothing more is needed.

```runner
{
  "builds": {
    "mt11": {
      "run": 52959602133,
      "artifact": "tessellate-1.20.1-0f56cf3afde24e68bf4572f449e877c55de572b7",
      "jar": "tessellate-fabric-1.3.0+1.20.1-mt.11.jar",
      "sha256": null
    }
  },
  "runs": [
    {
      "name": "1-spread",
      "build": "mt11",
      "bench": [
        "--scenarios",
        "spread",
        "--variants",
        "mod",
        "--measure",
        "300",
        "--sprint",
        "600",
        "--tessellate-set",
        "regions.adaptiveThrottling=false",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    },
    {
      "name": "2-crowded",
      "build": "mt11",
      "bench": [
        "--scenarios",
        "crowded",
        "--variants",
        "mod",
        "--measure",
        "300",
        "--sprint",
        "600",
        "--tessellate-set",
        "regions.adaptiveThrottling=false",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    },
    {
      "name": "3-spread-profile",
      "build": "mt11",
      "bench": [
        "--scenarios",
        "spread",
        "--variants",
        "mod",
        "--measure",
        "120",
        "--sprint",
        "0",
        "--spark-profile",
        "--tessellate-set",
        "regions.adaptiveThrottling=false",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    },
    {
      "name": "4-travel",
      "build": "mt11",
      "bench": [
        "--scenarios",
        "travel",
        "--variants",
        "mod",
        "--measure",
        "300",
        "--sprint",
        "0",
        "--travel-loaded",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    },
    {
      "name": "5-stop-while-generating",
      "build": "mt11",
      "bench": [
        "--scenarios",
        "travel",
        "--variants",
        "mod",
        "--measure",
        "30",
        "--sprint",
        "0",
        "--travel-loaded",
        "--stop-at-once",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    },
    {
      "name": "6-stop-while-generating-again",
      "build": "mt11",
      "bench": [
        "--scenarios",
        "travel",
        "--variants",
        "mod",
        "--measure",
        "45",
        "--sprint",
        "0",
        "--travel-loaded",
        "--stop-at-once",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    }
  ]
}
```

### q57-1201-mt15 (runner, Homestead on 1.20.1)
q56 showed that Homestead's datapacks still take a fifth of the spread-out tick, and that a stop
while terrain is being made takes 40 seconds. This build ends more of the datapacks' searches at
once, looks only at the creatures of the types a search names, remembers creature sizes for
Pehkui, and hands out chunks to a stopping server only when its stop seems stuck. Same runs as
q56, with a profile of the crowded scenario in place of the second stop. Mod only, all with the
two Java options.

No setup and nothing to download except the build. In the folder that holds `repo`, `repo-1201`
and `1201`:

```
git -C repo pull
git -C repo-1201 fetch origin claude/backport-1.20.1
git -C repo-1201 checkout --detach e0d636bd09a2192ca35ae02383e1bc13c2fb5c82
python repo-1201/tools/players/run_entry.py --config 1201/runner-homestead.json --entry q57
```

- About 45 minutes. No game open, and other programs on 3 of the 16 threads or fewer.
- If a stop hangs, let the script end it (it waits 3 minutes), and go on with the next run.
- Push what the script wrote to `results/q57`, nothing more is needed.

```runner
{
  "builds": {
    "mt15": {
      "run": 52967451865,
      "artifact": "tessellate-1.20.1-e0d636bd09a2192ca35ae02383e1bc13c2fb5c82",
      "jar": "tessellate-fabric-1.3.0+1.20.1-mt.15.jar",
      "sha256": null
    }
  },
  "runs": [
    {
      "name": "1-spread",
      "build": "mt15",
      "bench": [
        "--scenarios",
        "spread",
        "--variants",
        "mod",
        "--measure",
        "300",
        "--sprint",
        "600",
        "--tessellate-set",
        "regions.adaptiveThrottling=false",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    },
    {
      "name": "2-crowded",
      "build": "mt15",
      "bench": [
        "--scenarios",
        "crowded",
        "--variants",
        "mod",
        "--measure",
        "300",
        "--sprint",
        "600",
        "--tessellate-set",
        "regions.adaptiveThrottling=false",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    },
    {
      "name": "3-spread-profile",
      "build": "mt15",
      "bench": [
        "--scenarios",
        "spread",
        "--variants",
        "mod",
        "--measure",
        "120",
        "--sprint",
        "0",
        "--spark-profile",
        "--tessellate-set",
        "regions.adaptiveThrottling=false",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    },
    {
      "name": "4-crowded-profile",
      "build": "mt15",
      "bench": [
        "--scenarios",
        "crowded",
        "--variants",
        "mod",
        "--measure",
        "120",
        "--sprint",
        "0",
        "--spark-profile",
        "--tessellate-set",
        "regions.adaptiveThrottling=false",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    },
    {
      "name": "5-travel",
      "build": "mt15",
      "bench": [
        "--scenarios",
        "travel",
        "--variants",
        "mod",
        "--measure",
        "300",
        "--sprint",
        "0",
        "--travel-loaded",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    },
    {
      "name": "6-stop-while-generating",
      "build": "mt15",
      "bench": [
        "--scenarios",
        "travel",
        "--variants",
        "mod",
        "--measure",
        "30",
        "--sprint",
        "0",
        "--travel-loaded",
        "--stop-at-once",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    }
  ]
}
```

### q58-1201-mt18 (runner, Homestead on 1.20.1)
q57's run 3 waited 60 s in its stop where q55's run 4 hung. This build answers the terrain jobs'
requests for chunks at once while the server stops, and it ends two more of the datapacks'
searches early. Runs 1 to 3 measure as q57 did; runs 4 to 7 are short and stop the server at once,
three of them with the players spread out, where both hangs came. Mod only, all with the two Java
options.

No setup and nothing to download except the build. In the folder that holds `repo`, `repo-1201`
and `1201`:

```
git -C repo pull
git -C repo-1201 fetch origin claude/backport-1.20.1
git -C repo-1201 checkout --detach 731fedfc6c5e2ad6e0bc372fb57616ed9d2c78f5
python repo-1201/tools/players/run_entry.py --config 1201/runner-homestead.json --entry q58
```

- About 45 minutes. No game open, and other programs on 3 of the 16 threads or fewer.
- If a stop hangs, let the script end it (it waits 3 minutes), and go on with the next run.
- Push what the script wrote to `results/q58`, nothing more is needed.

```runner
{
  "builds": {
    "mt18": {
      "run": 52978858012,
      "artifact": "tessellate-1.20.1-731fedfc6c5e2ad6e0bc372fb57616ed9d2c78f5",
      "jar": "tessellate-fabric-1.3.0+1.20.1-mt.18.jar",
      "sha256": null
    }
  },
  "runs": [
    {
      "name": "1-spread",
      "build": "mt18",
      "bench": [
        "--scenarios",
        "spread",
        "--variants",
        "mod",
        "--measure",
        "300",
        "--sprint",
        "600",
        "--tessellate-set",
        "regions.adaptiveThrottling=false",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    },
    {
      "name": "2-crowded",
      "build": "mt18",
      "bench": [
        "--scenarios",
        "crowded",
        "--variants",
        "mod",
        "--measure",
        "300",
        "--sprint",
        "600",
        "--tessellate-set",
        "regions.adaptiveThrottling=false",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    },
    {
      "name": "3-spread-profile",
      "build": "mt18",
      "bench": [
        "--scenarios",
        "spread",
        "--variants",
        "mod",
        "--measure",
        "120",
        "--sprint",
        "0",
        "--spark-profile",
        "--tessellate-set",
        "regions.adaptiveThrottling=false",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    },
    {
      "name": "4-stop-spread",
      "build": "mt18",
      "bench": [
        "--scenarios",
        "spread",
        "--variants",
        "mod",
        "--measure",
        "20",
        "--sprint",
        "0",
        "--stop-at-once",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    },
    {
      "name": "5-stop-spread",
      "build": "mt18",
      "bench": [
        "--scenarios",
        "spread",
        "--variants",
        "mod",
        "--measure",
        "40",
        "--sprint",
        "0",
        "--stop-at-once",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    },
    {
      "name": "6-stop-spread",
      "build": "mt18",
      "bench": [
        "--scenarios",
        "spread",
        "--variants",
        "mod",
        "--measure",
        "60",
        "--sprint",
        "0",
        "--stop-at-once",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    },
    {
      "name": "7-stop-travel",
      "build": "mt18",
      "bench": [
        "--scenarios",
        "travel",
        "--variants",
        "mod",
        "--measure",
        "30",
        "--sprint",
        "0",
        "--travel-loaded",
        "--stop-at-once",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    }
  ]
}
```
### q59-1201-mt19 (runner, Homestead on 1.20.1)
In q58's run 4 two regions changed a map of Repurposed Structures at the same moment, and the mod
ran serially for two minutes. This build guards that map and the similar ones of 10 other mods.
Longer runs than q58's, to see whether any such clash is left. Mod only, all with the two Java
options.

No setup and nothing to download except the build. In the folder that holds `repo`, `repo-1201`
and `1201`:

```
git -C repo pull
git -C repo-1201 fetch origin claude/backport-1.20.1
git -C repo-1201 checkout --detach a7b86b84b5d90dfcb83ebbc695241af110d19071
python repo-1201/tools/players/run_entry.py --config 1201/runner-homestead.json --entry q59
```

- About 60 minutes. No game open, and other programs on 3 of the 16 threads or fewer.
- If a stop hangs, let the script end it (it waits 3 minutes), and go on with the next run.
- Push what the script wrote to `results/q59`, nothing more is needed.

```runner
{
  "builds": {
    "mt19": {
      "run": 52998739613,
      "artifact": "tessellate-1.20.1-a7b86b84b5d90dfcb83ebbc695241af110d19071",
      "jar": "tessellate-fabric-1.3.0+1.20.1-mt.19.jar",
      "sha256": null
    }
  },
  "runs": [
    {
      "name": "1-spread",
      "build": "mt19",
      "bench": [
        "--scenarios",
        "spread",
        "--variants",
        "mod",
        "--measure",
        "900",
        "--sprint",
        "0",
        "--tessellate-set",
        "regions.adaptiveThrottling=false",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    },
    {
      "name": "2-crowded",
      "build": "mt19",
      "bench": [
        "--scenarios",
        "crowded",
        "--variants",
        "mod",
        "--measure",
        "300",
        "--sprint",
        "0",
        "--tessellate-set",
        "regions.adaptiveThrottling=false",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    },
    {
      "name": "3-spread",
      "build": "mt19",
      "bench": [
        "--scenarios",
        "spread",
        "--variants",
        "mod",
        "--measure",
        "900",
        "--sprint",
        "0",
        "--tessellate-set",
        "regions.adaptiveThrottling=false",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    },
    {
      "name": "4-travel",
      "build": "mt19",
      "bench": [
        "--scenarios",
        "travel",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--travel-loaded",
        "--tessellate-set",
        "regions.adaptiveThrottling=false",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    }
  ]
}
```

### q60-1201-mt21 (runner, Homestead on 1.20.1)
In q59's run 4 the travel server stood still for good: a thread that was making new land asked the
server for that same land and waited for itself. This build answers such questions from the
unfinished land. Three travel runs, where it froze, and one spread run. It also guards the maps
of about 30 more classes in the pack's mods. Mod only, all with the two Java options.

No setup and nothing to download except the build. In the folder that holds `repo`, `repo-1201`
and `1201`:

```
git -C repo pull
git -C repo-1201 fetch origin claude/backport-1.20.1
git -C repo-1201 checkout --detach 2923ed3b6bf84150647d0111449ffede265e6d0d
python repo-1201/tools/players/run_entry.py --config 1201/runner-homestead.json --entry q60
```

- About 60 minutes. No game open, and other programs on 3 of the 16 threads or fewer.
- If a server freezes or a stop hangs, let the script end it, and go on with the next run.
- Push what the script wrote to `results/q60`, nothing more is needed.

```runner
{
  "builds": {
    "mt21": {
      "run": 53013024587,
      "artifact": "tessellate-1.20.1-2923ed3b6bf84150647d0111449ffede265e6d0d",
      "jar": "tessellate-fabric-1.3.0+1.20.1-mt.21.jar",
      "sha256": null
    }
  },
  "runs": [
    {
      "name": "1-travel",
      "build": "mt21",
      "bench": [
        "--scenarios",
        "travel",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--travel-loaded",
        "--tessellate-set",
        "regions.adaptiveThrottling=false",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    },
    {
      "name": "2-travel",
      "build": "mt21",
      "bench": [
        "--scenarios",
        "travel",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--travel-loaded",
        "--tessellate-set",
        "regions.adaptiveThrottling=false",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    },
    {
      "name": "3-travel",
      "build": "mt21",
      "bench": [
        "--scenarios",
        "travel",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--travel-loaded",
        "--tessellate-set",
        "regions.adaptiveThrottling=false",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    },
    {
      "name": "4-spread",
      "build": "mt21",
      "bench": [
        "--scenarios",
        "spread",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--tessellate-set",
        "regions.adaptiveThrottling=false",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    }
  ]
}
```

### q61-1201-mt22 (runner, Homestead on 1.20.1)
mt.22 sorts the block entities into regions only after a change instead of every tick, which took
about 3.5% of q58's spread tick. Spread runs of mt.22 and mt.21 in turns, then one crowded run.
mt.22 also times the writing of changed chunks on the main thread (`chunk-saves`). Mod only, all
with the two Java options.

No setup and nothing to download except the two builds. In the folder that holds `repo`,
`repo-1201` and `1201`:

```
git -C repo pull
git -C repo-1201 fetch origin claude/backport-1.20.1
git -C repo-1201 checkout --detach 63c19d96ce1737c33b61bf0aeb4da1941aa3fbde
python repo-1201/tools/players/run_entry.py --config 1201/runner-homestead.json --entry q61
```

- About 75 minutes. No game open, and other programs on 3 of the 16 threads or fewer.
- If a server freezes or a stop hangs, let the script end it, and go on with the next run.
- Push what the script wrote to `results/q61`, nothing more is needed.

```runner
{
  "builds": {
    "mt22": {
      "run": 53020078756,
      "artifact": "tessellate-1.20.1-63c19d96ce1737c33b61bf0aeb4da1941aa3fbde",
      "jar": "tessellate-fabric-1.3.0+1.20.1-mt.22.jar",
      "sha256": null
    },
    "mt21": {
      "run": 53013024587,
      "artifact": "tessellate-1.20.1-2923ed3b6bf84150647d0111449ffede265e6d0d",
      "jar": "tessellate-fabric-1.3.0+1.20.1-mt.21.jar",
      "sha256": null
    }
  },
  "runs": [
    {
      "name": "1-spread-mt22",
      "build": "mt22",
      "bench": [
        "--scenarios",
        "spread",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--tessellate-set",
        "regions.adaptiveThrottling=false",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    },
    {
      "name": "2-spread-mt21",
      "build": "mt21",
      "bench": [
        "--scenarios",
        "spread",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--tessellate-set",
        "regions.adaptiveThrottling=false",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    },
    {
      "name": "3-spread-mt22",
      "build": "mt22",
      "bench": [
        "--scenarios",
        "spread",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--tessellate-set",
        "regions.adaptiveThrottling=false",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    },
    {
      "name": "4-spread-mt21",
      "build": "mt21",
      "bench": [
        "--scenarios",
        "spread",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--tessellate-set",
        "regions.adaptiveThrottling=false",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    },
    {
      "name": "5-crowded-mt22",
      "build": "mt22",
      "bench": [
        "--scenarios",
        "crowded",
        "--variants",
        "mod",
        "--measure",
        "300",
        "--sprint",
        "0",
        "--tessellate-set",
        "regions.adaptiveThrottling=false",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    }
  ]
}
```

### q62-1201-without-the-mod (runner, Homestead on 1.20.1 without Tessellate)
One baseline: the same Homestead pack, world, players and Java options as q60 and q61, without
Tessellate (`--variants vanilla` leaves only its jar out). The owner agreed to this one run on
December 31. It covers these three runs and nothing else; the four-setup benchmark still waits for
its own yes. The runner wants a build name, so the entry names mt.21, but its jar is not used.

No setup and nothing to download. In the folder that holds `repo`, `repo-1201` and `1201`:

```
git -C repo pull
git -C repo-1201 fetch origin claude/backport-1.20.1
git -C repo-1201 checkout --detach 2923ed3b6bf84150647d0111449ffede265e6d0d
python repo-1201/tools/players/run_entry.py --config 1201/runner-homestead.json --entry q62
```

- About 35 minutes, after q61. No game open, and other programs on 3 of the 16 threads or fewer;
  say in the notes how much they used.
- The travel server may stand still for good, as in q59: by its code the pack can do that
  without Tessellate too, and the fix is in Tessellate. Let the script end it, and push what was measured.
- Check that `tessellate` is not in any run's mod list, and say so in the notes.
- Push what the script wrote to `results/q62`, nothing more is needed.

```runner
{
  "builds": {
    "mt21": {
      "run": 53013024587,
      "artifact": "tessellate-1.20.1-2923ed3b6bf84150647d0111449ffede265e6d0d",
      "jar": "tessellate-fabric-1.3.0+1.20.1-mt.21.jar",
      "sha256": null
    }
  },
  "runs": [
    {
      "name": "1-crowded-without",
      "build": "mt21",
      "bench": [
        "--scenarios",
        "crowded",
        "--variants",
        "vanilla",
        "--measure",
        "300",
        "--sprint",
        "0",
        "--tessellate-set",
        "regions.adaptiveThrottling=false",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    },
    {
      "name": "2-spread-without",
      "build": "mt21",
      "bench": [
        "--scenarios",
        "spread",
        "--variants",
        "vanilla",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--tessellate-set",
        "regions.adaptiveThrottling=false",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    },
    {
      "name": "3-travel-without",
      "build": "mt21",
      "bench": [
        "--scenarios",
        "travel",
        "--variants",
        "vanilla",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--travel-loaded",
        "--tessellate-set",
        "regions.adaptiveThrottling=false",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    }
  ]
}
```

### q63-1201-mt23 (runner, Homestead on 1.20.1)
mt.23 looks for changed chunks to save in turns: an eighth of the loaded chunks each tick instead of
all of them, which took about 5 ms of q61's spread tick. Two spread runs and one travel run as in
q60 and q61. Mod only, all with the two Java options.

No setup and nothing to download except the build. In the folder that holds `repo`, `repo-1201`
and `1201`:

```
git -C repo pull
git -C repo-1201 fetch origin claude/backport-1.20.1
git -C repo-1201 checkout --detach 518647ef0a97c70ec1cd470c541f6dda950a9657
python repo-1201/tools/players/run_entry.py --config 1201/runner-homestead.json --entry q63
```

- About 40 minutes. No game open, and other programs on 3 of the 16 threads or fewer.
- If a server freezes or a stop hangs, let the script end it, and go on with the next run.
- Push what the script wrote to `results/q63`, nothing more is needed.

```runner
{
  "builds": {
    "mt23": {
      "run": 53035488071,
      "artifact": "tessellate-1.20.1-518647ef0a97c70ec1cd470c541f6dda950a9657",
      "jar": "tessellate-fabric-1.3.0+1.20.1-mt.23.jar",
      "sha256": null
    }
  },
  "runs": [
    {
      "name": "1-spread",
      "build": "mt23",
      "bench": [
        "--scenarios",
        "spread",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--tessellate-set",
        "regions.adaptiveThrottling=false",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    },
    {
      "name": "2-spread",
      "build": "mt23",
      "bench": [
        "--scenarios",
        "spread",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--tessellate-set",
        "regions.adaptiveThrottling=false",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    },
    {
      "name": "3-travel",
      "build": "mt23",
      "bench": [
        "--scenarios",
        "travel",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--travel-loaded",
        "--tessellate-set",
        "regions.adaptiveThrottling=false",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    }
  ]
}
```

### q64-1201-mt23-soak (runner, Homestead on 1.20.1)
The 90-minute run of PASS-CRITERIA.md item 1 for a near-final build: q63's build, players spread out.
Start it only if q63 had no crash, freeze or race; otherwise skip it and say so. Mod only, with the
two Java options.

No setup and nothing to download except the build. In the folder that holds `repo`, `repo-1201`
and `1201`:

```
git -C repo pull
git -C repo-1201 fetch origin claude/backport-1.20.1
git -C repo-1201 checkout --detach 518647ef0a97c70ec1cd470c541f6dda950a9657
python repo-1201/tools/players/run_entry.py --config 1201/runner-homestead.json --entry q64
```

- About 1 hour 45 minutes. No game open, and other programs on 3 of the 16 threads or fewer. If a
  game opens during the 90-minute run, let the run go on and note the time: it still tests
  stability.
- If a server freezes or a stop hangs, let the script end it, and push what there is.
- Push what the script wrote to `results/q64`, nothing more is needed.

```runner
{
  "builds": {
    "mt23": {
      "run": 53035488071,
      "artifact": "tessellate-1.20.1-518647ef0a97c70ec1cd470c541f6dda950a9657",
      "jar": "tessellate-fabric-1.3.0+1.20.1-mt.23.jar",
      "sha256": null
    }
  },
  "runs": [
    {
      "name": "1-spread-soak",
      "build": "mt23",
      "bench": [
        "--scenarios",
        "spread",
        "--variants",
        "mod",
        "--measure",
        "5400",
        "--sprint",
        "0",
        "--tessellate-set",
        "regions.adaptiveThrottling=false",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    }
  ]
}
```

### q65-1201-mt23-rest-of-criteria (runner, Homestead on 1.20.1)
The other runs that PASS-CRITERIA.md item 1 asks for on the soak's build: with q63's travel run this
makes three travel runs, and it adds three crowded runs and one limited to 6 cores, 12 threads and a
6 GB heap. Start it only if q64 had no crash, freeze or race; otherwise skip it and say so. Mod only,
with the two Java options.

No setup and nothing to download except the build. In the folder that holds `repo`, `repo-1201`
and `1201`:

```
git -C repo pull
git -C repo-1201 fetch origin claude/backport-1.20.1
git -C repo-1201 checkout --detach 518647ef0a97c70ec1cd470c541f6dda950a9657
python repo-1201/tools/players/run_entry.py --config 1201/runner-homestead.json --entry q65
```

- About 75 minutes. No game open, and other programs on 3 of the 16 threads or fewer.
- If a server freezes or a stop hangs, let the script end it, and go on with the next run.
- In the notes, please count the "Detected setBlock in a far chunk" lines per run, for q64 too, with
  the feature they name.
- Push what the script wrote to `results/q65`, nothing more is needed.

```runner
{
  "builds": {
    "mt23": {
      "run": 53035488071,
      "artifact": "tessellate-1.20.1-518647ef0a97c70ec1cd470c541f6dda950a9657",
      "jar": "tessellate-fabric-1.3.0+1.20.1-mt.23.jar",
      "sha256": null
    }
  },
  "runs": [
    {
      "name": "1-travel",
      "build": "mt23",
      "bench": [
        "--scenarios",
        "travel",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--travel-loaded",
        "--tessellate-set",
        "regions.adaptiveThrottling=false",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    },
    {
      "name": "2-crowded",
      "build": "mt23",
      "bench": [
        "--scenarios",
        "crowded",
        "--variants",
        "mod",
        "--measure",
        "300",
        "--sprint",
        "0",
        "--tessellate-set",
        "regions.adaptiveThrottling=false",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    },
    {
      "name": "3-travel",
      "build": "mt23",
      "bench": [
        "--scenarios",
        "travel",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--travel-loaded",
        "--tessellate-set",
        "regions.adaptiveThrottling=false",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    },
    {
      "name": "4-crowded",
      "build": "mt23",
      "bench": [
        "--scenarios",
        "crowded",
        "--variants",
        "mod",
        "--measure",
        "300",
        "--sprint",
        "0",
        "--tessellate-set",
        "regions.adaptiveThrottling=false",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    },
    {
      "name": "5-crowded",
      "build": "mt23",
      "bench": [
        "--scenarios",
        "crowded",
        "--variants",
        "mod",
        "--measure",
        "300",
        "--sprint",
        "0",
        "--tessellate-set",
        "regions.adaptiveThrottling=false",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    },
    {
      "name": "6-crowded-six-cores",
      "build": "mt23",
      "bench": [
        "--scenarios",
        "crowded",
        "--variants",
        "mod",
        "--measure",
        "300",
        "--sprint",
        "0",
        "--cpus",
        "12",
        "--xmx",
        "6G",
        "--tessellate-set",
        "regions.adaptiveThrottling=false",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    }
  ]
}
```

### q66-1201-mt23-spread-six-cores (runner, Homestead on 1.20.1)
Spread-out players on a smaller machine: 6 cores, 12 threads and a 6 GB heap. q65 has only the
crowded run that way. Mod only, with the two Java options.

No setup and nothing to download except the build. In the folder that holds `repo`, `repo-1201`
and `1201`:

```
git -C repo pull
git -C repo-1201 fetch origin claude/backport-1.20.1
git -C repo-1201 checkout --detach 518647ef0a97c70ec1cd470c541f6dda950a9657
python repo-1201/tools/players/run_entry.py --config 1201/runner-homestead.json --entry q66
```

- After q65, whatever its result. About 30 minutes. No game open, and other programs on 3 of the 16
  threads or fewer.
- If a server freezes, runs out of memory or a stop hangs, let the script end it, and go on with the
  next run.
- Push what the script wrote to `results/q66`, nothing more is needed.

```runner
{
  "builds": {
    "mt23": {
      "run": 53035488071,
      "artifact": "tessellate-1.20.1-518647ef0a97c70ec1cd470c541f6dda950a9657",
      "jar": "tessellate-fabric-1.3.0+1.20.1-mt.23.jar",
      "sha256": null
    }
  },
  "runs": [
    {
      "name": "1-spread-six-cores",
      "build": "mt23",
      "bench": [
        "--scenarios",
        "spread",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--cpus",
        "12",
        "--xmx",
        "6G",
        "--tessellate-set",
        "regions.adaptiveThrottling=false",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    },
    {
      "name": "2-spread-six-cores",
      "build": "mt23",
      "bench": [
        "--scenarios",
        "spread",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--cpus",
        "12",
        "--xmx",
        "6G",
        "--tessellate-set",
        "regions.adaptiveThrottling=false",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    }
  ]
}
```

### q67-1201-mt24-and-soak (runner, Homestead on 1.20.1)
A new build that works correctly with more of Homestead's mods: backpacks filled by hoppers, land
claims, and explosions in two regions at once. Three short runs show that its speed is the same as
mt.23's. The 90-minute run repeats the soak on 6 cores, 12 threads and a 6 GB heap, because q66's
heap was still growing at its end. Mod only, with the two Java options.

No setup and nothing to download except the build. In the folder that holds `repo`, `repo-1201`
and `1201`:

```
git -C repo pull
git -C repo-1201 fetch origin claude/backport-1.20.1
git -C repo-1201 checkout --detach 810ddcb8358b4fd98905036cc30cb33c326192fa
python repo-1201/tools/players/run_entry.py --config 1201/runner-homestead.json --entry q67
```

- About 2 hours 40 minutes. No game open, and other programs on 3 of the 16 threads or fewer. If a
  game opens during the 90-minute run, let the run go on and note the time: it still tests
  stability.
- If a server freezes, runs out of memory or a stop hangs, let the script end it, and go on with the
  next run.
- Push what the script wrote to `results/q67`, nothing more is needed.

```runner
{
  "builds": {
    "mt24": {
      "run": 53084548085,
      "artifact": "tessellate-1.20.1-810ddcb8358b4fd98905036cc30cb33c326192fa",
      "jar": "tessellate-fabric-1.3.0+1.20.1-mt.24.jar",
      "sha256": null
    }
  },
  "runs": [
    {
      "name": "1-spread",
      "build": "mt24",
      "bench": [
        "--scenarios",
        "spread",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--tessellate-set",
        "regions.adaptiveThrottling=false",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    },
    {
      "name": "2-travel",
      "build": "mt24",
      "bench": [
        "--scenarios",
        "travel",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--travel-loaded",
        "--tessellate-set",
        "regions.adaptiveThrottling=false",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    },
    {
      "name": "3-crowded",
      "build": "mt24",
      "bench": [
        "--scenarios",
        "crowded",
        "--variants",
        "mod",
        "--measure",
        "300",
        "--sprint",
        "0",
        "--tessellate-set",
        "regions.adaptiveThrottling=false",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    },
    {
      "name": "4-spread-six-cores-soak",
      "build": "mt24",
      "bench": [
        "--scenarios",
        "spread",
        "--variants",
        "mod",
        "--measure",
        "5400",
        "--sprint",
        "0",
        "--cpus",
        "12",
        "--xmx",
        "6G",
        "--tessellate-set",
        "regions.adaptiveThrottling=false",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    }
  ]
}
```

### q68-1201-mt24-checklist (runner, Homestead on 1.20.1)
The rest of the checklist in PASS-CRITERIA.md for the build that q67 tested: with q67's runs these
make three crowded, three travel and three spread runs of mt.24, and one crowded run on 6 cores,
12 threads and a 6 GB heap. Mod only, with the two Java options.

No setup and nothing to download except the build. In the folder that holds `repo`, `repo-1201`
and `1201`:

```
git -C repo pull
git -C repo-1201 fetch origin claude/backport-1.20.1
git -C repo-1201 checkout --detach 810ddcb8358b4fd98905036cc30cb33c326192fa
python repo-1201/tools/players/run_entry.py --config 1201/runner-homestead.json --entry q68
```

- About 1 hour 20 minutes. No game open, and other programs on 3 of the 16 threads or fewer.
- If a server freezes, runs out of memory or a stop hangs, let the script end it, and go on with the
  next run.
- Push what the script wrote to `results/q68`, nothing more is needed.

```runner
{
  "builds": {
    "mt24": {
      "run": 53084548085,
      "artifact": "tessellate-1.20.1-810ddcb8358b4fd98905036cc30cb33c326192fa",
      "jar": "tessellate-fabric-1.3.0+1.20.1-mt.24.jar",
      "sha256": null
    }
  },
  "runs": [
    {
      "name": "1-crowded",
      "build": "mt24",
      "bench": [
        "--scenarios",
        "crowded",
        "--variants",
        "mod",
        "--measure",
        "300",
        "--sprint",
        "0",
        "--tessellate-set",
        "regions.adaptiveThrottling=false",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    },
    {
      "name": "2-travel",
      "build": "mt24",
      "bench": [
        "--scenarios",
        "travel",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--travel-loaded",
        "--tessellate-set",
        "regions.adaptiveThrottling=false",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    },
    {
      "name": "3-spread",
      "build": "mt24",
      "bench": [
        "--scenarios",
        "spread",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--tessellate-set",
        "regions.adaptiveThrottling=false",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    },
    {
      "name": "4-crowded",
      "build": "mt24",
      "bench": [
        "--scenarios",
        "crowded",
        "--variants",
        "mod",
        "--measure",
        "300",
        "--sprint",
        "0",
        "--tessellate-set",
        "regions.adaptiveThrottling=false",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    },
    {
      "name": "5-crowded-six-cores",
      "build": "mt24",
      "bench": [
        "--scenarios",
        "crowded",
        "--variants",
        "mod",
        "--measure",
        "300",
        "--sprint",
        "0",
        "--cpus",
        "12",
        "--xmx",
        "6G",
        "--tessellate-set",
        "regions.adaptiveThrottling=false",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    },
    {
      "name": "6-travel",
      "build": "mt24",
      "bench": [
        "--scenarios",
        "travel",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--travel-loaded",
        "--tessellate-set",
        "regions.adaptiveThrottling=false",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    },
    {
      "name": "7-spread",
      "build": "mt24",
      "bench": [
        "--scenarios",
        "spread",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--tessellate-set",
        "regions.adaptiveThrottling=false",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    }
  ]
}
```

### q69-1201-mt24-against-mt23 (runner, Homestead on 1.20.1)
Is mt.24 slower with players spread out? q67 and q68 measured 37.3, 40.1 and 40.4 ms for it, where
mt.23 had 35.6 and 36.7, but the PC was not equally quiet. Three runs of each build in turns, the
way PASS-CRITERIA.md compares builds. Mod only, with the two Java options.

No setup and nothing to download except the two builds. In the folder that holds `repo`, `repo-1201`
and `1201`:

```
git -C repo pull
git -C repo-1201 fetch origin claude/backport-1.20.1
git -C repo-1201 checkout --detach 810ddcb8358b4fd98905036cc30cb33c326192fa
python repo-1201/tools/players/run_entry.py --config 1201/runner-homestead.json --entry q69
```

- About 1 hour 25 minutes. No game open. Before the first run, look at the load of every program,
  the protected ones too: if they use more than 1 of the 16 threads, wait up to 30 minutes for the
  PC to get quiet, then start anyway. Only look, and change no Windows setting.
- If a server freezes, runs out of memory or a stop hangs, let the script end it, and go on with the
  next run.
- Note each run's load of the other programs, as in q68.
- Push what the script wrote to `results/q69`, nothing more is needed.

```runner
{
  "builds": {
    "mt23": {
      "run": 53035488071,
      "artifact": "tessellate-1.20.1-518647ef0a97c70ec1cd470c541f6dda950a9657",
      "jar": "tessellate-fabric-1.3.0+1.20.1-mt.23.jar",
      "sha256": null
    },
    "mt24": {
      "run": 53084548085,
      "artifact": "tessellate-1.20.1-810ddcb8358b4fd98905036cc30cb33c326192fa",
      "jar": "tessellate-fabric-1.3.0+1.20.1-mt.24.jar",
      "sha256": null
    }
  },
  "runs": [
    {
      "name": "1-spread-mt23",
      "build": "mt23",
      "bench": [
        "--scenarios",
        "spread",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--tessellate-set",
        "regions.adaptiveThrottling=false",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    },
    {
      "name": "2-spread-mt24",
      "build": "mt24",
      "bench": [
        "--scenarios",
        "spread",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--tessellate-set",
        "regions.adaptiveThrottling=false",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    },
    {
      "name": "3-spread-mt24",
      "build": "mt24",
      "bench": [
        "--scenarios",
        "spread",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--tessellate-set",
        "regions.adaptiveThrottling=false",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    },
    {
      "name": "4-spread-mt23",
      "build": "mt23",
      "bench": [
        "--scenarios",
        "spread",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--tessellate-set",
        "regions.adaptiveThrottling=false",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    },
    {
      "name": "5-spread-mt23",
      "build": "mt23",
      "bench": [
        "--scenarios",
        "spread",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--tessellate-set",
        "regions.adaptiveThrottling=false",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    },
    {
      "name": "6-spread-mt24",
      "build": "mt24",
      "bench": [
        "--scenarios",
        "spread",
        "--variants",
        "mod",
        "--measure",
        "600",
        "--sprint",
        "0",
        "--tessellate-set",
        "regions.adaptiveThrottling=false",
        "--jvm=-XX:G1HeapRegionSize=8M",
        "--jvm=-XX:GCLockerRetryAllocationCount=100"
      ]
    }
  ]
}
```
