#!/usr/bin/env python3
"""Measures and profiles the crowded-base case: many Carpet fake players and cows in one
64x64 area, which Tessellate keeps in a single region, so it cannot run in parallel and any
cost the mod adds shows up directly in ms per tick.

For each variant (vanilla, mod) it starts a Fabric 26.3 server, builds the crowd, waits, then
samples `tick query` while a JFR recording runs, and prints the median ms per tick and where
the server thread spent its time: the hottest methods by own time, and every Tessellate method
by time including what it calls. Stdlib only; shares the server driver with pause_smoke.py.
"""
import argparse
import collections
import json
import os
import random
import re
import shutil
import subprocess
import sys
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import pause_smoke as ps  # noqa: E402

AVG_RE = re.compile(r"Average time per tick: ([\d.]+) ?ms")
FRAME_RE = re.compile(r"^\s+([\w$.<>/]+)\(.*\)\s+line:")
THREAD_RE = re.compile(r'sampledThread = "([^"]*)"')


def tool(java, name):
    t = Path(java).with_name(name)
    return str(t) if t.exists() else name


def summarize_jfr(java, rec, out, top=40):
    """Aggregates execution samples of the server thread and the region workers."""
    txt = out / "samples.txt"
    with open(txt, "w", encoding="utf-8") as f:
        subprocess.run([tool(java, "jfr"), "print", "--events", "jdk.ExecutionSample",
                        "--stack-depth", "200", str(rec)], stdout=f, stderr=subprocess.STDOUT,
                       timeout=900)
    groups = {"server": "Server thread", "workers": "tessellate"}
    own = {g: collections.Counter() for g in groups}
    incl = {g: collections.Counter() for g in groups}
    total = collections.Counter()
    thread, frames = None, []

    def flush():
        if thread is None or not frames:
            return
        for g, key in groups.items():
            if key in thread:
                total[g] += 1
                own[g][frames[0]] += 1
                seen = set()
                for fr in frames:
                    if fr in seen:
                        continue
                    seen.add(fr)
                    if "texboobcat" in fr or fr.startswith(("net.minecraft.server.MinecraftServer.tick",
                                                             "net.minecraft.server.level.ServerLevel.tick")):
                        incl[g][fr] += 1

    with open(txt, encoding="utf-8", errors="replace") as f:
        for line in f:
            if line.startswith("jdk.ExecutionSample"):
                flush()
                thread, frames = None, []
                continue
            m = THREAD_RE.search(line)
            if m:
                thread = m.group(1)
                continue
            m = FRAME_RE.match(line)
            if m:
                frames.append(m.group(1))
        flush()
    txt.unlink()
    report = {}
    for g in groups:
        n = max(total[g], 1)
        report[g] = {
            "samples": total[g],
            "own_top": [(fr, c, round(100 * c / n, 1)) for fr, c in own[g].most_common(top)],
            "inclusive_tessellate": [(fr, c, round(100 * c / n, 1))
                                     for fr, c in incl[g].most_common(top * 2)],
        }
    return report


def build_crowd(server, args, rng):
    server.command("forceload add -32 -32 31 31", r"(?i)marked|forceload|chunks", 120)
    time.sleep(3)
    for i in range(args.cows):
        server.send(f"summon cow {rng.randint(-28, 28)} 100 {rng.randint(-28, 28)}")
    names = []
    for i in range(args.players):
        name = f"crowd_{i}"
        if server.command(f"player {name} spawn at {rng.randint(-24, 24)} 100 "
                          f"{rng.randint(-24, 24)} facing 0 0 in minecraft:overworld in creative",
                          rf"{name} joined", 30) or \
                server.command(f"player {name} spawn at {rng.randint(-24, 24)} 100 "
                               f"{rng.randint(-24, 24)}", rf"{name} joined", 30):
            names.append(name)
    for i, name in enumerate(names):
        server.send(f"gamemode creative {name}")
        server.send(f"give {name} minecraft:dirt 64")
        server.send(f"player {name} move forward")
        if i % 2 == 0:
            server.send(f"player {name} jump continuous")
        if i % 3 == 0:
            server.send(f"player {name} use interval 10")
        else:
            server.send(f"player {name} attack interval 20")
    return names


def wander(server, names, rng):
    for name in names:
        server.send(f"player {name} turn {rng.choice(['left', 'right', 'back'])}")
    # Pull strays back into the base so the crowd stays in one region.
    server.send("execute as @a[name=!xyz] at @s unless entity @s[x=-32,z=-32,dx=64,dz=64,y=-64,dy=400] "
                "run tp @s 0 100 0")


_RUNS = collections.Counter()


def run_index(results, name):
    _RUNS[name] += 1
    return _RUNS[name]


def run_variant(name, args, base, mods, results):
    work = Path(args.workdir) / name
    if work.exists():
        shutil.rmtree(work)
    work.mkdir(parents=True)
    shutil.copy(base / "fabric-server-launch.jar", work)
    cache = base / "server-cache"
    for item in ("server.jar", ".fabric", "libraries", "versions"):
        src = cache / item
        if src.is_dir():
            shutil.copytree(src, work / item)
        elif src.is_file():
            shutil.copy(src, work / item)
    (work / "mods").mkdir()
    for m in mods:
        shutil.copy(m, work / "mods")
    (work / "eula.txt").write_text("eula=true\n")
    (work / "server.properties").write_text("\n".join([
        "online-mode=false", "pause-when-empty-seconds=0", "view-distance=6",
        "simulation-distance=6", "level-seed=20260316", "spawn-protection=0",
        "max-tick-time=-1", ""]))
    # "mod-w14" runs the mod with 14 region workers, like a 16-thread desktop.
    m = re.search(r"-w(\d+)$", name)
    if m:
        (work / "config").mkdir(exist_ok=True)
        (work / "config" / "tessellate-common.toml").write_text(
            f"[regions]\nworkerThreads = {int(m.group(1))}\n")
    out = (Path(results) / f"{name}-{run_index(results, name)}").resolve()
    out.mkdir(parents=True, exist_ok=True)
    rng = random.Random(args.seed)
    extra = ["-XX:FlightRecorderOptions:stackdepth=256"]
    server = ps.Server(args.java, work, out / "console.log", args.xmx, extra)
    result = {"variant": name, "mspt": []}
    rec = out / "crowd.jfr"
    try:
        if server.wait_for(r"Done \(\d", args.start_timeout) is None:
            result["error"] = "did not start"
            return result
        names = build_crowd(server, args, rng)
        result["players"] = len(names)
        end = time.time() + args.settle
        while time.time() < end:
            wander(server, names, rng)
            time.sleep(2)
        if args.profile:
            subprocess.run([tool(args.java, "jcmd"), str(server.proc.pid), "JFR.start",
                            "name=crowd", "settings=profile", f"filename={rec}"],
                           stdout=subprocess.DEVNULL, stderr=subprocess.STDOUT, timeout=60)
        end = time.time() + args.measure
        last = 0.0
        while time.time() < end:
            if time.time() - last >= 2:
                wander(server, names, rng)
                last = time.time()
            line = server.command("tick query", r"Average time per tick", 30)
            m = AVG_RE.search(line or "")
            if m:
                result["mspt"].append(float(m.group(1)))
            time.sleep(3)
        if args.profile:
            subprocess.run([tool(args.java, "jcmd"), str(server.proc.pid), "JFR.stop",
                            "name=crowd"], stdout=subprocess.DEVNULL, stderr=subprocess.STDOUT,
                           timeout=120)
        if name != "vanilla":
            server.command("tessellate regions", r"total: \d+ region", 30)
            server.command("tessellate phases", r"(?i)phase|ms", 30)
            time.sleep(2)
    finally:
        if server.alive():
            try:
                server.send("stop")
                server.proc.wait(timeout=180)
            except (OSError, subprocess.TimeoutExpired):
                server.proc.kill()
                server.proc.wait()
        server.log.close()
    s = sorted(result["mspt"])
    result["mspt_median"] = s[len(s) // 2] if s else None
    lines = (out / "console.log").read_text(errors="replace").splitlines()
    result["tessellate_report"] = [l.split("]: ", 1)[-1] for l in lines
                                   if "]: " in l and re.search(
                                       r"execution:|region|phase|total:|deferred|storage:|worker", l)
                                   and ">>>" not in l][-60:]
    if args.profile and rec.exists():
        result["profile"] = summarize_jfr(args.java, rec, out)
        rec.unlink()
    (out / "result.json").write_text(json.dumps(result, indent=2))
    return result


def print_result(r):
    print(f"===== {r['variant']}: players {r.get('players')}, median {r.get('mspt_median')} ms "
          f"per tick, samples {r.get('mspt')}")
    for l in r.get("tessellate_report", []):
        print("  " + l)
    prof = r.get("profile")
    if prof:
        for g, d in prof.items():
            print(f"--- {r['variant']} {g} thread(s): {d['samples']} samples; own time")
            for fr, c, pct in d["own_top"][:30]:
                print(f"  {pct:5.1f}% {c:6d}  {fr}")
            print(f"--- {r['variant']} {g}: Tessellate and tick frames, including callees")
            for fr, c, pct in d["inclusive_tessellate"]:
                print(f"  {pct:5.1f}% {c:6d}  {fr}")
    sys.stdout.flush()


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--workdir", default="build/crowd")
    p.add_argument("--results", default="build/crowd-results")
    p.add_argument("--java", default=shutil.which("java") or "java")
    p.add_argument("--mc", default="26.3")
    p.add_argument("--loader", required=True)
    p.add_argument("--fabric-api", required=True)
    p.add_argument("--architectury", required=True)
    p.add_argument("--mod-jar", required=True)
    p.add_argument("--carpet", required=True)
    p.add_argument("--players", type=int, default=40)
    p.add_argument("--cows", type=int, default=300)
    p.add_argument("--settle", type=int, default=40)
    p.add_argument("--measure", type=int, default=60)
    p.add_argument("--seed", type=int, default=20261217)
    p.add_argument("--profile", action="store_true")
    p.add_argument("--start-timeout", type=int, default=600)
    p.add_argument("--xmx", default="4G")
    p.add_argument("--variants", default="vanilla,mod")
    args = p.parse_args()
    args.java = str(Path(args.java).resolve()) if os.sep in args.java else args.java
    base, base_mods = ps.prepare_base(args)
    results = []
    for name in args.variants.split(","):
        mods = list(base_mods) + [Path(args.carpet)]
        if name != "vanilla":
            mods.append(Path(args.mod_jar))
        r = run_variant(name, args, base, mods, args.results)
        print_result(r)
        results.append(r)
    Path(args.results, "summary.json").write_text(json.dumps(results, indent=2))
    print("== median ms per tick: " + ", ".join(f"{r['variant']} {r.get('mspt_median')}"
                                               for r in results))
    return 0 if all(r.get("mspt_median") for r in results) else 1


if __name__ == "__main__":
    sys.exit(main())
