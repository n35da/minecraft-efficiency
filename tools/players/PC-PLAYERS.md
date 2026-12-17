# PC run: simulated players (Carpet fake players and Mineflayer bots)

For the Claude Code session on Ade's PC. Run and test only; all code changes happen in the cloud.
If something in the scripts is wrong, report it instead of fixing it locally.

Setup on the PC (from earlier runs): `D:\Projects\minecraft-efficiency-mod`, Fabric 26.3 dedicated
server with Fabric API, Architectury API and spark in `mods\`, portable Temurin 25 and gh under
`tools\`, `world-backup` at seed 20260316, results under `results\`. Use the same `-Xmx` as the
mt.2 run.

## Rerun with mt.3 (second round)

Carpet, ViaProxy, Node and the bots' packages are already installed from the first round, and
Ade said yes to that. For this round:

1. `git -C repo pull` (needs commit 7094eb4 or newer) and record the commit.
2. Download the mt.3 jar (see "Which Tessellate jar").
3. Smoke run (3), then the no-players pause check (3b), then A, B and C (4).

## Before you start: Ade's yes

This plan installs things on the PC and changes a test-server setting, so it needs Ade's yes
first (the channel asks him). Everything stays inside `D:\Projects\minecraft-efficiency-mod`:

- Carpet for 26.3 in the test server's `mods\` (kept there for every run, so both sides match)
- ViaProxy jar in `tools\viaproxy\`
- Node.js 22 or newer: only if `node --version` shows none, a portable Node zip into `tools\node\`
- `npm install` in `repo\tools\players\bots` (Mineflayer 4.39.1 and its packages)
- The script sets `online-mode=false` in `server.properties` for each run and puts the old file
  back afterwards. Fake players and bots can't log in otherwise.

## 1. Get the scripts

```
cd D:\Projects\minecraft-efficiency-mod
gh repo clone n35da/minecraft-efficiency repo      (or: git -C repo pull, if repo\ exists)
```

The scripts are in `repo\tools\players\`. Record the commit (`git -C repo log -1 --oneline`).

## 2. Downloads

Carpet 26.3 (gnembon/fabric-carpet, release `v26.3`, released for Minecraft 26.3):

```
gh release download v26.3 -R gnembon/fabric-carpet -p "*.jar" -D tools\carpet
```

Copy the main jar (not `-sources` or `-dev`) to `server\mods\`.

ViaProxy (needs 3.4.13 or newer, which added 26.3; use the latest release):

```
gh release download -R ViaVersion/ViaProxy -p "ViaProxy-*.jar" -D tools\viaproxy
tools\jdk-25\bin\java.exe -jar tools\viaproxy\ViaProxy-<version>.jar cli --help
```

(Use the real path of the portable Java.) The script reads this help itself and uses whichever
option names the jar has (`--backend-address`/`--backend-version` in 3.5.0, `--target-*` in older
releases), and saves it as `viaproxy-help.txt` in the run folder. Check that 26.3 is an accepted
backend version and report the exact version string if it isn't `26.3`; pass it with
`--target-version`.

Node and Mineflayer:

```
node --version                       (needs v22 or newer)
cd repo\tools\players\bots
npm install
```

## Which Tessellate jar

Use the mt.3 build (it adds a stall watchdog, see the pause check below). Download it with
`gh run download 50041804677 -R n35da/minecraft-efficiency -n tessellate-26.3-85c5c14ff4818c1a75875d697e4939726a619afc -D tessellate-jar-mt3` and
use the jar at `tessellate-jar-mt3\fabric\build\libs\tessellate-fabric-1.3.0+26.3-mt.3.jar`
(the artifact keeps the `fabric\build\libs\` folders). Below, `<MT3_JAR>` means that path.

## 3. Smoke run (about 5 minutes)

Checks that the console commands work on this server before the long runs:

```
python repo\tools\players\players_bench.py --server-dir server --java <java.exe> --xmx <same as before> ^
  --tessellate-jar <MT3_JAR> ^
  --scenarios crowded --variants vanilla --crowd-players 4 --settle 10 --measure 15 --sprint 200 ^
  --results results\players-smoke
```

Then look at `results\players-smoke\<stamp>\crowded-vanilla\console.log`. Expected: `bench_c0`
to `bench_c3` joined, `tick query` lines with "Average time per tick", a sprint summary line, and
no "Unknown or incomplete command" after the Carpet `/player` commands. If commands fail, stop
and send back the failing lines.

## 3b. No-players pause check (about 4 minutes per variant)

This is the case that hung with mt.2. The new `pause` scenario runs with no players and
`pause-when-empty-seconds=60` (all other scenarios now use 0), waits for "Server empty for 60
seconds, pausing", then sends `list`, `tick query` (4 times), `tessellate regions`, `spark tps`
and `list`, 5 s apart.

```
python repo\tools\players\players_bench.py --server-dir server --java <java.exe> --xmx <...> ^
  --tessellate-jar <MT3_JAR> --scenarios pause --variants vanilla,mod ^
  --results results\players-pause
```

The table's notes column says `paused True, answered True` when it works. If a mod run says
`answered False`, mt.3's stall watchdog will have written a thread dump of its own (no jstack
needed) to `server\logs\tessellate-stall-<time>.txt`; the script copies it into the run folder.
Send that file back whole, with the last 80 lines of the run's `console.log`.

## 4. Full runs

Each run restores the world from `world-backup`, starts the server, adds the load, waits 30 s,
samples `tick query` every 5 s for 60 s (120 s for bots), runs `tick sprint 1200` where the load
is tick-driven, collects reports, then stops the server and checks the save.

Run the pause check (3b) first. If the mod hangs there, keep its stall dump and still go on with
A to C: they run with pausing turned off, so the hang can't stop them.

A. Crowded base, three ways (about 15 minutes):

```
python repo\tools\players\players_bench.py --server-dir server --java <java.exe> --xmx <...> ^
  --tessellate-jar <MT3_JAR> ^
  --scenarios crowded --variants vanilla,mod,mod-players-main --results results\players
```

B. Fast travel and spread-out players (about 15 minutes):

```
python repo\tools\players\players_bench.py ... --scenarios travel,spread --variants vanilla,mod ^
  --results results\players
```

C. Mineflayer bots through ViaProxy (about 12 minutes):

```
python repo\tools\players\players_bench.py ... --scenarios network --variants vanilla,mod ^
  --viaproxy-jar tools\viaproxy\ViaProxy-<version>.jar --node node --bots 20 ^
  --results results\players
```

If any `mod` run in B or C crashed, logged a data race or serial fallback, or demoted
`minecraft:player`, rerun that scenario with `--variants mod-players-main` as well.

ViaProxy 3.5.0 read `--backend-version 26.3` as a number and refused to start. The script now
passes the version quoted and, if ViaProxy still refuses, retries with a config file
(`bench-viaproxy.yml` next to the jar, started with `config bench-viaproxy.yml`). It waits for
the proxy port before starting the bots and logs each try as `viaproxy-<n>-<kind>.log`.

If the bots can't log in (kicked or errors in `bots.json`, or `joined 0/20`), send back the
first kick reasons, the last 40 lines of each `viaproxy-*.log` and the last 40 lines of `bots.log`.
Don't try other bot libraries; we decide that here.

## What the scenarios do

- **crowded**: 40 Carpet fake players in creative in one 64x64 base at 0..63, 300 cows. They walk,
  turn every 2 s, jump, break blocks or hit cows once a second, or place dirt. Strays are pulled
  back.
- **travel**: 8 fake players at y 180 moving about 30 to 40 blocks/s (20-block steps every 0.5 s,
  pausing while timings are read) in eight
  directions from -6000, 6000, so new chunks are generated all the time.
- **spread**: 16 fake players on a 4x4 grid 1,500 blocks apart (-2250 to 2250), 75 cows each,
  walking and hitting.
- **network**: 20 Mineflayer bots log in through ViaProxy, half go to the base with 300 cows and
  half to the spread points, and walk around. They count chunks and entity packets received,
  logins, kicks, ping and server corrections (rubber-banding).
- **mod-players-main** variant: Tessellate with `minecraft:player` added to
  `compatibility.mainThreadEntities`, so player entity ticks run on the main thread. The script
  writes it into `config\tessellate-common.toml` for that run only and restores the file.

## Send back

- Every `players-summary.md` table (one per command, in `results\players\<stamp>\`)
- For each `mod` and `mod-players-main` run: `reports.txt` (regions, phases, violations, demoted,
  spark tps), the first 100 lines of `problems.txt`, and the `notes`, `race_or_serial`,
  `crash_reports`, `clean_save` and `exit_code` fields of `summary.json`
- For each vanilla run: `summary.json` fields `ticks`, `sprint`, `warn_error_lines`, `notes`
- For network runs: the `summary` object from `bots.json`
- Any crash report: path and first 60 lines
- The Carpet jar name, ViaProxy version, Node version and repo commit used
- Don't upload profiles or whole logs unless asked
