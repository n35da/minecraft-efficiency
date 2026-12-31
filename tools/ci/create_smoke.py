#!/usr/bin/env python3
"""Create's machines with and without Tessellate, on Fabric 1.20.1.

Six small factories stand in different regions, some across a region border: a millstone fed and
emptied by hoppers, a long shaft that drives a fan, a contraption on a mechanical bearing whose
drill cuts a ring of stone, and a rail. The game is frozen and stepped, so speeds, item counts and
cut blocks must match a server without the mod exactly. Then TNT breaks shafts and rails while mobs
keep every region busy, and the server restarts on the same world. Stdlib only.
"""
import argparse
import json
import os
import re
import shutil
import sys
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import edge_smoke as es  # noqa: E402
import modded_smoke as ms  # noqa: E402
import pause_smoke as ps  # noqa: E402

Y = 150
# Region sections are 4 chunks wide, so multiples of 64 are possible borders.
FACTORIES = [(1000, 1000), (2048, 0), (0, 2048), (-2048, 64), (64, -2048), (3000, 3000)]
CHANGED = r"(?i)changed the block|could not|unknown|incorrect|invalid|expected"
FILLED = r"(?i)filled|could not|no blocks|too many|unknown|incorrect"


def put(server, x, y, z, block, bad):
    line = server.command(f"setblock {x} {y} {z} {block}", CHANGED, 30)
    if not line or "changed the block" not in line.lower():
        bad.append(f"{block}: {line}")


def fill(server, x1, y1, z1, x2, y2, z2, block):
    return server.command(f"fill {x1} {y1} {z1} {x2} {y2} {z2} {block}", FILLED, 60)


def ground(server, x, z):
    server.command(f"forceload add {x - 40} {z - 40} {x + 40} {z + 40}",
                   r"(?i)marked|forceload|chunks|already", 180)
    fill(server, x - 32, Y - 1, z - 32, x + 32, Y - 1, z + 32, "minecraft:stone")


def factory(server, x, z, bad):
    motor = "create:creative_motor[facing=%s]{ScrollValue:%d}"
    # Millstone: chest, hopper, millstone, hopper, chest; turned by a cogwheel next to it.
    put(server, x, Y, z, "minecraft:chest", bad)
    put(server, x, Y + 1, z, "minecraft:hopper[facing=down]", bad)
    put(server, x, Y + 2, z, "create:millstone", bad)
    put(server, x, Y + 3, z, "minecraft:hopper[facing=down]", bad)
    put(server, x, Y + 4, z, es.chest_with("minecraft:cobblestone", 1), bad)
    put(server, x + 1, Y + 2, z, "create:cogwheel[axis=y]", bad)
    put(server, x + 1, Y + 1, z, motor % ("up", 128), bad)
    # A shaft over 40 blocks, so it crosses chunk and often region borders, driving a fan.
    for i in range(-19, 20):
        put(server, x + i, Y, z + 6, "create:shaft[axis=x]", bad)
    put(server, x + 20, Y, z + 6, "create:encased_fan[facing=east]", bad)
    put(server, x - 20, Y, z + 6, motor % ("east", 64), bad)
    # A ring of stone and a drill that turns inside it on a mechanical bearing.
    bx, bz = x + 10, z - 14
    fill(server, bx - 5, Y + 2, bz - 5, bx + 5, Y + 2, bz + 5, "minecraft:stone")
    fill(server, bx - 3, Y + 2, bz - 3, bx + 3, Y + 2, bz + 3, "minecraft:air")
    put(server, bx, Y + 1, bz, "create:mechanical_bearing[facing=up]", bad)
    for i in range(3):
        put(server, bx + i, Y + 2, bz, "minecraft:slime_block", bad)
    put(server, bx + 3, Y + 2, bz, "create:mechanical_drill[facing=east]", bad)
    put(server, bx, Y, bz, motor % ("up", 32), bad)
    # A rail along x.
    for i in range(-24, 25):
        put(server, x + i, Y, z + 14, "create:track[shape=xo]", bad)


def speed(server, x, y, z):
    line = server.command(f"data get block {x} {y} {z} Speed",
                          r"has the following block data|[Ff]ound no elements|not a block entity|"
                          r"not loaded|Could not", 30)
    m = re.search(r"block data: (-?[\d.]+)f", line or "")
    return float(m.group(1)) if m else None


def networks(server):
    line = server.command("create trains", r"Track Networks: \d+|(?i:unknown|incorrect)", 30)
    m = re.search(r"Track Networks: (\d+)", line or "")
    return int(m.group(1)) if m else None


def state(server):
    out = []
    for x, z in FACTORIES:
        out.append({
            "millstone": speed(server, x, Y + 2, z), "fan": speed(server, x + 20, Y, z + 6),
            "shaft_start": speed(server, x - 19, Y, z + 6),
            "bearing": speed(server, x + 10, Y + 1, z - 14),
            "cobblestone": es.chest_total(server, x, Y + 4, z),
            "gravel": es.chest_total(server, x, Y, z),
        })
    return out


def contraptions(server):
    return es.count(server, "@e[type=create:stationary_contraption]")


def stone_left(server):
    """Replaces what is left of each ring with glass and returns how many blocks that were."""
    out = []
    for x, z in FACTORIES:
        bx, bz = x + 10, z - 14
        line = server.command(f"fill {bx - 5} {Y + 2} {bz - 5} {bx + 5} {Y + 2} {bz + 5} "
                              "minecraft:glass replace minecraft:stone", FILLED, 60)
        m = re.search(r"filled (\d+)", line or "")
        out.append(int(m.group(1)) if m else 0)
    return out


def first_run(server, args, data, compare, variant):
    checks = data["checks"]
    checks["started"] = server.wait_for(r"Done \(\d", args.start_timeout) is not None
    if not checks["started"]:
        return False
    for rule in ("commandBlockOutput false", "doMobSpawning false"):
        server.send(f"gamerule {rule}")
    for x, z in FACTORIES:
        ground(server, x, z)
    time.sleep(10)
    checks["frozen"] = ps.freeze(server) is not None
    bad = []
    for x, z in FACTORIES:
        factory(server, x, z, bad)
    data["not_placed"] = bad[:10]
    checks["machines_placed"] = not bad
    steps = []
    for ticks in (5, 100, 600):
        ok = es.step(server, ticks)
        steps.append({"ticks": ticks, "ok": ok, "state": state(server),
                      "contraptions": contraptions(server), "track_networks": networks(server)})
    compare["steps"] = steps
    checks["steps_ran"] = all(s["ok"] for s in steps)
    checks["machines_turn"] = all(f["fan"] and f["millstone"] and f["bearing"]
                                  for f in steps[-1]["state"])
    checks["millstones_grind"] = all(f["gravel"] for f in steps[-1]["state"])
    checks["contraptions_assembled"] = steps[-1]["contraptions"] == len(FACTORIES)
    checks["rails_known"] = steps[-1]["track_networks"] == len(FACTORIES)
    compare["stone_left"] = stone_left(server)
    checks["drills_cut"] = all(n < 72 for n in compare["stone_left"])
    checks["unfrozen"] = ps.unfreeze(server) is not None

    # Mobs in every region, then TNT in the middle of each shaft and rail, all at once.
    for x, z in FACTORIES:
        for i in range(args.mobs):
            mob = ("cow", "zombie", "villager", "iron_golem")[i % 4]
            server.send(f"summon minecraft:{mob} {x - 16 + i % 32} {Y} {z - 26 + i // 32} "
                        "{Tags:[\"cr\"],PersistenceRequired:1b}")
    end = time.time() + args.busy_seconds
    answered = True
    blown = 0
    while time.time() < end and server.alive():
        if not es.mspt(server, data):
            answered = False
            break
        if blown < args.blasts:
            blown += 1
            for x, z in FACTORIES:
                put(server, x - 20, Y, z + 6, "create:creative_motor[facing=east]", [])
                for i in range(-3, 4):
                    server.send(f"setblock {x + i} {Y} {z + 6} create:shaft[axis=x]")
                    server.send(f"setblock {x + i} {Y} {z + 14} create:track[shape=xo]")
            time.sleep(3)
            for x, z in FACTORIES:
                server.send(f"summon minecraft:tnt {x} {Y + 1} {z + 6} {{Fuse:20}}")
                server.send(f"summon minecraft:tnt {x} {Y + 1} {z + 14} {{Fuse:20}}")
        time.sleep(5)
    checks["answers_while_busy"] = answered and server.alive()
    if not checks["answers_while_busy"]:
        es.hang_dump(server, args, Path(server.log.name).parent, variant)
        return False
    data["after_blast"] = {"state": state(server), "track_networks": networks(server)}
    after = data["after_blast"]["state"]
    checks["cut_shafts_stop"] = all(f["fan"] in (0.0, None) and f["shaft_start"] for f in after)
    checks["cut_rails_split"] = data["after_blast"]["track_networks"] >= 2 * len(FACTORIES)
    if "mod" in variant:
        server.command("tessellate regions", r"total: \d+ region", 30)
        server.command("tessellate violations", r"(?i)violation", 30)
        server.command("tessellate phases", r"spawn reservations", 30)
        server.command("tessellate demoted", r"shared-state races", 30)
    ps.freeze(server)
    data["snapshot"] = {"state": state(server), "track_networks": networks(server),
                        "contraptions": contraptions(server)}
    ps.unfreeze(server)
    checks["save"] = server.command("save-all flush", r"Saved the game", 300) is not None
    return True


def second_run(server, args, data):
    checks = data["checks"]
    checks["restarted"] = server.wait_for(r"Done \(\d", args.start_timeout) is not None
    if not checks["restarted"]:
        return
    time.sleep(25)
    after = {"state": state(server), "track_networks": networks(server),
             "contraptions": contraptions(server)}
    data["after_restart"] = after
    turning = ("millstone", "fan", "shaft_start", "bearing")
    before = data["snapshot"]
    checks["speeds_after_restart"] = all(
        a[k] == b[k] for a, b in zip(after["state"], before["state"]) for k in turning)
    checks["networks_after_restart"] = (after["track_networks"], after["contraptions"]) == (
        before["track_networks"], before["contraptions"])
    checks["answers_after_restart"] = es.mspt(server, data)


def run_variant(name, args, base, mods, label):
    work = es.new_work(args, base, mods, label, name, [])
    out = Path(args.results) / label / name
    out.mkdir(parents=True, exist_ok=True)
    result = {"set": label, "variant": name, "checks": {}, "mspt": []}
    compare = {}
    server = ps.Server(args.java, work, out / "console.log", args.xmx)
    try:
        ran = first_run(server, args, result, compare, name)
    finally:
        result["checks"]["stopped_cleanly"] = es.stop(server, args, out, "first")
        server.log.close()
    if ran and result["checks"]["stopped_cleanly"]:
        server = ps.Server(args.java, work, out / "console-restart.log", args.xmx)
        try:
            second_run(server, args, result)
        finally:
            result["checks"]["stopped_cleanly_after_restart"] = es.stop(server, args, out, "restart")
            server.log.close()
    lines = es.collect_logs(work, out, label, result, name)
    if "mod" in name:
        fixes = [l for l in lines if "ompatibility fix" in l]
        result["compat_lines"] = fixes[:10]
    result["compare"] = compare
    if result["mspt"]:
        result["mspt_median"] = sorted(result["mspt"])[len(result["mspt"]) // 2]
    if not all(result["checks"].values()):
        print(f"===== {label}/{name}: last console lines =====")
        print("\n".join(l[:300] for l in lines[-args.tail:]), flush=True)
    (out / "result.json").write_text(json.dumps(result, indent=2))
    return result


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--workdir", default="build/create-smoke")
    p.add_argument("--results", default="build/create-smoke-results")
    p.add_argument("--java", default=shutil.which("java") or "java")
    p.add_argument("--mc", default="1.20.1")
    p.add_argument("--loader", default="newest")
    p.add_argument("--fabric-api", required=True)
    p.add_argument("--architectury", required=True)
    p.add_argument("--mod-jar", required=True)
    p.add_argument("--carpet", required=True)
    p.add_argument("--mods", default="create-fabric", help="Modrinth slugs, comma separated")
    p.add_argument("--variants", default="vanilla,mod")
    p.add_argument("--seed", default="20260316")
    p.add_argument("--mobs", type=int, default=60)
    p.add_argument("--blasts", type=int, default=4)
    p.add_argument("--busy-seconds", type=int, default=120)
    p.add_argument("--start-timeout", type=int, default=900)
    p.add_argument("--worker-threads", type=int, default=0)
    p.add_argument("--xmx", default="5G")
    p.add_argument("--tail", type=int, default=120)
    args = p.parse_args()
    args.java = str(Path(args.java).resolve()) if os.sep in args.java else args.java
    args.property = []
    base, base_mods = ps.prepare_base(args)
    args.launcher_path = base / "fabric-server-launch.jar"
    args.files_from = base / "server-cache"
    args.pack_format = es.data_pack_format(args.files_from)
    found, missing, log, seen = [], [], [], set()
    for slug in ["fabric-api", *args.mods.split(",")]:
        ms.resolve(slug, args.mc, seen, found, missing, log)
    jars = [ps.fetch(f["url"], base / "modrinth" / f["file"]) for f in found]
    print("== mods\n  " + "\n  ".join(log) + ("\n  skipped: " + "; ".join(missing) if missing else ""))
    base_mods = [m for m in base_mods if not Path(m).name.startswith("fabric-api-")]
    results = []
    for name in args.variants.split(","):
        mods = base_mods + jars + [Path(args.carpet)]
        if "mod" in name:
            mods.append(Path(args.mod_jar))
        r = run_variant(name, args, base, mods, "create")
        results.append(r)
        print(json.dumps({k: v for k, v in r.items() if k != "mspt"}, indent=1), flush=True)
    vanilla = results[0]
    failed = []
    for r in results:
        if r is not vanilla:
            same = r["compare"] == vanilla["compare"]
            r["checks"]["same_as_vanilla"] = same
            if not same:
                print(f"== differs: vanilla {json.dumps(vanilla['compare'])}\n"
                      f"   {r['variant']} {json.dumps(r['compare'])}")
        bad = [k for k, v in r["checks"].items() if not v]
        print(f"  {r['variant']}: {r.get('mspt_median')} ms per tick, failed {bad}")
        failed += [f"{r['variant']}: {k}" for k in bad]
    if failed:
        print("FAILED: " + ", ".join(failed), flush=True)
        return 1
    print("create smoke passed", flush=True)
    return 0


if __name__ == "__main__":
    sys.exit(main())
