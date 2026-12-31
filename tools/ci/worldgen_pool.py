#!/usr/bin/env python3
"""Compares the pregenerated chunks of many finished edge-smoke runs, every world with every other.

One run compares the mod's world with one vanilla world, and two vanilla worlds already differ in
a quarter of their chunks, so a single pair says little. All runs share a seed. Usage:
worldgen_pool.py FOLDER, with one folder per downloaded edge-smoke artifact."""
import itertools
import json
import statistics
import sys
from collections import Counter, defaultdict
from pathlib import Path


def load(root):
    worlds = []
    for path in sorted(Path(root).rglob("*.json")):
        try:
            data = json.loads(path.read_text(encoding="utf-8"))
        except ValueError:
            continue
        found = data.get("worldgen") if isinstance(data, dict) else None
        if found and data.get("variant"):
            run = path.relative_to(root).parts[0]
            chunks = {(d, k): h for d, c in found.items() for k, h in c.items()}
            worlds.append((run, data["variant"], chunks, data.get("mspt_median")))
    return worlds


def match(a, b, dim=None):
    common = [k for k in a if k in b and (dim is None or k[0] == dim)]
    return sum(a[k] == b[k] for k in common) / len(common) if common else None


def show(name, values):
    if values:
        print(f"{name:38} pairs {len(values):4}  mean {statistics.mean(values):.4f}  "
              f"sd {statistics.pstdev(values):.4f}  min {min(values):.4f}  max {max(values):.4f}")


def main():
    worlds = load(sys.argv[1])
    print(len(worlds), "worlds")
    plain = [w for w in worlds if w[1] != "mod"]
    mods = [w for w in worlds if w[1] == "mod"]
    for dim in (None, ".", "DIM-1", "DIM1"):
        print("== dimension", dim or "all")
        show("without x without", [match(a[2], b[2], dim) for a, b in itertools.combinations(plain, 2)])
        show("without, first x second of one run",
             [match(a[2], b[2], dim) for a, b in itertools.combinations(plain, 2) if a[0] == b[0]])
        show("mod x without", [match(a[2], b[2], dim) for a in mods for b in plain])
        show("mod x mod", [match(a[2], b[2], dim) for a, b in itertools.combinations(mods, 2)])
    print("== each world against all without the mod (mean)")
    for w in worlds:
        others = [match(w[2], b[2]) for b in plain if b is not w]
        print(f"  {w[0][:60]:60} {w[1]:10} {statistics.mean(others):.4f}  mspt {w[3]}")
    seen = defaultdict(lambda: (Counter(), Counter()))
    for w in worlds:
        for k, h in w[2].items():
            seen[k][w[1] == "mod"][h] += 1
    print("== chunks where the mod's worlds and the others hardly overlap")
    odd = 0
    for k, (v, m) in sorted(seen.items()):
        nv, nm = sum(v.values()), sum(m.values())
        overlap = sum(min(v[h] / nv, m[h] / nm) for h in v) if nv and nm else 1
        if overlap < 0.25 and nv >= 8 and nm >= 5:
            odd += 1
            if odd <= 25:
                print("  ", k, "without", v.most_common(3), "mod", m.most_common(3))
    print("  total", odd, "of", len(seen))
    stable = [k for k, (v, m) in seen.items() if len(v) == 1 and sum(v.values()) >= 8]
    broken = [k for k in stable if set(seen[k][1]) - set(seen[k][0])]
    print("== chunks that never differ without the mod:", len(stable), "of which the mod changed", len(broken))
    for k in broken[:25]:
        print("  ", k, dict(seen[k][1]))


if __name__ == "__main__":
    main()
