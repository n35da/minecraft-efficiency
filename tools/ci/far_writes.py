"""Makes the same land with and without the mod and lists the blocks that features tried to place
too far from the chunk being decorated ("Detected setBlock in a far chunk"). The game leaves such
a block out and logs it. The seed is fixed, so a feature that is too large for its place is too
large in both. Takes modded_smoke.py's arguments."""
import collections
import re
import sys
import time

import modded_smoke as ms

FAR = re.compile(r"far chunk \[(-?\d+), (-?\d+)\], pos: [^{]*\{x=(-?\d+), y=(-?\d+), z=(-?\d+)\}"
                 r".*placed_feature / ([\w:/.-]+)")
# Chunks that logged it on the test PC, each in the middle of 3 by 3 squares of 16 by 16 chunks.
CENTRES = ((18, 129), (-38, -68), (-79, -42))


def loaded(server, cx, cz):
    return server.command(f"execute if loaded {cx * 16 + 8} 64 {cz * 16 + 8}",
                          r"Test passed|Test failed", 30)


def make(server, x, z):
    """One square of 16 by 16 chunks; the game takes no more in one command."""
    box = f"{x * 16} {z * 16} {x * 16 + 255} {z * 16 + 255}"
    server.command(f"forceload add {box}", r"(?i)marked|chunks", 300)
    end = time.time() + 600
    probes = [(x + i, z + j) for i in (0, 5, 10, 15) for j in (0, 5, 10, 15)]
    while probes and time.time() < end and server.alive():
        probes = [p for p in probes if "passed" not in (loaded(server, *p) or "")]
        time.sleep(1)
    server.command(f"forceload remove {box}", r"(?i)unmarked|removed|chunks|no longer", 60)
    return not probes


def drive(server, args, out, name):
    checks, data = {}, {"mspt": []}
    checks["started"] = server.wait_for(r"Done \(\d", args.start_timeout) is not None
    if not checks["started"]:
        return checks, data
    done = 0
    for cx, cz in CENTRES:
        for i in (-1, 0, 1):
            for j in (-1, 0, 1):
                start = time.time()
                done += make(server, cx - 8 + 16 * i, cz - 8 + 16 * j)
                print(f"  {name}: {done} squares, {time.time() - start:.0f} s", flush=True)
    checks["all_land_made"] = done == 9 * len(CENTRES)
    checks["save_all"] = server.command("save-all flush", r"Saved the game", 300) is not None
    server.log.flush()
    found = collections.defaultdict(set)
    for line in (out / "console.log").read_text(errors="replace").splitlines():
        m = FAR.search(line)
        if m:
            cx, cz, x, y, z = map(int, m.groups()[:5])
            found[(m.group(6), cx, cz)].add((x, y, z))
    print(f"== FAR {name}: {len(found)} places, {sum(map(len, found.values()))} blocks", flush=True)
    for (feature, cx, cz), blocks in sorted(found.items()):
        print(f"== FAR {name}: {feature} [{cx}, {cz}] {len(blocks)} blocks, first {min(blocks)}",
              flush=True)
    return checks, data


if __name__ == "__main__":
    ms.drive = drive
    sys.exit(ms.main())
