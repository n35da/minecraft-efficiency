#!/usr/bin/env python3
"""Player-load benchmark for the Tessellate multithreading fork.

Starts a Fabric dedicated server, restores the same world for every run, puts simulated players
on it and records tick timings, so the same load can be compared with and without Tessellate.

Two kinds of simulated player are used:

* Carpet fake players (`/player NAME spawn`). They tick inside the server like real players but
  have no network connection. Needs Carpet 1.4.112 (for 1.20.1) in mods/ for every run, so both sides of a
  comparison have the same mods.
* Mineflayer bot clients (scenario `network`). They log in over the network through ViaProxy,
  because Mineflayer speaks up to 26.1 and ViaProxy translates to the 26.3 server.

Scenarios:
  crowded  40 fake players walking, jumping, breaking and placing blocks in one 64x64 base,
           with 300 cows. One busy region.
  travel   8 fake players in creative moving 40 blocks/s in straight lines over new terrain,
           so chunks are generated and regions are created and dropped all the time.
  spread   16 fake players far apart (4x4 grid, 1,500 blocks apart), each with 75 cows,
           walking and breaking blocks. Many independent regions.
  network  Mineflayer bots (default 20) log in, half at the busy base with 300 cows and half
           spread out, and walk around. Tests logins, chunk sending and entity updates.
  hazards  4 fake players in survival in separate regions: two throw ender pearls every few
           seconds (one also lands pearls after moving to the Nether), two ride minecarts that
           are pushed around, and lines of observer clocks run across each region's edge. Checks
           the mt.17 audit fixes under load.
  pause    no players, 300 cows at the base, pause-when-empty-seconds=60: waits for the
           server to pause, then checks it still answers console commands. Other scenarios
           run with pause-when-empty-seconds=0.

Variants:
  vanilla        no Tessellate jar in mods/
  mod            Tessellate with its default config
  mod-players-main
                 Tessellate with minecraft:player added to compatibility.mainThreadEntities,
                 so player entity ticks run on the main thread (compare with `mod`)

Only the Python standard library is used. Commands go to the server's console (stdin), so RCON
does not have to be switched on.

Example (Windows, from the server folder's parent):
  python repo\\tools\\players\\players_bench.py --server-dir server --java tools\\jdk-25\\bin\\java.exe ^
      --tessellate-jar tessellate-jar-mt2\\tessellate-fabric-1.3.0+26.3-mt.2.jar ^
      --scenarios crowded,travel,spread --variants vanilla,mod --results results\\players
"""

import argparse
import datetime as dt
import json
import math
import os
import queue
import random
import re
import shutil
import statistics
import subprocess
import sys
import threading
import time
from pathlib import Path

import gc_digest

HERE = Path(__file__).resolve().parent

DONE_RE = re.compile(r"\]: Done \(([\d.]+)s\)!")
TESSELLATE_ON_RE = re.compile(r"tessellate: parallel region ticking enabled")
# 1.20.1 has no /tick. Carpet's script command reads the server's own last 100 tick times, and
# Carpet's /tick warp stands in for /tick sprint.
TICK_CMD = ("script run t=sort(system_info('server_last_tick_times'));"
            "str('MSPT %.2f P50 %.2f P95 %.2f P99 %.2f',reduce(t,_a+_,0)/100,t:49,t:94,t:98)")
AVG_RE = re.compile(r"MSPT ([\d.]+) P50")
PCT_RE = re.compile(r"P50 ([\d.]+) P95 ([\d.]+) P99 ([\d.]+)")
SPRINT_RE = re.compile(r"completed with (\d+) tps, or ([\d.]+) mspt")
JOINED_RE = re.compile(r"\]: (?:System chat: )?(\w+) joined the game")
LEFT_RE = re.compile(r"\]: (\w+) (?:left the game|lost connection: (.*))")
ERRORISH_RE = re.compile(r"Unknown or incomplete command|Incorrect argument|Unknown|"
                         r"Expected|Invalid|No player was found|No entity was found",
                         re.I)
PROBLEM_RE = re.compile(r"/(WARN|ERROR)\]|Exception|likely data race|falling back to serial|"
                        r"Can't keep up", re.I)

# Gamerules were renamed to snake_case in 1.21.11. Try the new name, then the old one.
GAMERULES = [
    (("advance_time", "doDaylightCycle"), "false"),
    (("advance_weather", "doWeatherCycle"), "false"),
    (("max_entity_cramming", "maxEntityCramming"), "0"),
    (("spawn_phantoms", "doInsomnia"), "false"),
    (("send_command_feedback", "sendCommandFeedback"), "false"),
    (("log_admin_commands", "logAdminCommands"), "false"),
]

BASE = (32, 32)                 # centre of the crowded 64x64 base, blocks 0..63
SPREAD_SPACING = 1500
SPREAD_ORIGIN = -2250           # 4x4 grid from -2250 to 2250 on both axes
TRAVEL_START = (-6000, 6000)    # far from spawn so all terrain is new
TRAVEL_STEP = 20                # blocks per move
TRAVEL_INTERVAL = 0.5           # seconds between moves: 40 blocks/s
HAZARD_POINTS = [(-2250, -2250), (-750, -2250), (750, -2250), (2250, -2250)]
HAZARD_CLOCK_Y = 200            # observer clocks float in the air, clear of terrain
HAZARD_PLATFORM_Y = 180         # the riders' walled platform, also above the terrain


class ServerDied(Exception):
    pass


def pin_to_first_cpus(pid, cpus):
    """Windows: keeps every thread of the process on the first cpus logical processors, which on
    a CPU with two threads per core are the first cpus/2 cores. Returns what happened."""
    import ctypes
    kernel32 = ctypes.WinDLL("kernel32", use_last_error=True)
    kernel32.OpenProcess.restype = ctypes.c_void_p
    handle = kernel32.OpenProcess(0x0200 | 0x0400, False, pid)  # set and query information
    if not handle:
        return f"OpenProcess failed ({ctypes.get_last_error()})"
    try:
        mask = (1 << cpus) - 1
        if not kernel32.SetProcessAffinityMask(ctypes.c_void_p(handle), ctypes.c_size_t(mask)):
            return f"SetProcessAffinityMask failed ({ctypes.get_last_error()})"
        return f"pinned to logical processors 0-{cpus - 1}"
    finally:
        kernel32.CloseHandle(ctypes.c_void_p(handle))


class Server:
    """A dedicated server process driven through its console."""

    def __init__(self, java, server_dir, launcher, xmx, log_path, extra_jvm=(), cpus=0):
        self.server_dir = server_dir
        self.started_at = time.time()
        self.log_file = open(log_path, "w", encoding="utf-8")
        if cpus:
            # The JVM sizes its own thread pools (and Tessellate its workers) by this count.
            extra_jvm = (*extra_jvm, f"-XX:ActiveProcessorCount={cpus}")
        args = [java, f"-Xms{xmx}", f"-Xmx{xmx}", *extra_jvm, "-jar", launcher, "nogui"]
        if cpus and sys.platform != "win32" and shutil.which("taskset"):
            args = ["taskset", "-c", f"0-{cpus - 1}", *args]
        self.log(f"# start: {' '.join(args)}")
        self.proc = subprocess.Popen(
            args, cwd=server_dir, stdin=subprocess.PIPE, stdout=subprocess.PIPE,
            stderr=subprocess.STDOUT, text=True, encoding="utf-8", errors="replace", bufsize=1)
        if cpus and sys.platform == "win32":
            self.log(f"# affinity: {pin_to_first_cpus(self.proc.pid, cpus)}")
        self.lines = queue.Queue()
        self.all_lines = []
        self.lock = threading.Lock()
        self.reader = threading.Thread(target=self._read, daemon=True)
        self.reader.start()

    def log(self, text):
        self.log_file.write(text + "\n")
        self.log_file.flush()

    def _read(self):
        for line in self.proc.stdout:
            line = line.rstrip("\r\n")
            self.log(line)
            with self.lock:
                self.all_lines.append(line)
            self.lines.put(line)
        self.lines.put(None)

    def alive(self):
        return self.proc.poll() is None

    def drain(self):
        out = []
        while True:
            try:
                line = self.lines.get_nowait()
            except queue.Empty:
                return out
            if line is None:
                return out
            out.append(line)

    def send(self, command):
        if not self.alive():
            raise ServerDied(f"server exited with code {self.proc.returncode}")
        self.log(f"# > {command}")
        self.proc.stdin.write(command + "\n")
        self.proc.stdin.flush()

    def command(self, command, wait=1.0):
        """Send a console command and return the lines printed in the next `wait` seconds."""
        self.drain()
        self.send(command)
        end = time.time() + wait
        out = []
        while time.time() < end:
            try:
                line = self.lines.get(timeout=max(0.05, end - time.time()))
            except queue.Empty:
                continue
            if line is None:
                break
            out.append(line)
        return out

    def watch(self, regex):
        """A function that says whether a line matching `regex` has been printed since now. It
        sees lines that another command has already read (the tick samples read every line)."""
        state = {"at": len(self.all_lines), "found": False}

        def found():
            while not state["found"] and state["at"] < len(self.all_lines):
                state["found"] = bool(regex.search(self.all_lines[state["at"]]))
                state["at"] += 1
            return state["found"]
        return found

    def wait_for(self, regex, timeout):
        end = time.time() + timeout
        while time.time() < end:
            try:
                line = self.lines.get(timeout=1.0)
            except queue.Empty:
                if not self.alive():
                    raise ServerDied(f"server exited with code {self.proc.returncode}")
                continue
            if line is None:
                raise ServerDied(f"server exited with code {self.proc.returncode}")
            m = regex.search(line)
            if m:
                return m
        return None

    def stop(self, timeout=180, on_slow=None, slow_after=60):
        """on_slow is called once if the server has not ended slow_after seconds after "stop"."""
        self.killed = getattr(self, "killed", False)
        if self.alive():
            try:
                self.send("stop")
            except (ServerDied, OSError):
                pass
            if on_slow:
                try:
                    self.proc.wait(timeout=slow_after)
                except subprocess.TimeoutExpired:
                    on_slow()
                    timeout -= slow_after
            try:
                self.proc.wait(timeout=timeout)
            except subprocess.TimeoutExpired:
                self.log("# stop timed out, killing the server")
                self.killed = True
                self.proc.kill()
                self.proc.wait()
        self.reader.join(timeout=10)
        self.log(f"# exit code {self.proc.returncode}")
        self.log_file.close()
        return self.proc.returncode

    def history(self):
        with self.lock:
            return list(self.all_lines)


def console_failed(lines):
    return any(ERRORISH_RE.search(line) for line in lines)


# --- run preparation -----------------------------------------------------------------------

def level_name(server_dir):
    props = server_dir / "server.properties"
    if props.exists():
        for line in props.read_text(encoding="utf-8", errors="replace").splitlines():
            if line.startswith("level-name="):
                return line.split("=", 1)[1].strip() or "world"
    return "world"


def restore_world(server_dir, backup_name):
    world = server_dir / level_name(server_dir)
    backup = server_dir / backup_name
    if not backup.is_dir():
        sys.exit(f"world backup {backup} not found")
    if world.exists():
        shutil.rmtree(world)
    shutil.copytree(backup, world)


def set_property(server_dir, key, value):
    """Set one server.properties key. Returns the previous file text so it can be restored."""
    props = server_dir / "server.properties"
    text = props.read_text(encoding="utf-8", errors="replace")
    pattern = re.compile(rf"^{re.escape(key)}=.*$", re.M)
    if pattern.search(text):
        new = pattern.sub(f"{key}={value}", text)
    else:
        new = text.rstrip("\n") + f"\n{key}={value}\n"
    props.write_text(new, encoding="utf-8")
    return text


def arrange_mods(server_dir, variant, tessellate_jar):
    mods = server_dir / "mods"
    parked = server_dir / "mods-parked"
    parked.mkdir(exist_ok=True)
    for jar in list(mods.glob("tessellate*.jar")):
        target = parked / jar.name
        if target.exists():
            target.unlink()
        shutil.move(str(jar), str(target))
    if variant != "vanilla":
        if tessellate_jar is None:
            sys.exit("--tessellate-jar is needed for the mod variants")
        shutil.copy2(tessellate_jar, mods / tessellate_jar.name)
    carpet = list(mods.glob("*carpet*.jar"))
    if not carpet:
        sys.exit("Carpet for 1.20.1 (1.4.112) is not in mods/. Every run needs it, so both sides match.")
    return sorted(p.name for p in mods.glob("*.jar"))


def add_extra_mods(extra_dir, mods_dir):
    """Copies every jar in extra_dir into mods/ for the whole benchmark, both variants alike.
    A fabric-api jar there replaces the one in mods/ (content mods often need a newer one).
    Returns (added jar names, parked fabric-api jar names)."""
    extra_dir = Path(extra_dir).resolve()
    jars = sorted(extra_dir.glob("*.jar"))
    if not jars:
        sys.exit(f"--extra-mods: no jars in {extra_dir}")
    parked = mods_dir.parent / "mods-parked" / "replaced-by-extra"
    parked.mkdir(parents=True, exist_ok=True)
    swapped = []
    if any(j.name.lower().startswith("fabric-api") for j in jars):
        for old in mods_dir.glob("fabric-api*.jar"):
            target = parked / old.name
            if target.exists():
                target.unlink()
            shutil.move(str(old), str(target))
            swapped.append(old.name)
    added = []
    for jar in jars:
        if not (mods_dir / jar.name).exists():
            shutil.copy2(jar, mods_dir / jar.name)
            added.append(jar.name)
    print(f"extra mods added: {', '.join(added)}; replaced: {', '.join(swapped) or 'none'}")
    return added, swapped


def remove_extra_mods(mods_dir, added, swapped):
    parked = mods_dir.parent / "mods-parked" / "replaced-by-extra"
    for name in added:
        try:
            (mods_dir / name).unlink()
        except OSError:
            pass
    for name in swapped:
        if (parked / name).exists() and not (mods_dir / name).exists():
            shutil.move(str(parked / name), str(mods_dir / name))


def tessellate_config_path(server_dir):
    return server_dir / "config" / "tessellate-common.toml"


def apply_players_main(server_dir, enabled):
    """Add or remove minecraft:player in compatibility.mainThreadEntities.

    Returns the original file text (or None when the file did not exist)."""
    path = tessellate_config_path(server_dir)
    if not path.exists():
        if not enabled:
            return None
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text('[compatibility]\nmainThreadEntities = ["creaturefeature:toadstool", '
                        '"minecraft:player"]\n', encoding="utf-8")
        return None
    original = path.read_text(encoding="utf-8")
    m = re.search(r"^(\s*mainThreadEntities\s*=\s*)\[(.*?)\]", original, re.M | re.S)
    if not m:
        if enabled:
            sys.exit(f"could not find mainThreadEntities in {path}")
        return original
    items = [s.strip().strip('"').strip("'") for s in m.group(2).split(",") if s.strip()]
    items = [i for i in items if i != "minecraft:player"]
    if enabled:
        items.append("minecraft:player")
    new_list = "[" + ", ".join(f'"{i}"' for i in items) + "]"
    path.write_text(original[:m.start()] + m.group(1) + new_list + original[m.end():],
                    encoding="utf-8")
    return original


def apply_tessellate_settings(path, pairs):
    """Sets section.key=value entries in tessellate-common.toml, for one run."""
    text = path.read_text(encoding="utf-8") if path.exists() else ""
    for pair in pairs:
        name, _, value = pair.partition("=")
        section, _, key = name.strip().rpartition(".")
        header = re.search(rf"^\[{re.escape(section)}\]\s*$", text, re.M)
        if not header:
            text = text.rstrip("\n") + f"\n\n[{section}]\n{key} = {value.strip()}\n"
            continue
        nxt = re.search(r"^\[", text[header.end():], re.M)
        end = header.end() + (nxt.start() if nxt else len(text) - header.end())
        body = text[header.end():end]
        line = re.search(rf"^\s*{re.escape(key)}\s*=.*$", body, re.M)
        if line:
            body = body[:line.start()] + f"{key} = {value.strip()}" + body[line.end():]
        else:
            body = f"\n{key} = {value.strip()}" + body
        text = text[:header.end()] + body + text[end:]
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(text, encoding="utf-8")


# --- measurement ---------------------------------------------------------------------------

def tick_query(server):
    out = "\n".join(server.command(TICK_CMD, wait=1.5))
    avg = AVG_RE.search(out)
    pct = PCT_RE.search(out)
    sample = {"avg_ms": float(avg.group(1)) if avg else None}
    if pct:
        sample.update(p50_ms=float(pct.group(1)), p95_ms=float(pct.group(2)),
                      p99_ms=float(pct.group(3)))
    if avg is None:
        sample["raw"] = out[-500:]
    return sample


def sample_ticks(server, seconds, every=5.0, during=None):
    """Sample the tick times every `every` seconds for `seconds`. `during` is called between
    samples (for scripted movement) with the time left until the next sample."""
    samples = []
    end = time.time() + seconds
    stopped = getattr(during, "stopped", lambda: False)
    while time.time() < end and not stopped():
        next_at = time.time() + every
        while time.time() < next_at:
            if during:
                during()
            else:
                time.sleep(min(0.5, max(0.0, next_at - time.time())))
        samples.append(tick_query(server))
    return samples


def summarize(samples):
    def col(key):
        return [s[key] for s in samples if s.get(key) is not None]
    out = {"samples": len(samples)}
    for key in ("avg_ms", "p50_ms", "p95_ms", "p99_ms"):
        values = col(key)
        if values:
            out[key + "_mean"] = round(statistics.fmean(values), 2)
            out[key + "_max"] = round(max(values), 2)
    avg = col("avg_ms")
    if len(avg) >= 50:
        # A long run should not slow down: compare its first and last tenth.
        tenth = len(avg) // 10
        out["avg_ms_first_tenth"] = round(statistics.fmean(avg[:tenth]), 2)
        out["avg_ms_last_tenth"] = round(statistics.fmean(avg[-tenth:]), 2)
    if out.get("avg_ms_mean"):
        # At the normal rate the server runs 20 TPS until a tick takes longer than 50 ms.
        out["tps_estimate"] = round(min(20.0, 1000.0 / out["avg_ms_mean"]), 2)
    return out


def sprint(server, ticks):
    server.drain()
    server.send(f"tick warp {ticks}")
    m = server.wait_for(SPRINT_RE, timeout=max(120, ticks / 5))
    if not m:
        return {"ticks": ticks, "result": "no summary line"}
    return {"ticks": ticks, "tps": int(m.group(1)), "ms_per_tick": float(m.group(2))}


def collect_reports(server, variant, results_dir):
    reports = {}
    commands = ["list", "forceload query"]
    if variant != "vanilla":
        commands += ["tessellate regions", "tessellate phases", "tessellate violations",
                     "tessellate demoted", "tessellate parallel"]
    commands += ["spark tps"]
    for cmd in commands:
        reports[cmd] = server.command(cmd, wait=3.0 if cmd.startswith("spark") else 2.0)
    with open(results_dir / "reports.txt", "w", encoding="utf-8") as f:
        for cmd, lines in reports.items():
            f.write(f"=== {cmd}\n" + "\n".join(lines) + "\n\n")
    return reports


# --- world setup helpers -------------------------------------------------------------------

def common_setup(server, log):
    for names, value in GAMERULES:
        for name in names:
            out = server.command(f"gamerule {name} {value}", wait=0.6)
            if not console_failed(out):
                break
        else:
            log(f"gamerule {names} could not be set: {out[-1:] if out else ''}")
    server.command("time set noon", wait=0.5)
    server.command("weather clear", wait=0.5)
    server.command("difficulty normal", wait=0.5)


LOAD_TIMEOUT = 120  # --load-timeout


def ensure_loaded(server, x, z, log, timeout=None):
    """Force-load the chunks around (x, z) and wait until they are loaded.

    Carpet's `player ... spawn` and `positioned over world_surface` both need the chunk loaded;
    far-away points are not, so they printed "That position is not loaded" and nothing spawned.
    Returns the forceload area so the caller can release it once a player holds the chunks.
    """
    area = f"{x - 16} {z - 16} {x + 15} {z + 15}"
    server.command(f"forceload add {area}", wait=0.5)
    timeout = timeout or LOAD_TIMEOUT
    end = time.time() + timeout
    while time.time() < end:
        out = server.command(f"execute if loaded {x} 64 {z}", wait=1.0)
        if any("Test passed" in l for l in out):
            return area
        time.sleep(1.0)
    log(f"chunks at {x} {z} still not loaded after {timeout} s")
    return area


def keep_forceload(x, z):
    bx, bz = BASE
    return abs(x - bx) <= 48 and abs(z - bz) <= 48


def release_loaded(server, area):
    server.command(f"forceload remove {area}", wait=0.3)


def spawn_fake(server, name, x, z, gamemode, tags, log):
    area = ensure_loaded(server, x, z, log)
    out = server.command(
        f"execute positioned {x} 0 {z} positioned over world_surface run player {name} spawn",
        wait=1.5)
    if console_failed(out):
        log(f"spawn {name} at surface failed, trying y=120: {out[-2:]}")
        out = server.command(f"player {name} spawn at {x} 120 {z}", wait=1.5)
        if console_failed(out):
            raise RuntimeError(f"Carpet could not spawn {name}: {out[-3:]}")
    server.command(f"gamemode {gamemode} {name}", wait=0.4)
    for tag in tags:
        server.command(f"tag {name} add {tag}", wait=0.3)
    # The player now keeps its own chunks loaded; drop the temporary ticket unless the area is
    # one the scenario force-loads on purpose (crowded/network base).
    if not keep_forceload(x, z):
        release_loaded(server, area)


def rotate(server, name, yaw, pitch=0):
    out = server.command(f"rotate {name} {yaw} {pitch}", wait=0.2)
    if console_failed(out):
        server.command(f"execute as {name} at @s run tp @s ~ ~ ~ {yaw} {pitch}", wait=0.2)


def summon_cows(server, cx, cz, count, spread=24):
    rng = random.Random(cx * 31 + cz)
    for _ in range(count):
        x = cx + rng.randint(-spread, spread)
        z = cz + rng.randint(-spread, spread)
        server.send(f"execute positioned {x} 0 {z} positioned over world_surface "
                    f"run summon minecraft:cow ~ ~1 ~")
    time.sleep(2.0)
    server.drain()


def forceload_square(server, cx, cz, half=32):
    server.command(f"forceload add {cx - half} {cz - half} {cx + half - 1} {cz + half - 1}",
                   wait=1.0)


def wanderer_driver(server, names, leash, rng, period=2.0):
    """Turn each walker to a new direction about every `period` seconds and pull strays back.
    `leash` is (x0, z0, size, cx, cz, tag) or None."""
    state = {"next": time.time()}

    def tick():
        now = time.time()
        if now >= state["next"]:
            for name in names:
                rotate(server, name, rng.randint(-180, 179), rng.choice((0, 0, 20, 45)))
            if leash:
                x0, z0, size, cx, cz, tag = leash
                server.send(
                    f"execute as @a[tag={tag}] unless entity @s[x={x0},y=-64,z={z0},"
                    f"dx={size},dy=448,dz={size}] positioned {cx} 0 {cz} "
                    f"positioned over world_surface run tp @s ~ ~ ~")
            state["next"] = now + period
            server.drain()
        time.sleep(0.25)
    return tick


# --- scenarios -----------------------------------------------------------------------------

def scenario_crowded(server, args, log):
    rng = random.Random(args.seed)
    cx, cz = BASE
    forceload_square(server, cx, cz)
    time.sleep(3)
    summon_cows(server, cx, cz, 300)
    names = []
    for i in range(args.crowd_players):
        name = f"bench_c{i}"
        spawn_fake(server, name, cx + rng.randint(-24, 24), cz + rng.randint(-24, 24),
                   "creative", ["bench_crowd"], log)
        names.append(name)
    for i, name in enumerate(names):
        server.command(f"give {name} minecraft:dirt 64", wait=0.2)
        server.command(f"player {name} move forward", wait=0.2)
        if i % 2 == 0:
            server.command(f"player {name} jump continuous", wait=0.2)
        if i % 3 == 0:
            server.command(f"player {name} use interval 10", wait=0.2)
        else:
            server.command(f"player {name} attack interval 20", wait=0.2)
    driver = wanderer_driver(server, names, (cx - 32, cz - 32, 64, cx, cz, "bench_crowd"), rng)
    return driver, True


def scenario_travel(server, args, log):
    sx, sz = TRAVEL_START
    names = []
    # Eight players fanned out along four axes and four diagonals.
    directions = [(1, 0), (-1, 0), (0, 1), (0, -1), (1, 1), (-1, 1), (1, -1), (-1, -1)]
    for i, (dx, dz) in enumerate(directions[:args.travel_players]):
        name = f"bench_t{i}"
        spawn_fake(server, name, sx + dx * 64, sz + dz * 64, "creative", ["bench_travel"], log)
        server.command(f"tp {name} {sx + dx * 64} 180 {sz + dz * 64}", wait=0.3)
        names.append((name, dx, dz))
    # With --travel-paced, a new batch of moves goes out only after the server has run the last
    # one (it answers the `list` sent after each batch). Without it, moves go out every
    # TRAVEL_INTERVAL by the wall clock, so while a tick waits for terrain the console queues more
    # teleports into new terrain, all run in the next tick: a slow tick makes the next one slower.
    # A teleport makes the server thread load its destination, which a player's own movement never
    # does: the server stops a player at the edge of the loaded land. With --travel-loaded a
    # player waits there too, so only the land the players see around them has to be generated.
    paced = args.travel_paced or args.travel_loaded
    state = {"next": time.time(), "answered": lambda: True}
    listed = re.compile(r"There are \d+ of a max")

    def tick():
        now = time.time()
        if now >= state["next"] and state["answered"]():
            state["answered"] = server.watch(listed) if paced else lambda: True
            for name, dx, dz in names:
                step_x = TRAVEL_STEP * dx
                step_z = TRAVEL_STEP * dz
                if dx and dz:
                    step_x = round(step_x * 0.7071)
                    step_z = round(step_z * 0.7071)
                if args.travel_loaded:
                    server.send(f"execute as {name} at @s positioned ~{step_x} 180 ~{step_z} "
                                f"if loaded ~ ~ ~ run tp @s ~ ~ ~")
                else:
                    server.send(f"execute as {name} at @s run tp @s ~{step_x} 180 ~{step_z}")
            if paced:
                server.send("list")
            state["next"] = now + TRAVEL_INTERVAL
            server.drain()
        time.sleep(0.05)
    # Movement is driven by wall-clock time, so `tick sprint` would not mean the same thing.
    return tick, False


def scenario_spread(server, args, log):
    rng = random.Random(args.seed + 1)
    names = []
    points = []
    for gx in range(4):
        for gz in range(4):
            points.append((SPREAD_ORIGIN + gx * SPREAD_SPACING,
                           SPREAD_ORIGIN + gz * SPREAD_SPACING))
    for i, (x, z) in enumerate(points[:args.spread_players]):
        name = f"bench_s{i}"
        spawn_fake(server, name, x, z, "creative", ["bench_spread"], log)
        names.append(name)
    time.sleep(5)
    for (x, z) in points[:args.spread_players]:
        summon_cows(server, x, z, 75, spread=16)
    for i, name in enumerate(names):
        server.command(f"player {name} move forward", wait=0.2)
        server.command(f"player {name} attack interval 20", wait=0.2)
        if i % 2:
            server.command(f"player {name} jump continuous", wait=0.2)
    # Each player wanders freely; their own chunks keep them in separate regions.
    driver = wanderer_driver(server, names, None, rng, period=3.0)
    return driver, True


def scenario_hazards(server, args, log):
    rng = random.Random(args.seed + 2)
    names = []
    for i, (x, z) in enumerate(HAZARD_POINTS):
        name = f"bench_h{i}"
        spawn_fake(server, name, x, z, "survival", ["bench_hazard"], log)
        names.append(name)
        server.command(f"effect give {name} minecraft:resistance infinite 4 true", wait=0.2)
        server.command(f"effect give {name} minecraft:regeneration infinite 4 true", wait=0.2)
        server.command(f"effect give {name} minecraft:saturation infinite 0 true", wait=0.2)
    time.sleep(5)

    # Observer clocks every 8 blocks from 24 to 208 blocks east of each player. The player's
    # region ends somewhere along the line, so clocks sit inside the region, at its edge and in
    # the unowned buffer. Each clock drives a piston (a block event) pushing a stone back and
    # forth. Clocks in chunks that are not loaded are simply not placed.
    placed = 0
    for (x, z) in HAZARD_POINTS:
        for k in range(24):
            ox = x + 24 + k * 8
            y = HAZARD_CLOCK_Y
            out_a = server.command(
                f"setblock {ox} {y} {z + 4} minecraft:observer[facing=east]", wait=0.1)
            server.command(
                f"setblock {ox + 1} {y} {z + 4} minecraft:observer[facing=west]", wait=0.1)
            server.command(f"setblock {ox - 2} {y} {z + 4} minecraft:stone", wait=0.05)
            server.command(f"setblock {ox - 1} {y} {z + 4} minecraft:piston[facing=west]",
                           wait=0.05)
            if not console_failed(out_a):
                placed += 1
    log(f"hazards: {placed} observer clocks placed")

    pearl_throwers = [names[0], names[3]]
    riders = [names[1], names[2]]
    # Riders go to a 49x49 stone platform walled with barriers, high above the terrain, so the
    # pushed carts roll freely across several chunks. The carts are invulnerable.
    for i, name in enumerate(riders):
        x, z = HAZARD_POINTS[1 + i]
        py = HAZARD_PLATFORM_Y
        server.command(f"fill {x - 24} {py} {z - 24} {x + 24} {py} {z + 24} minecraft:stone",
                       wait=0.5)
        # Four walls, two blocks high. A one-block "hollow" fill would fill the whole layer.
        for (x1, z1, x2, z2) in ((x - 24, z - 24, x + 24, z - 24), (x - 24, z + 24, x + 24, z + 24),
                                 (x - 24, z - 24, x - 24, z + 24), (x + 24, z - 24, x + 24, z + 24)):
            server.command(f"fill {x1} {py + 1} {z1} {x2} {py + 2} {z2} minecraft:barrier",
                           wait=0.3)
        server.command(f"tp {name} {x} {py + 1} {z}", wait=0.5)
        tag = f"bench_ride{i}"
        server.command(f"summon minecraft:minecart {x} {py + 1} {z} "
                       f"{{Tags:[\"{tag}\"],Invulnerable:1b}}", wait=0.5)
        out = server.command(f"ride {name} mount @e[type=minecraft:minecart,tag={tag},limit=1]",
                             wait=0.5)
        if console_failed(out):
            log(f"hazards: {name} could not mount its minecart: {out[-2:]}")

    # Pearl pads: small stone squares at a fixed height, force-loaded, so a pearl thrown
    # straight up lands where it was thrown even after its thrower has been moved away. Point 0
    # (the cross-dimension throw) and points 2 and 3 (the cross-region throws).
    pads = {}
    for index in (0, 2, 3):
        x, z = HAZARD_POINTS[index]
        px, pz, py = x + 40, z + 40, HAZARD_PLATFORM_Y
        server.command(f"forceload add {px} {pz}", wait=0.5)
        server.command(f"fill {px - 4} {py} {pz - 4} {px + 4} {py} {pz + 4} minecraft:stone",
                       wait=0.3)
        pads[index] = (px, py + 1, pz)
    server.command(f"tp {names[3]} {pads[3][0]} {pads[3][1]} {pads[3][2]}", wait=0.5)

    # Pearl steps that must wait a moment: a fake player throws on its next tick, so the move
    # that should happen while the pearl flies is sent about a second later.
    state = {"next_pearl": time.time(), "next_push": time.time(), "round": 0, "later": [],
             "h3_pad": 3, "checks": {"cross-dimension": [0, 0], "cross-region": [0, 0]},
             "checking": set(), "skipped": 0}

    def later(delay, command):
        state["later"].append((time.time() + delay, command))

    def checked_throw(kind, name, pad, dimension, move):
        """Throws straight up from the pad only if the player is standing on it, moves the player
        away a second later and checks that the pearl brings it back. A try where the player is
        not on its pad is skipped and counted, not logged as a lost pearl."""
        def run():
            out = server.command(f"execute as {name} at @s if dimension {dimension} "
                                 f"if entity @s[x={pad[0] - 3},y={pad[1] - 2},z={pad[2] - 3},"
                                 f"dx=6,dy=4,dz=6] run say on-pad", wait=0.4)
            if not any("on-pad" in line for line in out):
                state["skipped"] += 1
                log(f"hazards: {kind} try skipped, {name} was not on its pad")
                return
            server.send(f"player {name} look up")
            server.send(f"player {name} use once")
            later(1.0, move)
            check_return(kind, name, pad, dimension)
        return run

    def check_return(kind, name, pad, dimension):
        """Ask for the thrower's place every second for 10 seconds after its pearl should have
        landed, and count whether it came back to the pad it threw from."""
        state["checking"].add(name)

        def probe(attempt):
            def run():
                out = server.command(f"execute as {name} at @s if dimension {dimension} "
                                     f"if entity @s[x={pad[0] - 6},y={pad[1] - 4},z={pad[2] - 6},"
                                     f"dx=12,dy=10,dz=12] run say pearl-back", wait=0.4)
                if any("pearl-back" in line for line in out):
                    state["checks"][kind][0] += 1
                    state["checks"][kind][1] += 1
                    state["checking"].discard(name)
                    log(f"hazards: {kind} pearl brought {name} back (after {attempt + 1} s)")
                elif attempt == 9:
                    state["checks"][kind][1] += 1
                    state["checking"].discard(name)
                    log(f"hazards: {kind} pearl did not bring {name} back within 10 s")
                else:
                    later(1.0, probe(attempt + 1))
            return run
        later(3.0, probe(0))

    def throw(name, up=False):
        if up:
            server.send(f"player {name} look up")
        else:
            server.send(f"execute as {name} at @s run player {name} look at "
                        f"~{rng.randint(-12, 12)} ~4 ~{rng.randint(-12, 12)}")
        server.send(f"player {name} use once")

    def tick():
        now = time.time()
        due = [c for t, c in state["later"] if t <= now]
        if due:
            state["later"] = [(t, c) for t, c in state["later"] if t > now]
            for command in due:
                if callable(command):
                    command()
                else:
                    server.send(command)
            server.drain()
        if now >= state["next_pearl"]:
            state["round"] += 1
            for name in pearl_throwers:
                server.send(f"item replace entity {name} weapon.mainhand with "
                            f"minecraft:ender_pearl 16")
            others = list(pearl_throwers)
            if state["round"] % 10 == 0:
                # The first thrower goes back to its overworld point, throws straight up and is
                # moved to the Nether while the pearl flies, so the pearl brings it back across
                # dimensions.
                x, z = HAZARD_POINTS[0]
                pad = pads[0]
                server.send(f"execute in minecraft:overworld run tp {names[0]} "
                            f"{pad[0]} {pad[1]} {pad[2]}")
                later(1.0, checked_throw("cross-dimension", names[0], pad, "minecraft:overworld",
                                         f"execute in minecraft:the_nether run tp {names[0]} "
                                         f"{x // 8} 100 {z // 8}"))
                others.remove(names[0])
            if state["round"] % 7 == 0:
                # The second thrower throws, then moves to another hazard point (another region)
                # while the pearl flies, so the pearl moves its owner between regions.
                # It throws from the pad it stands on and is moved to the other pad, so every
                # try crosses regions twice: once by the move, once back by the pearl.
                here = pads[state["h3_pad"]]
                there = pads[2 if state["h3_pad"] == 3 else 3]
                server.send(f"tp {names[3]} {here[0]} {here[1]} {here[2]}")
                later(0.5, checked_throw("cross-region", names[3], here, "minecraft:overworld",
                                         f"tp {names[3]} {there[0]} {there[1]} {there[2]}"))
                state["h3_pad"] = 2 if state["h3_pad"] == 3 else 3
                others.remove(names[3])
            # No random throw by a player whose pearl check is still running, nor in the round
            # before its checked throw: a random pearl could pull it off its pad again (q19).
            for checked, period in ((names[0], 10), (names[3], 7)):
                if checked in others and (state["round"] % period == period - 1
                                          or checked in state["checking"]):
                    others.remove(checked)
            # The cross-region thrower throws no random pearls at all: near its pads they sink in
            # water for 10 to 15 seconds and pulled it off its pad before checks (q21).
            if names[3] in others:
                others.remove(names[3])
            for name in others:
                throw(name)
            state["next_pearl"] = now + 3.0
            server.drain()
        if now >= state["next_push"]:
            for i in range(len(riders)):
                angle = rng.uniform(0, 6.283)
                dx = round(1.2 * math.cos(angle), 3)
                dz = round(1.2 * math.sin(angle), 3)
                server.send(f"execute as @e[type=minecraft:minecart,tag=bench_ride{i}] run "
                            f"data merge entity @s {{Motion:[{dx}d,0.0d,{dz}d]}}")
            state["next_push"] = now + 2.0
            server.drain()
        time.sleep(0.1)
    return tick, True


# ViaProxy renamed its CLI options over time (3.5.0 uses --backend-address and
# --backend-version where older releases used --target-*). Read `cli --help` and use whichever
# name this jar has.
VIAPROXY_OPTIONS = [
    ("bind", ("--bind-address", "--bind_address")),
    ("backend", ("--backend-address", "--target-address", "--server-address")),
    ("version", ("--backend-version", "--target-version", "--server-version")),
    ("auth", ("--auth-method",)),
]


def viaproxy_options(args, results_dir, log):
    help_text = ""
    try:
        done = subprocess.run([args.java, "-jar", str(args.viaproxy_jar), "cli", "--help"],
                              cwd=args.viaproxy_jar.parent, capture_output=True, text=True,
                              encoding="utf-8", errors="replace", timeout=90)
        help_text = (done.stdout or "") + (done.stderr or "")
    except (subprocess.TimeoutExpired, OSError) as exc:
        log(f"ViaProxy cli --help failed: {exc!r}")
    (results_dir / "viaproxy-help.txt").write_text(help_text, encoding="utf-8")
    values = {
        "bind": f"127.0.0.1:{args.proxy_port}",
        "backend": f"127.0.0.1:{args.server_port}",
        "version": args.target_version,
        "auth": "NONE",
    }
    chosen = []
    for key, names in VIAPROXY_OPTIONS:
        found = next((n for n in names if re.search(re.escape(n) + r"\b", help_text)), None)
        if found is None:
            if key in ("backend", "version"):
                raise RuntimeError(f"ViaProxy cli --help shows none of {names}; "
                                   "see viaproxy-help.txt")
            log(f"ViaProxy has no option for {key} ({', '.join(names)}); using its default")
            continue
        chosen.append((found, values[key]))
    return chosen


def viaproxy_attempts(args, results_dir, log):
    """Ways to start ViaProxy, tried in order until one listens on the proxy port.

    ViaProxy 3.5.0 reads CLI values as YAML, so `--backend-version 26.3` arrives as the number
    26.3 and fails with "Failed to load CLI arguments" (ClassCastException Double -> String).
    A quoted value is a YAML string. If that is refused too, write the same settings to a
    config file and start it with `config <file>`.
    """
    options = viaproxy_options(args, results_dir, log)
    def cli_value(name, value):
        if name.endswith("-version") and re.fullmatch(r"[\d.]+", value):
            return f'"{value}"'
        return value
    cli = ["cli"]
    for name, value in options:
        cli += [name, cli_value(name, value)]
    config_path = args.viaproxy_jar.parent / "bench-viaproxy.yml"
    config_text = "".join(f'{name.lstrip("-").replace("_", "-")}: "{value}"\n'
                          for name, value in options)
    def write_config():
        config_path.write_text(config_text, encoding="utf-8")
        return ["config", config_path.name]
    return [("cli", lambda: cli), ("config-file", write_config)]


PAUSE_SECONDS = 60
PAUSED_RE = re.compile(r"Server empty for \d+ seconds, pausing")


# Cheap JVM diagnostics for hangs that jstack cannot attach to: a safepoint that never
# completes is logged with the threads that did not reach it, and GC pauses are logged. Unknown
# flags are ignored rather than stopping the JVM.
DIAG_JVM = ("-XX:+IgnoreUnrecognizedVMOptions", "-XX:+UnlockDiagnosticVMOptions",
            "-XX:+SafepointTimeout", "-XX:SafepointTimeoutDelay=10000",
            "-Xlog:safepoint=warning:file=logs/jvm-safepoint.log:uptime",
            "-Xlog:gc=info:file=logs/jvm-gc.log:uptime")


def copy_jvm_logs(server_dir, run_dir):
    for p in (Path(server_dir) / "logs").glob("jvm-*.log"):
        try:
            shutil.copy2(p, run_dir / p.name)
        except OSError:
            pass


def gc_summary(run_dir, history, marks):
    """The collector's work before, during and after the measurement and while stopping. Java
    prints its warnings to the console, the rest to the log file."""
    lines = []
    if (run_dir / "jvm-gc.log").exists():
        lines = (run_dir / "jvm-gc.log").read_text(
            encoding="utf-8", errors="replace").splitlines()
    warnings = [l for l in history if gc_digest.GAVE_UP.search(l)]
    return gc_digest.digest(lines + warnings, marks)


def cpu_sample(pid, gap=10):
    """CPU time the server used over `gap` seconds, plus its threads' states on Windows."""
    if os.name == "nt":
        ps = (f"$p=Get-Process -Id {pid}; $a=$p.TotalProcessorTime.TotalMilliseconds; "
              f"Start-Sleep -Seconds {gap}; $p.Refresh(); "
              f"$b=$p.TotalProcessorTime.TotalMilliseconds; "
              f"\"cpu_ms_in_{gap}s=$([math]::Round($b-$a))\"; \"threads=$($p.Threads.Count)\"; "
              "$p.Threads | Group-Object ThreadState,WaitReason -NoElement | "
              "Sort-Object Count -Descending | ForEach-Object { \"$($_.Count) $($_.Name)\" }")
        try:
            res = subprocess.run(["powershell", "-NoProfile", "-Command", ps],
                                 capture_output=True, text=True, timeout=gap + 60,
                                 encoding="utf-8", errors="replace")
            return (res.stdout + res.stderr).strip()
        except (OSError, subprocess.SubprocessError) as e:
            return f"cpu sample failed: {e}"
    try:
        def ticks():
            with open(f"/proc/{pid}/stat") as f:
                parts = f.read().rsplit(")", 1)[1].split()
            return int(parts[11]) + int(parts[12])
        a = ticks()
        time.sleep(gap)
        b = ticks()
        return f"cpu_ms_in_{gap}s={(b - a) * 1000 // os.sysconf('SC_CLK_TCK')}"
    except (OSError, ValueError, IndexError) as e:
        return f"cpu sample failed: {e}"


def requested_dump(server_dir, since, log, wait=25):
    """Asks Tessellate's watchdog for a thread dump through a file; returns the new dump files."""
    logs = Path(server_dir) / "logs"
    (Path(server_dir) / "tessellate-dump-request").write_text("dump\n", encoding="utf-8")
    end = time.time() + wait
    while time.time() < end:
        fresh = [p for p in logs.glob("tessellate-stall-*.txt") if p.stat().st_mtime >= since]
        if fresh:
            return fresh
        time.sleep(1)
    log(f"no dump from Tessellate's watchdog {wait} s after asking through the request file")
    return []


def jstack_dumps(java, pid, run_dir, log, count=2, gap=10):
    """Thread dumps of the server with the JDK's jstack, next to java. Returns the file names."""
    java_path = Path(shutil.which(java) or java)
    names = []
    for exe in ("jstack.exe", "jstack"):
        tool = java_path.parent / exe
        if tool.exists():
            break
    else:
        log(f"no jstack next to {java_path}; skipping thread dumps")
        return names
    for n in range(1, count + 1):
        out = run_dir / f"threads-{n}.txt"
        try:
            res = subprocess.run([str(tool), "-l", str(pid)], capture_output=True, text=True,
                                 timeout=60, encoding="utf-8", errors="replace")
            out.write_text(res.stdout + res.stderr, encoding="utf-8")
            names.append(out.name)
            log(f"thread dump {n}: {out.name} ({len(res.stdout.splitlines())} lines)")
        except (OSError, subprocess.SubprocessError) as e:
            log(f"thread dump {n} failed: {e}")
        if n < count:
            time.sleep(gap)
    return names


# Distant points, one cable network each, so several regions tick cables at once (review-mt22 R1).
CABLE_POINTS = [(3000 + i * 640, -3000) for i in range(6)]
CABLE_Y = 120


def build_freezer(server, x, z):
    """TechReborn's vacuum freezer: controller on top, casings below (ids from the 6.2.2 jar)."""
    y = CABLE_Y + 3
    server.send(f"fill {x - 1} {y - 3} {z - 1} {x + 1} {y - 3} {z + 1} "
                "techreborn:advanced_machine_casing")
    server.send(f"fill {x - 1} {y - 2} {z - 1} {x + 1} {y - 2} {z + 1} "
                "techreborn:industrial_machine_casing")
    server.send(f"setblock {x} {y - 2} {z} minecraft:air")
    server.send(f"fill {x - 1} {y - 1} {z - 1} {x + 1} {y - 1} {z + 1} "
                "techreborn:advanced_machine_casing")
    server.send(f"setblock {x} {y} {z} techreborn:vacuum_freezer")


def scenario_cables(server, args, log):
    """At each point: an energy source, a line of cables and a storage block, all force-loaded.
    Every site is identical, so each storage block should gain the same energy per minute.
    TechReborn's cable manager keeps one network's working lists in static fields, so two
    regions ticking cables at once could send one site's energy to another's storage."""
    sites = []
    for i, (x, z) in enumerate(CABLE_POINTS):
        forceload_square(server, x, z, half=24)
        server.command(f"fill {x - 4} {CABLE_Y - 1} {z - 4} {x + args.cable_length + 4} "
                       f"{CABLE_Y - 1} {z + 4} minecraft:stone", wait=0.3)
        server.command(f"setblock {x} {CABLE_Y} {z} {args.cable_source}", wait=0.3)
        for k in range(1, args.cable_length + 1):
            server.send(f"setblock {x + k} {CABLE_Y} {z} {args.cable_wire}")
        sink = (x + args.cable_length + 1, CABLE_Y, z)
        server.command(f"setblock {sink[0]} {sink[1]} {sink[2]} {args.cable_sink}", wait=0.5)
        sites.append(sink)
        spawn_fake(server, f"bench_c{i}", x, z + 6, "creative", ["bench_cables"], log)
        if args.cable_multiblock:
            build_freezer(server, x, z - 12)
            # An observer clock keeps changing blocks at the site; every change reads
            # RebornCore's chunk listener map on the thread that ticks the site.
            server.command(f"setblock {x + 4} {CABLE_Y} {z - 12} minecraft:observer[facing=east]",
                           wait=0.2)
            server.command(f"setblock {x + 5} {CABLE_Y} {z - 12} minecraft:observer[facing=west]",
                           wait=0.2)
    state = {"next": time.time() + 60, "samples": [], "cycle": time.time() + 10, "boom": False}

    def energy(pos):
        out = server.command(f"data get block {pos[0]} {pos[1]} {pos[2]} {args.cable_energy_key}",
                             wait=0.3)
        for line in out:
            m = re.search(r"block data: (-?[\d.]+)", line)
            if m:
                return float(m.group(1))
        return None

    def multiblock_cycle():
        # All six controllers go in at once (they add themselves to the listener map on their
        # first tick); five seconds later a primed TNT beside each breaks it from the region's
        # own thread (removal), and the next cycle rebuilds the structure.
        if not args.cable_multiblock or time.time() < state["cycle"]:
            return
        state["cycle"] = time.time() + 5
        if state["boom"]:
            for (x, z) in CABLE_POINTS:
                # At the controller's height: from the bottom layer the casings shield it (q23).
                server.send(f"summon minecraft:tnt {x - 2} {CABLE_Y + 3} {z - 12} {{Fuse:1}}")
            log("cables: TNT beside every freezer controller")
        else:
            for (x, z) in CABLE_POINTS:
                build_freezer(server, x, z - 12)
            log("cables: freezer controllers placed at every site")
        state["boom"] = not state["boom"]

    def driver():
        multiblock_cycle()
        if time.time() >= state["next"]:
            state["next"] += 60
            values = [energy(pos) for pos in sites]
            state["samples"].append(values)
            log(f"cables: storage energy per site {values}")
            if len(state["samples"]) >= 2 and None not in state["samples"][-1] \
                    and None not in state["samples"][-2]:
                gains = [round(b - a) for a, b in zip(state["samples"][-2], state["samples"][-1])]
                log(f"cables: gain in the last minute per site {gains}")
        time.sleep(0.5)

    return driver, True


def scenario_pause(server, args, log, run_dir):
    """No players at all, like the network runs whose bots never got in: the server pauses
    after PAUSE_SECONDS and must keep answering. mt.2 stopped answering here on the PC."""
    cx, cz = BASE
    forceload_square(server, cx, cz)
    time.sleep(3)
    summon_cows(server, cx, cz, 300)
    result = {"paused": False, "answers": {}}
    already = any(PAUSED_RE.search(l) for l in server.history())
    result["paused"] = already or bool(server.wait_for(PAUSED_RE, timeout=PAUSE_SECONDS + 120))
    log(f"paused: {result['paused']}")
    time.sleep(3)
    checks = [("list", "There are"), (TICK_CMD, "MSPT"),
              ("tessellate regions", "egion"), ("spark tps", "TPS"), ("list", "There are")]
    for i in range(3):  # the PC benchmark kept sending tick queries while paused
        checks.insert(2, (TICK_CMD, "MSPT"))
    for n, (cmd, expect) in enumerate(checks):
        out = server.command(cmd, wait=20.0 if n == 0 else 10.0)
        ok = any(expect in l for l in out)
        result["answers"][f"{n}:{cmd}"] = ok
        if not out:
            log(f"no answer to `{cmd}` while paused")
            break
        time.sleep(5)
    result["all_answered"] = all(result["answers"].values()) and len(result["answers"]) == len(checks)
    if not result["all_answered"]:
        # First ask the watchdog inside the JVM for a dump through a file (works when the console
        # is stuck), then measure CPU, then try jstack, which failed to attach on the PC.
        asked_at = time.time() - 2
        requested = requested_dump(args.server_dir, asked_at, log)
        result["requested_dump"] = [p.name for p in requested]
        cpu = cpu_sample(server.proc.pid)
        (run_dir / "cpu.txt").write_text(cpu + "\n", encoding="utf-8")
        result["cpu"] = cpu.splitlines()[:12]
        log("cpu while hung: " + " | ".join(result["cpu"]))
        result["thread_dumps"] = jstack_dumps(args.java, server.proc.pid, run_dir, log, count=1)
        if not requested:
            log("waiting 30 s for Tessellate's stall watchdog dump")
            time.sleep(30)
    stalls = sorted((args.server_dir / "logs").glob("tessellate-stall-*.txt"))
    fresh = [p for p in stalls if p.stat().st_mtime >= server.started_at]
    for p in fresh:
        shutil.copy2(p, run_dir / p.name)
    result["stall_dumps"] = [p.name for p in fresh]
    if fresh:
        log(f"stall dump(s): {', '.join(result['stall_dumps'])}")
    return result


def wait_for_port(host, port, proc, timeout):
    """True once something accepts TCP connections on host:port."""
    import socket
    end = time.time() + timeout
    while time.time() < end:
        if proc.poll() is not None:
            return False
        try:
            with socket.create_connection((host, port), timeout=2):
                return True
        except OSError:
            time.sleep(1)
    return False


def scenario_network(server, args, log, results_dir):
    """Mineflayer bots through ViaProxy. Returns (driver, sprint_ok, cleanup, after)."""
    cx, cz = BASE
    forceload_square(server, cx, cz)
    time.sleep(3)
    summon_cows(server, cx, cz, 300)

    via_dir = args.viaproxy_jar.parent
    via = None
    via_log = None
    failures = []
    for n, (kind, make_args) in enumerate(viaproxy_attempts(args, results_dir, log), 1):
        log_path = results_dir / f"viaproxy-{n}-{kind}.log"
        via_log = open(log_path, "w", encoding="utf-8")
        via_cmd = [args.java, "-jar", str(args.viaproxy_jar), *make_args()]
        log(f"# viaproxy ({kind}): " + " ".join(via_cmd))
        via = subprocess.Popen(via_cmd, cwd=via_dir, stdout=via_log, stderr=subprocess.STDOUT)
        if wait_for_port("127.0.0.1", args.proxy_port, via, timeout=90):
            break
        via_log.flush()
        tail = "\n".join(log_path.read_text(encoding="utf-8", errors="replace")
                         .splitlines()[-15:])
        state = "exited" if via.poll() is not None else "was not listening after 90 s"
        failures.append(f"{kind}: ViaProxy {state}. Last lines:\n{tail}")
        log(f"viaproxy {kind} attempt failed ({state})")
        if via.poll() is None:
            via.kill()
            via.wait()
        via_log.close()
        via = None
    if via is None:
        raise RuntimeError("ViaProxy did not start on port "
                           f"{args.proxy_port}:\n" + "\n\n".join(failures))
    log(f"viaproxy is listening on {args.proxy_port}")

    bots_json = results_dir / "bots.json"
    node_cmd = [args.node, str(HERE / "bots" / "bots.js"),
                "--host", "127.0.0.1", "--port", str(args.proxy_port),
                "--count", str(args.bots), "--version", args.bot_version,
                # Long enough to cover joining, the settle time and the whole measurement;
                # q12's bots left before sampling ended and pulled its last tenth down.
                "--duration", str(int(args.network_seconds + args.settle + 120 + args.bots * 3)),
                "--prefix", "bench_b", "--out", str(bots_json)]
    log("# bots: " + " ".join(node_cmd))
    bots_log = open(results_dir / "bots.log", "w", encoding="utf-8")
    bots = subprocess.Popen(node_cmd, cwd=HERE / "bots", stdout=bots_log,
                            stderr=subprocess.STDOUT)

    joined = set()
    deadline = time.time() + 30 + args.bots * 3
    while time.time() < deadline and len(joined) < args.bots:
        for line in server.drain():
            m = JOINED_RE.search(line)
            if m and m.group(1).startswith("bench_b"):
                joined.add(m.group(1))
        if bots.poll() is not None:
            break
        time.sleep(0.5)
    log(f"bots joined: {len(joined)}/{args.bots}")

    # Half the bots go to the busy base, the rest to spread points far apart.
    names = sorted(joined, key=lambda n: int(n[len("bench_b"):]))
    for i, name in enumerate(names):
        if i % 2 == 0:
            x, z = cx + (i % 7) - 3, cz + (i % 5) - 2
        else:
            k = i // 2
            x = SPREAD_ORIGIN + (k % 4) * SPREAD_SPACING
            z = SPREAD_ORIGIN + ((k // 4) % 4) * SPREAD_SPACING
        area = None if keep_forceload(x, z) else ensure_loaded(server, x, z, log)
        server.command(f"execute positioned {x} 0 {z} positioned over world_surface "
                       f"run tp {name} ~ ~1 ~", wait=0.4)
        if area:
            release_loaded(server, area)

    def driver():
        time.sleep(0.5)
        server.drain()

    # Samples taken after the bots have gone measure an empty server: stop there.
    driver.stopped = lambda: bots.poll() is not None

    def cleanup():
        try:
            bots.wait(timeout=args.network_seconds + 120)
        except subprocess.TimeoutExpired:
            bots.kill()
        bots_log.close()
        via.terminate()
        try:
            via.wait(timeout=20)
        except subprocess.TimeoutExpired:
            via.kill()
        via_log.close()
        result = {"joined_on_server": len(joined), "requested": args.bots}
        if bots_json.exists():
            try:
                result["bots"] = json.loads(bots_json.read_text(encoding="utf-8"))["summary"]
            except (ValueError, KeyError) as exc:
                result["bots"] = f"could not read bots.json: {exc}"
        return result

    return driver, False, cleanup


# --- one run -------------------------------------------------------------------------------

def run_one(args, scenario, variant, run_dir):
    run_dir.mkdir(parents=True, exist_ok=True)
    notes = []

    def log(text):
        print(f"  {text}")
        notes.append(text)

    summary = {"scenario": scenario, "variant": variant, "cpus": args.cpus or None,
               "xmx": args.xmx, "jvm": args.jvm, "started": dt.datetime.now().isoformat(timespec="seconds")}
    restore_world(args.server_dir, args.world_backup)
    summary["mods"] = arrange_mods(args.server_dir, variant, args.tessellate_jar)
    settings_path = tessellate_config_path(args.server_dir)
    settings_backup = (settings_path.read_text(encoding="utf-8")
                       if settings_path.exists() else None)
    config_backup = apply_players_main(args.server_dir, variant == "mod-players-main")
    if args.tessellate_set:
        apply_tessellate_settings(settings_path, args.tessellate_set)
        summary["tessellate_settings"] = args.tessellate_set
    props_backup = set_property(args.server_dir, "online-mode", "false")
    # Bots and fake players are not on any whitelist (26.3 servers default to white-list=true).
    set_property(args.server_dir, "white-list", "false")
    set_property(args.server_dir, "enforce-whitelist", "false")
    # The benchmark has quiet stretches with no players; a paused server measures nothing.
    set_property(args.server_dir, "pause-when-empty-seconds",
                 str(PAUSE_SECONDS) if scenario == "pause" else "0")
    crash_dir = args.server_dir / "crash-reports"
    crashes_before = set(crash_dir.glob("*")) if crash_dir.exists() else set()

    server = None
    cleanup = None
    gc_marks = []
    try:
        (args.server_dir / "logs").mkdir(exist_ok=True)
        for old_log in (args.server_dir / "logs").glob("jvm-*.log"):
            old_log.unlink()
        server = Server(args.java, args.server_dir, args.launcher, args.xmx,
                        run_dir / "console.log", extra_jvm=(*DIAG_JVM, *args.jvm), cpus=args.cpus)
        if not server.wait_for(DONE_RE, timeout=600):
            raise RuntimeError("server did not finish starting in 10 minutes")
        common_setup(server, log)

        if scenario == "pause":
            summary["pause"] = scenario_pause(server, args, log, run_dir)
            return summary
        if scenario == "crowded":
            driver, sprint_ok = scenario_crowded(server, args, log)
        elif scenario == "travel":
            driver, sprint_ok = scenario_travel(server, args, log)
        elif scenario == "spread":
            driver, sprint_ok = scenario_spread(server, args, log)
        elif scenario == "hazards":
            driver, sprint_ok = scenario_hazards(server, args, log)
        elif scenario == "cables":
            driver, sprint_ok = scenario_cables(server, args, log)
        elif scenario == "network":
            driver, sprint_ok, cleanup = scenario_network(server, args, log, run_dir)
        else:
            raise ValueError(scenario)

        settle_end = time.time() + args.settle
        while time.time() < settle_end:
            driver()
        seconds = args.network_seconds if scenario == "network" else args.measure
        if args.spark_profile:
            # All threads, so the server thread and the region workers are in one profile. The
            # result is saved under the server's spark folder, not uploaded.
            server.command("spark profiler start --thread * --interval 10"
                           + (f" --only-ticks-over {args.spark_ticks_over}"
                              if args.spark_ticks_over else ""), wait=3.0)
        gc_marks = [("measured", time.time() - server.started_at)]
        samples = sample_ticks(server, seconds, during=driver)
        gc_marks.append(("after", time.time() - server.started_at))
        if args.spark_profile:
            summary["spark_profile"] = server.command("spark profiler stop --save-to-file",
                                                      wait=20.0)[-5:]
        summary["ticks"] = summarize(samples)
        summary["tick_samples"] = samples
        if sprint_ok and args.sprint:
            summary["sprint"] = sprint(server, args.sprint)
            # Sprints have crashed things a few seconds later before; keep watching.
            end = time.time() + 20
            while time.time() < end:
                driver()
        if not args.stop_at_once:
            summary["reports"] = {k: v[-40:] for k, v in
                                  collect_reports(server, variant, run_dir).items()}
        if cleanup:
            summary["network"] = cleanup()
            cleanup = None
    except ServerDied as exc:
        log(f"SERVER DIED: {exc}")
        summary["died"] = str(exc)
    except Exception as exc:  # keep going with the next run
        log(f"RUN FAILED: {exc!r}")
        summary["error"] = repr(exc)
    finally:
        if cleanup:
            try:
                summary["network"] = cleanup()
            except Exception as exc:
                summary["network"] = f"cleanup failed: {exc!r}"
        stop_at = time.time()
        if server:
            gc_marks.append(("stopping", stop_at - server.started_at))
        summary["exit_code"] = server.stop(on_slow=lambda: jstack_dumps(
            args.java, server.proc.pid, run_dir, log, count=1)) if server else None
        summary["stop_seconds"] = round(time.time() - stop_at, 1)
        history = server.history() if server else []
        # Tessellate logs its mode during the first ticks, after "Done (".
        summary["tessellate_enabled_line"] = any(TESSELLATE_ON_RE.search(l) for l in history)
        if variant != "vanilla" and server and not summary["tessellate_enabled_line"]:
            log("WARNING: Tessellate's 'parallel region ticking enabled' line is missing")
        # 26.3 no longer logs "All dimensions are saved"; a clean save is a stop that went
        # through "Saving worlds", exited 0 without being killed and logged no exception
        # after it started saving.
        save_at = max((i for i, l in enumerate(history) if "Saving worlds" in l), default=-1)
        save_problems = [l for l in history[max(save_at, 0):]
                         if "Exception" in l or "/ERROR]" in l] if save_at >= 0 else []
        summary["clean_save"] = bool(
            server and save_at >= 0 and summary["exit_code"] == 0
            and not getattr(server, "killed", False)
            and not save_problems)
        summary["save_problems"] = [l[:300] for l in save_problems[:5]]
        problems = [l for l in history if PROBLEM_RE.search(l)]
        # Stack traces of ERROR lines, so a worker failure can be traced to its code.
        stacks = []
        for i, l in enumerate(history):
            if "/ERROR]" not in l:
                continue
            block = [l]
            for nxt in history[i + 1:i + 60]:
                if nxt.startswith("[") and "]: " in nxt[:40]:
                    break
                block.append(nxt)
            if len(block) > 1:
                stacks.append("\n".join(block))
        (run_dir / "error-stacks.txt").write_text("\n\n".join(stacks), encoding="utf-8")
        summary["error_stacks"] = len(stacks)
        tess_lines = [l for l in history if "tessellate" in l.lower()]
        (run_dir / "problems.txt").write_text("\n".join(problems), encoding="utf-8")
        (run_dir / "tessellate-lines.txt").write_text("\n".join(tess_lines), encoding="utf-8")
        summary["warn_error_lines"] = sum(1 for l in problems if "/WARN]" in l or "/ERROR]" in l)
        summary["cant_keep_up"] = sum(1 for l in problems if "Can't keep up" in l)
        summary["race_or_serial"] = [l for l in problems
                                     if "likely data race" in l or "falling back to serial" in l]
        crashes_after = set(crash_dir.glob("*")) if crash_dir.exists() else set()
        new_crashes = sorted(str(p) for p in crashes_after - crashes_before)
        summary["crash_reports"] = new_crashes
        for p in new_crashes:
            shutil.copy2(p, run_dir / Path(p).name)
        copy_jvm_logs(args.server_dir, run_dir)
        summary["gc"] = gc_summary(run_dir, history, gc_marks)
        summary["notes"] = notes
        # Put the server back the way it was.
        (args.server_dir / "server.properties").write_text(props_backup, encoding="utf-8")
        cfg = tessellate_config_path(args.server_dir)
        if config_backup is not None:
            cfg.write_text(config_backup, encoding="utf-8")
        elif variant == "mod-players-main" and cfg.exists():
            # The file was written only for this run; drop the player entry again.
            apply_players_main(args.server_dir, False)
        if args.tessellate_set:
            if settings_backup is None:
                settings_path.unlink(missing_ok=True)
            else:
                settings_path.write_text(settings_backup, encoding="utf-8")
        summary["finished"] = dt.datetime.now().isoformat(timespec="seconds")
        (run_dir / "summary.json").write_text(json.dumps(summary, indent=2), encoding="utf-8")
    return summary


def table(rows):
    lines = ["| scenario | variant | avg ms | p95 ms | p99 ms | sprint TPS | crash | races | "
             "WARN/ERROR | notes |",
             "|---|---|---|---|---|---|---|---|---|---|"]
    for s in rows:
        t = s.get("ticks", {})
        sp = s.get("sprint", {})
        net = s.get("network")
        note = ""
        if isinstance(net, dict) and isinstance(net.get("bots"), dict):
            b = net["bots"]
            note = (f"bots joined {net['joined_on_server']}/{net['requested']}, "
                    f"kicked {b.get('kicked', '?')}, chunks/bot {b.get('chunks_per_bot', '?')}")
        pz = s.get("pause")
        if isinstance(pz, dict):
            note = (f"paused {pz.get('paused')}, answered {pz.get('all_answered')}"
                    + (f", stall dump {pz['stall_dumps'][0]}" if pz.get("stall_dumps") else ""))
        if s.get("error") or s.get("died"):
            note = (note + " " + (s.get("error") or s.get("died")))[:120]
        lines.append(
            f"| {s['scenario']} | {s['variant']} | {t.get('avg_ms_mean', '-')} | "
            f"{t.get('p95_ms_mean', '-')} | {t.get('p99_ms_mean', '-')} | "
            f"{sp.get('tps', '-')} | {'yes' if s.get('crash_reports') or s.get('died') else 'no'} | "
            f"{len(s.get('race_or_serial', []))} | {s.get('warn_error_lines', '-')} | {note} |")
    return "\n".join(lines)


def main():
    p = argparse.ArgumentParser(description=__doc__,
                                formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--server-dir", type=Path, required=True)
    p.add_argument("--java", required=True, help="java executable (Java 25)")
    p.add_argument("--launcher", default=None,
                   help="Fabric server launcher jar in the server folder (auto-detected)")
    p.add_argument("--xmx", default="8G")
    p.add_argument("--jvm", action="append", default=[],
                   help="one more option for the server's Java, e.g. --jvm=-XX:G1HeapRegionSize=8M")
    p.add_argument("--tessellate-set", action="append", default=[],
                   help="section.key=value for tessellate-common.toml during each run, "
                        "e.g. regions.mergeRadius=1 (the file is put back afterwards)")
    p.add_argument("--cpus", type=int, default=0,
                   help="limit the server to the first N logical processors (and tell the JVM "
                        "it has N); 12 on a two-threads-per-core CPU is 6 cores, 12 threads")
    p.add_argument("--world-backup", default="world-backup")
    p.add_argument("--tessellate-jar", type=Path)
    p.add_argument("--extra-mods", type=Path, default=None,
                   help="folder of extra mod jars (content mods) added for every run")
    p.add_argument("--scenarios", default="crowded,travel,spread")
    p.add_argument("--variants", default="vanilla,mod")
    p.add_argument("--results", type=Path, default=Path("results") / "players")
    p.add_argument("--settle", type=float, default=30.0)
    p.add_argument("--measure", type=float, default=60.0)
    p.add_argument("--sprint", type=int, default=1200, help="0 to skip tick sprint")
    p.add_argument("--seed", type=int, default=20261217)
    p.add_argument("--crowd-players", type=int, default=40)
    p.add_argument("--travel-players", type=int, default=8)
    p.add_argument("--travel-paced", action="store_true",
                   help="travel: send the next moves only once the server has run the last ones")
    p.add_argument("--travel-loaded", action="store_true",
                   help="travel: like --travel-paced, and a player moves on only into land that "
                        "is loaded already, as one that flies there would")
    p.add_argument("--stop-at-once", action="store_true",
                   help="stop right after the measurement, without asking for reports, so that "
                        "the server is still making terrain when it stops")
    p.add_argument("--load-timeout", type=float, default=LOAD_TIMEOUT,
                   help="seconds to wait for the chunks where a player is to appear")
    p.add_argument("--spread-players", type=int, default=16)
    p.add_argument("--spark-profile", action="store_true",
                   help="profile all threads with spark during the measurement and save it")
    p.add_argument("--spark-ticks-over", type=int, default=0,
                   help="with --spark-profile: record only ticks longer than this many ms")
    # cables scenario (TechReborn); check the ids and the energy key against the jar
    p.add_argument("--cable-source", default="techreborn:creative_solar_panel")
    p.add_argument("--cable-wire", default="techreborn:copper_cable")
    p.add_argument("--cable-sink", default="techreborn:high_voltage_su")
    p.add_argument("--cable-energy-key", default="PowerAcceptor.energy")
    p.add_argument("--cable-length", type=int, default=20)
    p.add_argument("--cable-multiblock", action="store_true",
                   help="also place and blow up vacuum freezers at every site (chunk listener map)")
    # network scenario
    p.add_argument("--bots", type=int, default=20)
    p.add_argument("--network-seconds", type=float, default=120.0)
    p.add_argument("--node", default="node")
    p.add_argument("--viaproxy-jar", type=Path)
    p.add_argument("--proxy-port", type=int, default=25568)
    p.add_argument("--server-port", type=int, default=25565)
    p.add_argument("--target-version", default="1.20.1")
    p.add_argument("--bot-version", default="26.1")
    args = p.parse_args()
    globals()["LOAD_TIMEOUT"] = args.load_timeout

    args.server_dir = args.server_dir.resolve()
    # The server runs with the server folder as its working directory, so make paths absolute.
    if os.sep in args.java or "/" in args.java or Path(args.java).exists():
        args.java = str(Path(args.java).resolve())
    if os.sep in args.node or "/" in args.node:
        args.node = str(Path(args.node).resolve())
    if args.launcher is None:
        found = sorted(args.server_dir.glob("fabric-server*.jar"))
        if not found:
            sys.exit("no fabric-server*.jar in the server folder; pass --launcher")
        args.launcher = found[0].name
    if args.tessellate_jar:
        args.tessellate_jar = args.tessellate_jar.resolve()
    scenarios = [s.strip() for s in args.scenarios.split(",") if s.strip()]
    variants = [v.strip() for v in args.variants.split(",") if v.strip()]
    if "network" in scenarios:
        if not args.viaproxy_jar or not args.viaproxy_jar.exists():
            sys.exit("the network scenario needs --viaproxy-jar")
        args.viaproxy_jar = args.viaproxy_jar.resolve()
        if not (HERE / "bots" / "node_modules" / "mineflayer").exists():
            sys.exit("run `npm install` in tools/players/bots first")

    stamp = dt.datetime.now().strftime("%Y%m%d-%H%M%S")
    root = args.results.resolve() / stamp
    root.mkdir(parents=True, exist_ok=True)
    mods_dir = args.server_dir / "mods"
    original_tessellate = sorted(p.name for p in mods_dir.glob("tessellate*.jar"))
    rows = []
    added, swapped = add_extra_mods(args.extra_mods, mods_dir) if args.extra_mods else ([], [])
    try:
        for scenario in scenarios:
            for variant in variants:
                print(f"== {scenario} / {variant}")
                summary = run_one(args, scenario, variant, root / f"{scenario}-{variant}")
                summary["extra_mods"] = added
                rows.append(summary)
                print("  " + json.dumps(summary.get("ticks", {})))
                (root / "players-summary.md").write_text(table(rows) + "\n", encoding="utf-8")
    finally:
        remove_extra_mods(mods_dir, added, swapped)
    # Put mods/ back the way it was before the benchmark.
    parked = args.server_dir / "mods-parked"
    for jar in mods_dir.glob("tessellate*.jar"):
        if jar.name not in original_tessellate:
            jar.unlink()
    for name in original_tessellate:
        if not (mods_dir / name).exists() and (parked / name).exists():
            shutil.move(str(parked / name), str(mods_dir / name))
    print()
    print(table(rows))
    print(f"\nresults in {root}")


if __name__ == "__main__":
    main()
