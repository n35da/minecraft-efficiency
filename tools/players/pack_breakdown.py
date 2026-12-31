#!/usr/bin/env python3
"""Says where a modded server's tick time goes, from a spark .sparkprofile file.

    python pack_breakdown.py profile.sparkprofile [--mappings mappings.tiny] [--min 1.0]

For the server thread and for the region workers together it prints

* a tree of the tick, without branches below --min percent of the tick;
* the time by mod: each sample counts for the innermost frame that belongs to a mod. A mixin's
  code sits in Minecraft's classes, so its mod is read from the handler's name. Samples with no
  mod frame count as Minecraft's own;
* the time by ticked entity or block entity class.

Only method and class names and times are printed, never the file's metadata. --mappings takes a
tiny file with "intermediary" and "named" columns (Loom keeps one in its cache), which turns
class_1234.method_5678 into readable names.
"""
import argparse
import re
from collections import defaultdict

import spark_summary as ss

TICK = ("MinecraftServer.method_3748", "MinecraftServer.tickServer")
PLAIN = re.compile(r"^(java|javax|jdk|sun|com\.sun|net\.minecraft|com\.mojang|it\.unimi|org\.slf4j|"
                   r"org\.apache|io\.netty|com\.google|native|org\.spongepowered|"
                   r"com\.llamalad7|mixinextras|libc|libjvm|net\.fabricmc\.loader)\b")
LIBRARY = re.compile(r"^(java|javax|jdk|sun|it\.unimi|com\.google|native|libc|libjvm|"
                     r"com\.llamalad7|so\.6|\d+\.pthread)\b")
HANDLER = re.compile(r"^(?:md[0-9a-f]+|handler|redirect|wrapOperation|wrapMethod|modify\w*|"
                     r"localvar|constant|wrapWithCondition)\$\w+?\$([a-z][\w-]*?)\$")
OWN = re.compile(r"^(?!method_|lambda|mixinextras|class_)([a-z][a-z0-9_]{2,})\$\w+")
ENTITY_TICK = re.compile(r"\.(method_5773|tick)$")
WAITS = re.compile(r"(CountDownLatch\.await|RegionWorkers\.\w*(await|run|join)\w*|Unsafe\.park|"
                   r"LockSupport\.park\w*|Thread\.yield|Object\.wait|\bso\.6$|pthread_\w*wait)")


def load_mappings(path):
    names = {}
    with open(path, encoding="utf-8") as f:
        header = f.readline().rstrip("\n").split("\t")
        spaces = header[3:]
        i, n = spaces.index("intermediary"), spaces.index("named")
        for line in f:
            parts = line.rstrip("\n").split("\t")
            if parts[0] == "c":
                names[parts[1 + i].rsplit("/", 1)[-1]] = parts[1 + n].rsplit("/", 1)[-1]
            elif len(parts) > 3 and parts[0] == "" and parts[1] == "m":
                names[parts[3 + i]] = parts[3 + n]
    return names


def readable(name, names):
    out = ss.short(name)
    return re.sub(r"(class|method)_\d+", lambda m: names.get(m.group(0), m.group(0)), out)


def owner(name):
    cls, _, method = name.rpartition(".")
    m = HANDLER.match(method) or OWN.match(method)
    if m and cls.startswith("net.minecraft"):
        return m.group(1)
    if not cls or PLAIN.match(cls):
        return None
    parts = cls.split(".")
    if parts[0] in ("com", "net", "org", "dev", "io", "me", "fabric", "team") and len(parts) > 3:
        return ".".join(parts[:3])
    return ".".join(parts[:2])


def merge(nodes):
    """Siblings with one name become one node."""
    by_name = {}
    for node in nodes:
        old = by_name.get(node.name)
        if old is None:
            old = by_name[node.name] = ss.Node()
            old.name = node.name
        old.time += node.time
        old.children += node.children
    return sorted(by_name.values(), key=lambda n: -n.time)


def find(nodes, wanted):
    found = []
    for node in nodes:
        if any(node.name.endswith(w) for w in wanted):
            found.append(node)
        else:
            found += find(node.children, wanted)
    return found


def tree(nodes, total, minimum, names, out, depth=0):
    for node in merge(nodes):
        share = 100 * node.time / total
        if share < minimum:
            continue
        # Skip through frames that only pass the call on.
        chain = node
        while True:
            kids = merge(chain.children)
            if len(kids) == 1 and kids[0].time > 0.97 * chain.time and kids[0].children:
                chain = kids[0]
            else:
                break
        label = readable(node.name, names)
        if chain is not node:
            label += " > " + readable(chain.name, names)
        out.append(f"{share:5.1f}% {'  ' * depth}{label}")
        if depth < 22:
            tree(chain.children, total, minimum, names, out, depth + 1)


def attribute(nodes, by_owner, by_ticker, waits, mod=None, ticker=None):
    for node in nodes:
        here = owner(node.name) or mod
        tick = ticker
        cls = node.name.rpartition(".")[0]
        if ENTITY_TICK.search(node.name) and "MinecraftServer" not in cls \
                and not cls.startswith("org.texboobcat"):
            # The most special class that has its own tick method comes first on the stack.
            tick = tick or cls
        own = max(0.0, node.time - sum(c.time for c in node.children))
        if WAITS.search(node.name) and own:
            waits[0] += own
        elif own:
            by_owner[here or "minecraft"] += own
            by_ticker[tick or "(outside entity and block-entity ticks)"] += own
        attribute(node.children, by_owner, by_ticker, waits, here, tick)


def hot(nodes, methods, last=None):
    """Own time by method; time in Java's and the collections' code counts for the caller."""
    for node in nodes:
        here = last if LIBRARY.match(node.name) and last else node.name
        own = max(0.0, node.time - sum(c.time for c in node.children))
        if own and not WAITS.search(node.name):
            methods[here] += own
        hot(node.children, methods, here)


def is_ours(name):
    return "texboobcat" in name or "tessellate" in name


def report(label, roots, minimum, names):
    total = sum(r.time for r in roots)
    out = [f"== {label}: {total:.0f} ms sampled"]
    if not total:
        return out
    tree(roots, total, minimum, names, out)
    by_owner, by_ticker, waits = defaultdict(float), defaultdict(float), [0.0]
    attribute(roots, by_owner, by_ticker, waits)
    out.append(f"-- waiting: {waits[0]:.0f} ms ({100 * waits[0] / total:.1f}%)")
    for title, table in (("by mod", by_owner), ("by ticked class", by_ticker)):
        out.append(f"-- {title}")
        for name, t in sorted(table.items(), key=lambda x: -x[1])[:30]:
            out.append(f"{t:10.0f} ms {100 * t / total:5.1f}%  {readable('.' + name, names)}"
                       if name.startswith("net.minecraft") else
                       f"{t:10.0f} ms {100 * t / total:5.1f}%  {name}")
    methods = defaultdict(float)
    hot(roots, methods)
    ranked = sorted(methods.items(), key=lambda x: -x[1])
    ours = [(n, t) for n, t in ranked if is_ours(n)]
    share = 100 * sum(t for _, t in ours) / total
    for title, rows in (("busiest methods, own time", ranked[:45]),
                        (f"Tessellate's own methods, {share:.1f}% in all", ours[:45])):
        out.append(f"-- {title}")
        out += [f"{t:10.0f} ms {100 * t / total:5.1f}%  {readable(n, names)}" for n, t in rows]
    return out


def main_methods(profile):
    methods = defaultdict(float)
    hot(find([r for name, _, roots in ss.read_profile(profile) if name == "Server thread"
              for r in roots], TICK), methods)
    return methods


def compare(before, after, names):
    """The methods whose own time on the server thread grew and shrank the most."""
    old, new = main_methods(before), main_methods(after)
    print(f"== {sum(old.values()):.0f} ms before, {sum(new.values()):.0f} ms after (own time, "
          "waiting left out)")
    # The same method of a mixin can have another number in each run.
    def plain(methods):
        out = defaultdict(float)
        for name, t in methods.items():
            out[re.sub(r"\$[a-z]{3}\d{3}\$|0x[0-9a-f]+|\$[0-9a-f]{7}\$", "$", readable(name, names))] += t
        return out
    old, new = plain(old), plain(new)
    ranked = sorted(set(old) | set(new), key=lambda n: old.get(n, 0) - new.get(n, 0))
    for title, rows in (("grew", ranked[:70]), ("shrank", ranked[:-41:-1])):
        print(f"-- {title}")
        for name in rows:
            print(f"{new.get(name, 0) - old.get(name, 0):+8.0f} ms  {old.get(name, 0):6.0f} -> "
                  f"{new.get(name, 0):6.0f}  {name}")


def main():
    p = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    p.add_argument("profile")
    p.add_argument("--mappings")
    p.add_argument("--against", help="an earlier profile to compare the methods with")
    p.add_argument("--min", type=float, default=1.0)
    args = p.parse_args()
    names = load_mappings(args.mappings) if args.mappings else {}
    if args.against:
        compare(args.against, args.profile, names)
        return
    threads = ss.read_profile(args.profile)
    main_roots = [r for name, _, roots in threads if name == "Server thread" for r in roots]
    worker_roots = [r for name, _, roots in threads
                    if name.startswith("tessellate-region") for r in roots]
    lines = report("server thread, inside the tick", find(main_roots, TICK), args.min, names)
    lines += report("region workers", worker_roots, args.min, names)
    print("\n".join(lines))


if __name__ == "__main__":
    main()
