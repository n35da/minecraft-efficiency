#!/usr/bin/env python3
"""Edge cases with a whole modpack (Homestead with Distant Horizons and MCA Reborn), each run
without and with Tessellate:

  kills     the server is killed in the middle of saves while hoppers have just filled Sophisticated
            Storage, Sophisticated Backpacks and Create containers; nothing may double or go missing
  groups    groups of players meet and split again and again, so regions merge and split
  dims      players, mobs and portals busy in the Overworld, the Nether and the End at once
  trains    Create trains run to and fro between two areas while the land between them, and with it
            the region border, comes and goes, then a restart
  backpacks players wear Sophisticated Backpacks that pick up and pull in items, then a restart
  claims    creepers and TNT go off in land claimed with Open Parties and Claims, and beside it
  families  MCA villagers marry, have children, die and move between villages, then a restart

What the containers and MCA's records hold is read from the saved files, not asked from the server.
Stdlib only; shares its helpers with the other smoke tests.
"""
import argparse
import gzip
import json
import os
import re
import shutil
import struct
import subprocess
import sys
import time
import zipfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import edge_smoke as es  # noqa: E402
import modded_smoke as ms  # noqa: E402
import pause_smoke as ps  # noqa: E402

Y = es.Y
AREAS = [(1504, 0), (0, 1504), (-1504, -1504), (1504, 1504)]
FILLED = r"(?i)filled|could not|no blocks|too many|not loaded"
DONE = r"Done \(\d"


# ---------------------------------------------------------------- shared

def area(server, x, z, mobs, tag, kinds=("cow", "sheep", "pig")):
    """A closed box that stays loaded, with mobs that nothing can kill, so they can be counted."""
    server.command(f"forceload add {x - 32} {z - 32} {x + 31} {z + 31}",
                   r"(?i)marked|forceload|chunks", 300)
    wait_loaded(server, [(x, z)])
    es.build_platform(server, x, z, True)
    for i in range(mobs):
        server.send(f"summon minecraft:{kinds[i % len(kinds)]} {x - 28 + (i % 15) * 4} {Y + 1} "
                    f"{z - 28 + (i // 15) * 4} "
                    f"{{Tags:[\"{tag}\"],PersistenceRequired:1b,Invulnerable:1b}}")


def wait_loaded(server, spots, dim="minecraft:overworld", timeout=300):
    end = time.time() + timeout
    left = [(x + dx, z + dz) for x, z in spots for dx in (-32, 31) for dz in (-32, 31)]
    while left and time.time() < end and server.alive():
        left = [p for p in left if not es.test(server, f"loaded {p[0]} {Y} {p[1]}", dim)]
        if left:
            time.sleep(2)
    return not left


def make_land(server, x1, z1, x2, z2):
    """Generates land in squares before the test, so that no player is sent where the server must
    first make it: a teleport there stands the whole server still, with or without the mod."""
    for x in range(x1, x2, 256):
        for z in range(z1, z2, 256):
            box = f"{x} {z} {min(x + 255, x2 - 1)} {min(z + 255, z2 - 1)}"
            server.command(f"forceload add {box}", r"(?i)marked|forceload|chunks", 300)
            probes = [(min(x + 32 + 64 * i, x2 - 32), min(z + 32 + 64 * j, z2 - 32))
                      for i in range(4) for j in range(4)]
            wait_loaded(server, sorted(set(probes)), timeout=600)
            server.command(f"forceload remove {box}", r"(?i)unmarked|removed|forceload|chunks", 60)


def pregenerate(server, spots, radius=192):
    """The same with the pack's own Chunky, for land in any dimension: it asks for the land without
    waiting for it, where a forceload of new land in the Nether stood the server still for good."""
    made = 0
    for dim, x, z in spots:
        log = Path(server.log.name)
        before = len(re.findall(r"Task finished for", log.read_text(errors="replace")))
        server.command(f"chunky world {dim}", r"(?i)world", 30)
        server.command(f"chunky center {x} {z}", r"(?i)center", 30)
        server.command(f"chunky radius {radius}", r"(?i)radius", 30)
        server.command("chunky start", r"(?i)task started|started|already", 60)
        end = time.time() + 900
        while time.time() < end and server.alive():
            time.sleep(3)
            server.log.flush()
            if len(re.findall(r"Task finished for", log.read_text(errors="replace"))) > before:
                made += 1
                break
    return made


def save(server):
    return server.command("save-all flush", r"Saved the game", 300) is not None


def players(server, spots, per_spot, prefix, dim="minecraft:overworld"):
    names = []
    for i, (x, z) in enumerate(spots):
        for j in range(per_spot):
            name = f"{prefix}{i}{j}"
            if es.spawn_player(server, name, x + j * 2, Y + 2, z, dim, "creative"):
                es.armour(server, name)
                names.append(name)
    return names


def regions(server):
    line = server.command("tessellate regions", r"total: \d+ region", 30)
    m = re.search(r"total: (\d+) region", line or "")
    return int(m.group(1)) if m else None


def sample(server, data, name):
    """One look at the server: its tick time, and how many regions it has with the mod."""
    answered = es.mspt(server, data)
    if answered and name == "mod":
        data.setdefault("regions", []).append(regions(server))
    return answered


def restart(server, args, work, out, data, label):
    """Stops the server and starts it again on the same world."""
    data["checks"][f"stopped_before_{label}"] = es.stop(server, args, out, label)
    server.log.close()
    server = ps.Server(args.java, work, out / f"console-{label}.log", args.xmx)
    data["checks"][f"started_after_{label}"] = server.wait_for(DONE, args.start_timeout) is not None
    return server


# ---------------------------------------------------------------- kills

# Each rig is a chest over a hopper over one of these. Items that recipes leave alone.
RIGS = {
    "barrel": "minecraft:barrel",
    "sophisticated barrel": "sophisticatedstorage:barrel",
    "sophisticated chest": "sophisticatedstorage:chest",
    "sophisticated shulker box": "sophisticatedstorage:shulker_box",
    "backpack": "sophisticatedbackpacks:backpack{backpackData:{"
                "id:\"sophisticatedbackpacks:backpack\",Count:1b}}",
    "create vault": "create:item_vault",
    "create basin": "create:basin",
}
# Filled from a hopper in the chunk beside: nothing but the container itself says that its chunk
# changed and has to be saved. One in each chunk.
BESIDE = {
    "sophisticated barrel beside": ("sophisticatedstorage:barrel", -14),
    "sophisticated chest beside": ("sophisticatedstorage:chest", 2),
    "barrel beside": ("minecraft:barrel", 18),
}
ITEMS = ["minecraft:" + i for i in (
    "cobblestone", "dirt", "oak_planks", "glass", "brick", "coal", "iron_ingot", "gold_ingot",
    "redstone", "lapis_lazuli", "flint", "string")]
AMOUNT = 16
KILLS = (("save", 0.0), ("save", 0.5), ("save", 2.0), ("nosave", 0.0))


def rig_places():
    """Where each rig's chest and hopper stand."""
    places = {}
    for a, (x, z) in enumerate(AREAS):
        places.update({(a, kind): (x - 12 + 4 * i, z) for i, kind in enumerate(RIGS)})
        places.update({(a, kind): (x + 15, z + dz) for kind, (_, dz) in BESIDE.items()})
    return places


def rig_blocks(kind, x, z):
    """The blocks of a rig as (position, block), the container that is filled first."""
    chest = ((x, Y + 3, z), "minecraft:chest")
    if kind in BESIDE:
        return [((x + 1, Y + 2, z), BESIDE[kind][0]),
                ((x, Y + 2, z), "minecraft:hopper[facing=east]"), chest]
    return [((x, Y + 1, z), RIGS[kind]), ((x, Y + 2, z), "minecraft:hopper[facing=down]"), chest]


def count_items(tag, into):
    """Adds up every item stack anywhere inside an NBT value."""
    if isinstance(tag, dict):
        if isinstance(tag.get("id"), str) and "Count" in tag:
            into[tag["id"]] = into.get(tag["id"], 0) + tag["Count"]
        for value in tag.values():
            count_items(value, into)
    elif isinstance(tag, list):
        for value in tag:
            count_items(value, into)
    return into


def find_dicts(tag, keys):
    if isinstance(tag, dict):
        if all(k in tag for k in keys):
            yield tag
        for value in tag.values():
            yield from find_dicts(value, keys)
    elif isinstance(tag, list):
        for value in tag:
            yield from find_dicts(value, keys)


def read_dat(path):
    raw = path.read_bytes()
    return es.read_nbt(gzip.decompress(raw) if raw[:2] == b"\x1f\x8b" else raw)


def stored_items(world):
    """What each rig holds on disk: {rig: {"chunk": {item: n}, "file": {item: n}}}. A backpack's
    own items are in a file of the world's data folder, everything else is in the chunk."""
    contents = {}
    for dat in (world / "data").glob("sophisticated*.dat"):
        for entry in find_dicts(read_dat(dat), ("uuid", "contents")):
            contents[tuple(entry["uuid"])] = entry["contents"]
    places = rig_places()
    wanted = {}
    for rig, (x, z) in places.items():
        for at, _ in rig_blocks(rig[1], x, z):
            wanted[at] = rig
    out = {rig: {"chunk": {}, "file": {}} for rig in places}
    chunks = {(x >> 4, z >> 4) for x, _, z in wanted}
    for rx, rz in {(cx >> 5, cz >> 5) for cx, cz in chunks}:
        for cx, cz, nbt in es.region_chunks(world / "region" / f"r.{rx}.{rz}.mca"):
            if (cx, cz) not in chunks:
                continue
            for be in nbt.get("block_entities", []):
                rig = wanted.get((be.get("x"), be.get("y"), be.get("z")))
                if rig is None:
                    continue
                inner = {k: v for k, v in be.items() if k not in ("id", "x", "y", "z")}
                count_items(inner, out[rig]["chunk"])
                for ref in find_dicts(inner, ("contentsUuid",)):
                    count_items(contents.get(tuple(ref["contentsUuid"]), {}), out[rig]["file"])
    return out


def total(stored, item):
    return stored["chunk"].get(item, 0) + stored["file"].get(item, 0)


def fill_rigs(server, item, timeout=240):
    """Puts AMOUNT of item into every rig's chest and waits until the hoppers have moved it on."""
    places = list(rig_places().values())
    for x, z in places:
        server.send(f"data merge block {x} {Y + 3} {z} "
                    f"{{Items:[{{Slot:0b,id:\"{item}\",Count:{AMOUNT}b}}]}}")
    time.sleep(8)
    end = time.time() + timeout
    while places and time.time() < end and server.alive():
        places = [(x, z) for x, z in places
                  if es.item_count(server, x, Y + 3, z) or es.item_count(server, x, Y + 2, z)]
        time.sleep(1)
    time.sleep(1)
    return not places


def check_kill(before, after, item, kinds):
    """What is wrong after a kill. An item from an earlier round must all still be there; the
    newest must be all there or not at all. A backpack's file and its chunk, or two chunks side by
    side, are saved one after the other, so a kill in between can part them in vanilla too: that is
    only counted."""
    wrong, parted = [], 0
    for rig in rig_places():
        if rig[1] not in kinds:
            continue
        for old in ITEMS:
            had, has = total(before[rig], old), total(after[rig], old)
            if old == item:
                fine = has in (0, AMOUNT)
            else:
                fine = has == had
            if fine:
                continue
            if old == item and (rig[1] in BESIDE or rig[1] == "backpack") and has <= 2 * AMOUNT:
                parted += 1
            else:
                wrong.append({"rig": rig, "item": old, "had": had, "has": after[rig]})
    return wrong, parted


def case_kills(server, args, work, out, data, name):
    checks = data["checks"]
    for x, z in AREAS:
        area(server, x, z, 40, "hekeep")
    bad = []
    for (_, kind), (x, z) in rig_places().items():
        for (bx, by, bz), block in rig_blocks(kind, x, z):
            line = server.command(f"setblock {bx} {by} {bz} {block}",
                                  r"(?i)changed the block|could not|unknown|expected|invalid", 30)
            if "changed the block" not in (line or "").lower():
                bad.append(line)
    data["not_placed"] = bad[:5]
    checks["rigs_placed"] = not bad
    time.sleep(3)
    data["kept_mobs"] = es.count(server, "@e[tag=hekeep]")
    checks["first_fill"] = fill_rigs(server, ITEMS[0])
    save(server)
    before = stored_items(work / "world")
    kinds = [k for k in (*RIGS, *BESIDE) if all(
        total(before[(a, k)], ITEMS[0]) == AMOUNT for a in range(len(AREAS)))]
    data["usable"] = kinds
    print(f"  {name}: kinds that took the items: {kinds}", flush=True)
    for rig, stored in before.items():
        if rig[1] not in kinds:
            print(f"  {name}: {rig} holds {stored}", flush=True)
    checks["every_kind_usable"] = len(kinds) == len(RIGS) + len(BESIDE)
    rounds = []
    for n in range(args.kills):
        how, delay = KILLS[n % len(KILLS)]
        item = ITEMS[1 + n]
        filled = fill_rigs(server, item)
        if how == "save":
            server.send("save-all flush")
            server.wait_for(r"(?i)saving the game", 60)
            time.sleep(delay)
        server.proc.kill()
        server.proc.wait()
        server.log.close()
        server = ps.Server(args.java, work, out / f"console-kill{n}.log", args.xmx)
        started = server.wait_for(DONE, args.start_timeout) is not None
        checks[f"opens_after_kill_{n}"] = started
        if not started:
            break
        loaded = wait_loaded(server, AREAS)
        time.sleep(20)  # entities load a moment after their chunks
        mobs = es.count(server, "@e[tag=hekeep]")
        checks[f"saved_after_kill_{n}"] = save(server)
        after = stored_items(work / "world")
        wrong, parted = check_kill(before, after, item, kinds)
        kept = sum(total(after[r], item) == AMOUNT for r in after if r[1] in kinds)
        rounds.append({"how": how, "delay": delay, "filled": filled, "loaded": loaded,
                       "newest_kept": kept, "parted": parted, "wrong": wrong[:20],
                       "mobs": mobs})
        print(f"  {name}: kill {n} {json.dumps(rounds[-1])[:1500]}", flush=True)
        checks[f"items_right_after_kill_{n}"] = not wrong
        checks[f"mobs_right_after_kill_{n}"] = mobs == data["kept_mobs"]
        before = after
        sample(server, data, name)
    data["kills"] = rounds
    data["facts"] = {"rounds": len(rounds), "parted": sum(r["parted"] for r in rounds),
                     "wrong": sum(len(r["wrong"]) for r in rounds)}
    return server


# ---------------------------------------------------------------- backpacks

def nbt_bytes(value):
    """(type, bytes) of a Python value as NBT: int arrays as tuples, bytes as (value, "b")."""
    if isinstance(value, dict):
        out = b""
        for key, inner in value.items():
            kind, raw = nbt_bytes(inner)
            out += bytes([kind]) + struct.pack(">H", len(key)) + key.encode() + raw
        return 10, out + b"\0"
    if isinstance(value, tuple) and value[1:] == ("b",):
        return 1, struct.pack(">b", value[0])
    if isinstance(value, tuple):
        return 11, struct.pack(f">i{len(value)}i", len(value), *value)
    if isinstance(value, list):
        raws = [nbt_bytes(v) for v in value]
        return 9, struct.pack(">bi", raws[0][0] if raws else 0, len(raws)) + b"".join(
            r for _, r in raws)
    if isinstance(value, str):
        return 8, struct.pack(">H", len(value)) + value.encode()
    return 3, struct.pack(">i", value)


WORN = {"pickup": "sophisticatedbackpacks:pickup_upgrade",
        "magnet": "sophisticatedbackpacks:magnet_upgrade"}


def case_backpacks(server, args, work, out, data, name):
    """Players wear backpacks that pick up or pull in what lies about; then a restart."""
    checks = data["checks"]
    for x, z in AREAS:
        area(server, x, z, 20, "hepack")
    save(server)
    checks["stopped_for_upgrades"] = es.stop(server, args, out, "upgrades")
    server.log.close()
    # The upgrades are written into the backpacks' file, because no command can put them there.
    wearers = {}
    for a, (x, z) in enumerate(AREAS):
        for j, kind in enumerate(WORN):
            wearers[f"tq_he{kind[0]}{a}"] = (kind, x - 20 + 30 * j, z + 10 - 20 * j, (77, a, j, 5))
    packs = [{"uuid": uuid, "contents": {"upgradeInventory": {"Size": 1, "Items": [
        {"Slot": 0, "id": WORN[kind], "Count": (1, "b")}]}}}
        for kind, _, _, uuid in wearers.values()]
    file = work / "world" / "data" / "sophisticatedbackpacks.dat"
    kind, raw = nbt_bytes({"data": {"backpackContents": packs, "accessLogRecords": []},
                           "DataVersion": 3465})
    file.write_bytes(gzip.compress(bytes([kind]) + b"\0\0" + raw))
    server = ps.Server(args.java, work, out / "console-upgrades.log", args.xmx)
    checks["started_with_upgrades"] = server.wait_for(DONE, args.start_timeout) is not None
    wait_loaded(server, AREAS)
    for who, (kind, x, z, uuid) in wearers.items():
        es.spawn_player(server, who, x, Y + 1, z, "minecraft:overworld", "survival")
        server.send(f"item replace entity {who} armor.chest with sophisticatedbackpacks:backpack"
                    "{contentsUuid:[I;%d,%d,%d,%d],inventorySlots:27,upgradeSlots:1}" % uuid)
    time.sleep(5)
    rounds = len(ITEMS)
    for item in ITEMS:
        for kind, x, z, _ in wearers.values():
            # The magnet has to pull; the other lies at the player's feet.
            server.send(f"summon item {x + (3 if kind == 'magnet' else 0)} {Y + 1} {z} "
                        f"{{PickupDelay:20,Item:{{id:\"{item}\",Count:{AMOUNT}b}}}}")
        time.sleep(4)
        sample(server, data, name)
    time.sleep(10)
    left = es.count(server, "@e[type=item]")

    def packed():
        stored = {}
        for entry in find_dicts(read_dat(file), ("uuid", "contents")):
            stored[tuple(entry["uuid"])] = count_items(entry["contents"].get("inventory", {}), {})
        return {who: [sum((stored.get(w[3]) or {}).get(i, 0) for i in ITEMS),
                      (stored.get(w[3]) or {})] for who, w in wearers.items()}

    def carried():
        found = {}
        for dat in (work / "world" / "playerdata").glob("*.dat"):
            into = count_items(read_dat(dat).get("Inventory", []), {})
            for i in ITEMS:
                found[i] = found.get(i, 0) + into.get(i, 0)
        return sum(found.values())

    checks["saved"] = save(server)
    time.sleep(2)
    first, pockets = packed(), carried()
    want = rounds * AMOUNT
    data["facts"] = {"wanted_each": want, "packed": {w: n for w, (n, _) in first.items()},
                     "in_pockets": pockets, "left_lying": left}
    print(f"  {name}: {json.dumps(data['facts'])}", flush=True)
    checks["every_backpack_full"] = all(n == want for n, _ in first.values())
    checks["nothing_lost"] = sum(n for n, _ in first.values()) + pockets == want * len(wearers) \
        or bool(left)
    server = restart(server, args, work, out, data, "restart")
    time.sleep(20)
    checks["saved_again"] = save(server)
    time.sleep(2)
    checks["same_after_restart"] = packed() == first
    return server


# ---------------------------------------------------------------- claims

def case_claims(server, args, work, out, data, name):
    """Creepers and TNT in land that a player claimed, beside land that nobody did."""
    checks = data["checks"]
    lost = {"claimed": 0, "open": 0}
    spots = {}
    for a, (x, z) in enumerate(AREAS):
        area(server, x, z, 20, "heclaim")
        who = f"tq_hec{a}"
        es.spawn_player(server, who, x + 8, Y + 1, z + 8, "minecraft:overworld", "creative")
        spots[(x, z)] = "claimed" if a % 2 == 0 else "open"
        if spots[(x, z)] == "claimed":
            answer = tell_helper(server, f"as {who} oclaims claim", "ran for")
            print(f"  {name}: {who}: {answer}", flush=True)
        server.send(f"tp {who} {x - 25} {Y + 1} {z - 25}")
    time.sleep(3)
    rounds = 12
    for n in range(rounds):
        for x, z in spots:
            box = f"{x + 5} {Y + 1} {z + 5} {x + 11} {Y + 1} {z + 11}"
            server.send(f"fill {box} minecraft:dirt")
            if n % 2:
                server.send(f"summon tnt {x + 8} {Y + 2} {z + 8} {{Fuse:30}}")
            else:
                server.send(f"summon creeper {x + 8} {Y + 2} {z + 8} {{ignited:1b,Fuse:30}}")
        time.sleep(5)
        for (x, z), kind in spots.items():
            box = f"{x + 5} {Y + 1} {z + 5} {x + 11} {Y + 1} {z + 11}"
            line = server.command(f"fill {box} minecraft:dirt keep", FILLED, 30) or ""
            found = re.search(r"filled (\d+)", line)
            lost[kind] += int(found.group(1)) if found else 0
        sample(server, data, name)
    data["facts"] = {"rounds": rounds, "blocks_lost": lost}
    save(server)
    data["facts"]["claim_files"] = [
        f"{f.relative_to(work)} {f.stat().st_size}" for f in (work / "world").rglob("*")
        if f.is_file() and "claims" in str(f.relative_to(work))][:20]
    checks["claims_hold"] = lost["claimed"] == 0
    checks["open_land_breaks"] = lost["open"] > 0
    return server


# ---------------------------------------------------------------- groups

HOMES = [(-320, -320), (320, -320), (-320, 320), (320, 320)]


def case_groups(server, args, work, out, data, name):
    checks = data["checks"]
    make_land(server, -352, -352, 352, 352)
    for x, z in [*HOMES, (0, 0)]:
        area(server, x, z, 45, "hegroup")
    names = players(server, HOMES, 3, "he_g")
    checks["players_joined"] = len(names) == 3 * len(HOMES)
    time.sleep(10)
    before = es.count(server, "@e[tag=hegroup]")
    answered, meetings = True, 0
    steps = 12
    end = time.time() + args.seconds
    while answered and time.time() < end and server.alive():
        # All four meet in the middle, then two and two, then everyone is home again.
        targets = [(0, 0)] * 4 if meetings % 2 == 0 else [(0, -320), (0, -320), (0, 320), (0, 320)]
        path = [k / steps for k in range(1, steps + 1)]
        for part in [*path, *([1] * 4), *reversed(path), 0, 0, 0]:
            for g, ((hx, hz), (tx, tz)) in enumerate(zip(HOMES, targets)):
                x, z = hx + (tx - hx) * part, hz + (tz - hz) * part
                for j in range(3):
                    server.send(f"tp he_g{g}{j} {x + 3 * j:.1f} {Y + 8} {z + 2 * g:.1f}")
            time.sleep(0.7)
            if part in (0, 1):
                answered = sample(server, data, name)
                if not answered:
                    break
        meetings += 1
    checks["answers_while_moving"] = answered and server.alive()
    data["facts"] = {"meetings": meetings, "mobs_before": before}
    if not checks["answers_while_moving"]:
        es.hang_dump(server, args, out, name)
        return server
    data["facts"]["mobs_after"] = es.count(server, "@e[tag=hegroup]")
    checks["no_mob_lost_or_doubled"] = data["facts"]["mobs_after"] == before
    if name == "mod":
        seen = [r for r in data.get("regions", []) if r]
        data["facts"]["regions"] = [min(seen), max(seen)] if seen else None
        checks["regions_merged_and_split"] = bool(seen) and max(seen) > min(seen)
    save(server)
    server = restart(server, args, work, out, data, "restart")
    wait_loaded(server, [*HOMES, (0, 0)])
    time.sleep(20)
    data["facts"]["mobs_after_restart"] = es.count(server, "@e[tag=hegroup]")
    checks["same_mobs_after_restart"] = data["facts"]["mobs_after_restart"] == before
    return server


# ---------------------------------------------------------------- dims

DIM_SPOTS = {"minecraft:overworld": [(1504, 0), (0, 1504)],
             "minecraft:the_nether": [(480, 480), (-480, 480)],
             "minecraft:the_end": [(1008, 1008), (-1008, 1008)]}


def box_in(server, dim, x, z):
    """A closed box at the same height in any dimension (the Nether's roof is at 128)."""
    y = Y if dim != "minecraft:the_nether" else 60
    pre = f"execute in {dim} run"
    server.command(f"{pre} forceload add {x - 24} {z - 24} {x + 23} {z + 23}",
                   r"(?i)marked|forceload|chunks", 300)
    end = time.time() + 300
    while time.time() < end and not es.test(server, f"loaded {x - 24} {y} {z - 24}", dim):
        time.sleep(2)
    server.command(f"{pre} fill {x - 20} {y} {z - 20} {x + 20} {y + 6} {z + 20} "
                   "minecraft:glass hollow", FILLED, 60)
    server.command(f"{pre} fill {x - 20} {y} {z - 20} {x + 20} {y} {z + 20} minecraft:stone",
                   FILLED, 60)
    for i in range(30):
        server.send(f"{pre} summon minecraft:{('cow', 'sheep', 'pig')[i % 3]} "
                    f"{x - 15 + i} {y + 1} {z - 10} "
                    "{Tags:[\"hedim\"],PersistenceRequired:1b,Invulnerable:1b}")
    return y


def case_dims(server, args, work, out, data, name):
    checks = data["checks"]
    px, pz = es.ZONES["portal"]
    land = [(d, x, z) for d, spots in DIM_SPOTS.items() for x, z in spots]
    land += [("minecraft:overworld", px, pz), ("minecraft:the_nether", *es.NETHER_DEST),
             ("minecraft:the_end", 50, 0)]
    checks["land_made"] = pregenerate(server, land) == len(land)
    heights = {(d, x, z): box_in(server, d, x, z) for d, spots in DIM_SPOTS.items()
               for x, z in spots}
    server.command(f"forceload add {px - 32} {pz - 32} {px + 31} {pz + 31}",
                   r"(?i)marked|forceload|chunks", 300)
    wait_loaded(server, [(px, pz)])
    es.build_platform(server, px, pz, True)
    # Where the end portal leads: no player stays there, and what is not loaded is not counted.
    server.command("execute in minecraft:the_end run forceload add 88 -12 112 12",
                   r"(?i)marked|forceload|chunks", 300)
    es.build_portals(server, data)
    spots = list(heights.items())
    names = []
    for i, ((dim, x, z), y) in enumerate(spots):
        for j in range(2):
            n = f"he_d{i}{j}"
            if es.spawn_player(server, n, x + 4 * j, y + 2, z, dim, "creative"):
                es.armour(server, n)
                names.append(n)
    checks["players_joined"] = len(names) == 2 * len(spots)
    time.sleep(10)
    before = es.count(server, "@e[tag=hedim]")
    answered, turn = True, 0
    end = time.time() + args.seconds
    while answered and time.time() < end and server.alive():
        turn += 1
        for i in range(len(spots)):
            (dim, x, z), y = spots[(i + turn) % len(spots)]
            # One of each pair stays for a turn longer, so a dimension is never empty.
            server.send(f"execute in {dim} run tp he_d{i}{turn % 2} {x} {y + 2} {z + 5}")
            (fdim, fx, fz), fy = spots[i]
            server.send(f"execute in {fdim} positioned {fx} {fy} {fz} as "
                        f"@e[tag=hedim,distance=..40,limit=4,sort=random] in {dim} "
                        f"run tp @s {x - 5} {y + 1} {z + 8}")
        for _ in range(3):
            answered = answered and sample(server, data, name)
            time.sleep(3)
    checks["answers_while_busy"] = answered and server.alive()
    data["facts"] = {"turns": turn, "mobs_before": before}
    if not checks["answers_while_busy"]:
        es.hang_dump(server, args, out, name)
        return server

    def state():
        return {"mobs": es.count(server, "@e[tag=hedim]"),
                "through_end_portal": es.count(server, "@e[tag=edgeend]")}
    time.sleep(5)
    after = state()
    data["facts"].update(after)
    checks["no_mob_lost_or_doubled"] = after["mobs"] == before
    checks["portal_stands_kept"] = after["through_end_portal"] == 10
    save(server)
    server = restart(server, args, work, out, data, "restart")
    wait_loaded(server, [(px, pz)])
    time.sleep(40)
    again = state()
    data["facts"]["after_restart"] = again
    # Nothing keeps the End's arrival platform loaded after a restart, so only the mobs count.
    checks["same_mobs_after_restart"] = again["mobs"] == after["mobs"]
    return server


# ---------------------------------------------------------------- families

NIL = (0, 0, 0, 0)


def uuid_of(text):
    """The four ints of a UUID written as text."""
    h = text.replace("-", "")
    parts = [int(h[i:i + 8], 16) for i in range(0, 32, 8)]
    return tuple(p - (1 << 32) if p >= 1 << 31 else p for p in parts)


def family_records(world):
    """MCA's family tree and villages as they are on disk."""
    people = {}
    tree = read_dat(world / "data" / "MCA-FamilyTree.dat").get("data", {})
    for key, node in tree.items():
        if not isinstance(node, dict) or "marriageState" not in node:
            continue
        people[uuid_of(key)] = {
            "father": tuple(node["father"]), "mother": tuple(node["mother"]),
            "partner": tuple(node["spouse"]), "dead": bool(node["isDeceased"]),
            "children": sorted(tuple(c["uuid"]) for c in node.get("children", []))}
    villages = read_dat(world / "data" / "mca_villages.dat").get("data", {}).get("villages", [])
    homes = [sorted(uuid_of(u) for u in v.get("residentNames", {})) for v in villages]
    return people, homes


def family_faults(people, homes, alive):
    """What does not fit together in the records. alive: the UUIDs of the loaded villagers."""
    faults = []
    for who, node in people.items():
        for parent in ("father", "mother"):
            p = people.get(node[parent])
            if node[parent] != NIL and (p is None or who not in p["children"]):
                faults.append(f"{parent} does not know a child")
        for child in node["children"]:
            c = people.get(child)
            if c is None or who not in (c["father"], c["mother"]):
                faults.append("child does not know a parent")
        mate = people.get(node["partner"])
        if node["partner"] != NIL and not node["dead"] and (
                mate is None or (mate["partner"] != who and not mate["dead"])):
            faults.append("partner is not married back")
    living = [u for home in homes for u in home]
    faults += ["in two villages"] * (len(living) - len(set(living)))
    faults += ["dead but still a resident" for u in set(living) if people.get(u, {}).get("dead")]
    faults += ["alive but not in the family tree" for u in alive if u not in people]
    faults += ["alive but recorded as dead" for u in alive if people.get(u, {}).get("dead")]
    faults += ["the same villager twice"] * (len(alive) - len(set(alive)))
    return faults


def villagers_on_disk(world):
    """The UUIDs of all MCA villagers in the saved entity files."""
    out = []
    for mca in (world / "entities").glob("*.mca"):
        for _, _, nbt in es.region_chunks(mca):
            out += [tuple(e["UUID"]) for e in nbt.get("Entities", [])
                    if re.fullmatch(r"mca:(fe)?male_villager", e.get("id", ""))]
    return out


def case_families(server, args, work, out, data, name):
    checks = data["checks"]
    for x, z in AREAS:
        area(server, x, z, 20, "hefam")
        ms.build_village(server, x, z, Y)
        for i in range(8):
            kind = ("male", "female")[i % 2]
            server.send(f"summon mca:{kind}_villager {x - 6 + i} {Y + 1} {z + 4} "
                        "{Tags:[\"hevil\"],PersistenceRequired:1b}")
    names = players(server, AREAS, 1, "he_f")
    checks["players_joined"] = len(names) == len(AREAS)
    time.sleep(5)
    settlers = es.count(server, "@e[tag=hevil]")
    answered, killed, moved = True, 0, 0
    end = time.time() + args.seconds
    turn = 0
    while answered and time.time() < end and server.alive():
        turn += 1
        if turn == 5:  # once families have begun
            data["villages"] = ms.village_lines(server, out)
        if turn % 6 == 0:  # two deaths, and a villager of each village moves to the next
            for x, z in AREAS[turn // 6 % 2::2]:
                near = f"x={x - 32},y=0,z={z - 32},dx=63,dy=319,dz=63"
                if server.command(f"kill @e[tag=hevil,{near},limit=1,sort=random]",
                                  r"(?i)killed|no entity", 20):
                    killed += 1
            for k, (x, z) in enumerate(AREAS):
                tx, tz = AREAS[(k + 1) % len(AREAS)]
                near = f"x={x - 32},y=0,z={z - 32},dx=63,dy=319,dz=63"
                server.send(f"tp @e[type=mca:female_villager,{near},limit=1,sort=random] "
                            f"{tx} {Y + 1} {tz + 6}")
                moved += 1
        for _ in range(2):
            answered = answered and sample(server, data, name)
            time.sleep(4)
    checks["answers_while_living"] = answered and server.alive()
    if not checks["answers_while_living"]:
        es.hang_dump(server, args, out, name)
        return server

    def look():
        checks.setdefault("saved", True)
        checks["saved"] &= save(server)
        time.sleep(2)
        people, homes = family_records(work / "world")
        alive = villagers_on_disk(work / "world")
        return people, homes, alive, family_faults(people, homes, alive)

    people, homes, alive, faults = look()
    data["facts"] = {
        "settlers": settlers, "villages": len(homes), "residents": [len(h) for h in homes],
        "alive": len(alive), "born": sum(n["father"] != NIL for n in people.values()),
        "couples": sum(n["partner"] != NIL for n in people.values()) // 2,
        "dead": sum(n["dead"] for n in people.values()), "killed": killed, "moved": moved,
        "faults": {f: faults.count(f) for f in sorted(set(faults))}}
    print(f"  {name}: {json.dumps(data['facts'])}", flush=True)
    checks["a_village_in_each_area"] = len(homes) >= len(AREAS)
    checks["children_born"] = data["facts"]["born"] > 0
    checks["records_fit_together"] = not faults
    server = restart(server, args, work, out, data, "restart")
    wait_loaded(server, AREAS)
    time.sleep(20)
    people2, _, alive2, faults2 = look()
    lost = [u for u in people if u not in people2]
    changed = [u for u, n in people.items() if u in people2 and (
        n["father"], n["mother"]) != (people2[u]["father"], people2[u]["mother"])]
    data["facts"]["after_restart"] = {
        "alive": len(alive2), "lost_people": len(lost), "changed_parents": len(changed),
        "faults": {f: faults2.count(f) for f in sorted(set(faults2))}}
    checks["family_tree_kept"] = not lost and not changed
    checks["nobody_lost_or_doubled"] = not (set(alive) - set(alive2)) and len(alive2) == len(
        set(alive2))
    checks["records_fit_after_restart"] = not faults2
    return server


# ---------------------------------------------------------------- trains

RAIL_X, RAIL_Z, RAIL_LENGTH, RAIL_Y = 2048, 2048, 640, Y + 12
RAILS = [RAIL_Z + 8 + 12 * k for k in range(4)]


def build_helper(args, mods, folder):
    """Compiles the small mod that assembles and drives the trains (see TrainHelper.java)."""
    folder.mkdir(parents=True, exist_ok=True)
    path = [*args.files_from.rglob("server-intermediary.jar"),
            *args.files_from.rglob("fabric-loader-*.jar"),
            *args.files_from.rglob("brigadier-*.jar")]
    api = next(m for m in mods if Path(m).name.startswith("fabric-api-"))
    with zipfile.ZipFile(api) as z:
        for name in z.namelist():
            if re.match(r"META-INF/jars/fabric-(api-base|lifecycle-events)[^/]*\.jar$", name):
                inner = folder / Path(name).name
                inner.write_bytes(z.read(name))
                path.append(inner)
    source = Path(__file__).resolve().parent / "train-helper" / "TrainHelper.java"
    classes = folder / "classes"
    javac = Path(args.java).with_name("javac")
    subprocess.run([str(javac), "-d", str(classes), "-cp", os.pathsep.join(map(str, path)),
                    str(source)], check=True)
    jar = folder / "train-helper.jar"
    with zipfile.ZipFile(jar, "w") as z:
        z.writestr("fabric.mod.json", json.dumps({
            "schemaVersion": 1, "id": "train_helper", "version": "1",
            "entrypoints": {"main": ["TrainHelper"]}}))
        for c in classes.rglob("*.class"):
            z.write(c, c.relative_to(classes).as_posix())
    return jar


def tell_helper(server, line, answer, timeout=60):
    server.drain()
    part = server.cwd / "train-helper.part"
    part.write_text(line + "\n")
    os.replace(part, server.cwd / "train-helper.cmd")
    return server.wait_for(rf"train-helper: ({answer}|failed)", timeout) or ""


def train_reports(server):
    """What the helper says of every train: {id: {derailed, graph, turns, waiting, x}}."""
    server.drain()
    (server.cwd / "train-helper.cmd").write_text("report\n")
    out = {}
    end = time.time() + 30
    while time.time() < end:
        line = server.wait_for(r"train-helper: ", 10) or ""
        m = re.search(r"train (\S+) derailed (\w+) graph (\w+) turns (\d+) waiting (-?\d+) "
                      r"at \((-?[\d.]+)", line)
        if m:
            out[m.group(1)] = {"derailed": m.group(2) == "true", "graph": m.group(3) == "true",
                               "turns": int(m.group(4)), "waiting": int(m.group(5)),
                               "x": float(m.group(6))}
        if not line or "reported" in line or "failed" in line:
            break
    return out


def train_cargo(world):
    """The emeralds each saved train carries, as often as its data names them."""
    data = read_dat(world / "data" / "create_tracks.dat").get("data", {})
    out = []
    for train in data.get("Trains", []):
        items = {}
        count_items(train, items)
        out.append(items.get("minecraft:emerald", 0))
    return sorted(out)


def middle(server, action):
    server.command(f"forceload {action} {RAIL_X + 64} {RAIL_Z} {RAIL_X + RAIL_LENGTH - 65} "
                   f"{RAIL_Z + 63}", r"(?i)marked|unmarked|removed|forceload|chunks", 300)


def build_trains(server, checks, data):
    x0, y = RAIL_X, RAIL_Y
    ends = [(x0 + 32, RAIL_Z + 32), (x0 + RAIL_LENGTH - 32, RAIL_Z + 32)]
    for x, z in ends:
        area(server, x, z, 45, "herail")
    middle(server, "add")
    wait_loaded(server, [(x0 + 64 * i + 32, RAIL_Z + 32) for i in range(RAIL_LENGTH // 64)])
    for z in RAILS:
        for x in range(x0, x0 + RAIL_LENGTH, 128):
            server.command(f"fill {x} {y - 1} {z} {x + 127} {y - 1} {z} minecraft:stone", FILLED, 60)
            server.command(f"fill {x} {y} {z} {x + 127} {y} {z} create:track[shape=xo]", FILLED, 60)
    time.sleep(20)
    said = []
    for k, z in enumerate(RAILS):
        # The station looks along +x; the train stands on the rail right behind it.
        x = x0 + 8
        for block in (
                f"{x} {y} {z + 3} create:track_station"
                "{TargetTrack:{X:0,Y:0,Z:-3},TargetDirection:1b}",
                *[f"{x + 1 + i} {y + 2} {z} minecraft:slime_block" for i in range(6)],
                f"{x + 1} {y + 1} {z} create:small_bogey[axis=x]",
                f"{x + 6} {y + 1} {z} create:small_bogey[axis=x]",
                f"{x + 6} {y + 3} {z} create:controls[facing=east]",
                f"{x + 1} {y + 3} {z} create:controls[facing=west]",
                f"{x + 3} {y + 3} {z} minecraft:barrel"
                f"{{Items:[{{Slot:0b,id:\"minecraft:emerald\",Count:{10 + k}b}}]}}"):
            line = server.command(f"setblock {block}", r"(?i)changed the block|could not|unknown|"
                                  r"expected|invalid", 30)
            if "changed the block" not in (line or "").lower():
                said.append(f"{block}: {line}")
        time.sleep(4)
        said.append(tell_helper(server, f"assemble {x} {y} {z + 3}", "assembled"))
    data["built"] = said
    print("  " + "\n  ".join(said), flush=True)
    checks["trains_assembled"] = sum("assembled 1 " in l for l in said) == len(RAILS)


def case_trains(server, args, work, out, data, name):
    checks = data["checks"]
    build_trains(server, checks, data)
    if not checks["trains_assembled"]:
        return server
    mobs = es.count(server, "@e[tag=herail]")
    save(server)
    cargo = train_cargo(work / "world")
    tell_helper(server, "drive", "driving")
    end = time.time() + args.seconds
    answered, loaded, trouble, turn = True, True, [], 0
    while answered and time.time() < end and server.alive():
        turn += 1
        if turn % 3 == 0:  # the land between the two areas goes and comes back
            loaded = not loaded
            middle(server, "add" if loaded else "remove")
        for _ in range(3):
            answered = answered and sample(server, data, name)
            time.sleep(4)
        trains = train_reports(server)
        trouble += [f"turn {turn}: {t} {r}" for t, r in trains.items()
                    if r["derailed"] or not r["graph"]]
        if len(trains) != len(RAILS):
            trouble.append(f"turn {turn}: {len(trains)} trains")
    checks["answers_while_running"] = answered and server.alive()
    if not checks["answers_while_running"]:
        es.hang_dump(server, args, out, name)
        return server
    if not loaded:
        middle(server, "add")
    time.sleep(15)
    trains = train_reports(server)
    save(server)
    data["facts"] = {"turns": sorted(r["turns"] for r in trains.values()), "trouble": trouble[:10],
                     "cargo": cargo, "cargo_after": train_cargo(work / "world"),
                     "carriages": es.count(server, "@e[type=create:carriage_contraption]"),
                     "mobs": [mobs, es.count(server, "@e[tag=herail]")]}
    facts = data["facts"]
    checks["trains_ran"] = len(trains) == len(RAILS) and all(
        r["turns"] >= 2 for r in trains.values())
    checks["no_train_derailed_or_lost"] = not trouble
    checks["cargo_kept"] = bool(cargo) and all(cargo) and facts["cargo_after"] == cargo
    checks["one_carriage_each"] = facts["carriages"] == len(RAILS)
    checks["no_mob_lost_or_doubled"] = facts["mobs"][1] == mobs
    if name == "mod":
        seen = [r for r in data.get("regions", []) if r]
        facts["regions"] = [min(seen), max(seen)] if seen else None
        checks["regions_merged_and_split"] = bool(seen) and max(seen) > min(seen)
    server = restart(server, args, work, out, data, "restart")
    wait_loaded(server, [(RAIL_X + 64 * i + 32, RAIL_Z + 32) for i in range(RAIL_LENGTH // 64)])
    time.sleep(15)
    tell_helper(server, "drive", "driving")
    time.sleep(90)
    trains = train_reports(server)
    save(server)
    facts["after_restart"] = {
        "turns": sorted(r["turns"] for r in trains.values()),
        "derailed": sum(r["derailed"] or not r["graph"] for r in trains.values()),
        "cargo": train_cargo(work / "world"),
        "carriages": es.count(server, "@e[type=create:carriage_contraption]")}
    again = facts["after_restart"]
    checks["same_trains_after_restart"] = (
        len(trains) == len(RAILS) and not again["derailed"] and again["cargo"] == cargo
        and again["carriages"] == len(RAILS) and all(again["turns"]))
    return server


# ---------------------------------------------------------------- running

def case_badstop(server, args, work, out, data, name):
    """A mod throws when it hears that the server stops. Vanilla then saves nothing any more."""
    checks = data["checks"]
    x, z = AREAS[0]
    area(server, x, z, 5, "hestop")
    es.spawn_player(server, "he_stop", x + 4, Y + 1, z + 4, "minecraft:overworld", "creative")
    checks["saved_before"] = save(server)
    server.command(f"setblock {x + 2} {Y + 3} {z + 2} minecraft:gold_block",
                   r"(?i)changed|could not", 30)
    server.command("give he_stop minecraft:nether_star 5", r"(?i)gave", 30)
    sample(server, data, name)
    tell_helper(server, "failstop", "will fail")
    server.send("stop")
    checks["stop_failed"] = server.wait_for(r"Exception stopping the server", 240) is not None
    time.sleep(5)
    if server.alive():
        server.proc.kill()
    server.proc.wait()
    server.log.close()
    server = ps.Server(args.java, work, out / "console-again.log", args.xmx)
    checks["started_again"] = server.wait_for(DONE, args.start_timeout) is not None
    wait_loaded(server, [(x, z)])
    es.spawn_player(server, "he_stop", x + 4, Y + 1, z + 4, "minecraft:overworld", "creative")
    kept = {"block": es.test(server, f"block {x + 2} {Y + 3} {z + 2} minecraft:gold_block"),
            "player": "5" in (server.command("clear he_stop minecraft:nether_star 0",
                                             r"(?i)found|no items", 30) or "")}
    data["facts"] = kept
    checks["saved_after_a_failed_stop"] = all(kept.values())
    return server


# ---------------------------------------------------------------- what a whole level shares

def graves(world):
    """How many graves the world has on disk, and the diamonds in them."""
    found, diamonds = 0, 0
    for dat in (world / "data").glob("*.dat"):
        for entry in find_dicts(read_dat(dat), ("GameProfile", "Items")):
            found += 1
            diamonds += sum(i["Count"] for i in find_dicts(entry["Items"], ("id", "Count"))
                            if i["id"] == "minecraft:diamond")
    return {"graves": found, "diamonds": diamonds}


def receivers_lit(server, on):
    return [(x, z) for x, z in AREAS if not es.test(
        server, f"block {x + 4} {Y + 1} {z} wirelessredstone:redstone_receiver[powered={on}]")]


def case_shared(server, args, work, out, data, name):
    """All areas at once change what one object keeps for the level: wireless redstone on one
    frequency, switched by a clock in each area, and the graves of players who die together."""
    checks = data["checks"]
    for x, z in AREAS:
        area(server, x, z, 5, "heshared")
        for kind, dx in (("receiver", 4), ("transmitter", 0)):
            server.command(f"setblock {x + dx} {Y + 1} {z} wirelessredstone:redstone_{kind}"
                           "{frequency:7}", r"(?i)changed|could not|unknown", 30)
    dark = receivers_lit(server, "false")
    # Two observers that watch each other switch the transmitter behind the first all the time.
    for x, z in AREAS:
        server.send(f"setblock {x + 1} {Y + 1} {z} minecraft:observer[facing=east]")
        server.send(f"setblock {x + 2} {Y + 1} {z} minecraft:observer[facing=west]")
    server.send("gamerule keepInventory false")
    died, rounds = 0, 4
    for n in range(rounds):
        names = [f"he_s{n}{a}{j}" for a in range(len(AREAS)) for j in range(3)]
        for i, who in enumerate(names):
            x, z = AREAS[i // 3]
            es.spawn_player(server, who, x + 10 + 6 * (i % 3), Y + 1, z - 20 + 10 * n,
                            "minecraft:overworld", "survival")
            server.send(f"give {who} minecraft:diamond 32")
        sample(server, data, name)
        server.send("execute as @a[name=!Server] at @s run tp @s ~ ~120 ~")
        end = time.time() + 60
        while time.time() < end and es.count(server, "@a[gamemode=survival]"):
            time.sleep(2)
        died += len(names)
    sample(server, data, name)
    for x, z in AREAS:  # the clocks stop with every transmitter on, and then with all off
        server.send(f"setblock {x + 2} {Y + 1} {z} minecraft:air")
        server.send(f"setblock {x + 1} {Y + 1} {z} minecraft:redstone_block")
    time.sleep(3)
    not_lit = receivers_lit(server, "true")
    for x, z in AREAS[1:]:
        server.send(f"setblock {x + 1} {Y + 1} {z} minecraft:air")
    time.sleep(3)
    not_lit_by_one = receivers_lit(server, "true")
    server.send(f"setblock {AREAS[0][0] + 1} {Y + 1} {AREAS[0][1]} minecraft:air")
    time.sleep(3)
    still_lit = receivers_lit(server, "false")
    checks["receivers_follow"] = not (dark or not_lit or not_lit_by_one or still_lit)
    save(server)
    before = graves(work / "world")
    data["facts"] = {"died": died, **before, "receivers": [dark, not_lit, not_lit_by_one, still_lit]}
    checks["every_grave_kept"] = before == {"graves": died, "diamonds": 32 * died}
    server = restart(server, args, work, out, data, "restart")
    save(server)
    data["facts"]["after_restart"] = graves(work / "world")
    checks["same_graves_after_restart"] = data["facts"]["after_restart"] == before
    return server


CASES = {"kills": case_kills, "shared": case_shared, "badstop": case_badstop,
         "groups": case_groups, "dims": case_dims, "trains": case_trains,
         "families": case_families, "backpacks": case_backpacks, "claims": case_claims}


def new_world(args, base, mods, name):
    work = es.new_work(args, base, mods, args.case, name, [])
    properties = (work / "server.properties").read_text()
    shutil.copytree(args.overlay, work, dirs_exist_ok=True)
    (work / "server.properties").write_text(properties)
    if args.case == "families":
        # A wedding and a pregnancy every minute in each village, and short pregnancies.
        (work / "config").mkdir(exist_ok=True)
        (work / "config" / "mca.json").write_text(json.dumps({
            # MCA resets a file of another version.
            "version": 1,
            "marriageChancePerMinute": 1.0, "villagerProcreationChancePerMinute": 1.0,
            "babyItemGrowUpTime": 400, "guardSpawnFraction": 0.0}))
    return work


def run_variant(name, args, base, mods):
    work = new_world(args, base, mods, name)
    out = Path(args.results) / args.case / name
    out.mkdir(parents=True, exist_ok=True)
    data = {"case": args.case, "variant": name, "checks": {}, "mspt": []}
    print(f"== {args.case}/{name} starts at {time.strftime('%H:%M:%S')}", flush=True)
    server = ps.Server(args.java, work, out / "console.log", args.xmx)
    try:
        data["checks"]["started"] = server.wait_for(DONE, args.start_timeout) is not None
        if data["checks"]["started"]:
            for rule in ("doMobSpawning false", "commandBlockOutput false", "doMobLoot false"):
                server.send(f"gamerule {rule}")
            server = CASES[args.case](server, args, work, out, data, name)
        if name == "mod" and server.alive():
            server.command("tessellate violations", r"(?i)violation", 30)
            server.command("tessellate demoted", r"shared-state races", 30)
    finally:
        data["checks"]["stopped_cleanly"] = es.stop(server, args, out, "last")
        server.log.close()
    lines = es.collect_logs(work, out, args.case, data, name)
    # Lithium 0.11.4 has no game event option; its other options are all known (see PORT-1.20.1.md).
    data["checks"]["lithium_options_known"] = all(
        "mixin.world.game_events.dispatch" in l for l in data.get("lithium_unknown_options", []))
    if name == "mod":
        data["worker_errors"] = ms.new_worker_errors(args, lines, name, args.case)[:40]
        data["checks"]["no_worker_errors"] = not data["worker_errors"]
    else:
        ms.new_worker_errors(args, lines, name, args.case)
    for line in [l for l in lines if re.search(r"(?i)open.?parties|xaero|OPAC|helper: answer", l)
                 and re.search(r"WARN|ERROR|answer", l) and "class_339" not in l][:15]:
        print(f"  {name}: {line[:300]}", flush=True)
    if data["mspt"]:
        data["mspt_median"] = sorted(data["mspt"])[len(data["mspt"]) // 2]
    if not all(data["checks"].values()):
        print(f"===== {args.case}/{name}: last console lines =====")
        print("\n".join(l[:300] for l in lines[-args.tail:]), flush=True)
    (out / "result.json").write_text(json.dumps(data, indent=2, default=str))
    shutil.rmtree(work, ignore_errors=True)  # two Homestead worlds do not fit on a small runner
    return data


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--case", choices=sorted(CASES), required=True)
    p.add_argument("--workdir", default="build/homestead-edge")
    p.add_argument("--results", default="build/homestead-edge-results")
    p.add_argument("--java", default=shutil.which("java") or "java")
    p.add_argument("--mc", default="1.20.1")
    p.add_argument("--loader", default="newest")
    p.add_argument("--fabric-api", required=True)
    p.add_argument("--architectury", required=True)
    p.add_argument("--mod-jar", required=True)
    p.add_argument("--carpet", required=True)
    p.add_argument("--pack", default="homestead@2.0.2")
    p.add_argument("--pack-add",
                   default="distanthorizons@3.5.0,minecraft-comes-alive-reborn@7.7.7")
    p.add_argument("--variants", default="vanilla,mod")
    p.add_argument("--seconds", type=int, default=420, help="how long the busy part lasts")
    p.add_argument("--kills", type=int, default=8)
    p.add_argument("--seed", default="20260316")
    p.add_argument("--start-timeout", type=int, default=900)
    p.add_argument("--worker-threads", type=int, default=3)
    p.add_argument("--xmx", default="9G")
    p.add_argument("--tail", type=int, default=60)
    args = p.parse_args()
    args.java = str(Path(args.java).resolve()) if os.sep in args.java else args.java
    base, mods = ms.prepare_pack(args)
    args.launcher_path = base / "fabric-server-launch.jar"
    args.files_from = base / "server-cache"
    args.pack_format = es.data_pack_format(args.files_from)
    if args.case in ("trains", "claims", "badstop"):
        mods.append(build_helper(args, mods, Path(args.workdir) / "train-helper"))
    results = []
    for name in args.variants.split(","):
        jars = mods + ([Path(args.mod_jar)] if name == "mod" else [])
        results.append(run_variant(name, args, base, jars))
    Path(args.results, "summary.json").write_text(json.dumps(results, indent=2, default=str))
    failed = []
    for r in results:
        bad = [k for k, v in r["checks"].items() if not v]
        print(f"== HE {args.case}/{r['variant']}: {r.get('mspt_median')} ms per tick, failed {bad}, "
              f"{json.dumps(r.get('facts'), default=str)}", flush=True)
        if r["variant"] == "mod":
            failed = bad
            for key in ("tessellate_problems", "worker_errors", "lithium_unknown_options"):
                if r.get(key):
                    print(f"   {key}: {json.dumps(r[key][:8])[:3000]}")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
