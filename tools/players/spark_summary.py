#!/usr/bin/env python3
"""Turns a spark .sparkprofile file into a short text summary, with no other tools.

    python spark_summary.py profile.sparkprofile [--focus Class.method ...] [--top 40]

The file is spark's SamplerData protobuf (gzip-compressed or not). Only method names and times
are printed, never the file's metadata (which can hold JVM arguments, paths or host details), so
the summary is safe to publish.

For the server thread and for the region workers together it prints the methods with the most
time inclusive and the most self time, and for each --focus method the methods it spends its time
in. Times are spark's sample times in milliseconds, summed over the threads of a group.

Both of spark's node layouts are read: the older one where each node holds its children, and
the newer one where a thread holds a flat node list and children are given by index.
"""
import argparse
import gzip
import re
import struct
import sys
from collections import defaultdict

DEFAULT_FOCUS = (
    "net.minecraft.world.level.NaturalSpawner.spawnForChunk",
    "net.minecraft.world.level.NaturalSpawner.spawnCategoryForPosition",
    "net.minecraft.server.level.ServerChunkCache.tick",
    "net.minecraft.server.MinecraftServer.tickServer",
    "net.minecraft.world.level.NaturalSpawner.createState",
)
GROUPS = (("server thread", re.compile(r"^Server thread$")),
          ("region workers", re.compile(r"tessellate-(region|worker)")))


# ---------------------------------------------------------------- protobuf, without a schema

def varint(buf, i):
    shift = result = 0
    while True:
        b = buf[i]
        i += 1
        result |= (b & 0x7F) << shift
        if b < 0x80:
            return result, i
        shift += 7


def fields(buf):
    """Yields (field number, wire type, value) for one message. Length-delimited values are
    bytes; 64-bit values are raw 8 bytes; 32-bit values raw 4 bytes."""
    i, n = 0, len(buf)
    while i < n:
        key, i = varint(buf, i)
        num, wire = key >> 3, key & 7
        if wire == 0:
            v, i = varint(buf, i)
        elif wire == 1:
            v, i = buf[i:i + 8], i + 8
        elif wire == 2:
            ln, i = varint(buf, i)
            v, i = buf[i:i + ln], i + ln
        elif wire == 5:
            v, i = buf[i:i + 4], i + 4
        else:
            raise ValueError(f"wire type {wire}")
        yield num, wire, v


def doubles(wire, v):
    if wire == 1:
        return [struct.unpack("<d", v)[0]]
    if wire == 2 and len(v) % 8 == 0:
        return list(struct.unpack(f"<{len(v) // 8}d", v))
    return []


def ints(wire, v):
    if wire == 0:
        return [v]
    out, i = [], 0
    while i < len(v):
        x, i = varint(v, i)
        out.append(x)
    return out


def text(v):
    return v.decode("utf-8", errors="replace")


# ---------------------------------------------------------------- spark's messages

class Node:
    __slots__ = ("name", "time", "children", "refs")

    def __init__(self):
        self.name = "?"
        self.time = 0.0
        self.children = []
        self.refs = []


def read_node(buf):
    node = Node()
    cls = method = ""
    old_time, times = 0.0, []
    for num, wire, v in fields(buf):
        if num == 1 and wire == 1:
            old_time = doubles(wire, v)[0]
        elif num == 2 and wire == 2:
            node.children.append(read_node(v))
        elif num == 3 and wire == 2:
            cls = text(v)
        elif num == 4 and wire == 2:
            method = text(v)
        elif num == 8:
            times += doubles(wire, v)
        elif num == 9:
            node.refs += ints(wire, v)
    node.name = f"{cls}.{method}"
    node.time = sum(times) if times else old_time
    return node


def read_thread(buf):
    name, old_time, times, nodes, refs = "?", 0.0, [], [], []
    for num, wire, v in fields(buf):
        if num == 1 and wire == 2:
            name = text(v)
        elif num == 2 and wire == 1:
            old_time = doubles(wire, v)[0]
        elif num == 3 and wire == 2:
            nodes.append(read_node(v))
        elif num == 4:
            times += doubles(wire, v)
        elif num == 5:
            refs += ints(wire, v)
    time = sum(times) if times else old_time
    if refs:  # newer layout: a flat list, children by index
        for node in nodes:
            node.children = [nodes[r] for r in node.refs if r < len(nodes)]
        roots = [nodes[r] for r in refs if r < len(nodes)]
    else:
        roots = nodes
    return name, time, roots


def read_profile(path):
    data = open(path, "rb").read()
    if data[:2] == b"\x1f\x8b":
        data = gzip.decompress(data)
    threads = []
    for num, wire, v in fields(data):
        if num == 2 and wire == 2:
            threads.append(read_thread(v))
    return threads


# ---------------------------------------------------------------- summaries

def walk(node, path, inclusive, self_time, under, focus):
    """inclusive counts each method once per stack, so recursion is not counted twice."""
    first = node.name not in path
    if first:
        inclusive[node.name] += node.time
    child_sum = sum(c.time for c in node.children)
    self_time[node.name] += max(0.0, node.time - child_sum)
    for f in focus:
        if f in path and node.name != f and path[-1] == f:
            under[f][node.name] += node.time
    path.append(node.name)
    for c in node.children:
        walk(c, path, inclusive, self_time, under, focus)
    path.pop()


def short(name):
    cls, _, method = name.rpartition(".")
    return f"{cls.rsplit('.', 1)[-1]}.{method}" if cls else name


def summarize(threads, focus, top):
    out = []
    for label, rx in GROUPS:
        group = [t for t in threads if rx.search(t[0])]
        if not group:
            out.append(f"== {label}: no thread in the profile")
            continue
        inclusive, self_time = defaultdict(float), defaultdict(float)
        under = {f: defaultdict(float) for f in focus}
        total = sum(t[1] for t in group)
        for _, _, roots in group:
            for r in roots:
                walk(r, [], inclusive, self_time, under, focus)
        out.append(f"== {label}: {len(group)} thread(s), {total:.0f} ms sampled")
        out.append("-- most time inclusive")
        for name, t in sorted(inclusive.items(), key=lambda x: -x[1])[:top]:
            out.append(f"{t:12.0f} ms {100 * t / total:5.1f}%  {short(name)}")
        out.append("-- most self time")
        for name, t in sorted(self_time.items(), key=lambda x: -x[1])[:top]:
            out.append(f"{t:12.0f} ms {100 * t / total:5.1f}%  {short(name)}")
        for f in focus:
            if not under[f]:
                continue
            base = inclusive.get(f, 0.0)
            out.append(f"-- inside {short(f)} ({base:.0f} ms)")
            for name, t in sorted(under[f].items(), key=lambda x: -x[1])[:top]:
                out.append(f"{t:12.0f} ms {100 * t / max(base, 1e-9):5.1f}%  {short(name)}")
    return "\n".join(out)


def main():
    p = argparse.ArgumentParser()
    p.add_argument("profile")
    p.add_argument("--focus", action="append", default=[])
    p.add_argument("--top", type=int, default=40)
    args = p.parse_args()
    threads = read_profile(args.profile)
    if not threads:
        sys.exit("no threads found: not a spark sampler profile")
    print(summarize(threads, list(DEFAULT_FOCUS) + args.focus, args.top))


if __name__ == "__main__":
    main()
