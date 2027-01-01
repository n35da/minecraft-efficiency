#!/usr/bin/env python3
"""Lists the classes of a pack's mods that ask which thread they run on.

A mod that takes "not the server's main thread" to mean "on the client" gives a region worker the
client's copy of its data, and what is put there is lost. This finds such code to read; a hit is a
lead, not a fault.

    python tools/ci/thread_checks.py <mods folder>

Stdlib only: it reads the constant pools of the classes, nested jars included.
"""
import io
import re
import struct
import sys
import zipfile
from pathlib import Path

# Code of these authors is not analysed, as they ask.
LEAVE_OUT = re.compile(r"streams.?reflowing", re.I)
CLIENT = re.compile(r"/client/|/gui/|/render", re.I)
CALLS = {("java/lang/Thread", "currentThread"), ("java/lang/Thread", "getThreadGroup")}
NAMES = {"method_18854": "isSameThread", "method_3777": "getRunningThread",
         "method_5384": "scheduleExecutables"}
WORDS = re.compile(r"SidedThreadGroup|EffectiveSide|LogicalSide|isLogicalServer|isServerThread"
                   r"|isLogicalClient|^Server thread$")


def constants(data):
    count, = struct.unpack_from(">H", data, 8)
    at, i, pool = 10, 1, {}
    while i < count:
        tag = data[at]
        if tag == 1:
            size, = struct.unpack_from(">H", data, at + 1)
            pool[i] = (1, data[at + 3:at + 3 + size].decode("utf-8", "replace"))
            at += 3 + size
        elif tag in (7, 8, 16, 19, 20):
            pool[i] = (tag, struct.unpack_from(">H", data, at + 1)[0])
            at += 3
        elif tag in (9, 10, 11, 12, 17, 18):
            pool[i] = (tag, *struct.unpack_from(">HH", data, at + 1))
            at += 5
        elif tag == 15:
            at += 4
        elif tag in (5, 6):
            at, i = at + 9, i + 1
        else:
            at += 5
        i += 1
    return pool


def asks(data):
    pool, found = constants(data), set()
    for entry in pool.values():
        if entry[0] in (10, 11):
            owner = pool[pool[entry[1]][1]][1]
            name = pool[pool[entry[2]][1]][1]
            if (owner, name) in CALLS:
                found.add("Thread." + name)
            elif name in NAMES:
                found.add(NAMES[name])
            elif WORDS.search(name):
                found.add(owner.split("/")[-1] + "." + name)
        elif entry[0] == 1 and WORDS.search(entry[1]) and len(entry[1]) < 120:
            found.add(entry[1].split("/")[-1])
    return found


def walk(jar, name, seen):
    hits = {}
    with zipfile.ZipFile(jar) as z:
        for n in z.namelist():
            if n.endswith(".jar") and n.split("/")[-1] not in seen:
                seen.add(n.split("/")[-1])
                hits.update(walk(io.BytesIO(z.read(n)), name + " > " + n.split("/")[-1], seen))
            elif n.endswith(".class") and not CLIENT.search(n):
                found = asks(z.read(n))
                if found:
                    hits[(name, n[:-6])] = sorted(found)
    return hits


def main():
    seen = set()
    for jar in sorted(Path(sys.argv[1]).glob("*.jar")):
        if LEAVE_OUT.search(jar.name):
            continue
        for (name, cls), found in sorted(walk(jar, jar.name, seen).items()):
            print(f"{name} | {cls} | {', '.join(found)}")


if __name__ == "__main__":
    main()
