#!/usr/bin/env python3
"""Minecraft 1.20.1: starts a Fabric server with Tessellate, loads far-apart busy areas so several
regions tick in parallel, checks that ticking stays parallel with no ownership violations, saves,
stops, and starts once more on the same world. Stdlib only; helpers from pause_smoke.py.
"""
import argparse
import re
import shutil
import sys
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from pause_smoke import Server, prepare_base, print_console_and_crashes, jstack  # noqa: E402

AREAS = [(0, 0), (2000, 0), (0, 2000), (-2000, -2000)]
MOBS = ["cow", "zombie", "villager", "iron_golem", "enderman", "chicken", "slime", "bee"]


def busy_area(server, x, z):
    server.command(f"forceload add {x - 40} {z - 40} {x + 40} {z + 40}",
                   r"(?i)marked|forceload|chunks", 120)
    server.send(f"fill {x - 8} 200 {z - 8} {x + 8} 200 {z + 8} minecraft:stone")
    server.send(f"setblock {x} 201 {z} minecraft:hopper")
    server.send(f"setblock {x} 202 {z} minecraft:chest")
    server.send(f"item replace block {x} 202 {z} container.0 with minecraft:cobblestone 64")
    server.send(f"setblock {x + 3} 201 {z} minecraft:observer[facing=east]")
    server.send(f"setblock {x + 4} 201 {z} minecraft:observer[facing=west]")
    server.send(f"setblock {x - 5} 203 {z - 5} minecraft:water")
    for i in range(40):
        mob = MOBS[i % len(MOBS)]
        server.send(f"summon {mob} {x + i % 8 - 4} 203 {z + i // 8 - 2} {{PersistenceRequired:1b}}")


def session(args, work, out, index, seconds):
    checks = {}
    console = out / f"console-{index}.log"
    server = Server(args.java, work, console, args.xmx)
    try:
        checks["started"] = server.wait_for(r"Done \(\d", args.start_timeout) is not None
        if not checks["started"]:
            if server.alive():
                jstack(args.java, server.proc.pid, out / "threads-start.txt")
            return checks
        if index == 1:
            for x, z in AREAS:
                busy_area(server, x, z)
        end = time.time() + seconds
        ok = True
        while time.time() < end and ok:
            time.sleep(5)
            ok = server.command("list", r"There are 0 of a max", 30) is not None
        checks["answers"] = ok
        checks["parallel"] = server.command("tessellate parallel", r"tessellate: \S", 30) or False
        if checks["parallel"] and "serial" in checks["parallel"]:
            print("NOT PARALLEL: " + checks["parallel"])
            checks["parallel"] = False
        regions = server.command("tessellate regions", r"total: \d+ region", 30)
        checks["regions"] = regions is not None and int(re.search(r"total: (\d+)", regions)[1]) >= 4
        checks["no_violations"] = server.command("tessellate violations", r"tessellate: ", 30)
        if checks["no_violations"] and "no ownership" not in checks["no_violations"]:
            print("VIOLATIONS: " + checks["no_violations"])
            checks["no_violations"] = False
        server.command("tessellate demoted", r"shared-state races", 30)
        server.command("tessellate phases", r"spawn reservations", 30)
        checks["save_all"] = server.command("save-all flush", r"Saved the game", 120) is not None
        server.send("stop")
        try:
            server.proc.wait(timeout=120)
        except Exception:  # noqa: BLE001 - report the hang below
            jstack(args.java, server.proc.pid, out / "threads-stop.txt")
        checks["stopped_cleanly"] = server.proc.poll() == 0
        return checks
    except OSError as e:
        print(f"the server process went away ({e})")
        checks["alive"] = False
        return checks
    finally:
        if server.alive():
            server.proc.kill()
        server.proc.wait()
        text = console.read_text(errors="replace")
        checks["no_errors"] = not re.search(
            r"/(ERROR|FATAL)\]|DEGRADED|switched to single-threaded", text)
        print(f"===== session {index}: {checks} =====")
        lines = text.splitlines()
        if not all(checks.values()):
            errors = [n for n, line in enumerate(lines)
                      if re.search(r"/(ERROR|FATAL|WARN)\]|Exception|Caused by|Mixin", line)]
            shown = sorted({k for n in errors[:60] for k in range(n, min(n + 12, len(lines)))})
            print("\n".join(lines[k][:600] for k in shown[:400]))
            print_console_and_crashes(f"session {index}", console, work)
        else:
            print("\n".join(line[:300] for line in lines[-90:]))
        sys.stdout.flush()


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--workdir", default="build/start-smoke")
    p.add_argument("--results", default="build/start-smoke-results")
    p.add_argument("--java", default=shutil.which("java") or "java")
    p.add_argument("--mc", default="1.20.1")
    p.add_argument("--loader", required=True)
    p.add_argument("--fabric-api", required=True)
    p.add_argument("--architectury", required=True)
    p.add_argument("--mod-jar", required=True)
    p.add_argument("--seconds", type=int, default=60)
    p.add_argument("--start-timeout", type=int, default=300)
    p.add_argument("--xmx", default="3G")
    args = p.parse_args()
    base, mods = prepare_base(args)
    work = Path(args.workdir) / "server"
    shutil.rmtree(work, ignore_errors=True)
    shutil.copytree(base / "server-cache", work)
    (work / "mods").mkdir(exist_ok=True)
    for mod in [*mods, Path(args.mod_jar)]:
        shutil.copy(mod, work / "mods")
    (work / "eula.txt").write_text("eula=true\n")
    (work / "server.properties").write_text("\n".join([
        "online-mode=false", "view-distance=6", "simulation-distance=6",
        "level-seed=20260316", "spawn-protection=0", "max-tick-time=60000", ""]))
    out = Path(args.results)
    out.mkdir(parents=True, exist_ok=True)
    for index, seconds in ((1, args.seconds), (2, 20)):
        checks = session(args, work, out, index, seconds)
        if not all(checks.values()):
            print("FAILED: " + ", ".join(k for k, v in checks.items() if not v))
            return 1
    print("start smoke passed")
    return 0


if __name__ == "__main__":
    sys.exit(main())
