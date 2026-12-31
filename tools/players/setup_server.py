"""Builds the Minecraft 1.20.1 test servers for the PC, each in a folder of its own.

    python repo-1201/tools/players/setup_server.py --root 1201 --eula-from server/eula.txt ^
        --homestead --queue-repo repo --results results --jars jars

It makes, below --root:

* `plain/`      Fabric 1.20.1 with Fabric API, Architectury API, Carpet and spark;
* `homestead/`  the Homestead 2.0.2 server pack with Distant Horizons, MCA Reborn, Carpet and the
                APIs above where the pack lacks them (with --homestead);
* `runner-<name>.json`, the config that `run_entry.py --config` takes for that server.

Each server is started once with the fixed seed, optionally generates the terrain the benchmark
uses with Chunky (--pregen, a square around each place players stand), and keeps that world as `world-backup`, which every run starts from.

Downloads: the Fabric launcher (meta.fabricmc.net), which fetches Minecraft's own server and its
libraries from Mojang; Fabric API and Architectury API from their Maven repositories; Carpet from
its GitHub release; everything else from Modrinth; and Java 17 from Adoptium unless --java names
one. It writes only below --root. The EULA answer is copied from the owner's own server
(--eula-from); this script never accepts it by itself.
"""

import argparse
import json
import os
import shutil
import subprocess
import sys
import time
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path[:0] = [str(HERE.parent / "ci"), str(HERE)]
import modded_smoke as ms  # noqa: E402
import pause_smoke as ps  # noqa: E402
import players_bench as pb  # noqa: E402

MC = "1.20.1"
CARPET_URL = ("https://github.com/gnembon/fabric-carpet/releases/download/1.4.112/"
              "fabric-carpet-1.20-1.4.112%2Bv230608.jar")
PACK = "homestead@2.0.2"
PACK_ADD = ("distanthorizons@3.5.0", "minecraft-comes-alive-reborn@7.7.7")
ADOPTIUM = "https://api.adoptium.net/v3/binary/latest/17/ga/{os}/x64/jre/hotspot/normal/eclipse"


def java17(args, downloads):
    if args.java:
        return str(Path(args.java).resolve())
    home = args.root / "java-17"
    exe = "java.exe" if os.name == "nt" else "java"
    found = sorted(home.glob(f"*/bin/{exe}"))
    if not found:
        kind = "windows" if os.name == "nt" else "linux"
        archive = ps.fetch(ADOPTIUM.format(os=kind),
                           downloads / ("jre17.zip" if os.name == "nt" else "jre17.tar.gz"))
        shutil.unpack_archive(str(archive), str(home))
        found = sorted(home.glob(f"*/bin/{exe}"))
    return str(found[0])


def carpet_jar(downloads):
    # The file's own address: GitHub's API allows only a few unsigned questions an hour.
    return ps.fetch(CARPET_URL, downloads / CARPET_URL.rsplit("/", 1)[1].replace("%2B", "+"))


def newest(slug, downloads):
    _, file = ms.pick_version(slug, "", MC)
    return ps.fetch(file["url"], downloads / file["filename"])


def mod_ids(jar):
    return ms.described(jar)[0]


def install(server, base, jars, overlay, args):
    """Puts one server together. Later runs only add what is missing."""
    if not (server / "fabric-server-launch.jar").exists():
        shutil.copytree(base / "server-cache", server, dirs_exist_ok=True)
    if overlay:
        shutil.copytree(overlay, server, dirs_exist_ok=True)
    mods = server / "mods"
    mods.mkdir(exist_ok=True)
    for jar in jars:
        if not (mods / Path(jar).name).exists():
            shutil.copy2(jar, mods)
    shutil.copy2(args.eula_from, server / "eula.txt")
    (server / "server.properties").write_text("\n".join([
        f"level-seed={args.seed}", "view-distance=10", "simulation-distance=10",
        "difficulty=normal", "spawn-protection=0", "max-tick-time=-1", "online-mode=true",
        "enable-command-block=true", ""]), encoding="utf-8")


def benchmark_spots():
    """Where the benchmark puts players on terrain that should be there already: the crowded base
    and the 16 spread-out places. The travel run is meant to make new terrain."""
    grid = [pb.SPREAD_ORIGIN + i * pb.SPREAD_SPACING for i in range(4)]
    return [pb.BASE] + [(x, z) for x in grid for z in grid]


def pregenerate(name, run, args):
    """Generates a square around each spot, within --pregen-hours in all."""
    end = time.time() + args.pregen_hours * 3600
    spots = benchmark_spots()
    run.command("chunky world minecraft:overworld", r"(?i)world", 30)
    run.command(f"chunky radius {args.pregen}", r"(?i)radius", 30)
    for done, (x, z) in enumerate(spots):
        run.command(f"chunky center {x} {z}", r"(?i)center", 30)
        run.command("chunky start", r"(?i)started|already", 60)
        if run.wait_for(r"Task finished for", max(0, end - time.time())) is None:
            print(f"== {name}: time is up; terrain is ready around {done} of {len(spots)} places")
            run.command("chunky pause", r"(?i)paus|stopp|no tasks", 60)
            run.command("chunky cancel", r"(?i)confirm|no tasks", 30)
            run.command("chunky confirm", r"(?i)cancel|nothing|no ", 30)
            return
    print(f"== {name}: terrain is ready around all {len(spots)} places")


def first_start(server, java, args, chunky):
    """Creates the world every benchmark run starts from."""
    if (server / "world-backup").exists():
        print(f"== {server.name}: world-backup is there already")
        return
    run = ps.Server(java, server, args.root / f"first-start-{server.name}.log", args.xmx)
    try:
        if run.wait_for(r"Done \(\d", 1200) is None:
            raise SystemExit(f"{server.name} did not start; see {run.log.name}")
        if args.pregen and chunky:
            pregenerate(server.name, run, args)
        if run.command("save-all flush", r"Saved the game", 600) is None:
            raise SystemExit(f"{server.name}: the world was not saved")
        run.send("stop")
        run.proc.wait(timeout=600)
    finally:
        if run.alive():
            run.proc.kill()
        run.log.close()
    shutil.copytree(server / "world", server / "world-backup")
    print(f"== {server.name}: ready", flush=True)


def write_config(name, server, java, args):
    config = {"repo": str(args.queue_repo.resolve()), "server_dir": str(server.resolve()),
              "java": java, "xmx": args.xmx, "content_mods": "",
              "results": str(args.results.resolve()), "jars": str(args.jars.resolve()),
              "gh": args.gh}
    path = args.root / f"runner-{name}.json"
    path.write_text(json.dumps(config, indent=2), encoding="utf-8")
    print(f"== config {path}")


def main():
    p = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    p.add_argument("--root", type=Path, required=True, help="new folder for all of it")
    p.add_argument("--eula-from", type=Path, required=True,
                   help="eula.txt of a server whose EULA the owner accepted")
    p.add_argument("--java", help="Java 17 to use instead of downloading one")
    p.add_argument("--homestead", action="store_true")
    p.add_argument("--plain", action=argparse.BooleanOptionalAction, default=True)
    p.add_argument("--pregen", type=int, default=288,
                   help="blocks generated around each benchmark place, with Chunky; 0 for none")
    p.add_argument("--pregen-hours", type=float, default=1.5,
                   help="stop generating after this long and keep what there is")
    p.add_argument("--seed", default="20260316")
    p.add_argument("--xmx", default="8G")
    p.add_argument("--queue-repo", type=Path, default=Path("repo"))
    p.add_argument("--results", type=Path, default=Path("results"))
    p.add_argument("--jars", type=Path, default=Path("jars"))
    p.add_argument("--gh", default="gh")
    args = p.parse_args()
    if "eula=true" not in args.eula_from.read_text(encoding="utf-8").replace(" ", "").lower():
        sys.exit(f"{args.eula_from} does not accept the EULA")
    args.root = args.root.resolve()
    downloads = args.root / "downloads"
    downloads.mkdir(parents=True, exist_ok=True)
    java = java17(args, downloads)
    subprocess.run([java, "-version"], check=True)
    props = dict(line.split("=", 1) for line in
                 (HERE.parents[1] / "gradle.properties").read_text().splitlines()
                 if "=" in line and not line.startswith("#"))
    carpet = carpet_jar(downloads)
    pack, overlay, loader = [], None, None
    if args.homestead:
        pack, overlay, loader = ms.fetch_pack(PACK, MC, downloads / "pack")
        for spec in PACK_ADD:
            slug, _, number = spec.partition("@")
            _, file = ms.pick_version(slug, number, MC)
            pack.append(ps.fetch(file["url"], downloads / file["filename"]))
    base, base_mods = ps.prepare_base(argparse.Namespace(
        workdir=downloads, mc=MC, loader=loader or "newest", java=java,
        fabric_api=props["fabric_api_version"].strip(),
        architectury=props["architectury_api_version"].strip()))
    fabric_api = newest("fabric-api", downloads)
    shared = [fabric_api] + [m for m in base_mods if not m.name.startswith("fabric-api")] + [carpet]
    chunky, spark = newest("chunky", downloads), newest("spark", downloads)
    servers = []
    if args.plain:
        servers.append(("plain", shared + [spark, chunky], None))
    if args.homestead:
        have = set().union(*(mod_ids(j) for j in pack))
        extra = [j for j in [*shared, spark, chunky] if ms.mod_id(j) not in have]
        servers.append(("homestead", pack + extra, overlay))
    for name, jars, configs in servers:
        server = args.root / name
        install(server, base, jars, configs, args)
        write_config(name, server, java, args)
        first_start(server, java, args, chunky)
    size = sum(f.stat().st_size for f in downloads.rglob("*") if f.is_file())
    print(f"== downloads and unpacked pack: {size / 1e6:.0f} MB")


if __name__ == "__main__":
    main()
