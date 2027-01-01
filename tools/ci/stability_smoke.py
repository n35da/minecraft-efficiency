#!/usr/bin/env python3
"""Stability check for Tessellate: the parts of the game the other smoke tests leave out, each
placed across a region corner so two region workers share it, run with and without the mod.

One run of a variant:

1. A vibration test with the game frozen: an arrow lands in one region and a sculk sensor in the
   next one hears it. The sensor's stored frequency must match vanilla's.
2. Withers: two withers in a barrier arena full of stone, fighting iron golems, breaking blocks
   and firing skulls across chunk and region borders for a while, then killed.
3. Wardens and sculk: a player kills zombies beside a sculk catalyst (sculk spreads), walks past
   shriekers that can summon a warden, and two wardens are summoned beside villagers.
4. Villagers and job sites: twelve villagers in one region, their workstations and beds in the
   next one. Every villager must find a job, and none may go missing.
5. Tech Reborn (only where its jar is loaded): interdimensional storage units charged in all
   three dimensions at once, since they share one store.
6. The server is killed hard (SIGKILL) four times: three times while a save runs and once
   without a save, each time after chests and named entities were changed. After each restart,
   every chest must hold either its last saved contents or its newest ones, and no named entity
   may exist twice.

A variant fails on a crash, a hang, an unclean final stop, a world that does not open again, a
chest with neither state, a duplicated entity, a Tessellate fallback to serial ticking, a likely
data race, or an exception on a region worker. The frozen vibration result and the job count are
compared with vanilla's.

Stdlib only; shares its helpers with edge_smoke.py.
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
import pause_smoke as ps  # noqa: E402
import modded_smoke as ms  # noqa: E402
import edge_smoke as es  # noqa: E402

Y = es.Y
# Each zone is centred on a region corner (regions are 64 blocks wide), so it spans four regions.
ZONES = {
    "wither": (8000, 0),
    "sculk": (8000, 1024),
    "village": (9024, 0),
    "save": (9024, 1024),
}
NETHER_SPOT = (1024, 0)
END_SPOT = (128, 128)
WORKSTATIONS = ("composter", "barrel", "smoker", "blast_furnace", "cartography_table",
                "fletching_table", "grindstone", "lectern", "loom", "smithing_table",
                "stonecutter", "cauldron")
CHEST_SPOTS = [(-20, -20), (19, -20), (-20, 19), (19, 19), (-4, -4), (3, -4), (-4, 3), (3, 3)]
STAND_SETS = ([(-30 + 3 * (i % 10), -30 + 3 * (i // 10)) for i in range(40)],
              [(5 + 3 * (i % 10), 5 + 3 * (i // 10)) for i in range(40)])
KILLS = (("save", 0.0), ("save", 0.4), ("save", 1.5), ("nosave", 0.0))
CHUNK_TROUBLE_RE = re.compile(r"(?i)couldn't load chunk|failed to (read|load) chunk|corrupt|"
                              r"wrong location|failed to load entit|duplicated uuid|"
                              r"already exists|recovering|missing chunk|failed to save")


def ok(line):
    return line is not None


def fill(server, x1, y1, z1, x2, y2, z2, block, mode=""):
    return server.command(f"fill {x1} {y1} {z1} {x2} {y2} {z2} {block} {mode}".rstrip(),
                          r"(?i)filled|could not|no blocks|too many", 60)


def setblock(server, x, y, z, block, dim=None):
    prefix = f"execute in {dim} run " if dim else ""
    return server.command(f"{prefix}setblock {x} {y} {z} {block}",
                          r"(?i)changed the block|could not|unknown|incorrect|invalid", 30)


def block_data(server, x, y, z, path, dim=None):
    prefix = f"execute in {dim} run " if dim else ""
    line = server.command(f"{prefix}data get block {x} {y} {z} {path}",
                          r"has the following block data|[Ff]ound no elements|"
                          r"not a block entity|not loaded|Could not|(?i:unknown)", 30)
    if line is None:
        return None
    m = re.search(r"block data: (.*)$", line)
    return m.group(1).strip() if m else ""


def setup(server, data):
    server.command("difficulty hard", r"(?i)difficulty", 15)
    for rule in ("commandBlockOutput false",):
        server.send(f"gamerule {rule}")
    server.command("time set 1000", r"(?i)time", 15)
    for name, (x, z) in ZONES.items():
        x1, z1, x2, z2 = es.zone_box(x, z)
        server.command(f"forceload add {x1} {z1} {x2} {z2}", r"(?i)marked|forceload|chunks", 180)
    for dim, (x, z) in (("minecraft:the_nether", NETHER_SPOT), ("minecraft:the_end", END_SPOT)):
        server.command(f"execute in {dim} run forceload add {x - 16} {z - 16} {x + 15} {z + 15}",
                       r"(?i)marked|forceload|chunks", 180)
    data["regions_spanned"] = "each zone centred on a region corner"


# ---------------------------------------------------------------- vibrations (frozen, exact)

def phase_vibration(server, data, compare):
    """An arrow lands in one region; sensors in the same region and in the next one hear it."""
    x, z = ZONES["sculk"]
    es.build_platform(server, x, z, boxed=False)
    near = (x + 10, Y + 1, z + 1)    # same region as the landing spot (z >= 1024)
    far = (x + 10, Y + 1, z - 3)     # the next region (z < 1024)
    land = (x + 10, Y + 1, z + 4)
    for pos in (near, far):
        setblock(server, *pos, "minecraft:sculk_sensor")
    ps.freeze(server)
    es.step(server, 5)
    server.send(f"summon minecraft:arrow {land[0]}.5 {land[1] + 2} {land[2]}.5 "
                "{Motion:[0.0,-0.4,0.0],Tags:[\"stvib\"]}")
    stepped = es.step(server, 60)
    result = {"stepped": stepped}
    for label, pos in (("near", near), ("far", far)):
        result[label] = block_data(server, *pos, "last_vibration_frequency")
    ps.unfreeze(server)
    data["vibration"] = result
    compare["vibration"] = result
    data["checks"]["vibration_heard_across_regions"] = bool(result.get("far"))


# ---------------------------------------------------------------- withers

def phase_withers(server, args, data):
    x, z = ZONES["wither"]
    r = 24
    x1, z1, x2, z2 = x - r, z - r, x + r - 1, z + r - 1
    fill(server, x1, Y, z1, x2, Y + 13, z2, "minecraft:barrier", "hollow")
    fill(server, x1 + 1, Y + 1, z1 + 1, x2 - 1, Y + 6, z2 - 1, "minecraft:stone")
    for i in range(10):
        server.send(f"summon minecraft:iron_golem {x - 18 + i * 4} {Y + 7} {z - 10}")
    for i in range(20):
        server.send(f"summon minecraft:cow {x - 18 + (i % 10) * 4} {Y + 7} {z + 10 + (i // 10) * 4}")
    for wx, wz in ((x - 6, z - 6), (x + 5, z + 5)):
        server.send(f"summon minecraft:wither {wx} {Y + 10} {wz} {{Tags:[\"stwither\"]}}")
    time.sleep(3)
    data["withers_summoned"] = es.count(server, "@e[type=minecraft:wither]")
    answered = True
    end = time.time() + args.wither_seconds
    while time.time() < end and server.alive():
        if not es.mspt(server, data):
            answered = False
            break
        time.sleep(args.sample_every)
    server.command("kill @e[type=minecraft:wither]", r"(?i)killed|no entity", 30)
    server.command("kill @e[type=minecraft:wither_skull]", r"(?i)killed|no entity", 30)
    time.sleep(12)  # the death animation
    data["withers_after_kill"] = es.count(server, "@e[type=minecraft:wither]")
    data["checks"]["answers_with_withers"] = answered and server.alive()
    data["checks"]["withers_summoned"] = (data["withers_summoned"] or 0) >= 2
    data["checks"]["withers_gone_after_kill"] = data["withers_after_kill"] == 0


# ---------------------------------------------------------------- wardens and sculk

def phase_sculk(server, args, data):
    x, z = ZONES["sculk"]
    cx, cz = x - 12, z - 1  # the catalyst sits on the region border
    setblock(server, cx, Y + 1, cz, "minecraft:sculk_catalyst")
    for i in range(6):
        setblock(server, x - 20 + i * 7, Y + 1, z + 14, "minecraft:sculk_shrieker[can_summon=true]")
        setblock(server, x - 20 + i * 7, Y + 1, z - 14, "minecraft:sculk_sensor")
    killer = "tq_stk"
    walker = "tq_stw"
    actors = []
    if args.players and es.spawn_player(server, killer, cx, Y + 1, cz + 3):
        es.armour(server, killer)
        server.send(f"item replace entity {killer} weapon.mainhand with minecraft:netherite_sword")
        server.send(f"player {killer} look 180 30")
        server.send(f"player {killer} attack interval 6")
        actors.append(killer)
    if args.players and es.spawn_player(server, walker, x - 22, Y + 1, z + 11, mode="survival"):
        es.armour(server, walker)
        server.send(f"player {walker} look -90 0")
        server.send(f"player {walker} move forward")
        actors.append(walker)
    for i in range(6):
        server.send(f"summon minecraft:villager {x + 14 + (i % 3) * 3} {Y + 1} {z - 8 + (i // 3) * 3} "
                    "{Tags:[\"stbait\"],PersistenceRequired:1b}")
    for i in range(2):
        server.send(f"summon minecraft:warden {x + 6 + i * 8} {Y + 1} {z - 4} {{Tags:[\"stwarden\"]}}")
    peak_wardens = 0
    answered = True
    i = 0
    end = time.time() + args.sculk_seconds
    while time.time() < end and server.alive():
        i += 1
        # Zombies held in front of the player, so its kills drop experience by the catalyst.
        for k in range(3):
            server.send(f"summon minecraft:zombie {cx} {Y + 1} {cz + 1} "
                        "{NoAI:1b,Tags:[\"stfood\"],Health:4f}")
        if not actors:  # no player to kill them: they die by command, next to the catalyst
            server.send("kill @e[tag=stfood]")
        if walker in actors and i % 8 == 0:
            server.send(f"player {walker} turn back")
        if not es.mspt(server, data):
            answered = False
            break
        peak_wardens = max(peak_wardens, es.count(server, "@e[type=minecraft:warden]") or 0)
        time.sleep(args.sample_every)
    for a in actors:
        server.send(f"player {a} stop")
    line = server.command(f"execute if block {cx + 1} {Y} {cz} minecraft:sculk",
                          r"(?i)test passed|test failed", 30)
    data["sculk"] = {
        "peak_wardens": peak_wardens,
        "sculk_next_to_catalyst": bool(line and "passed" in line.lower()),
        "zombies_left": es.count(server, "@e[tag=stfood]"),
        "actors": actors,
    }
    server.command("kill @e[type=minecraft:warden]", r"(?i)killed|no entity", 30)
    server.command("kill @e[tag=stfood]", r"(?i)killed|no entity", 30)
    for a in actors:
        server.send(f"player {a} kill")
    data["checks"]["answers_with_wardens"] = answered and server.alive()
    data["checks"]["wardens_seen"] = peak_wardens >= 1


# ---------------------------------------------------------------- villagers and job sites

def job_sites(x, z):
    return [(x + 6 + (i % 6) * 2, z - 12 + (i // 6) * 6) for i in range(12)]


def place_village(server, x, z):
    x1, z1, x2, z2 = es.zone_box(x, z, 32)
    fill(server, x1, Y, z1, x2, Y, z2, "minecraft:stone")
    fill(server, x1, Y, z1, x2, Y + 4, z2, "minecraft:glass", "hollow")
    fill(server, x1 + 1, Y, z1 + 1, x2 - 1, Y, z2 - 1, "minecraft:stone")
    fill(server, x1 + 1, Y + 3, z1 + 1, x2 - 1, Y + 3, z2 - 1, "minecraft:light[level=15]")
    # Villagers west of the region border, their job sites and beds east of it.
    # A villager looks for a job site no further than 48 blocks away, so the glass keeps all of
    # them within that of every site. In the wider room the last one or two waited until they
    # happened to stroll closer, for more than four minutes at times, in vanilla as well.
    fill(server, x - 18, Y, z1, x - 18, Y + 4, z2, "minecraft:glass")
    fill(server, x - 18, Y, z + 20, x2, Y + 4, z + 20, "minecraft:glass")
    for (sx, sz), block in zip(job_sites(x, z), WORKSTATIONS):
        setblock(server, sx, Y + 1, sz, f"minecraft:{block}")
    for i in range(12):
        bx, bz = x + 6 + (i % 6) * 4, z + 8 + (i // 6) * 6
        setblock(server, bx, Y + 1, bz, "minecraft:red_bed[facing=north,part=foot]")
        setblock(server, bx, Y + 1, bz - 1, "minecraft:red_bed[facing=north,part=head]")
    setblock(server, x + 2, Y + 1, z, "minecraft:bell[attachment=floor]")


def summon_villagers(server, x, z):
    for i in range(12):
        server.send(f"summon minecraft:villager {x - 14 + (i % 4) * 3} {Y + 1} {z - 10 + (i // 4) * 8} "
                    "{Tags:[\"stvil\"],PersistenceRequired:1b}")


JOBLESS = "@e[tag=stvil,nbt={VillagerData:{profession:\"minecraft:none\"}}%s]"


def village_state(server, x, z):
    """Which job sites are taken according to the game, and what each villager remembers."""
    sites = ",".join(f"[{sx},{sz}]" for sx, sz in job_sites(x, z))
    taken = server.command(f"script run map([{sites}], [_:0, _:1, poi(_:0, {Y + 1}, _:1)])",
                           r" = |rror", 30)
    who = f"@e[tag=stvil,x={x - 48},y=0,z={z - 48},dx=95,dy=319,dz=95]"
    memory = "query(_, 'nbt', 'Brain.memories.\"minecraft:%s\".value')"
    villagers = server.command(
        f"script run map(entity_selector('{who}'), [round(query(_, 'x')), round(query(_, 'z')), "
        f"query(_, 'nbt', 'VillagerData.profession'), {memory % 'job_site'}, "
        f"{memory % 'potential_job_site'}])", r" = |rror", 30)
    return {"sites": taken, "villagers": villagers}


def many_villages(server, args, data):
    """Many villages at once, several times over: how often does a villager find no job in the time
    the smoke gives it? With one village a run, a rare miss can't be told from a fault."""
    checks = data["checks"]
    checks["started"] = server.wait_for(r"Done \(\d", args.start_timeout) is not None
    if not checks["started"]:
        return
    server.command("time set 1000", r"(?i)time", 15)
    spots = [(4096 + 384 * (i % 4), 4096 + 384 * (i // 4)) for i in range(args.villages)]
    for x, z in spots:
        x1, z1, x2, z2 = es.zone_box(x, z)
        server.command(f"forceload add {x1} {z1} {x2} {z2}", r"(?i)marked|forceload|chunks", 180)
        place_village(server, x, z)
    rounds = []
    for n in range(args.village_rounds):
        server.command("time set 1000", r"(?i)time", 15)
        for x, z in spots:
            summon_villagers(server, x, z)
        start = time.time()
        curve = []
        while time.time() - start < args.village_seconds and server.alive():
            time.sleep(10)
            left = es.count(server, JOBLESS % "")
            curve.append((round(time.time() - start), left))
            if left == 0:
                break
            if left <= 3 and len(curve) % 6 == 0:
                for x, z in spots:
                    box = f",x={x - 48},y=0,z={z - 48},dx=95,dy=319,dz=95"
                    if es.count(server, JOBLESS % box):
                        state = village_state(server, x, z)
                        print(f"  waiting, round {n}, {curve[-1]}, village {x} {z}: "
                              f"{json.dumps(state)}", flush=True)
        es.mspt(server, data)
        stuck = []
        for x, z in spots:
            box = f",x={x - 48},y=0,z={z - 48},dx=95,dy=319,dz=95"
            left = es.count(server, JOBLESS % box)
            if left:
                brain = server.command(f"data get entity {JOBLESS % (box + ',limit=1')} Brain",
                                       r"has the following entity data|No entity", 30)
                where = server.command(f"data get entity {JOBLESS % (box + ',limit=1')} Pos",
                                       r"has the following entity data|No entity", 30)
                stuck.append({"village": (x, z), "jobless": left, "brain": brain, "pos": where,
                              "state": village_state(server, x, z)})
        rounds.append({"curve": curve, "stuck": stuck, "alive": es.count(server, "@e[tag=stvil]")})
        print(f"  round {n}: {json.dumps(rounds[-1])}", flush=True)
        server.command("kill @e[tag=stvil]", r"(?i)killed|no entity", 30)
        time.sleep(10)
    data["village_rounds"] = rounds
    print(f"== {len(spots) * len(rounds)} villages, "
          f"{sum(len(r['stuck']) for r in rounds)} with a jobless villager, "
          f"mspt {data['mspt']}", flush=True)


def phase_village(server, args, data, compare):
    x, z = ZONES["village"]
    place_village(server, x, z)
    summon_villagers(server, x, z)
    time.sleep(5)
    data["villagers_placed"] = es.count(server, "@e[tag=stvil]")
    # Read once before all have a job, so a selector that matches nothing cannot pass. With the
    # job sites near, a few are quicker than this.
    jobless = "@e[tag=stvil,nbt={VillagerData:{profession:\"minecraft:none\"}}]"
    data["unemployed_at_start"] = es.count(server, jobless)
    answered = True
    unemployed = None
    end = time.time() + args.village_seconds
    while time.time() < end and server.alive():
        if not es.mspt(server, data):
            answered = False
            break
        unemployed = es.count(server, jobless)
        if unemployed == 0:
            break
        time.sleep(5)
    left = es.count(server, "@e[tag=stvil]")
    data["village"] = {"placed": data["villagers_placed"], "left": left,
                       "unemployed_at_start": data["unemployed_at_start"], "unemployed": unemployed}
    data["checks"]["job_selector_works"] = (data["unemployed_at_start"] or 0) > 0
    compare["all_villagers_employed"] = unemployed == 0
    data["checks"]["answers_with_villagers"] = answered and server.alive()
    data["checks"]["villagers_kept"] = left == 12
    data["checks"]["villagers_employed"] = unemployed == 0


# ---------------------------------------------------------------- Tech Reborn storage

def phase_techreborn(server, args, data):
    """Interdimensional storage units in three dimensions share one store; all charge at once."""
    x, z = ZONES["village"]
    spots = [("minecraft:overworld", x + 26, z - 26), ("minecraft:overworld", x - 26, z + 26),
             ("minecraft:the_nether", *NETHER_SPOT), ("minecraft:the_end", *END_SPOT)]
    placed = []
    for dim, sx, sz in spots:
        sy = Y if dim != "minecraft:the_nether" else 100
        setblock(server, sx, sy, sz, "minecraft:stone", dim)
        a = setblock(server, sx, sy + 1, sz, "techreborn:interdimensional_su", dim)
        b = setblock(server, sx, sy + 2, sz, "techreborn:creative_solar_panel", dim)
        if a and "changed" in a.lower() and b and "changed" in b.lower():
            placed.append((dim, sx, sy + 1, sz))
    answered = True
    end = time.time() + args.techreborn_seconds
    while placed and time.time() < end and server.alive():
        if not es.mspt(server, data):
            answered = False
            break
        time.sleep(args.sample_every)
    energy = []
    for dim, sx, sy, sz in placed:
        nbt = block_data(server, sx, sy, sz, "", dim)
        energy.append(nbt[:200] if nbt else None)
    data["techreborn"] = {"placed": len(placed), "energy": energy}
    data["checks"]["answers_with_techreborn"] = answered and server.alive()


# ---------------------------------------------------------------- players leaving and joining

def phase_rejoin(server, args, data):
    """Fake players keep leaving and joining in several regions while mobs tick there."""
    x, z = ZONES["village"]
    spots = [(x - 20, z - 20), (x + 20, z - 20), (x - 20, z + 20), (x + 20, z + 20),
             (x + 200, z), (x - 200, z)]
    names = [f"tq_str{i}" for i in range(len(spots))]
    online = set()
    joins = leaves = failed = 0
    answered = True
    end = time.time() + args.rejoin_seconds
    i = 0
    while time.time() < end and server.alive():
        name = names[i % len(names)]
        sx, sz = spots[i % len(spots)]
        if name in online:
            server.send(f"player {name} kill")
            online.discard(name)
            leaves += 1
        elif es.spawn_player(server, name, sx, Y + 1, sz):
            online.add(name)
            joins += 1
            server.send(f"player {name} move forward")
            server.send(f"player {name} jump continuous")
        else:
            failed += 1
        i += 1
        if not es.mspt(server, data):
            answered = False
            break
        time.sleep(1)
    for name in list(online):
        server.send(f"player {name} kill")
    time.sleep(5)
    still = sum(es.count(server, f"@a[name={n}]") or 0 for n in names)
    data["rejoin"] = {"joins": joins, "leaves": leaves, "failed_joins": failed,
                      "still_online": still}
    data["checks"]["answers_while_rejoining"] = answered and server.alive()
    data["checks"]["rejoin_joins_work"] = joins >= 10 and failed == 0
    data["checks"]["rejoin_all_left"] = still == 0


# ---------------------------------------------------------------- hard kills

def chest_state(i, which):
    item = ("minecraft:stone", "minecraft:dirt")[which]
    stacks = (i % 4 + 1) if which == 0 else (4 - i % 4)
    return item, stacks


INV_PLAYER = "tq_stinv"
INV_STATES = (("minecraft:diamond", 10), ("minecraft:gold_ingot", 20))


def apply_inventory(server, which):
    """The test player's first hotbar slot, changed in one command like the chests."""
    item, count = INV_STATES[which]
    server.command(f"item replace entity {INV_PLAYER} hotbar.0 with {item} {count}",
                   r"(?i)replaced|no entit|could not|no target", 30)


def read_inventory(server):
    line = server.command(f"data get entity {INV_PLAYER} Inventory[{{Slot:0b}}]",
                          r"has the following entity data|[Ff]ound no elements|"
                          r"(?i:no entity was found)|could not", 30) or ""
    item = re.search(r'id: "([\w:]+)"', line)
    count = re.search(r"Count: (\d+)b", line)
    return {"item": item.group(1) if item else None,
            "count": int(count.group(1)) if count else (1 if item else 0)}


def join_inventory_player(server):
    x, z = ZONES["save"]
    return es.spawn_player(server, INV_PLAYER, x + 0.5, Y + 1, z + 0.5)


def apply_state(server, which):
    """Each chest's contents change in one command: with two (clear, then fill) vanilla's
    background save can store the chunk in between, and the check would see a third state."""
    x, z = ZONES["save"]
    for i, (dx, dz) in enumerate(CHEST_SPOTS):
        item, stacks = chest_state(i, which)
        items = ",".join(f'{{Slot:{k}b,id:"{item}",Count:64b}}' for k in range(stacks))
        server.command(f"data merge block {x + dx} {Y + 1} {z + dz} {{Items:[{items}]}}",
                       r"(?i)modified block data|nothing changed|not a block entity|"
                       r"not loaded|could not", 30)
    for i, (dx, dz) in enumerate(STAND_SETS[which]):
        server.send(f"tp @e[tag=ststand,name=s{i}] {x + dx}.5 {Y + 1} {z + dz}.5")
    apply_inventory(server, which)


def wait_loaded(server, timeout=90):
    """Waits until every chest's chunk is loaded again after a restart."""
    x, z = ZONES["save"]
    end = time.time() + timeout
    while time.time() < end:
        if all(es.test(server, f"loaded {x + dx} {Y + 1} {z + dz}") for dx, dz in CHEST_SPOTS):
            return True
        time.sleep(2)
    return False


def describe_spot(server, dx, dz):
    """What is at a chest spot that holds neither state, for the report."""
    x, z = ZONES["save"]
    pos = f"{x + dx} {Y + 1} {z + dz}"
    return {
        "loaded": es.test(server, f"loaded {pos}"),
        "chest_block": es.test(server, f"block {pos} minecraft:chest"),
        "air": es.test(server, f"block {pos} minecraft:air"),
        "data": (server.command(f"data get block {pos}",
                                r"has the following block data|not a block entity|"
                                r"not loaded|Could not", 30) or "")[-400:],
    }


def read_chests(server):
    x, z = ZONES["save"]
    out = []
    for dx, dz in CHEST_SPOTS:
        line = server.command(f"data get block {x + dx} {Y + 1} {z + dz} Items[0].id",
                              r'has the following block data: "?([\w:]+)"?|[Ff]ound no elements|'
                              r"not a block entity|not loaded|Could not", 30)
        m = re.search(r'block data: "?([\w:]+)', line or "")
        out.append({"item": m.group(1) if m else None,
                    "total": es.chest_total(server, x + dx, Y + 1, z + dz)})
    return out


def read_stands(server):
    counts = [es.count(server, f"@e[tag=ststand,name=s{i}]") for i in range(40)]
    return counts


def phase_save_setup(server, data):
    x, z = ZONES["save"]
    es.build_platform(server, x, z, boxed=False)
    for i, (dx, dz) in enumerate(STAND_SETS[0]):
        server.send(f"summon minecraft:armor_stand {x + dx}.5 {Y + 1} {z + dz}.5 "
                    f"{{Tags:[\"ststand\"],CustomName:'\"s{i}\"',PersistenceRequired:1b}}")
    for i, (dx, dz) in enumerate(CHEST_SPOTS):
        item, stacks = chest_state(i, 0)
        setblock(server, x + dx, Y + 1, z + dz, es.chest_with(item, stacks))
    data["inventory_player"] = bool(data.get("players")) and join_inventory_player(server)
    if data["inventory_player"]:
        server.send(f"gamemode survival {INV_PLAYER}")
        server.send(f"effect give {INV_PLAYER} minecraft:resistance infinite 4 true")
    apply_state(server, 0)
    time.sleep(3)
    data["stands_placed"] = es.count(server, "@e[tag=ststand]")


def expected(which):
    out = []
    for i in range(len(CHEST_SPOTS)):
        item, stacks = chest_state(i, which)
        out.append({"item": item, "total": stacks * 64})
    return out


def check_after_kill(found, saved, newest):
    """Each chest holds its saved state or its newest one; nothing else."""
    bad = []
    for i, got in enumerate(found):
        if got not in (expected(saved)[i], expected(newest)[i]):
            bad.append({"chest": i, "found": got, "saved": expected(saved)[i],
                        "newest": expected(newest)[i]})
    return bad


def print_stall(server, args, out, tag):
    """A cycle that took too long: dump the server's threads and print the ones that matter
    in the job log (artifacts are not always reachable)."""
    dump = out / f"threads-{tag}.txt"
    ps.jstack(args.java, server.proc.pid, dump)
    text = dump.read_text(errors="replace") if dump.exists() else ""
    blocks = text.split("\n\n")
    keep = [b for b in blocks if b.startswith('"Server thread"') or "tessellate" in b[:80]
            or "Worker-Main" in b[:80]]
    print(f"===== {tag}: {len(keep)} thread(s) of interest =====")
    for b in keep[:12]:
        print("\n".join(b.splitlines()[:40]))
        print()
    sys.stdout.flush()


def kill_cycle(server, how, delay, saved):
    """Changes the world, then kills the server during a save (or without one)."""
    newest = 1 - saved
    server.command("save-all flush", r"Saved the game", 300)
    apply_state(server, newest)
    time.sleep(1)
    if how == "save":
        server.send("save-all flush")
        server.wait_for(r"(?i)saving the game", 60)
        time.sleep(delay)
    server.proc.kill()
    server.proc.wait()
    server.log.close()
    return newest


def phase_kills(args, work, out, data):
    """Runs the hard-kill cycles. Each one ends with a fresh server; returns the last one."""
    checks = data["checks"]
    saved = 0
    cycles = []
    server = data.pop("_server")
    for n, (how, delay) in enumerate(KILLS * args.kill_rounds):
        cycle_start = time.time()
        print(f"  kill {n} ({how}, {delay}s) at {time.strftime('%H:%M:%S')}", flush=True)
        newest = kill_cycle(server, how, delay, saved)
        server = args.server_class(args.java, work, out / f"console-kill{n}.log", args.xmx)
        started = server.wait_for(r"Done \(\d", args.start_timeout) is not None
        cycle = {"how": how, "delay": delay, "started": started}
        if not started:
            cycles.append(cycle)
            checks[f"opens_after_kill_{n}"] = False
            break
        cycle["chests_loaded"] = wait_loaded(server)
        if not cycle["chests_loaded"]:
            print_stall(server, args, out, f"kill{n}-not-loaded")
        time.sleep(20)  # entities load a moment after their chunks
        found = read_chests(server)
        stands = read_stands(server)
        bad = check_after_kill(found, saved, newest)
        for b in bad:
            b["spot"] = describe_spot(server, *CHEST_SPOTS[b["chest"]])
        cycle.update({"chests": found, "bad_chests": bad,
                      "stands": sum(c or 0 for c in stands),
                      "duplicated": [i for i, c in enumerate(stands) if (c or 0) > 1],
                      "missing": [i for i, c in enumerate(stands) if not c]})
        checks[f"opens_after_kill_{n}"] = True
        checks[f"chests_consistent_after_kill_{n}"] = not bad
        checks[f"no_duplicates_after_kill_{n}"] = not cycle["duplicated"]
        if data.get("inventory_player"):
            # A player's inventory is saved with the player, not the chunk: it too must be
            # either the saved state or the newest one.
            rejoined = join_inventory_player(server)
            time.sleep(2)
            inv = read_inventory(server) if rejoined else None
            states = [{"item": i, "count": c} for i, c in INV_STATES]
            cycle["inventory"] = inv
            checks[f"inventory_consistent_after_kill_{n}"] = bool(
                rejoined and inv in (states[saved], states[newest]))
        checks[f"answers_after_kill_{n}"] = es.mspt(server, data)
        cycle["seconds"] = round(time.time() - cycle_start)
        if not checks[f"answers_after_kill_{n}"] or cycle["seconds"] > 240:
            print_stall(server, args, out, f"kill{n}-slow")
        cycles.append(cycle)
        # Whatever the chests hold now is what the next cycle starts from; the player's slot is
        # set to the same state, whichever it came back with.
        saved = newest if all(f == e for f, e in zip(found, expected(newest))) else saved
        apply_state(server, saved)
    data["kills"] = cycles
    return server


# ---------------------------------------------------------------- one variant

def first_run(server, args, data, compare, variant, mods):
    checks = data["checks"]
    checks["started"] = server.wait_for(r"Done \(\d", args.start_timeout) is not None
    if not checks["started"]:
        return False
    setup(server, data)
    if not args.kills_only:
        phase_vibration(server, data, compare)
        phase_withers(server, args, data)
        phase_sculk(server, args, data)
        phase_village(server, args, data, compare)
        if any(Path(m).name.lower().startswith("techreborn") for m in mods):
            phase_techreborn(server, args, data)
        if args.players:
            phase_rejoin(server, args, data)
    if "mod" in variant:
        server.command("tessellate regions", r"total: \d+ region", 30)
        server.command("tessellate violations", r"(?i)violation", 30)
    data["players"] = args.players
    phase_save_setup(server, data)
    checks["save_before_kills"] = ok(server.command("save-all flush", r"Saved the game", 300))
    return True


def run_variant(name, args, base, mods, label):
    work = es.new_work(args, base, mods, label, name, [])
    out = Path(args.results) / label / name
    out.mkdir(parents=True, exist_ok=True)
    result = {"set": label, "variant": name, "mods": sorted(Path(m).name for m in mods),
              "checks": {}, "mspt": []}
    compare = {}
    print(f"== {label}/{name} starts at {time.strftime('%H:%M:%S')}", flush=True)
    server = args.server_class(args.java, work, out / "console.log", args.xmx)
    ran = False
    try:
        if args.villages:
            many_villages(server, args, result)
        else:
            ran = first_run(server, args, result, compare, name, mods)
        if ran:
            result["_server"] = server
            server = phase_kills(args, work, out, result)
    finally:
        result.pop("_server", None)
        result["checks"]["stopped_cleanly"] = es.stop(server, args, out, "final")
        server.log.close()
    result["exit_code"] = server.proc.returncode
    lines = es.collect_logs(work, out, label, result, name)
    result["chunk_trouble"] = [l for l in lines if CHUNK_TROUBLE_RE.search(l)][:30]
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


def compare_variants(results):
    by_set = {}
    for r in results:
        by_set.setdefault(r["set"], {})[r["variant"]] = r
    for variants in by_set.values():
        vanilla = variants.get("vanilla")
        if not vanilla:
            continue
        for name, r in variants.items():
            if name == "vanilla":
                continue
            diffs = {k: {"vanilla": vanilla["compare"].get(k), name: v}
                     for k, v in r["compare"].items() if vanilla["compare"].get(k) != v}
            r["differs_from_vanilla"] = diffs
            r["checks"]["same_as_vanilla"] = not diffs


def summary(r):
    keys = ("set", "variant", "checks", "mspt_median", "mspt_p90", "exit_code", "vibration",
            "withers_summoned", "withers_after_kill", "sculk", "village",
            "techreborn", "rejoin", "inventory_player", "stands_placed", "kills", "chunk_trouble", "tessellate_problems",
            "worker_errors", "regions_report", "differs_from_vanilla")
    out = {k: r.get(k) for k in keys}
    out["error_lines"] = r.get("error_lines", [])[:15]
    return out


def report(args, results, resolution):
    compare_variants(results)
    Path(args.results).mkdir(parents=True, exist_ok=True)
    Path(args.results, "resolution.json").write_text(json.dumps(resolution, indent=2))
    Path(args.results, "summary.json").write_text(json.dumps(results, indent=2))
    for r in results:
        print(json.dumps(summary(r), indent=2), flush=True)
    failed = []
    for r in results:
        bad = [k for k, v in r["checks"].items() if not v]
        print(f"  {r['set']:>8} {r['variant']:>8}: mspt {r.get('mspt_median')} "
              f"(p90 {r.get('mspt_p90')}) failed {bad}")
        if bad and not r.get("informational"):
            failed.append(f"{r['set']}/{r['variant']}")
    if failed:
        print("FAILED: " + ", ".join(failed), flush=True)
        return 1
    print("all sets and variants passed", flush=True)
    return 0


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--workdir", default="build/stability-smoke")
    p.add_argument("--results", default="build/stability-smoke-results")
    p.add_argument("--java", default=shutil.which("java") or "java")
    p.add_argument("--mc", default="1.20.1")
    p.add_argument("--loader")
    p.add_argument("--fabric-api")
    p.add_argument("--architectury")
    p.add_argument("--mod-jar", required=True)
    p.add_argument("--carpet")
    p.add_argument("--set", action="append", default=[],
                   help="label=slug,slug,... Modrinth mods added to both variants ('plain=' for none)")
    p.add_argument("--informational", default="")
    p.add_argument("--variants", default="vanilla,mod")
    p.add_argument("--seed", default="20260316")
    p.add_argument("--wither-seconds", type=int, default=90)
    p.add_argument("--sculk-seconds", type=int, default=120)
    p.add_argument("--village-seconds", type=int, default=240)
    p.add_argument("--villages", type=int, default=0, help="only this many villages at once, "
                   "--village-rounds times, to see how often a villager finds no job")
    p.add_argument("--village-rounds", type=int, default=4)
    p.add_argument("--techreborn-seconds", type=int, default=60)
    p.add_argument("--sample-every", type=int, default=3)
    p.add_argument("--rejoin-seconds", type=int, default=150)
    p.add_argument("--kill-rounds", type=int, default=1,
                   help="how many times the four hard kills are repeated")
    p.add_argument("--kills-only", action="store_true",
                   help="skip every phase but the hard kills (to repeat those many times)")
    p.add_argument("--start-timeout", type=int, default=900)
    p.add_argument("--worker-threads", type=int, default=0)
    p.add_argument("--xmx", default="5G")
    p.add_argument("--tail", type=int, default=80)
    args = p.parse_args()
    args.java = str(Path(args.java).resolve()) if os.sep in args.java else args.java
    args.property = []
    args.players = True
    args.server_class = ps.Server
    missing = [o for o in ("loader", "fabric_api", "architectury", "carpet") if not getattr(args, o)]
    if missing:
        p.error("needed: " + ", ".join(
            "--" + m.replace("_", "-") for m in missing))
    base, base_mods = ps.prepare_base(args)
    args.launcher_path = base / "fabric-server-launch.jar"
    args.files_from = base / "server-cache"
    args.pack_format = es.data_pack_format(args.files_from)
    found, missing, log = [], [], []
    ms.resolve("fabric-api", args.mc, set(), found, missing, log)
    if found:
        newest = ps.fetch(found[0]["url"], base / "modrinth" / found[0]["file"])
        base_mods = [m for m in base_mods if not Path(m).name.startswith("fabric-api-")]
        base_mods.append(newest)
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
        dropped = []
        if jars:
            margs = argparse.Namespace(**vars(args))
            jars, dropped = ms.usable_jars(margs, base, list(base_mods), jars, label)
        resolution[label] = {"mods": log, "missing": missing, "dropped": dropped}
        for name in args.variants.split(","):
            mods = list(base_mods) + [Path(args.carpet)] + jars
            if "mod" in name:
                mods.append(Path(args.mod_jar))
            r = run_variant(name, args, base, mods, label)
            r["informational"] = label in informational
            results.append(r)
    return report(args, results, resolution)


if __name__ == "__main__":
    sys.exit(main())
