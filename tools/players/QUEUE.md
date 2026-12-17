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

