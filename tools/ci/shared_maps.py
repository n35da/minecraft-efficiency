#!/usr/bin/env python3
"""Lists the mods of a pack that change a plain map or set held in a static field while the game
runs, or in the one object that such a field holds, in code that a mixin into the game reaches.
With --kept it also lists those in an object that a whole level or the server shares: saved data, an
object that its own class hands out (Manager.get(level)), and what a mixin adds to a game class.

The game ticks on one thread, so mods keep such maps without locks. With Tessellate two regions
can change one at once. A real race is caught when it throws, but then the regions run one after
the other for a while; this finds the candidates beforehand.

    python tools/ci/shared_maps.py <mods folder> [--show some/Class.field]... [--code some/Class]...

It reads the output of javap, so it needs a JDK. The calls are followed by name only, a few steps
deep, inside one mod. A hit is a lead to read, not a proven race.
"""
import argparse
import collections
import concurrent.futures
import io
import json
import re
import subprocess
import sys
import tempfile
import zipfile
from pathlib import Path

PLAIN = re.compile(
    r"^(java/util/(HashMap|LinkedHashMap|WeakHashMap|IdentityHashMap|TreeMap|HashSet|LinkedHashSet"
    r"|TreeSet|ArrayList|LinkedList|ArrayDeque)"
    r"|it/unimi/dsi/fastutil/\w+/\w+(OpenHashMap|OpenHashSet|ArrayMap|ArrayList|OpenCustomHashMap))$")
# How the plain collections are usually declared, or handed out by a helper.
HELPER = re.compile(r"com/google/common/collect/((Maps|Sets|Lists)\.new(?!Concurrent)\w+"
                    r"|\w+(Table|Multimap|Multiset|BiMap)\.create):")
CHANGE = re.compile(r"(Interface)?Method (java/util/\w+|it/unimi/dsi/fastutil/\S+?"
                    r"|com/google/common/collect/\w+)\."
                    r"\"?(put|putIfAbsent|computeIfAbsent|compute|computeIfPresent|merge|remove"
                    r"|add|addAll|putAll|clear|removeIf|addFirst|addLast|push|poll|pop)\"?:")
# Code of the client, of start-up, of commands or of a data generator does not run in a region.
ELSEWHERE = re.compile(r"client|datagen|/command|screen|gui|render|tooltip|/integration/(emi|jei|rei)",
                       re.I)


# Mods whose authors ask that their code is not analysed.
LEAVE_OUT = re.compile(r"streams.?reflowing", re.I)


def class_text(folder, names):
    out = subprocess.run(["javap", "-p", "-c", "-constants", *names], cwd=folder,
                         capture_output=True, text=True, errors="replace").stdout
    return out


def methods(text):
    """(class, method, [instruction]) for each method in the output of javap."""
    owner, name, body = None, None, []
    for line in text.splitlines():
        found = re.match(r"^\S.*\b(?:class|interface|enum|record) ([^\s<{]+)", line)
        if found:
            if name:
                yield owner, name, body
            owner, name, body = found.group(1).replace(".", "/"), None, []
            continue
        if not owner:
            continue
        found = re.match(r"^  \S.*?([\w$<>.]+)\(.*\)|^  static \{\};", line)
        if found:
            if name:
                yield owner, name, body
            name, body = (found.group(1) or "<clinit>").split(".")[-1], []
            continue
        found = re.match(r"^ +\d+: (.*)", line)
        if found and name:
            body.append(found.group(1))
    if name:
        yield owner, name, body


def shared_by_a_level(text, mixins):
    """Classes of which a whole level or server has one object, as far as their looks tell."""
    found, owner = {}, None
    for line in text.splitlines():
        head = re.match(r"^\S.*\bclass ([^\s<{]+)(?:<.*>)?(?: extends ([^\s<{]+))?", line)
        if head:
            owner = head.group(1).replace(".", "/")
            if head.group(2) == "net.minecraft.class_18":
                found[owner] = "saved data"
            elif owner in mixins:
                found[owner] = "in a mixin"
            continue
        own = owner and re.match(r"^  (?:\w+ )*static (?:\w+ )*([\w.$]+) [\w$]+\((.+)\)", line)
        if own and own.group(1).replace(".", "/") == owner and "(" not in own.group(2) \
                and "class_2487" not in own.group(2) and "class_2540" not in own.group(2):
            found.setdefault(owner, "handed out by its class")
    return found


def scan(jar, kept=False):
    with zipfile.ZipFile(jar) as z, tempfile.TemporaryDirectory() as folder:
        classes = [n for n in z.namelist() if n.endswith(".class")
                   and not n.startswith("META-INF/") and "module-info" not in n]
        if not classes:
            return jar.name, {}, set(), {}
        z.extractall(folder, classes)
        mixins = set()
        for n in z.namelist():
            if n.endswith(".json") and "/" not in n and "mixin" in n.lower():
                try:
                    conf = json.loads(z.read(n).decode("utf-8", "replace"))
                except ValueError:
                    continue
                package = str(conf.get("package", "")).replace(".", "/")
                for m in (conf.get("mixins") or []) + (conf.get("server") or []):
                    mixins.add(f"{package}/{m.replace('.', '/')}")
        text = "".join(class_text(folder, classes[i:i + 400])
                       for i in range(0, len(classes), 400))
    shared = shared_by_a_level(text, mixins) if kept else {}
    kinds, single = {}, set()
    plain, calls, changes = set(), collections.defaultdict(set), collections.defaultdict(set)
    for owner, name, body in methods(text):
        if name in ("<clinit>", owner.replace("/", ".").split(".")[-1]):
            last = None
            for op in body:
                made = re.search(r"^new .*// class (\S+)", op)
                if made and PLAIN.match(made.group(1)):
                    last = made.group(1)
                elif HELPER.search(op):
                    last = "guava"
                elif "Collections.synchronized" in op or "Concurrent" in op:
                    last = None
                stored = re.search(r"^put(static|field) .*// Field (?:([\w/$]+)\.)?(\w+):(\S+)", op)
                if stored:
                    field = (stored.group(2) or owner, stored.group(3))
                    if last:
                        plain.add(field)
                        kinds[field] = stored.group(4) + " = " + last
                        if stored.group(1) == "field":
                            kinds[field] += " (in an object)"
                    if stored.group(1) == "static":
                        single.add(stored.group(4)[1:-1])
                    last = None
            if name == "<clinit>":
                continue
        here = (owner, name)
        held = None
        for op in body:
            got = re.search(r"^get(?:static|field) .*// Field (?:([\w/$]+)\.)?(\w+):L(\S+);", op)
            if got:
                held = (got.group(1) or owner, got.group(2))
            elif held and CHANGE.search(op):
                changes[held].add(here)
                held = None
            called = re.search(r"^invoke\w+ .*// (?:Interface)?Method (?:\"?([\w/$]+)\"?\.)?"
                               r"\"?([\w$<>]+)\"?:", op)
            if called:
                calls[here].add((called.group(1) or owner, called.group(2)))
            handle = re.search(r"InvokeDynamic", op)
            if handle:
                # Lambdas belong to the class; its synthetic methods carry the caller's name.
                calls[here].add((owner, "lambda$" + name))
    # Besides the mixins, the game calls the methods that a mod's own blocks and entities override
    # (method_123), and an event the handlers that the mod gave it, usually from its initializer.
    reached = {}
    known = set(calls) | {w for v in changes.values() for w in v}
    todo = []
    for m in known:
        why = ("mixin" if m[0] in mixins else "override" if re.match(r"method_\d+$", m[1])
               else "handler" if re.search(r"lambda\$\w*([iI]nit|[rR]egister|[sS]etup)", m[1])
               else None)
        if why:
            todo.append((m, 0, why))
    todo.sort(key=lambda t: t[2] != "handler")
    byname = collections.defaultdict(list)
    for m in known:
        byname[(m[0], re.sub(r"\$\d+$", "", m[1]))].append(m)
    while todo:
        m, depth, why = todo.pop()
        if m in reached or depth > 5:
            continue
        reached[m] = why
        for c in calls.get(m, ()):
            todo.extend((x, depth + 1, why) for x in byname.get(c, ()))
    hits = {}
    for field, writers in changes.items():
        if field not in plain:
            continue
        if "(in an object)" in kinds[field] and field[0] not in single:
            if field[0] not in shared:
                continue
            kinds[field] = kinds[field].replace("in an object", shared[field[0]])
        elif kept:
            continue
        near = sorted(w for w in writers if w in reached and not ELSEWHERE.search(w[0]))
        if near:
            hits[field + (kinds[field],)] = [w + (reached[w],) for w in near]
    return jar.name, hits, mixins, None


def show(jar, wanted):
    """Prints the code around each use of the wanted fields (class/Name.field)."""
    with zipfile.ZipFile(jar) as z, tempfile.TemporaryDirectory() as folder:
        there = set(z.namelist())
        for want in wanted:
            owner, field = want.rsplit(".", 1)
            if owner + ".class" not in there:
                continue
            users = [n for n in there if n.endswith(".class")
                     and owner.encode() in z.read(n) and field.encode() in z.read(n)]
            z.extractall(folder, users)
            print(f"=== {jar.name}: {want}")
            for user, name, body in methods(class_text(folder, users)):
                at = [i for i, op in enumerate(body) if re.search(rf"Field (\S*[./])?{re.escape(field)}:", op)]
                if not at or name == "<clinit>":
                    continue
                locked = any(op.startswith("monitorenter") for op in body)
                print(f"  {user}.{name}{'  (takes a lock)' if locked else ''}")
                body = [re.sub(r"\s+// ", " ", re.sub(r"#\d+,?( +\d+)?", "", op))
                        .replace("java/util/", "").replace("java/lang/", "")[:110] for op in body]
                if len(body) <= 90:
                    print("      " + " | ".join(body))
                    continue
                for i in at[:6]:
                    print("      " + " | ".join(body[i:i + 8]))


def code(jar, wanted):
    """Prints the methods of the wanted classes, without the longest."""
    with zipfile.ZipFile(jar) as z, tempfile.TemporaryDirectory() as folder:
        found = [w + ".class" for w in wanted if w + ".class" in z.namelist()]
        if not found:
            return
        z.extractall(folder, found)
        for owner, name, body in methods(class_text(folder, found)):
            body = [re.sub(r"\s+// ", " ", re.sub(r"#\d+,?( +\d+)?", "", op))[:110] for op in body]
            print(f"=== {jar.name}: {owner}.{name}\n      " + " | ".join(body[:90]))


def main():
    p = argparse.ArgumentParser()
    p.add_argument("mods", type=Path)
    p.add_argument("--jobs", type=int, default=4)
    p.add_argument("--show", action="append", default=[], metavar="CLASS.FIELD",
                   help="show the code that uses this field instead of the list")
    p.add_argument("--code", action="append", default=[], metavar="CLASS",
                   help="show the methods of this class instead of the list")
    p.add_argument("--kept", action="store_true",
                   help="list what a whole level or the server shares, instead of static fields")
    args = p.parse_args()
    jars = []
    with tempfile.TemporaryDirectory() as inner:
        for jar in sorted(args.mods.glob("*.jar")):
            if LEAVE_OUT.search(jar.name):
                print(f"left out: {jar.name}")
                continue
            jars.append(jar)
            with zipfile.ZipFile(jar) as z:
                for n in z.namelist():
                    if n.startswith("META-INF/jars/") and n.endswith(".jar"):
                        target = Path(inner) / f"{jar.stem}__{Path(n).name}"
                        target.write_bytes(z.read(n))
                        jars.append(target)
        print(f"{len(jars)} jar(s)", flush=True)
        if args.show or args.code:
            for jar in jars:
                show(jar, args.show)
                code(jar, args.code)
            return
        with concurrent.futures.ThreadPoolExecutor(args.jobs) as pool:
            for name, hits, _, _ in pool.map(lambda jar: scan(jar, args.kept), jars):
                for field, writers in sorted(hits.items()):
                    print(f"{name}: {field[0]}.{field[1]}  {field[2]}  <- "
                          + ", ".join(f"{w[0].split('/')[-1]}.{w[1]} ({w[2]})" for w in writers[:4]),
                          flush=True)


if __name__ == "__main__":
    main()
