#!/usr/bin/env python3
"""Release check for Tessellate: runs a fresh Fabric 1.20.1 world through the things a real server
does, with and without the mod, and compares what can be compared exactly.

One run of a variant:

1. A new world with a small datapack (a tick function and a load function) is created.
2. Test areas far from spawn are force-loaded so they become separate regions.
3. With the game frozen, hopper chains and a repeater line that cross chunk borders are built
   and stepped tick by tick, so the item counts and the signal timing must match vanilla exactly.
4. /locate finds structures in all three dimensions; the answers must match vanilla.
5. While Chunky pregenerates all three dimensions (or, without Chunky, a spectator flies a grid),
   fake players play: a mob farm with a player attacking and kill scoreboards, iron golems and
   villagers, a raid in a real village, a player at a nether fortress, a player fighting the
   dragon, pearls, players walking towards each other so their regions merge and split, mobs
   teleported between regions, entities riding through nether and end portals (and back), a
   1,728-block TNT cube and 4,000 falling sand blocks, thunder, and a death and respawn.
6. A chunk area with entities is unloaded and loaded again; the entities must all come back.
7. /reload, /tick warp, difficulty changes, world border moves, killing the dragon.
8. The server is stopped and started again on the same world; force-loaded chunks, entities and
   chest contents must survive, and the server must keep ticking.
9. The pregenerated chunks are read from the region files and compared block for block with
   vanilla's (only chunks nobody stood near, so random ticks cannot change them).

A variant fails on a crash, a hang, an unclean stop, a failed restart, a Tessellate fallback to
serial ticking, a likely data race, an exception on a region worker, or (for the mod) any exact
result that differs from vanilla's.

Stdlib only; shares the server driver with pause_smoke.py and the Modrinth lookups with
modded_smoke.py.
"""
import argparse
import hashlib
import io
import json
import os
import re
import shutil
import struct
import sys
import time
import zipfile
import zlib
import gzip
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import pause_smoke as ps  # noqa: E402
import modded_smoke as ms  # noqa: E402

DIMS = ("minecraft:overworld", "minecraft:the_nether", "minecraft:the_end")
Y = 200  # test platforms float here, above any terrain
# Test areas (overworld), at least 1,000 blocks apart and far from the pregenerated square.
ZONES = {
    "hopper": (4000, 0),
    "tnt": (4000, 1000),
    "farm": (5000, 0),
    "portal": (5000, 1000),
    "reload": (6000, 0),
    "merge_a": (6000, 1000),
    "merge_b": (6600, 1000),
}
NETHER_DEST = (626, 125)  # the portal zone divided by 8
STRUCTURES = [
    ("minecraft:overworld", "minecraft:village_plains"),
    ("minecraft:overworld", "#minecraft:village"),
    ("minecraft:overworld", "minecraft:stronghold"),
    ("minecraft:overworld", "minecraft:monument"),
    ("minecraft:the_nether", "minecraft:fortress"),
    ("minecraft:the_nether", "minecraft:bastion_remnant"),
    ("minecraft:the_end", "minecraft:end_city"),
]
COUNT_RE = r"(?i:Test passed[.,] count: (\d+)|Test passed|Test failed)"


# ---------------------------------------------------------------- commands

def count(server, selector, dim=None, timeout=30):
    """How many loaded entities match selector, or None if the server did not answer."""
    prefix = f"execute in {dim} " if dim else "execute "
    line = server.command(f"{prefix}if entity {selector}", COUNT_RE, timeout)
    if line is None:
        return None
    m = re.search(r"(?i:count: (\d+))", line)
    if m:
        return int(m.group(1))
    return 1 if "Test passed" in line else 0


def test(server, condition, dim=None, timeout=30):
    prefix = f"execute in {dim} " if dim else "execute "
    line = server.command(f"{prefix}if {condition}", COUNT_RE, timeout)
    return None if line is None else "Test passed" in line


def item_count(server, x, y, z, slot=0):
    line = server.command(f"data get block {x} {y} {z} Items[{slot}].Count",
                          r"has the following block data: (\d+)|[Ff]ound no elements|"
                          r"is not a block entity|not loaded|Could not", 30)
    if line is None:
        return None
    m = re.search(r"block data: (\d+)", line)
    return int(m.group(1)) if m else 0


def chest_total(server, x, y, z):
    counts = [item_count(server, x, y, z, slot) for slot in range(4)]
    return None if None in counts else sum(counts)


def score(server, holder, objective):
    line = server.command(f"scoreboard players get {holder} {objective}",
                          rf"{re.escape(holder)} has (\d+)|Can't get value|(?i:unknown|none is set)", 15)
    m = re.search(r"has (\d+)", line or "")
    return int(m.group(1)) if m else 0


def gametime(server):
    line = server.command("time query gametime", r"time is (\d+)", 30)
    m = re.search(r"time is (\d+)", line or "")
    return int(m.group(1)) if m else None


def step(server, ticks, timeout=180):
    """Steps a frozen game by ticks and waits until the world clock has moved that far."""
    start = gametime(server)
    if start is None:
        return False
    server.command(f"tick step {ticks}", r"(?i)step", 15)
    end = time.time() + timeout
    while time.time() < end:
        now = gametime(server)
        if now is not None and now >= start + ticks:
            return True
        time.sleep(1)
    return False


def mspt(server, data):
    ms_per_tick = ps.mspt(server)
    if ms_per_tick is not None:
        data["mspt"].append(ms_per_tick)
    return ms_per_tick is not None


def spawn_player(server, name, x, y, z, dim="minecraft:overworld", mode=None, notes=None):
    """Spawns a Carpet fake player. Names start with tq_ so none is a real account: Carpet takes a
    real account's own spelling, so a short name like edgeF joined under another case. They are
    lower case because 1.20.1 lowers the name of a player it has no account for. A name with no Mojang account waits on a failed
    profile lookup first, so presence is checked directly rather than by the join line,
    and the command is sent once (a second one can race the first)."""
    cmd = f"player {name} spawn at {x} {y} {z} facing 0 0 in {dim}"
    if mode:
        cmd += f" in {mode}"
    if server.command(cmd, rf"{name} joined", 60) is not None:
        return True
    end = time.time() + 300
    while time.time() < end:
        if count(server, f"@a[name={name}]", timeout=15):
            return True
        time.sleep(5)
    if notes is not None:  # what the console said about this player, for the report
        try:
            with open(server.log.name, encoding="utf-8", errors="replace") as f:
                notes[name] = [l.rstrip()[:240] for l in f if name.lower() in l.lower()][-12:]
        except OSError:
            pass
    return False


def armour(server, name):
    for effect in ("resistance infinite 4", "regeneration infinite 2", "fire_resistance infinite 0",
                   "saturation infinite 0", "slow_falling infinite 0"):
        server.send(f"effect give {name} minecraft:{effect} true")


# ---------------------------------------------------------------- building

def zone_box(x, z, r=48):
    return x - r, z - r, x + r - 1, z + r - 1


def build_platform(server, x, z, boxed):
    x1, z1, x2, z2 = zone_box(x, z, 32)
    server.command(f"fill {x1} {Y} {z1} {x2} {Y} {z2} minecraft:stone",
                   r"(?i)filled|could not|no blocks", 60)
    if boxed:
        # A closed, dark box: mobs cannot leave it and undead do not burn.
        server.command(f"fill {x1} {Y} {z1} {x2} {Y + 4} {z2} minecraft:glass hollow",
                       r"(?i)filled|could not", 60)
        server.command(f"fill {x1} {Y + 4} {z1} {x2} {Y + 4} {z2} minecraft:stone",
                       r"(?i)filled|could not", 60)


def chest_with(item, stacks):
    items = ",".join(f'{{Slot:{i}b,id:"{item}",Count:64b}}' for i in range(stacks))
    return f"minecraft:chest[facing=north]{{Items:[{items}]}}"


def build_hopper_chain(server, x0, z, length=17):
    """A source chest above the first hopper, hoppers facing east, a chest at the end. The chain
    crosses a chunk border. Returns the destination chest's position."""
    y = Y + 1
    for i in range(length):
        server.send(f"setblock {x0 + i} {y} {z} minecraft:hopper[facing=east]")
    server.send(f"setblock {x0 + length} {y} {z} minecraft:chest[facing=north]")
    server.command(f"setblock {x0} {y + 1} {z} {chest_with('minecraft:cobblestone', 3)}",
                   r"(?i)changed the block|could not", 30)
    return x0 + length, y, z


def throttled_ticks(server, variant):
    """The mod's count of region ticks that ran throttled so far; None without the mod."""
    if "mod" not in variant:
        return None
    line = server.command("tessellate regions", r"throttled region-ticks since start: \d+", 30)
    m = re.search(r"since start: (\d+)", line or "")
    return int(m.group(1)) if m else None


def chain_total(server, end_x, y, z, length=17):
    """Items held by one hopper chain from build_hopper_chain, given its end chest."""
    x0 = end_x - length
    parts = [chest_total(server, end_x, y, z), chest_total(server, x0, y + 1, z)]
    for i in range(length):
        parts.append(sum(item_count(server, x0 + i, y, z, slot) or 0 for slot in range(5)))
    return None if None in parts else sum(parts)


def build_repeater_line(server, x0, z, length=32):
    """Repeaters (1 redstone tick each) towards a lamp, crossing two chunk borders."""
    y = Y + 1
    for i in range(1, length + 1):
        server.send(f"setblock {x0 + i} {y} {z} minecraft:repeater[facing=west,delay=1]")
    server.command(f"setblock {x0 + length + 1} {y} {z} minecraft:redstone_lamp",
                   r"(?i)changed the block|could not", 30)
    return y


# ---------------------------------------------------------------- phases

def phase_setup(server, args, data):
    server.command("difficulty hard", r"(?i)difficulty", 15)
    # Command blocks otherwise post every run to the console, which buried round 2's logs.
    for rule in ("doMobSpawning true", "commandBlockOutput false"):
        server.send(f"gamerule {rule}")
    for name, (x, z) in ZONES.items():
        x1, z1, x2, z2 = zone_box(x, z)
        server.command(f"forceload add {x1} {z1} {x2} {z2}", r"(?i)marked|forceload|chunks", 180)
        build_platform(server, x, z, boxed=name in ("farm", "reload", "merge_a", "merge_b"))
    dx, dz = NETHER_DEST
    server.command(f"execute in minecraft:the_nether run forceload add {dx - 40} {dz - 40} "
                   f"{dx + 39} {dz + 39}", r"(?i)marked|forceload|chunks", 180)
    server.command("execute in minecraft:the_end run forceload add 64 -32 127 31",
                   r"(?i)marked|forceload|chunks", 180)
    line = server.command("scoreboard players get #ticks edgetick",
                          r"#ticks has (\d+)|Can't get value|(?i:unknown|incorrect)", 15)
    data["datapack_loaded"] = bool(line and re.search(r"#ticks has \d+", line))
    server.command("scoreboard objectives add edgekills totalKillCount",
                   r"(?i)objective|already", 15)
    server.command("scoreboard objectives add edgezk minecraft.killed:minecraft.zombie",
                   r"(?i)objective|already", 15)
    server.command("scoreboard objectives add edgecb dummy", r"(?i)objective|already", 15)
    fx, fz = ZONES["farm"]
    for i in range(20):  # read every tick by command blocks in this region and in another one
        server.send(f"summon minecraft:cow {fx + 20 + (i % 5) * 2} {Y + 1} {fz - 25 + (i // 5) * 2} "
                    "{Tags:[\"edgecbcow\"],NoAI:1b}")


def wait_sites_ticking(server, sites, timeout=300):
    """Places a probe command block at each site and waits until every probe has run.
    Returns the seconds it took, or None if some site never ticked."""
    server.send("scoreboard objectives add edgeprobe dummy")
    for i, (x, z) in enumerate(sites):
        server.command(f"setblock {x} {Y + 1} {z} minecraft:repeating_command_block"
                       f'{{auto:1b,Command:"scoreboard players add #p{i} edgeprobe 1"}}',
                       r"(?i)changed the block|could not", 30)
    start = time.time()
    ticking = None
    while time.time() - start < timeout:
        if all(score(server, f"#p{i}", "edgeprobe") > 0 for i in range(len(sites))):
            ticking = round(time.time() - start, 1)
            break
        time.sleep(2)
    for x, z in sites:
        server.command(f"setblock {x} {Y + 1} {z} minecraft:air", r"(?i)changed the block|could not", 30)
    return ticking


def phase_frozen_mechanics(server, args, data, compare):
    """Hoppers and repeaters stepped tick by tick: results must match vanilla exactly."""
    hx, hz = ZONES["hopper"]
    fx, fz = ZONES["farm"]
    # Every site must already be ticking when the clock is frozen, or a slow world (heavy
    # worldgen mods) starts one of them some ticks late and the counts differ for that reason.
    sites = [(hx + 8, hz - 2), (hx + 26, hz - 2), (hx + 8 + 33, hz + 14), (fx + 8, fz + 38),
             (fx + 26, fz + 38), (fx + 8, fz + 44)]
    data["mechanics_ticking_seconds"] = wait_sites_ticking(server, sites)
    ps.freeze(server)
    chests = [build_hopper_chain(server, hx + 8, hz),
              build_hopper_chain(server, hx + 8, hz + 8),
              build_hopper_chain(server, fx + 8, fz + 40)]
    ry = build_repeater_line(server, hx + 8, hz + 16)
    # Repeating command blocks: one counts ticks, one counts the cows in its own region and one
    # counts the same cows from another region, every tick.
    cbs = [(hx + 8, hz + 24, "scoreboard players add #cb edgecb 1"),
           (fx + 8, fz + 44, "execute as @e[tag=edgecbcow] run scoreboard players add #cbnear edgecb 1"),
           (hx + 8, hz + 28, "execute as @e[tag=edgecbcow] run scoreboard players add #cbfar edgecb 1")]
    for x, z, cmd in cbs:
        server.command(f'setblock {x} {Y + 1} {z} minecraft:repeating_command_block'
                       f'{{auto:1b,Command:"{cmd}"}}', r"(?i)changed the block|could not", 30)
    lamp = (hx + 8 + 33, ry, hz + 16)
    server.command(f"setblock {hx + 8} {ry} {hz + 16} minecraft:redstone_block",
                   r"(?i)changed the block|could not", 30)
    steps = []
    for ticks in (20, 40, 100, 400):
        ok = step(server, ticks)
        lit = test(server, f"block {lamp[0]} {lamp[1]} {lamp[2]} minecraft:redstone_lamp[lit=true]")
        mid = test(server, f"block {hx + 8 + 16} {ry} {hz + 16} minecraft:repeater[powered=true]")
        counts = [item_count(server, *c) for c in chests]
        scores = {h: score(server, h, "edgecb") for h in ("#cb", "#cbnear", "#cbfar")}
        steps.append({"ticks": ticks, "stepped": ok, "lamp_lit": lit, "mid_repeater_on": mid,
                      "chest_counts": counts, "command_blocks": scores})
    # Every item is somewhere in its chain: the source chest, a hopper or the end chest. 192 per
    # chain means a late item; fewer means one was lost.
    data["chain_totals"] = [chain_total(server, *c) for c in chests]
    data["checks"]["hopper_items_kept"] = all(t == 192 for t in data["chain_totals"])
    ps.unfreeze(server)
    data["frozen_steps"] = steps
    compare["frozen_steps"] = [{k: v for k, v in s.items() if k != "stepped"} for s in steps]
    data["checks"]["frozen_steps_ran"] = all(s["stepped"] for s in steps)
    data["chests"] = chests


def phase_locate(server, args, data, compare):
    found = {}
    for dim, structure in STRUCTURES:
        kind = "structure"
        line = server.command(f"execute in {dim} run locate {kind} {structure}",
                              r"The nearest .* is at|Could not find|(?i:unknown|incorrect)", 240)
        m = re.search(r"is at \[(-?\d+), [^,]+, (-?\d+)\]", line or "")
        found[f"{dim} {structure}"] = [int(m.group(1)), int(m.group(2))] if m else (line or None)
    data["locate"] = found
    compare["locate"] = found


def start_pregen(server, args, data):
    if not args.chunky:
        return False
    for dim in DIMS:
        server.command(f"chunky world {dim}", r"(?i)world", 15)
        server.command("chunky center 0 0", r"(?i)center", 15)
        server.command(f"chunky radius {args.pregen_radius}", r"(?i)radius", 15)
        server.command("chunky start", r"(?i)task started|started|already", 30)
    return True


def grid_pregen(server, args, data):
    """Without Chunky: a spectator visits a grid of points in each dimension."""
    if not spawn_player(server, "tq_edgeg", 0, 150, 0, mode="spectator"):
        data["checks"]["grid_pregen_player"] = False
        return
    r, stride = args.pregen_radius, 160
    for dim in DIMS:
        for gx in range(-r, r + 1, stride):
            for gz in range(-r, r + 1, stride):
                server.send(f"execute in {dim} run tp tq_edgeg {gx} 120 {gz}")
                time.sleep(3)
    server.command("player tq_edgeg kill", r"tq_edgeg left", 20)


def spawn_actors(server, args, data):
    """Fake players with a job each. Returns their names."""
    actors = []
    fx, fz = ZONES["farm"]
    if spawn_player(server, "tq_edgef", fx, Y + 1, fz):
        armour(server, "tq_edgef")
        server.send("item replace entity tq_edgef weapon.mainhand with minecraft:netherite_sword")
        server.send("player tq_edgef attack interval 8")
        server.send("player tq_edgef turn left")
        actors.append("tq_edgef")
    if spawn_player(server, "tq_edged", fx + 10, Y + 1, fz + 10):
        actors.append("tq_edged")  # no armour: zombies kill it, then it respawns
    for i in range(args.mobs):
        x, z = fx - 28 + (i % 14) * 4, fz - 28 + (i // 14) * 4
        mob = ("zombie", "zombie", "villager", "chicken", "cow")[i % 5]
        server.send(f"summon minecraft:{mob} {x} {Y + 1} {z} {{Tags:[\"edgefarm\"]}}")
    for i in range(8):
        server.send(f"summon minecraft:iron_golem {fx - 20 + i * 5} {Y + 1} {fz + 20}")
    ax, az = ZONES["merge_a"]
    bx, bz = ZONES["merge_b"]
    for name, (x, z) in (("tq_edgem1", (ax, az)), ("tq_edgem2", (bx, bz))):
        if spawn_player(server, name, x, Y + 1, z, mode="spectator",
                        notes=data.setdefault("player_notes", {})):
            actors.append(name)
    for i in range(30):
        server.send(f"summon minecraft:cow {ax - 10 + (i % 6) * 4} {Y + 1} {az - 10 + (i // 6) * 4} "
                    # Invulnerable: in round 3 a content mod's mobs killed 28 of vanilla's 30.
                    "{Tags:[\"edgemove\"],Invulnerable:1b,PersistenceRequired:1b}")
    px, pz = ZONES["portal"]
    if spawn_player(server, "tq_edgep", px - 20, Y + 1, pz - 20):
        armour(server, "tq_edgep")
        server.send("item replace entity tq_edgep weapon.mainhand with minecraft:ender_pearl 16")
        actors.append("tq_edgep")
    loc = data.get("locate", {})
    village = loc.get("minecraft:overworld minecraft:village_plains")
    if isinstance(village, list) and spawn_player(server, "tq_edgev", village[0], 150, village[1]):
        armour(server, "tq_edgev")
        server.send(f"spreadplayers {village[0]} {village[1]} 0 2 false tq_edgev")
        server.send("effect give tq_edgev minecraft:bad_omen 600 0")
        actors.append("tq_edgev")
        data.setdefault("ticked_near", []).append(["minecraft:overworld", village[0], village[1]])
    fortress = loc.get("minecraft:the_nether minecraft:fortress")
    if isinstance(fortress, list) and spawn_player(server, "tq_edgen", fortress[0], 70, fortress[1],
                                                   dim="minecraft:the_nether"):
        armour(server, "tq_edgen")
        actors.append("tq_edgen")
        data.setdefault("ticked_near", []).append(["minecraft:the_nether", fortress[0], fortress[1]])
    data["actors"] = actors
    return actors


def build_portals(server, data):
    px, pz = ZONES["portal"]
    y = Y + 1
    server.send(f"fill {px + 10} {y} {pz} {px + 13} {y + 4} {pz} minecraft:obsidian")
    server.command(f"fill {px + 11} {y + 1} {pz} {px + 12} {y + 3} {pz} minecraft:air",
                   r"(?i)filled|could not", 30)
    server.command(f"setblock {px + 11} {y + 1} {pz} minecraft:fire", r"(?i)changed|could not", 30)
    time.sleep(2)
    data["nether_portal_lit"] = test(server, f"block {px + 11} {y + 2} {pz} minecraft:nether_portal")
    server.command(f"fill {px + 20} {Y} {pz} {px + 22} {Y} {pz + 2} minecraft:end_portal",
                   r"(?i)filled|could not", 30)
    for i in range(10):
        server.send(f"summon minecraft:armor_stand {px + 11.5} {y + 1} {pz + 0.5} "
                    "{Tags:[\"edgeportal\"]}")
        server.send(f"summon minecraft:zombie {px + 12.5} {y + 1} {pz + 0.5} "
                    "{Tags:[\"edgeportal\"],NoAI:1b,PersistenceRequired:1b}")
        server.send(f"summon minecraft:armor_stand {px + 21.5} {Y + 0.3} {pz + 1.5} "
                    "{Tags:[\"edgeend\"]}")
    # A player takes the nether portal the vanilla way, after standing in it.
    if spawn_player(server, "tq_edget", px + 11.5, y + 1, pz + 0.5):
        armour(server, "tq_edget")
        data.setdefault("actors", []).append("tq_edget")


def build_tnt(server):
    tx, tz = ZONES["tnt"]
    server.command(f"fill {tx - 6} {Y} {tz - 6} {tx + 5} {Y + 11} {tz + 5} minecraft:tnt",
                   r"(?i)filled|could not", 60)
    server.command(f"fill {tx + 10} {Y + 30} {tz - 30} {tx + 29} {Y + 39} {tz - 11} minecraft:sand",
                   r"(?i)filled|could not", 60)
    server.send(f"summon minecraft:tnt {tx} {Y + 12} {tz} {{Fuse:0}}")


def busy(server, args, data, actors):
    """The long loaded phase: everything runs at once while the world is pregenerated."""
    waiting = set(DIMS) if args.chunky else set()
    finished = {}
    server.command("weather thunder 6000", r"(?i)weather|thunder", 15)
    ax, az = ZONES["merge_a"]
    bx, _ = ZONES["merge_b"]
    start = time.time()
    end_min = start + args.busy_seconds
    end_max = start + args.pregen_timeout
    i = 0
    answered = True
    while server.alive() and (time.time() < end_min or (waiting and time.time() < end_max)):
        i += 1
        # Players walk towards each other (regions merge), then apart again (they split).
        frac = (i % 40) / 20 if (i % 40) < 20 else (40 - i % 40) / 20
        gap = int((bx - ax) * frac / 2)
        if "tq_edgem1" in actors:
            server.send(f"tp tq_edgem1 {ax + gap} {Y + 10} {az}")
        if "tq_edgem2" in actors:
            server.send(f"tp tq_edgem2 {bx - gap} {Y + 10} {az}")
        if i % 5 == 0:  # mobs jump between the two boxes, i.e. between regions
            target = bx if (i // 5) % 2 else ax
            server.send(f"tp @e[tag=edgemove] {target} {Y + 1} {az}")
        if "tq_edgep" in actors and i % 3 == 0:
            server.send(f"player tq_edgep look {(i * 37) % 360 - 180} -35")
            server.send("player tq_edgep use once")
        if "tq_edgef" in actors:
            server.send("player tq_edgef turn left")
        if i == 10 and "tq_edged" in actors:
            server.send("kill tq_edged")
        if not mspt(server, data):
            answered = False
            break
        if i == 15 and spawn_player(server, "tq_edgee", 100.5, 49, 0.5, dim="minecraft:the_end"):
            armour(server, "tq_edgee")
            actors.append("tq_edgee")
        server.log.flush()
        for m in re.finditer(r"Task (finished|stopped|cancelled) for ([\w:]+)",
                             Path(server.log.name).read_text(errors="replace")):
            finished[m.group(2)] = m.group(1)
            waiting.discard(m.group(2))
        time.sleep(args.sample_every)
    data["pregen"] = {"finished": finished, "still_running": sorted(waiting),
                      "seconds": round(time.time() - start)}
    data["checks"]["answers_while_busy"] = answered and server.alive()
    if args.chunky:
        data["checks"]["pregen_finished"] = not waiting and all(
            v == "finished" for v in finished.values())
    return answered


def phase_after_busy(server, args, data, compare):
    checks = data["checks"]
    px, pz = ZONES["portal"]
    ow = count(server, "@e[tag=edgeportal]", "minecraft:overworld") or 0
    ne = count(server, "@e[tag=edgeportal]", "minecraft:the_nether") or 0
    data["portal_travellers"] = {"overworld": ow, "nether": ne}
    data["end_travellers"] = count(server, "@e[tag=edgeend]", "minecraft:the_end")
    data["player_through_portal"] = test(server, "entity @a[name=tq_edget]", "minecraft:the_nether")
    compare["portal_travellers_total"] = ow + ne
    compare["end_travellers"] = data["end_travellers"]
    data["movers"] = count(server, "@e[tag=edgemove]")
    compare["movers"] = data["movers"]
    data["respawned"] = test(server, "entity @a[name=tq_edged]")
    data["dragon_before_kill"] = count(server, "@e[type=minecraft:ender_dragon]", "minecraft:the_end")
    data["leftover_tnt"] = count(server, "@e[type=minecraft:tnt]")
    data["leftover_falling"] = count(server, "@e[type=minecraft:falling_block]")
    compare["explosions_settled"] = data["leftover_tnt"] == 0 and data["leftover_falling"] == 0
    for objective in ("edgekills", "edgezk"):
        line = server.command(f"scoreboard players get tq_edgef {objective}",
                              r"tq_edgef has (\d+)|Can't get value|(?i:unknown|none is set)", 15)
        m = re.search(r"has (\d+)", line or "")
        data[f"score_{objective}"] = int(m.group(1)) if m else 0
    line = server.command("scoreboard players get #ticks edgetick", r"#ticks has (\d+)|(?i:can't|unknown)", 15)
    m = re.search(r"has (\d+)", line or "")
    data["datapack_ticks"] = int(m.group(1)) if m else None
    compare["datapack_ticks_run"] = bool(data["datapack_ticks"])

    # Unload a chunk area with entities in it and load it again.
    rx, rz = ZONES["reload"]
    for i in range(60):
        server.send(f"summon minecraft:pig {rx - 20 + (i % 10) * 4} {Y + 1} {rz - 20 + (i // 10) * 4} "
                    "{Tags:[\"edgereload\"],PersistenceRequired:1b}")
    for i in range(10):
        server.send(f"summon minecraft:armor_stand {rx + 10 + i} {Y + 1} {rz + 10} {{Tags:[\"edgereload\"]}}")
    time.sleep(5)
    before = count(server, "@e[tag=edgereload]")
    x1, z1, x2, z2 = zone_box(rx, rz)
    server.command(f"forceload remove {x1} {z1} {x2} {z2}", r"(?i)forceload|removed|unmarked", 60)
    time.sleep(args.unload_wait)
    unloaded = count(server, "@e[tag=edgereload]")
    server.command(f"forceload add {x1} {z1} {x2} {z2}", r"(?i)marked|forceload", 60)
    time.sleep(15)
    after = count(server, "@e[tag=edgereload]")
    data["reload"] = {"before": before, "while_unloaded": unloaded, "after": after}
    compare["reload"] = data["reload"]
    checks["entities_survive_unload"] = before == 70 and after == before

    # Commands a server admin runs.
    checks["reload_answers"] = server.command("reload", r"(?i)reloading|reload", 60) is not None
    time.sleep(5)
    checks["answers_after_reload"] = mspt(server, data)
    line = server.command("tick warp 400", r"Time warp completed.*", 300)
    data["sprint"] = line
    checks["sprint_completes"] = line is not None
    server.command("difficulty peaceful", r"(?i)difficulty", 15)
    time.sleep(5)
    data["hostiles_after_peaceful"] = count(server, "@e[type=minecraft:zombie]")
    server.command("difficulty hard", r"(?i)difficulty", 15)
    server.command("worldborder set 20000 5", r"(?i)border", 15)
    time.sleep(7)
    server.command("worldborder set 59999968", r"(?i)border", 15)
    server.command("execute in minecraft:the_end run kill @e[type=minecraft:ender_dragon]",
                   r"(?i)killed|no entity", 30)
    time.sleep(15)  # the death animation, then the exit portal
    data["dragon_after_kill"] = count(server, "@e[type=minecraft:ender_dragon]", "minecraft:the_end")
    checks["save_off_on"] = server.command("save-off", r"(?i)saving|automatic", 30) is not None
    checks["save_all"] = server.command("save-all flush", r"Saved the game", 300) is not None
    server.command("save-on", r"(?i)saving|automatic", 30)
    checks["answers_after_commands"] = mspt(server, data)


def snapshot(server, data):
    """Things that must be the same after a restart."""
    snap = {
        "reload": count(server, "@e[tag=edgereload]"),
        "movers": count(server, "@e[tag=edgemove]"),
        "end_travellers": count(server, "@e[tag=edgeend]", "minecraft:the_end"),
        "chests": [chest_total(server, *c) for c in data.get("chests", [])],
        "forceloaded": test(server, f"loaded {ZONES['hopper'][0]} {Y} {ZONES['hopper'][1]}"),
    }
    return snap


# ---------------------------------------------------------------- worldgen compare

def read_nbt(buf):
    """A small NBT reader: returns the root compound as Python values."""
    view = memoryview(buf)
    pos = [0]

    def take(n):
        p = pos[0]
        pos[0] += n
        return view[p:p + n]

    def name():
        (n,) = struct.unpack(">H", take(2))
        return bytes(take(n)).decode("utf-8", "replace")

    def payload(t):
        if t == 1:
            return struct.unpack(">b", take(1))[0]
        if t == 2:
            return struct.unpack(">h", take(2))[0]
        if t == 3:
            return struct.unpack(">i", take(4))[0]
        if t == 4:
            return struct.unpack(">q", take(8))[0]
        if t == 5:
            return struct.unpack(">f", take(4))[0]
        if t == 6:
            return struct.unpack(">d", take(8))[0]
        if t == 7:
            (n,) = struct.unpack(">i", take(4))
            return bytes(take(n))
        if t == 8:
            return name()
        if t == 9:
            et, n = struct.unpack(">bi", take(5))
            return [payload(et) for _ in range(n)]
        if t == 10:
            out = {}
            while True:
                (ct,) = struct.unpack(">b", take(1))
                if ct == 0:
                    return out
                key = name()
                out[key] = payload(ct)
        if t == 11:
            (n,) = struct.unpack(">i", take(4))
            return list(struct.unpack(f">{n}i", take(4 * n)))
        if t == 12:
            (n,) = struct.unpack(">i", take(4))
            return list(struct.unpack(f">{n}q", take(8 * n)))
        raise ValueError(f"bad NBT tag {t}")

    (t,) = struct.unpack(">b", take(1))
    if t != 10:
        raise ValueError("root is not a compound")
    name()
    return payload(10)


def region_chunks(path):
    """(chunk_x, chunk_z, nbt) for each chunk stored in an .mca file."""
    data = path.read_bytes()
    if len(data) < 8192:
        return
    m = re.match(r"r\.(-?\d+)\.(-?\d+)\.mca", path.name)
    rx, rz = int(m.group(1)), int(m.group(2))
    for i in range(1024):
        loc = struct.unpack(">I", data[i * 4:i * 4 + 4])[0]
        offset, sectors = (loc >> 8) * 4096, loc & 0xFF
        if not offset or not sectors:
            continue
        length, kind = struct.unpack(">IB", data[offset:offset + 5])
        raw = data[offset + 5:offset + 4 + length]
        try:
            if kind == 2:
                raw = zlib.decompress(raw)
            elif kind == 1:
                raw = gzip.decompress(raw)
            elif kind != 3:
                continue  # lz4 or external: skipped
            yield rx * 32 + i % 32, rz * 32 + i // 32, read_nbt(raw)
        except Exception:  # noqa: BLE001 - a damaged chunk is a result, reported as missing
            continue


def unpack_container(container, size, min_bits):
    """The value at each position of a paletted container (4096 blocks or 64 biomes)."""
    palette = (container or {}).get("palette", [])
    if not palette:
        return ()
    names = [p if isinstance(p, str) else
             (p.get("Name"), tuple(sorted((p.get("Properties") or {}).items())))
             for p in palette]
    data = container.get("data")
    if len(names) == 1 or not data:
        return (names[0],) * size
    bits = max(min_bits, (len(names) - 1).bit_length())
    per_long = 64 // bits
    mask = (1 << bits) - 1
    out = []
    for word in data:
        word &= (1 << 64) - 1
        for i in range(per_long):
            if len(out) == size:
                break
            idx = (word >> (i * bits)) & mask
            out.append(names[idx] if idx < len(names) else None)
    return tuple(out)


def chunk_hash(nbt):
    """Hash of what each position holds. The palette's order and packing depend on the order
    features were placed in, which differs between two vanilla runs, so they are decoded."""
    if nbt.get("Status") not in ("minecraft:full", "full"):
        return None
    h = hashlib.sha1()
    for section in sorted(nbt.get("sections", []), key=lambda s: s.get("Y", 0)):
        blocks = unpack_container(section.get("block_states"), 4096, 4)
        biomes = unpack_container(section.get("biomes"), 64, 1)
        h.update(repr((section.get("Y"), blocks, biomes)).encode())
    return h.hexdigest()[:16]


def dim_of(folder):
    if "nether" in folder or "DIM-1" in folder:
        return "minecraft:the_nether"
    if "end" in folder or "DIM1" in folder:
        return "minecraft:the_end"
    return "minecraft:overworld"


def worldgen_hashes(world, radius, keep_out, ticked_near=()):
    """Hashes of the pregenerated chunks, per dimension folder, away from the spawn area and
    from where test players stood (chunks near a player are ticked, so random ticks change
    them). A chunk any player ever ticked (InhabitedTime above 0) is left out and counted
    instead: the busy phase runs for a fixed wall time, so a faster server ticks more and
    would look like different generation. The End keeps a wider area out for the dragon
    fight."""
    out = {}
    inhabited = {}
    lim = radius // 16
    for mca in sorted(world.rglob("*.mca")):
        if mca.parent.name != "region":
            continue
        dim = str(mca.parent.parent.relative_to(world)) or "."
        near = [(x // 16, z // 16) for d, x, z in ticked_near if d == dim_of(dim)]
        for cx, cz, nbt in region_chunks(mca):
            if not (-lim <= cx < lim and -lim <= cz < lim):
                continue
            ko = keep_out + 6 if dim_of(dim) == "minecraft:the_end" else keep_out
            if abs(cx) <= ko and abs(cz) <= ko:
                continue
            if any(abs(cx - nx) <= 12 and abs(cz - nz) <= 12 for nx, nz in near):
                continue
            if nbt.get("InhabitedTime", 0):
                inhabited[dim] = inhabited.get(dim, 0) + 1
                continue
            h = chunk_hash(nbt)
            if h:
                out.setdefault(dim, {})[f"{cx},{cz}"] = h
    return out, inhabited


def worldgen_match(a, b):
    """Share of chunks present in both runs whose blocks and biomes are identical."""
    same = total = 0
    per_dim = {}
    for dim in sorted(set(a) | set(b)):
        ca, cb = a.get(dim, {}), b.get(dim, {})
        common = set(ca) & set(cb)
        s = sum(1 for k in common if ca[k] == cb[k])
        per_dim[dim] = {"common": len(common), "same": s, "only_a": len(set(ca) - set(cb)),
                        "only_b": len(set(cb) - set(ca))}
        same += s
        total += len(common)
    return (same / total if total else None), per_dim


def stored_blocks(world, dim, key):
    """Every block of one saved chunk as {(x, y, z): "name[properties]"}, and its scheduled ticks."""
    cx, cz = (int(v) for v in key.split(","))
    path = world / dim / "region" / f"r.{cx >> 5}.{cz >> 5}.mca"
    for x, z, nbt in region_chunks(path) if path.exists() else ():
        if (x, z) != (cx, cz):
            continue
        blocks = {}
        for section in nbt.get("sections", []):
            values = unpack_container(section.get("block_states"), 4096, 4)
            for i, value in enumerate(values):
                name, props = value if isinstance(value, tuple) else (value, ())
                pos = (cx * 16 + (i & 15), section["Y"] * 16 + (i >> 8), cz * 16 + (i >> 4 & 15))
                blocks[pos] = str(name).replace("minecraft:", "") + (
                    "[" + ",".join(f"{k}={v}" for k, v in props) + "]" if props else "")
        return blocks, len(nbt.get("fluid_ticks", [])), len(nbt.get("block_ticks", []))
    return {}, 0, 0


def print_changed_chunks(args, label, variants, per_dim=6):
    """What the mod's world holds in chunks that both vanilla worlds agree on. The match alone
    says how many chunks differ, not whether that is a feature placed in another order or a
    block that behaves differently."""
    if not {"vanilla", "vanilla-b", "mod"} <= set(variants):
        return
    a, b, m = (variants[v]["worldgen"] for v in ("vanilla", "vanilla-b", "mod"))
    for dim in sorted(a):
        keys = [k for k, h in a[dim].items() if b.get(dim, {}).get(k) == h
                and m.get(dim, {}).get(k) not in (None, h)]
        print(f"== {label} {dim}: {len(keys)} chunk(s) that only the mod's world has otherwise")
        shown = sorted(keys)[:per_dim]
        shown += [k for k in args.show_chunk.split(";") if k in a[dim] and k not in shown]
        for key in shown:
            worlds = [stored_blocks(Path(args.workdir) / f"{label}-{v}" / "world", dim, key)
                      for v in ("vanilla", "vanilla-b", "mod")]
            blocks = [w[0] for w in worlds]
            changed = [p for p in blocks[0] if blocks[2].get(p) != blocks[0][p]]
            print(f"  {key}: {len(changed)} block(s); fluid/block ticks waiting (vanilla, vanilla-b, "
                  f"mod): {[w[1:] for w in worlds]}")
            for p in sorted(changed, key=lambda p: (p[1], p))[:14]:
                print(f"    {p}: {blocks[0][p]} | {blocks[1].get(p)} | mod {blocks[2].get(p)}")
    sys.stdout.flush()


# ---------------------------------------------------------------- variant

def write_datapack(world, pack_format):
    root = world / "datapacks" / "edgepack"
    (root / "data/edge/functions").mkdir(parents=True, exist_ok=True)
    (root / "data/minecraft/tags/functions").mkdir(parents=True, exist_ok=True)
    meta = {"pack": {"description": "Tessellate edge smoke", "pack_format": pack_format}}
    (root / "pack.mcmeta").write_text(json.dumps(meta))
    (root / "data/edge/functions/load.mcfunction").write_text(
        "scoreboard objectives add edgetick dummy\nscoreboard objectives add edgeage dummy\n")
    (root / "data/edge/functions/tick.mcfunction").write_text(
        "scoreboard players add #ticks edgetick 1\n"
        "execute as @e[type=minecraft:zombie,tag=edgefarm,limit=20,sort=random] "
        "run scoreboard players add @s edgeage 1\n")
    (root / "data/minecraft/tags/functions/tick.json").write_text('{"values":["edge:tick"]}')
    (root / "data/minecraft/tags/functions/load.json").write_text('{"values":["edge:load"]}')


def data_pack_format(files_from):
    """The data pack format of the server, read from its version.json."""
    jars = sorted(files_from.glob("*.jar")) + sorted((files_from / "versions").rglob("*.jar")) \
        if (files_from / "versions").exists() else sorted(files_from.glob("*.jar"))
    for jar in jars:
        try:
            with zipfile.ZipFile(jar) as z:
                if "version.json" not in z.namelist():
                    continue
                v = json.loads(z.read("version.json"))
        except Exception:  # noqa: BLE001
            continue
        pv = v.get("pack_version")
        if isinstance(pv, dict):
            fmt = pv.get("data_major", pv.get("data"))
            if fmt is not None:
                return int(fmt)
        elif isinstance(pv, int):
            return pv
    return 0


def new_work(args, base, mods, label, name, datapacks):
    work = Path(args.workdir) / f"{label}-{name}"
    if work.exists():
        shutil.rmtree(work)
    work.mkdir(parents=True)
    shutil.copy(args.launcher_path, work / "fabric-server-launch.jar")
    cache = args.files_from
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
        "online-mode=false", "view-distance=8",
        "simulation-distance=8", f"level-seed={args.seed}", "spawn-protection=0",
        "max-tick-time=-1", "difficulty=hard", "allow-nether=true", "enable-command-block=true",
        *getattr(args, "property", []), ""]))
    if "mod" in name:
        # The throttle slows a costly region on purpose, so on a slow runner a farm's hoppers
        # fall behind vanilla's at random. This test compares exact counts with vanilla, so it
        # runs without the throttle; GameTests and the PC's runs cover the throttle itself
        # (review-mt21 part 5).
        lines = ["[regions]", "adaptiveThrottling = false"]
        if getattr(args, "worker_threads", 0):
            lines.append(f"workerThreads = {args.worker_threads}")
        (work / "config").mkdir(exist_ok=True)
        (work / "config" / "tessellate-common.toml").write_text("\n".join(lines) + "\n")
    world = work / "world"
    write_datapack(world, args.pack_format)
    for dp in datapacks:
        shutil.copy(dp, world / "datapacks")
    return work


def stop(server, args, out, label):
    """Stops the server; True if it exited by itself with code 0."""
    if server.alive():
        try:
            server.send("stop")
        except OSError:
            pass
        try:
            server.proc.wait(timeout=240)
        except ps.subprocess.TimeoutExpired:
            request_mod_dump(server)
            time.sleep(10)
            ps.jstack(args.java, server.proc.pid, out / f"threads-stop-{label}.txt")
            ps.print_dump(f"{label} stop", out / f"threads-stop-{label}.txt",
                          Path(server.log.name))
            machine_state(server)
            print_mod_dumps(server, f"{label} stop")
            server.proc.kill()
            server.proc.wait()
            return False
    return server.proc.returncode == 0


def machine_state(server):
    """GC log tail and free memory: a JVM that ignores commands and jstack alike is usually
    collecting garbage without end or starved of memory, and the thread dump cannot say so."""
    gcs = sorted(server.cwd.glob("gc-*.log"), key=lambda f: f.stat().st_mtime)
    if gcs:
        print(f"===== {gcs[-1].name}: last lines =====")
        print("\n".join(gcs[-1].read_text(errors="replace").splitlines()[-25:]))
    if os.name == "nt":
        cmd = ["powershell", "-NoProfile", "-Command",
               "Get-CimInstance Win32_OperatingSystem | Format-List FreePhysicalMemory,"
               "FreeVirtualMemory,TotalVisibleMemorySize; Get-Process -Id "
               f"{server.proc.pid} | Format-List CPU,WorkingSet64,PagedMemorySize64; "
               # Without attach, the OS still says what each thread waits on: Suspended
               # means something paused the whole process, Executive or UserRequest a wait.
               f"(Get-Process -Id {server.proc.pid}).Threads | Group-Object ThreadState,"
               "WaitReason | Sort-Object Count -Descending | Format-Table Count,Name -AutoSize"]
    else:
        cmd = ["sh", "-c", f"free -m; ps -o pid,stat,pcpu,rss -p {server.proc.pid}; "
               f"cut -d' ' -f3 /proc/{server.proc.pid}/task/*/stat | sort | uniq -c"]
    try:
        done = ps.subprocess.run(cmd, capture_output=True, text=True, timeout=60)
        print("===== machine memory and server process =====")
        print(done.stdout.strip()[:2000], flush=True)
    except (OSError, ps.subprocess.TimeoutExpired) as e:
        print(f"machine state unavailable: {e}", flush=True)


def request_mod_dump(server):
    """The mod's own watchdog writes a dump into logs/ when this file appears. It needs no
    attach, which timed out on the PC in every hang so far."""
    try:
        (server.cwd / "tessellate-dump-request").write_text("dump\n", encoding="utf-8")
    except OSError:
        pass


def print_mod_dumps(server, label):
    for dump in sorted((server.cwd / "logs").glob("tessellate-stall-*.txt")):
        print(f"===== {label}: {dump.name} =====")
        print("\n".join(dump.read_text(errors="replace").splitlines()[:150]), flush=True)


def hang_dump(server, args, out, name):
    request_mod_dump(server)
    for n in (1, 2):
        ps.jstack(args.java, server.proc.pid, out / f"threads-{n}.txt")
        time.sleep(5)
    time.sleep(25)
    ps.print_dump(name, out / "threads-2.txt", Path(server.log.name))
    machine_state(server)
    print_mod_dumps(server, name)


def first_run(server, args, data, compare, out, name, variant):
    checks = data["checks"]
    checks["started"] = server.wait_for(r"Done \(\d", args.start_timeout) is not None
    if not checks["started"]:
        return False
    phase_setup(server, args, data)
    data["throttled_before_steps"] = throttled_ticks(server, variant)
    phase_frozen_mechanics(server, args, data, compare)
    data["throttled_after_steps"] = throttled_ticks(server, variant)
    phase_locate(server, args, data, compare)
    pregen = start_pregen(server, args, data)
    actors = spawn_actors(server, args, data)
    checks["fake_players_joined"] = all(
        a in actors for a in ("tq_edgef", "tq_edged", "tq_edgem1", "tq_edgem2", "tq_edgep"))
    build_portals(server, data)
    build_tnt(server)
    if not busy(server, args, data, actors):
        hang_dump(server, args, out, name)
        return False
    if not pregen:
        grid_pregen(server, args, data)
    if "mod" in variant:
        server.command("tessellate regions", r"total: \d+ region", 30)
        server.command("tessellate violations", r"(?i)violation", 30)
    phase_after_busy(server, args, data, compare)
    if not checks.get("answers_after_commands"):
        hang_dump(server, args, out, name)
        return False
    for a in actors:
        server.send(f"player {a} kill")
    time.sleep(3)
    ps.freeze(server)
    data["snapshot"] = snapshot(server, data)
    # A throttled region ticks its hoppers at a fraction of the rate, so a chain there can be
    # behind vanilla's when the snapshot is taken. This says whether that happened.
    data["throttled_at_snapshot"] = throttled_ticks(server, variant)
    ps.unfreeze(server)
    checks["save_before_stop"] = server.command("save-all flush", r"Saved the game", 300) is not None
    return True


def second_run(server, args, data, compare, out, name):
    checks = data["checks"]
    checks["restarted"] = server.wait_for(r"Done \(\d", args.start_timeout) is not None
    if not checks["restarted"]:
        return
    time.sleep(20)  # entities load a moment after their chunks
    ps.freeze(server)
    after = snapshot(server, data)
    ps.unfreeze(server)
    data["after_restart"] = after
    before = data.get("snapshot", {})
    checks["same_after_restart"] = after == before
    compare["after_restart"] = after
    ok = True
    for _ in range(6):
        ok &= mspt(server, data)
        time.sleep(5)
    checks["answers_after_restart"] = ok and server.alive()
    if not checks["answers_after_restart"]:
        hang_dump(server, args, out, f"{name} restart")


def collect_logs(work, out, label, result, name):
    lines = []
    for log in sorted(out.glob("console*.log")):
        lines += log.read_text(errors="replace").splitlines()
    crashes = sorted((work / "crash-reports").glob("*.txt")) \
        if (work / "crash-reports").exists() else []
    for c in crashes:
        shutil.copy(c, out)
        print(f"===== {label}/{name}: {c.name} =====")
        print("\n".join(c.read_text(errors="replace").splitlines()[:80]), flush=True)
    for gc in work.glob("gc-*.log"):
        shutil.copy(gc, out)
    checks = result["checks"]
    checks["no_crash"] = not crashes
    # Lithium names an option it doesn't know when a mod tries to turn it off.
    unknown = [l for l in lines if "attempted to override option" in l and "tessellate" in l]
    if unknown:
        result["lithium_unknown_options"] = unknown[:10]
    checks["lithium_options_known"] = not unknown
    problems = [l for l in lines if ms.PROBLEM_RE.search(l) and "no ownership violations" not in l]
    worker_errors = [l for l in lines if ms.WORKER_EXC_RE.search(l)]
    result["tessellate_problems"] = problems[:40]
    result["worker_errors"] = worker_errors[:40]
    result["exception_lines"] = [l for l in lines if "Exception" in l and not l.startswith(">>>")][:40]
    result["error_lines"] = [l for l in lines if "/ERROR]" in l][:40]
    result["warn_error_lines"] = sum(1 for l in lines if "/WARN]" in l or "/ERROR]" in l)
    result["regions_report"] = [l for l in lines if re.search(
        r"execution:|total: \d+ region|violation|near unloaded|on main for safety|deferred|^boundary ", l)][:60]
    result["datapack_lines"] = [l for l in lines if re.search(r"(?i)data ?pack|edgepack", l)][:10]
    if "mod" in name:
        checks["no_fallback_or_race"] = not problems
        checks["no_worker_errors"] = not worker_errors
        checks["enabled"] = any("parallel region ticking enabled" in l for l in lines)
    for stall in sorted((work / "logs").glob("tessellate-stall-*.txt")) \
            if (work / "logs").exists() else []:
        shutil.copy(stall, out)
        print(f"===== {label}/{name}: {stall.name} =====")
        print(stall.read_text(errors="replace")[:60000], flush=True)
    return lines


def run_variant(name, args, base, mods, label, datapacks):
    work = new_work(args, base, mods, label, name, datapacks)
    out = Path(args.results) / label / name
    out.mkdir(parents=True, exist_ok=True)
    result = {"set": label, "variant": name, "mods": sorted(Path(m).name for m in mods),
              "datapacks": [Path(d).name for d in datapacks], "checks": {}, "mspt": []}
    compare = {}
    server = ps.Server(args.java, work, out / "console.log", args.xmx,
                       ["-Xlog:gc:file=gc-first.log:uptime"])
    try:
        ran = first_run(server, args, result, compare, out, f"{label}/{name}", name)
    finally:
        result["checks"]["stopped_cleanly"] = stop(server, args, out, "first")
        server.log.close()
    if ran and result["checks"]["stopped_cleanly"]:
        server = ps.Server(args.java, work, out / "console-restart.log", args.xmx,
                           ["-Xlog:gc:file=gc-restart.log:uptime"])
        try:
            second_run(server, args, result, compare, out, f"{label}/{name}")
        finally:
            result["checks"]["stopped_cleanly_after_restart"] = stop(server, args, out, "restart")
            server.log.close()
    result["exit_code"] = server.proc.returncode
    lines = collect_logs(work, out, label, result, name)
    result["worldgen"], result["worldgen_inhabited"] = worldgen_hashes(
        work / "world", args.pregen_radius, args.keep_out,
                                         result.get("ticked_near", []))
    result["compare"] = compare
    if result["mspt"]:
        s = sorted(result["mspt"])
        result["mspt_median"] = s[len(s) // 2]
        result["mspt_p90"] = s[int(len(s) * 0.9)]
    if not all(result["checks"].values()):
        print(f"===== {label}/{name}: last console lines =====")
        print("\n".join(lines[-args.tail:]), flush=True)
    (out / "result.json").write_text(json.dumps(result, indent=2))
    return result


def compare_variants(results, args=None):
    """Exact results of each non-vanilla variant against vanilla's in the same set."""
    by_set = {}
    for r in results:
        by_set.setdefault(r["set"], {})[r["variant"]] = r
    for label, variants in by_set.items():
        vanilla = variants.get("vanilla")
        if not vanilla:
            continue
        baseline = None
        if args is not None:
            print_changed_chunks(args, label, variants)
        if "vanilla-b" in variants:
            baseline, _ = worldgen_match(vanilla["worldgen"], variants["vanilla-b"]["worldgen"])
            variants["vanilla-b"]["worldgen_match"] = baseline
        for name, r in variants.items():
            if name == "vanilla":
                continue
            diffs = {k: {"vanilla": vanilla["compare"].get(k), name: v}
                     for k, v in r["compare"].items() if vanilla["compare"].get(k) != v}
            r["differs_from_vanilla"] = diffs
            match, per_dim = worldgen_match(vanilla["worldgen"], r["worldgen"])
            r["worldgen_match"] = match
            r["worldgen_per_dim"] = per_dim
            if name == "vanilla-b":
                continue
            r["checks"]["same_as_vanilla"] = not diffs
            if baseline is not None and match is not None:
                r["checks"]["worldgen_like_vanilla"] = match >= baseline - 0.02


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--workdir", default="build/edge-smoke")
    p.add_argument("--results", default="build/edge-smoke-results")
    p.add_argument("--java", default=shutil.which("java") or "java")
    p.add_argument("--mc", default="1.20.1")
    p.add_argument("--loader")
    p.add_argument("--fabric-api")
    p.add_argument("--architectury")
    p.add_argument("--mod-jar", required=True)
    p.add_argument("--carpet", help="Carpet jar (not needed with --server-dir)")
    p.add_argument("--server-dir", help="use an installed Fabric 1.20.1 server instead of downloading "
                   "one (the PC run): its launcher, libraries and mods/ (Tessellate jars left out) "
                   "are copied into each variant; nothing is downloaded")
    p.add_argument("--extra-mods", help="with --server-dir: a folder of jars added to both "
                   "variants (a fabric-api jar there replaces the server's)")
    p.add_argument("--drop-mods", default="", help="with --server-dir: file-name prefixes of "
                   "the server's mods to leave out, comma separated")
    p.add_argument("--label", help="with --server-dir: the set's name in the results")
    p.add_argument("--property", action="append", default=[],
                   help="extra server.properties line, key=value (later lines win)")
    p.add_argument("--chunky-jar", help="with --server-dir: a Chunky jar for pregeneration")
    p.add_argument("--worker-threads", type=int, default=0,
                   help="Tessellate region workers for the mod variants (0: its default)")
    p.add_argument("--set", action="append", default=[],
                   help="label=slug,slug,... Modrinth mods added to both variants ('plain=' for none)")
    p.add_argument("--datapack", action="append", default=[],
                   help="label=slug,... Modrinth datapacks put in the new world of that set")
    p.add_argument("--informational", default="",
                   help="comma-separated set labels whose failures are reported, not failed")
    p.add_argument("--variants", default="vanilla,mod")
    p.add_argument("--seed", default="20260316")
    p.add_argument("--mobs", type=int, default=280)
    p.add_argument("--busy-seconds", type=int, default=180)
    p.add_argument("--pregen-radius", type=int, default=320)
    p.add_argument("--pregen-timeout", type=int, default=1500)
    p.add_argument("--keep-out", type=int, default=8, help="chunks around spawn left out of the "
                   "worldgen compare, since spawn chunks are ticked")
    p.add_argument("--unload-wait", type=int, default=40)
    p.add_argument("--sample-every", type=int, default=3)
    p.add_argument("--start-timeout", type=int, default=900)
    p.add_argument("--show-chunk", default="", help="chunks (x,z;x,z) whose blocks are printed for "
                   "every variant, besides the first few that only the mod's world has otherwise")
    p.add_argument("--no-chunky", action="store_true")
    p.add_argument("--xmx", default="5G")
    p.add_argument("--tail", type=int, default=80)
    args = p.parse_args()
    args.java = str(Path(args.java).resolve()) if os.sep in args.java else args.java
    args.pause_seconds = 0

    if args.server_dir:
        return main_installed(args)
    missing = [o for o in ("carpet", "loader", "fabric_api", "architectury") if not getattr(args, o)]
    if missing:
        p.error("needed unless --server-dir is given: " + ", ".join("--" + m.replace("_", "-")
                                                                    for m in missing))
    base, base_mods = ps.prepare_base(args)
    args.launcher_path = base / "fabric-server-launch.jar"
    args.files_from = base / "server-cache"
    args.pack_format = data_pack_format(args.files_from)
    print(f"== data pack format {args.pack_format}", flush=True)
    found, missing, log = [], [], []
    ms.resolve("fabric-api", args.mc, set(), found, missing, log)
    if found:
        newest = ps.fetch(found[0]["url"], base / "modrinth" / found[0]["file"])
        base_mods = [m for m in base_mods if not Path(m).name.startswith("fabric-api-")]
        base_mods.append(newest)
        print(f"== Fabric API: {log[0]}", flush=True)
    args.chunky = None
    if not args.no_chunky:
        found, missing, log = [], [], []
        ms.resolve("chunky", args.mc, set(), found, missing, log)
        if found:
            args.chunky = ps.fetch(found[0]["url"], base / "modrinth" / found[0]["file"])
            print(f"== Chunky: {log[0]}", flush=True)
        else:
            print(f"== no Chunky for {args.mc} ({missing}); a spectator pregenerates instead")
    datapacks_by_set = {}
    for spec in args.datapack:
        label, _, slugs = spec.partition("=")
        for slug in [s for s in slugs.split(",") if s]:
            f = resolve_datapack(slug, args.mc)
            if f:
                datapacks_by_set.setdefault(label, []).append(
                    ps.fetch(f["url"], base / "modrinth" / f["file"]))
                print(f"== datapack for {label}: {slug} {f['file']}", flush=True)
            else:
                print(f"== datapack {slug}: no {args.mc} build", flush=True)
    informational = {s for s in args.informational.split(",") if s}
    results, resolution = [], {}
    for spec in args.set or ["plain="]:
        label, _, slugs = spec.partition("=")
        found, missing, log = [], [], []
        seen = set()
        for slug in [s.strip() for s in slugs.split(",") if s.strip()]:
            ms.resolve(slug, args.mc, seen, found, missing, log)
        jars = [ps.fetch(f["url"], base / "modrinth" / f["file"]) for f in found]
        print(f"== set {label}: {len(found)} jar(s)\n  " + "\n  ".join(log or ["(none)"]))
        if missing:
            print("  skipped: " + "; ".join(missing))
        sys.stdout.flush()
        extra = [Path(args.carpet)] + ([args.chunky] if args.chunky else [])  # noqa: E501
        if jars:
            margs = argparse.Namespace(**vars(args))
            margs.workdir = args.workdir
            jars, dropped = ms.usable_jars(margs, base, list(base_mods) + extra[1:], jars, label)
        else:
            dropped = []
        resolution[label] = {"mods": log, "missing": missing, "dropped": dropped,
                             "datapacks": [Path(d).name for d in datapacks_by_set.get(label, [])]}
        for name in args.variants.split(","):
            mods = list(base_mods) + extra + jars
            if "mod" in name:
                mods.append(Path(args.mod_jar))
            r = run_variant(name, args, base, mods, label, datapacks_by_set.get(label, []))
            r["informational"] = label in informational
            results.append(r)
            print(json.dumps(summary(r), indent=2), flush=True)
    return report(args, results, resolution)


def main_installed(args):
    """The PC run: an installed server, its own mods, nothing downloaded."""
    sd = Path(args.server_dir).resolve()
    launchers = sorted(sd.glob("fabric-server*.jar"))
    if not launchers:
        sys.exit(f"no fabric-server*.jar in {sd}")
    args.launcher_path = launchers[0]
    args.files_from = sd
    args.pack_format = data_pack_format(sd)
    print(f"== data pack format {args.pack_format}", flush=True)
    drop = tuple(d.strip().lower() for d in args.drop_mods.split(",") if d.strip())
    mods = [m for m in sorted((sd / "mods").glob("*.jar"))
            if not m.name.lower().startswith(("tessellate",) + drop)]
    if args.extra_mods:
        extra = sorted(Path(args.extra_mods).glob("*.jar"))
        if any(e.name.lower().startswith("fabric-api") for e in extra):
            mods = [m for m in mods if not m.name.lower().startswith("fabric-api")]
        mods += [e for e in extra if e.name not in {m.name for m in mods}]
    if not any("carpet" in m.name.lower() for m in mods):
        sys.exit("Carpet is not in the server's mods/")
    args.chunky = Path(args.chunky_jar) if args.chunky_jar else None
    if args.chunky:
        mods.append(args.chunky)
    label = args.label or ("installed" if not args.extra_mods else Path(args.extra_mods).name)
    print(f"== {len(mods)} mod jar(s): " + ", ".join(m.name for m in mods), flush=True)
    results = []
    for name in args.variants.split(","):
        vmods = list(mods) + ([Path(args.mod_jar)] if "mod" in name else [])
        r = run_variant(name, args, sd, vmods, label, [])
        r["informational"] = False
        results.append(r)
        print(json.dumps(summary(r), indent=2), flush=True)
    return report(args, results, {label: {"mods": [m.name for m in mods]}})


def report(args, results, resolution):
    compare_variants(results, args)
    Path(args.results).mkdir(parents=True, exist_ok=True)
    Path(args.results, "resolution.json").write_text(json.dumps(resolution, indent=2))
    Path(args.results, "summary.json").write_text(json.dumps(
        [{k: v for k, v in r.items() if k != "worldgen"} for r in results], indent=2))
    print("== comparison with vanilla")
    for r in results:
        print(f"  {r['set']:>10} {r['variant']:>9}: mspt {r.get('mspt_median')} "
              f"(p90 {r.get('mspt_p90')}), worldgen match {r.get('worldgen_match')} "
              f"{json.dumps(r.get('worldgen_per_dim'))}, "
              f"differs {json.dumps(r.get('differs_from_vanilla', {}))}")
        failed_checks = [k for k, v in r["checks"].items() if not v]
        if failed_checks:
            print(f"      failed: {failed_checks}")
    failed = [f"{r['set']}/{r['variant']}" for r in results
              if not r.get("informational") and not all(r["checks"].values())]
    if failed:
        print("FAILED: " + ", ".join(failed), flush=True)
        return 1
    print("all sets and variants passed", flush=True)
    return 0


def summary(r):
    keys = ("set", "variant", "checks", "mspt_median", "mspt_p90", "exit_code", "warn_error_lines",
            "tessellate_problems", "worker_errors", "regions_report", "locate", "frozen_steps",
            "pregen", "portal_travellers", "end_travellers", "player_through_portal", "movers",
            "respawned", "dragon_before_kill", "dragon_after_kill", "reload", "sprint",
            "datapack_loaded", "datapack_ticks", "score_edgekills", "score_edgezk", "snapshot",
            "after_restart", "nether_portal_lit", "actors", "datapack_lines", "player_notes",
            "mechanics_ticking_seconds", "worldgen_match", "worldgen_per_dim", "lithium_unknown_options",
            "worldgen_inhabited", "chain_totals", "throttled_before_steps",
            "throttled_after_steps", "throttled_at_snapshot")
    out = {k: r.get(k) for k in keys}
    out["error_lines"] = r.get("error_lines", [])[:15]
    out["exception_lines"] = r.get("exception_lines", [])[:10]
    out["worldgen_chunks"] = {d: len(v) for d, v in r.get("worldgen", {}).items()}
    return out


def resolve_datapack(slug, mc):
    import urllib.parse
    q = urllib.parse.urlencode({"game_versions": json.dumps([mc]),
                                "loaders": json.dumps(["datapack"])})
    try:
        versions = ps.fetch_json(f"{ms.MODRINTH}/project/{urllib.parse.quote(slug)}/version?{q}")
    except Exception:  # noqa: BLE001
        return None
    if not versions:
        return None
    files = versions[0]["files"]
    f = next((x for x in files if x.get("primary")), files[0])
    return {"url": f["url"], "file": f["filename"]}


if __name__ == "__main__":
    sys.exit(main())
