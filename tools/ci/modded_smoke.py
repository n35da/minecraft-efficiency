#!/usr/bin/env python3
"""Runs a Fabric 1.20.1 server with sets of Modrinth mods, with and without Tessellate, under
Carpet fake players and mobs, and checks that the mod keeps working next to them.

For each mod set it resolves the newest Modrinth build for the Minecraft version and Fabric,
with its required dependencies, and records which projects have no build (those are skipped,
not failed). Then for each variant it starts the server, loads a busy area, spawns walking and
teleporting fake players, samples the tick time, runs `tessellate regions` and `tessellate
violations`, saves and stops. A variant fails on a crash, a hang, an unclean stop, a Tessellate
fallback to serial ticking, a likely data race, or an exception thrown on a region worker.

Stdlib only; shares the server driver with pause_smoke.py.
"""
import argparse
import io
import json
import os
import re
import shutil
import sys
import time
import urllib.parse
import zipfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import pause_smoke as ps  # noqa: E402

MODRINTH = "https://api.modrinth.com/v2"
PROBLEM_RE = re.compile(r"likely data race|falling back to serial|DEGRADED|"
                        r"ownership violation", re.I)
WORKER_EXC_RE = re.compile(r"tessellate-(region|worker)[^\]]*/(ERROR|WARN)\]", re.I)


INCOMPAT_START = re.compile(r"Incompatible mods? found|Some of your mods are incompatible")
MOD_LINE = re.compile(r"^\s*- Mod '[^']*' \(([\w.-]+)\)")


def incompatible_block(lines):
    """The Fabric Loader's explanation of an incompatible mod set, or []."""
    for i, l in enumerate(lines):
        if INCOMPAT_START.search(l):
            block = []
            for x in lines[i:i + 60]:
                if x.startswith("\tat ") or x.startswith(">>>"):
                    break
                block.append(x)
            return block
    return []


def mod_id(jar):
    try:
        with zipfile.ZipFile(jar) as z:
            return json.loads(z.read("fabric.mod.json").decode("utf-8", "replace")).get("id")
    except Exception:  # noqa: BLE001
        return None


def blamed_mods(block):
    """Mod ids the loader names as the subject of a problem ("- Mod 'X' (x) requires ...")."""
    return sorted({m.group(1) for m in (MOD_LINE.match(l) for l in block) if m})


def resolve(slug, mc, seen, out, missing, log):
    """Adds the newest Fabric build of slug for mc, and its required dependencies, to out."""
    if slug in seen:
        return
    seen.add(slug)
    q = urllib.parse.urlencode({"game_versions": json.dumps([mc]),
                                "loaders": json.dumps(["fabric"])})
    try:
        versions = ps.fetch_json(f"{MODRINTH}/project/{urllib.parse.quote(slug)}/version?{q}")
    except Exception as e:  # noqa: BLE001 - a missing project is a result, not a crash
        missing.append(f"{slug} ({e})")
        return
    if not versions:
        missing.append(f"{slug} (no {mc} Fabric build)")
        return
    v = versions[0]
    files = v["files"]
    f = next((x for x in files if x.get("primary")), files[0])
    out.append({"slug": slug, "version": v["version_number"], "file": f["filename"],
                "url": f["url"]})
    log.append(f"{slug} {v['version_number']} {f['filename']}")
    for dep in v.get("dependencies", []):
        if dep.get("dependency_type") != "required" or not dep.get("project_id"):
            continue
        try:
            proj = ps.fetch_json(f"{MODRINTH}/project/{dep['project_id']}")
        except Exception as e:  # noqa: BLE001
            missing.append(f"dependency {dep['project_id']} of {slug} ({e})")
            continue
        if proj["slug"] in ("fabric-api", "architectury-api"):
            continue  # already in the base server, pinned to the build's versions
        resolve(proj["slug"], mc, seen, out, missing, log)


def pick_version(slug, number, mc):
    """The Fabric version of a Modrinth project whose version number starts with number."""
    q = urllib.parse.urlencode({"game_versions": json.dumps([mc]),
                                "loaders": json.dumps(["fabric"])})
    versions = ps.fetch_json(f"{MODRINTH}/project/{urllib.parse.quote(slug)}/version?{q}")
    for v in versions:
        if not number or v["version_number"].startswith(number) or v["name"].endswith(number):
            f = next((x for x in v["files"] if x.get("primary")), v["files"][0])
            return v, f
    known = ", ".join(v["version_number"] for v in versions[:10])
    raise SystemExit(f"{slug}: no version {number} for {mc} (newest: {known})")


def described(jar):
    """(ids a jar provides, ids its server side needs), jars inside it included."""
    provides, needs = set(), set()

    def read(source):
        with zipfile.ZipFile(source) as z:
            try:
                meta = json.loads(z.read("fabric.mod.json").decode("utf-8", "replace"), strict=False)
            except (KeyError, ValueError):
                return
            provides.add(meta.get("id"))
            provides.update(meta.get("provides", []))
            if meta.get("environment") != "client":
                needs.update(meta.get("depends", {}))
            for nested in meta.get("jars", []):
                try:
                    read(io.BytesIO(z.read(nested["file"])))
                except (KeyError, zipfile.BadZipFile):
                    continue

    read(jar)
    return provides, needs


def add_needed(jars, client_only):
    """Packs mark some libraries as client-only although a server mod needs them; adds those."""
    known = {j: described(j) for j in [*jars, *client_only]}
    chosen, added = list(jars), []
    while True:
        have = set().union(*(known[j][0] for j in chosen))
        need = set().union(*(known[j][1] for j in chosen)) - have
        more = [j for j in client_only if j not in chosen and known[j][0] & need]
        if not more:
            return chosen, added
        chosen += more
        added += [j.name for j in more]


def fetch_pack(spec, mc, folder):
    """Downloads a Modrinth modpack's server files. Returns (jars, overlay folder, loader)."""
    slug, _, number = spec.partition("@")
    version, file = pick_version(slug, number, mc)
    print(f"== pack {slug} {version['version_number']} {file['filename']}", flush=True)
    archive = ps.fetch_listed(file, folder / file["filename"])
    overlay = folder / "overlay"
    client_only = []
    with zipfile.ZipFile(archive) as z:
        index = json.loads(z.read("modrinth.index.json"))
        for prefix in ("overrides/", "server-overrides/"):
            for info in z.infolist():
                rel = info.filename[len(prefix):]
                if not info.filename.startswith(prefix) or info.is_dir():
                    continue
                dest = (overlay / rel).resolve()
                if overlay.resolve() not in dest.parents:
                    raise SystemExit(f"unsafe path in the pack: {info.filename}")
                dest.parent.mkdir(parents=True, exist_ok=True)
                dest.write_bytes(z.read(info))
    moved = set()
    for entry in index["files"]:
        listed = (entry["downloads"][0], entry.get("fileSize"), entry.get("hashes"))
        name = Path(entry["path"]).name
        if entry.get("env", {}).get("server") == "unsupported":
            if entry["path"].startswith("mods/"):
                client_only.append(ps.fetch(listed[0], folder / "client" / name, *listed[1:]))
            continue
        dest = (overlay / entry["path"]).resolve()
        if overlay.resolve() not in dest.parents:
            raise SystemExit(f"unsafe path in the pack: {entry['path']}")
        if entry["path"] == f"mods/{name}" and ps.intact(folder / name, *listed[1:]):
            moved.add(folder / name)  # an earlier run got as far as moving it, below
            dest.unlink(missing_ok=True)
            continue
        ps.fetch(listed[0], dest, *listed[1:])
    hosts = {}
    for entry in index["files"]:
        host = urllib.parse.urlparse(entry["downloads"][0]).hostname
        hosts[host] = hosts.get(host, 0) + entry.get("fileSize", 0)
    print("== pack downloads: " + ", ".join(f"{h} {n / 1e6:.0f} MB" for h, n in hosts.items()))
    events = {}
    for script in overlay.glob("kubejs/*_scripts/**/*.js"):
        for event in re.findall(r"\b\w+Events\.\w+", script.read_text(errors="replace")):
            events[event] = events.get(event, 0) + 1
    print(f"== pack: script events {events}")  # scripts share one engine, whatever region calls
    # The variants copy mods themselves.
    for j in (overlay / "mods").glob("*.jar"):
        os.replace(j, folder / j.name)
        moved.add(folder / j.name)
    jars = sorted(moved)
    jars, added = add_needed(jars, client_only)
    loader = index["dependencies"].get("fabric-loader")
    print(f"== pack: {len(jars)} server mod(s), {len(client_only) - len(added)} client-only "
          f"left out, loader {loader}; needed although marked client-only: {added}\n  "
          + ", ".join(sorted(j.name for j in jars)), flush=True)
    return jars, overlay, loader


def far_areas(server, args):
    """Closed boxes with mobs far from spawn, so several regions are busy at once."""
    import edge_smoke as es  # it imports this module too
    for x, z in ((1500, 0), (0, 1500), (-1500, -1500))[:args.far_areas]:
        server.command(f"forceload add {x - 32} {z - 32} {x + 31} {z + 31}",
                       r"(?i)marked|forceload|chunks", 300)
        es.build_platform(server, x, z, True)
        for i in range(args.mobs // 2):
            mob = (["cow", "zombie", "villager", "chicken"] + args.extra_mob)[
                i % (4 + len(args.extra_mob))]
            server.send(f"summon {mob} {x - 28 + (i % 15) * 4} {es.Y + 1} {z - 28 + (i // 15) * 4}")


        if args.villages:
            build_village(server, x, z, es.Y)


def build_village(server, x, z, y):
    """A bell and four cottages with beds, a door and a workstation inside one far area, so
    villagers of each area find homes and jobs (and MCA records a village) at the same time."""
    server.send(f"setblock {x} {y + 1} {z} minecraft:bell")
    for cx, cz, job in ((x - 20, z - 20, "composter"), (x + 14, z - 20, "lectern"),
                        (x - 20, z + 14, "smoker"), (x + 14, z + 14, "loom")):
        server.send(f"fill {cx} {y} {cz} {cx + 6} {y + 3} {cz + 6} minecraft:oak_planks hollow")
        for bx in (cx + 1, cx + 3, cx + 5):
            server.send(f"setblock {bx} {y + 1} {cz + 2} "
                        "minecraft:white_bed[part=foot,facing=north]")
            server.send(f"setblock {bx} {y + 1} {cz + 1} "
                        "minecraft:white_bed[part=head,facing=north]")
        server.send(f"setblock {cx + 1} {y + 1} {cz + 5} minecraft:{job}")
        server.send(f"setblock {cx + 5} {y + 1} {cz + 5} minecraft:torch")
        for half, dy in (("lower", 1), ("upper", 2)):
            server.send(f"setblock {cx + 3} {y + dy} {cz + 6} "
                        f"minecraft:oak_door[half={half},facing=north]")


def village_lines(server, out):
    """MCA's own list of the villages it knows, as console lines."""
    log = out / "console.log"
    before = len(log.read_text(errors="replace"))
    server.send("mca-admin listVillages")
    server.command("list", r"There are \d+ of a max", 60)
    return re.findall(r"\d+: .* with \d+ buildings and \d+/\d+ villager\(s\)",
                      log.read_text(errors="replace")[before:])


def drive(server, args, out, name):
    checks, data = {}, {"mspt": []}
    checks["started"] = server.wait_for(r"Done \(\d", args.start_timeout) is not None
    if not checks["started"]:
        return checks, data
    server.command("gamerule doMobSpawning true", r"(?i)gamerule|incorrect|unknown", 15)
    server.command("forceload add -64 -64 63 63", r"(?i)marked|forceload|chunks", 120)
    for i in range(args.mobs):
        mob = "cow" if i % 3 else "zombie"
        server.send(f"summon {mob} {(i % 16) * 4 - 32} 100 {(i // 16) * 4 - 32}")
    far_areas(server, args)
    names = []
    for i in range(args.fake_players):
        name = f"msmk{i}"
        x, z = (i % 4) * 12 - 24, (i // 4) * 12 - 24
        # Carpet looks the name up first; an unknown name can take a while to fall back to an
        # offline profile, so wait longer and try once more before counting it as missing.
        if server.command(f"player {name} spawn at {x} 100 {z}", rf"{name} joined", 60) or \
                server.command(f"player {name} spawn", rf"{name} joined", 60):
            names.append(name)
            server.send(f"player {name} move forward")
            server.send(f"player {name} turn left")
            server.send(f"player {name} attack interval 20")
            server.send(f"player {name} jump interval 30")
    joined = len(names)
    data["missing_players"] = [f"msmk{i}" for i in range(args.fake_players)
                               if f"msmk{i}" not in names]
    checks["fake_players_joined"] = joined == args.fake_players
    data["joined"] = joined
    # A few travellers generate new chunks with the mods' worldgen.
    travellers = min(args.travellers, joined)
    time.sleep(args.settle)
    end = time.time() + args.seconds
    step = 0
    answered = True
    while time.time() < end and server.alive():
        step += 1
        for t in range(travellers):
            dx = (step * 96) if t % 2 == 0 else -(step * 96)
            dz = (step * 96) if t % 4 < 2 else -(step * 96)
            server.send(f"tp {names[t]} {dx} 180 {dz}")
        ms_per_tick = ps.mspt(server)
        if ms_per_tick is None:
            answered = False
            break
        data["mspt"].append(ms_per_tick)
        time.sleep(args.sample_every)
    checks["answers_while_loaded"] = answered and server.alive()
    if not checks["answers_while_loaded"]:
        for n in (1, 2):
            ps.jstack(args.java, server.proc.pid, out / f"threads-{n}.txt")
            time.sleep(5)
        time.sleep(25)
        ps.print_dump(name, out / "threads-2.txt", out / "console.log")
        return checks, data
    data["last_ticks"] = server.command(ps.TICK_CMD, r"MSPT [\d.]+ P50", 30)
    checks["percentiles"] = data["last_ticks"] is not None
    if name != "vanilla":
        server.command("tessellate phases", r"spawn reservations", 30)
        server.command("tessellate regions", r"total: \d+ region", 30)
        server.command("tessellate violations", r"(?i)violation", 30)
    if args.villages:
        data["villages"] = village_lines(server, out)
        checks["a_village_in_each_area"] = len(data["villages"]) >= args.far_areas
    for name in names:
        server.command(f"player {name} kill", rf"{name} left", 20)
    checks["save_all"] = server.command("save-all flush", r"Saved the game", 180) is not None
    return checks, data


def run_variant(name, args, base, mods, results, label):
    work = Path(args.workdir) / f"{label}-{name}"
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
    if getattr(args, "overlay", None):
        shutil.copytree(args.overlay, work, dirs_exist_ok=True)
    (work / "eula.txt").write_text("eula=true\n")
    (work / "server.properties").write_text("\n".join([
        "online-mode=false", "view-distance=8",
        "simulation-distance=8", "level-seed=20260316", "spawn-protection=0",
        "max-tick-time=-1", "difficulty=normal", ""]))
    out = Path(results) / label / name
    out.mkdir(parents=True, exist_ok=True)
    result = {"set": label, "variant": name, "mods": sorted(Path(m).name for m in mods)}
    server = ps.Server(args.java, work, out / "console.log", args.xmx)
    checks = {"started": False}
    try:
        checks, data = drive(server, args, out, f"{label}/{name}")
        result.update(data)
    finally:
        if server.alive():
            try:
                server.send("stop")
            except OSError:
                pass
            try:
                server.proc.wait(timeout=180)
            except ps.subprocess.TimeoutExpired:
                ps.jstack(args.java, server.proc.pid, out / "threads-stop.txt")
                ps.print_dump(f"{label}/{name} stop", out / "threads-stop.txt", out / "console.log")
                server.proc.kill()
                server.proc.wait()
                checks["stopped_cleanly"] = False
        server.log.close()
        checks.setdefault("stopped_cleanly", server.proc.returncode == 0)
        result["exit_code"] = server.proc.returncode
        crashes = sorted((work / "crash-reports").glob("*.txt")) \
            if (work / "crash-reports").exists() else []
        for c in crashes:
            shutil.copy(c, out)
            print(f"===== {label}/{name}: {c.name} =====")
            print("\n".join(c.read_text(errors="replace").splitlines()[:80]), flush=True)
        checks["no_crash"] = not crashes
        lines = (out / "console.log").read_text(errors="replace").splitlines()
        problems = [l for l in lines if PROBLEM_RE.search(l) and "no ownership violations" not in l]
        worker_errors = new_worker_errors(args, lines, name, label)
        exceptions = [l for l in lines if "Exception" in l and not l.startswith(">>>")]
        result["tessellate_problems"] = problems[:40]
        result["worker_errors"] = worker_errors[:40]
        result["exception_lines"] = exceptions[:40]
        result["compat_fixes"] = [l for l in lines
                                  if "ompatibility fix" in l or " to guard" in l or "kept another mod" in l or "script event waited" in l or ("compat." in l and "/ERROR]" in l)][:40]
        result["warn_error_lines"] = sum(1 for l in lines if "/WARN]" in l or "/ERROR]" in l)
        result["regions_report"] = [l for l in lines
                                    if re.search(r"execution:|script events|total: \d+ region|violation|near unloaded|on main for safety|deferred|chunk-holder sorting|spawn candidates|spawn-state lookups|changed-chunk search|block-entity sorting|land in the making|ticking chunks asked|scheduled-tick containers|^boundary ", l)][:60]
        if name != "vanilla":
            checks["no_fallback_or_race"] = not problems
            checks["no_worker_errors"] = not worker_errors
            checks["enabled"] = any("parallel region ticking enabled" in l for l in lines)
            checks["compat_fixes_in_place"] = not any(
                "ompatibility fix NOT" in l or "to check its compatibility fix" in l
                # The versions of a pack are fixed, so there every guarded map must be found.
                or args.pack and " to guard" in l for l in lines)
            if any((work / "mods").glob("[Pp]ehkui*.jar")):
                checks["pehkui_scales"] = any("remember their Pehkui scales" in l for l in lines)
        for stall in sorted((work / "logs").glob("tessellate-stall-*.txt")) \
                if (work / "logs").exists() else []:
            shutil.copy(stall, out)
            print(f"===== {label}/{name}: {stall.name} =====")
            print(stall.read_text(errors="replace")[:60000], flush=True)
        if result.get("mspt"):
            s = sorted(result["mspt"])
            result["mspt_median"] = s[len(s) // 2]
        result["checks"] = checks
        if not all(checks.values()):
            print(f"===== {label}/{name}: last console lines =====")
            print("\n".join(lines[-args.tail:]), flush=True)
        result["incompatible"] = incompatible_block(lines)
        (out / "result.json").write_text(json.dumps(result, indent=2))
    return result


def new_worker_errors(args, lines, name, label):
    """Warnings and errors logged on region workers that the run without the mod did not log on its
    server thread too (some mods warn about every fake player). Prints what follows each."""
    def text(line):
        return re.sub(r"[0-9a-f-]{8,}|\d+", "#", line.split("]: ", 1)[-1])

    baseline = vars(args).setdefault("baseline", {})
    if name == "vanilla":
        baseline[label] = {text(l) for l in lines if "/WARN]" in l or "/ERROR]" in l}
    found = [(i, l) for i, l in enumerate(lines)
             if WORKER_EXC_RE.search(l) and text(l) not in baseline.get(label, ())]
    for i, _ in found[:6]:
        print(f"===== {label}/{name}: worker warning =====\n"
              + "\n".join(x[:300] for x in lines[i:i + 45]), flush=True)
    return [l for _, l in found]


def usable_jars(args, base, base_mods, jars, label):
    """Drops Modrinth jars the Fabric Loader refuses to load together, so the rest of the set
    is still tested. Third-party incompatibilities are reported, not counted as failures."""
    dropped = []
    for attempt in range(4):
        work = Path(args.workdir) / f"{label}-preflight"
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
        for m in list(base_mods) + [Path(args.carpet)] + jars:
            shutil.copy(m, work / "mods")
        (work / "eula.txt").write_text("eula=true\n")
        log = work / "preflight.log"
        server = ps.Server(args.java, work, log, args.xmx)
        started = server.wait_for(r"Done \(\d|Some of your mods are incompatible|"
                                  r"Incompatible mods? found", args.start_timeout)
        if server.alive():
            server.send("stop")
            try:
                server.proc.wait(timeout=120)
            except ps.subprocess.TimeoutExpired:
                server.proc.kill()
                server.proc.wait()
        server.log.close()
        lines = log.read_text(errors="replace").splitlines()
        block = incompatible_block(lines)
        if not block:
            if started is None:
                print(f"== set {label}: preflight did not start; last lines:")
                print("\n".join(lines[-args.tail:]), flush=True)
            return jars, dropped
        print(f"== set {label}: the Fabric Loader refused the set:\n" + "\n".join(block),
              flush=True)
        blamed = set(blamed_mods(block))
        keep = [j for j in jars if mod_id(j) not in blamed]
        if len(keep) == len(jars):
            print(f"== set {label}: could not tell which jar to drop", flush=True)
            return jars, dropped
        dropped += [f"{Path(j).name} ({mod_id(j)})" for j in jars if j not in keep]
        print(f"== set {label}: dropping {dropped}", flush=True)
        jars = keep
    return jars, dropped


def prepare_mods(args):
    """Downloads the server, the base mods and the pack's. Returns (base folder, base mods, pack)."""
    pack = []
    if args.pack:
        folder = Path(args.workdir) / "pack"
        pack, args.overlay, loader = fetch_pack(args.pack, args.mc, folder)
        args.loader = loader or args.loader
        for spec in [s.strip() for s in args.pack_add.split(",") if s.strip()]:
            slug, _, number = spec.partition("@")
            version, file = pick_version(slug, number, args.mc)
            print(f"== added {slug} {version['version_number']} {file['filename']}", flush=True)
            pack.append(ps.fetch_listed(file, folder / file["filename"]))
    base, base_mods = ps.prepare_base(args)
    if args.newest_fabric_api:
        # Content mods often need a newer Fabric API than the one the build pins; a modded server
        # would run the newest, so test Tessellate against that.
        found, missing, log = [], [], []
        resolve("fabric-api", args.mc, set(), found, missing, log)
        if found:
            newest = ps.fetch(found[0]["url"], base / "modrinth" / found[0]["file"])
            base_mods = [m for m in base_mods if not Path(m).name.startswith("fabric-api-")]
            base_mods.append(newest)
            print(f"== Fabric API for the mod sets: {log[0]}", flush=True)
        else:
            print(f"== newest Fabric API not found ({missing}); keeping {args.fabric_api}")
    return base, base_mods, pack


def prepare_pack(args):
    """(base folder, mods) of a server with the pack and Carpet but without Tessellate."""
    args.newest_fabric_api = True
    base, base_mods, pack = prepare_mods(args)
    ids = {mod_id(j) for j in pack}
    return base, [m for m in base_mods if mod_id(m) not in ids] + [Path(args.carpet)] + pack


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--workdir", default="build/modded-smoke")
    p.add_argument("--results", default="build/modded-smoke-results")
    p.add_argument("--java", default=shutil.which("java") or "java")
    p.add_argument("--mc", default="1.20.1")
    p.add_argument("--loader", required=True)
    p.add_argument("--fabric-api", required=True)
    p.add_argument("--architectury", required=True)
    p.add_argument("--mod-jar", required=True)
    p.add_argument("--carpet", required=True, help="Carpet jar for fake players")
    p.add_argument("--pack", help="slug@version of a Modrinth modpack: its server mods and "
                   "configs become a set named pack, on the pack's own loader")
    p.add_argument("--pack-add", default="", help="slug@version,... added to the pack")
    p.add_argument("--set", action="append", default=[],
                   help="label=slug,slug,... (Modrinth project slugs)")
    p.add_argument("--fake-players", type=int, default=12)
    p.add_argument("--travellers", type=int, default=4)
    p.add_argument("--mobs", type=int, default=240)
    p.add_argument("--far-areas", type=int, default=3)
    p.add_argument("--villages", action="store_true",
                   help="build homes, jobs and a bell in every far area, and ask MCA for its villages")
    p.add_argument("--extra-mob", action="append", default=[], help="entity id added to the mobs")
    p.add_argument("--settle", type=int, default=30)
    p.add_argument("--seconds", type=int, default=150)
    p.add_argument("--sample-every", type=int, default=5)
    p.add_argument("--start-timeout", type=int, default=900)
    p.add_argument("--xmx", default="5G")
    p.add_argument("--variants", default="vanilla,mod")
    p.add_argument("--tail", type=int, default=80)
    p.add_argument("--newest-fabric-api", action=argparse.BooleanOptionalAction, default=True)
    args = p.parse_args()
    args.java = str(Path(args.java).resolve()) if os.sep in args.java else args.java
    args.pause_seconds = 0

    base, base_mods, pack = prepare_mods(args)
    results, resolution = [], {}
    if pack:
        ids = {mod_id(j) for j in pack}
        shared = [m for m in base_mods if mod_id(m) not in ids]
        for name in args.variants.split(","):
            mods = shared + [Path(args.carpet)] + pack
            if name != "vanilla":
                mods.append(Path(args.mod_jar))
            r = run_variant(name, args, base, mods, args.results, "pack")
            results.append(r)
            print_summary(r)
        args.overlay = None
    for spec in args.set:
        label, _, slugs = spec.partition("=")
        found, missing, log = [], [], []
        seen = set()
        for slug in [s.strip() for s in slugs.split(",") if s.strip()]:
            resolve(slug, args.mc, seen, found, missing, log)
        jars = [ps.fetch(f["url"], base / "modrinth" / f["file"]) for f in found]
        resolution[label] = {"mods": log, "missing": missing}
        print(f"== set {label}: {len(found)} jar(s)\n  " + "\n  ".join(log or ["(none)"]))
        if missing:
            print("  skipped: " + "; ".join(missing))
        sys.stdout.flush()
        jars, dropped = usable_jars(args, base, base_mods, jars, label)
        resolution[label]["dropped_for_incompatibility"] = dropped
        for name in args.variants.split(","):
            mods = list(base_mods) + [Path(args.carpet)] + jars
            if name != "vanilla":
                mods.append(Path(args.mod_jar))
            r = run_variant(name, args, base, mods, args.results, label)
            r["dropped_for_incompatibility"] = dropped
            print_summary(r)
            results.append(r)
    return finish(args, results, resolution)


def print_summary(r):
    summary = {k: r.get(k) for k in ("set", "variant", "checks", "mspt_median", "last_ticks", "joined",
                                      "missing_players", "exit_code", "warn_error_lines",
                                      "villages", "tessellate_problems", "worker_errors", "compat_fixes",
                                      "regions_report", "incompatible",
                                      "dropped_for_incompatibility")}
    summary["exception_lines"] = r.get("exception_lines", [])[:10]
    print(json.dumps(summary, indent=2), flush=True)


def finish(args, results, resolution):
    Path(args.results).mkdir(parents=True, exist_ok=True)
    Path(args.results, "resolution.json").write_text(json.dumps(resolution, indent=2))
    Path(args.results, "summary.json").write_text(json.dumps(results, indent=2))
    print("== median ms per tick")
    for r in results:
        print(f"  {r['set']:>10} {r['variant']:>8}: {r.get('mspt_median')}")
    failed = [f"{r['set']}/{r['variant']}" for r in results
              if not all(r.get("checks", {}).values()) or not r.get("checks")]
    if failed:
        print("FAILED: " + ", ".join(failed), flush=True)
        return 1
    print("all sets and variants passed", flush=True)
    return 0


if __name__ == "__main__":
    sys.exit(main())
