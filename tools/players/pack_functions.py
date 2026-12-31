#!/usr/bin/env python3
"""Lists the datapack functions a server runs again and again, and which mod or datapack has them.

    python pack_functions.py server_folder

Functions run on the main thread. For every mod jar and datapack this prints the functions in the
tick tag, those that schedule themselves, how often, and how many entity selectors each has.
"""
import json
import re
import sys
import zipfile
from collections import Counter
from pathlib import Path

SCHEDULE = re.compile(r"schedule function (\S+) (\d+)([tsd]?)")


def files(source):
    if source.is_dir():
        for p in source.rglob("*"):
            if p.is_file() and p.suffix in (".mcfunction", ".json"):
                yield p.relative_to(source).as_posix(), p.read_bytes()
    else:
        with zipfile.ZipFile(source) as z:
            for name in z.namelist():
                if name.endswith((".mcfunction", "tags/functions/tick.json")):
                    yield name, z.read(name)


def scan(source):
    functions, ticking, scheduled = {}, set(), {}
    for name, data in files(source):
        text = data.decode("utf-8", errors="replace")
        m = re.search(r"data/([^/]+)/functions/(.+)\.mcfunction$", name)
        if m:
            functions[f"{m.group(1)}:{m.group(2)}"] = text
            for target, count, unit in SCHEDULE.findall(text):
                scheduled[target] = count + (unit or "t")
        elif name.endswith("tags/functions/tick.json"):
            try:
                ticking |= {v if isinstance(v, str) else v.get("id")
                            for v in json.loads(text).get("values", [])}
            except ValueError:
                pass
    return functions, ticking, scheduled


def selectors(texts):
    """The selectors that look at every entity, with how many lines use each."""
    found = Counter()
    for text in texts:
        found.update(re.findall(r"@e(?:\[[^\]]*\])?", text))
    return found.most_common(40)


def walks(name, functions):
    """The commands of a function that ask every entity, with only their selectors shown."""
    for line in functions.get(name, "").splitlines():
        found = re.findall(r"@e(?:\[[^\]]*\])?", line)
        if found and not line.strip().startswith("#"):
            yield " | ".join(found)[:200]


def main():
    server = Path(sys.argv[1])
    sources = sorted((server / "mods").glob("*.jar"))
    for folder in ("datapacks", "world/datapacks", "config/openloader/data", "kubejs/data"):
        if (server / folder).is_dir():
            sources += sorted(p for p in (server / folder).iterdir()
                              if p.is_dir() or p.suffix in (".zip", ".jar"))
    for source in sources:
        functions, ticking, scheduled = scan(source)
        rows = [(n, "every tick") for n in sorted(ticking)] + sorted(scheduled.items())
        if not rows:
            continue
        print(f"== {source.name}: {len(functions)} function(s)")
        for name, when in rows[:40]:
            text = functions.get(name, "")
            print(f"  {name} {when}: {len(text.splitlines())} line(s), "
                  f"{len(re.findall(r'@[eaprs]', text))} selector(s), "
                  f"{len(re.findall(r'@e', text))} over all entities")
        for name, when in rows:
            if when in ("every tick", "1t", "2t"):
                for line in walks(name, functions):
                    print(f"    {name} {when}: {line}")
        for selector, count in selectors(functions.values()):
            print(f"    {count:4d}x {selector[:150]}")


if __name__ == "__main__":
    main()
