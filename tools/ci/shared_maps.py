#!/usr/bin/env python3
"""Lists the mods of a pack that change a plain map or set held in a static field while the game
runs, in code that a mixin into the game reaches.

The game ticks on one thread, so mods keep such maps without locks. With Tessellate two regions
can change one at once. A real race is caught when it throws, but then the regions run one after
the other for the rest of the session; this finds the candidates beforehand.

    python tools/ci/shared_maps.py <mods folder>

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
HELPER = re.compile(r"com/google/common/collect/(Maps|Sets|Lists)\.new(?!Concurrent)\w+:")
CHANGE = re.compile(r"(Interface)?Method (java/util/\w+|it/unimi/dsi/fastutil/\S+?)\."
                    r"\"?(put|putIfAbsent|computeIfAbsent|compute|computeIfPresent|merge|remove"
                    r"|add|addAll|putAll|clear|removeIf|addFirst|addLast|push|poll|pop)\"?:")
# Code of the client, of start-up, of commands or of a data generator does not run in a region.
ELSEWHERE = re.compile(r"client|datagen|/command|screen|gui|render|tooltip|/integration/(emi|jei|rei)",
                       re.I)


def class_text(folder, names):
    out = subprocess.run(["javap", "-p", "-c", "-constants", *names], cwd=folder,
                         capture_output=True, text=True, errors="replace").stdout
    return out


def methods(text):
    """(class, method, [instruction]) for each method in the output of javap."""
    owner, name, body = None, None, []
    for line in text.splitlines():
        found = re.match(r"^\S.*\b(?:class|interface|enum|record) ([\w.$]+)", line)
        if found:
            if name:
                yield owner, name, body
            owner, name, body = found.group(1).replace(".", "/"), None, []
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


def scan(jar):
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
    plain, calls, changes = set(), collections.defaultdict(set), collections.defaultdict(set)
    for owner, name, body in methods(text):
        if name == "<clinit>":
            last = None
            for op in body:
                made = re.search(r"^new .*// class (\S+)", op)
                if made and PLAIN.match(made.group(1)):
                    last = made.group(1)
                elif HELPER.search(op):
                    last = "guava"
                elif "Collections.synchronized" in op or "Concurrent" in op:
                    last = None
                stored = re.search(r"^putstatic .*// Field (?:([\w/$]+)\.)?(\w+):", op)
                if stored:
                    if last:
                        plain.add((stored.group(1) or owner, stored.group(2)))
                    last = None
            continue
        here = (owner, name)
        held = None
        for op in body:
            got = re.search(r"^getstatic .*// Field (?:([\w/$]+)\.)?(\w+):L(\S+);", op)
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
    reached = set()
    todo = [(m, 0) for m in list(calls) + [w for v in changes.values() for w in v]
            if m[0] in mixins]
    known = set(calls) | {w for v in changes.values() for w in v}
    byname = collections.defaultdict(list)
    for m in known:
        byname[(m[0], re.sub(r"\$\d+$", "", m[1]))].append(m)
    while todo:
        m, depth = todo.pop()
        if m in reached or depth > 5:
            continue
        reached.add(m)
        for c in calls.get(m, ()):
            todo.extend((x, depth + 1) for x in byname.get(c, ()))
    hits = {}
    for field, writers in changes.items():
        if field not in plain:
            continue
        near = sorted(w for w in writers if w in reached and not ELSEWHERE.search(w[0]))
        if near:
            hits[field] = near
    return jar.name, hits, mixins, None


def main():
    p = argparse.ArgumentParser()
    p.add_argument("mods", type=Path)
    p.add_argument("--jobs", type=int, default=4)
    args = p.parse_args()
    jars = []
    with tempfile.TemporaryDirectory() as inner:
        for jar in sorted(args.mods.glob("*.jar")):
            jars.append(jar)
            with zipfile.ZipFile(jar) as z:
                for n in z.namelist():
                    if n.startswith("META-INF/jars/") and n.endswith(".jar"):
                        target = Path(inner) / f"{jar.stem}__{Path(n).name}"
                        target.write_bytes(z.read(n))
                        jars.append(target)
        print(f"{len(jars)} jar(s)", flush=True)
        with concurrent.futures.ThreadPoolExecutor(args.jobs) as pool:
            for name, hits, _, _ in pool.map(scan, jars):
                for field, writers in sorted(hits.items()):
                    print(f"{name}: {field[0]}.{field[1]}  <- "
                          + ", ".join(f"{w[0].split('/')[-1]}.{w[1]}" for w in writers[:4]),
                          flush=True)


if __name__ == "__main__":
    main()
