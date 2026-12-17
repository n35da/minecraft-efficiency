import re, sys
from pathlib import Path
root = Path(sys.argv[1])
for f in sorted(root.rglob("*.java")):
    t = f.read_text(errors="replace")
    print(f"########## {f}")
    lines = t.splitlines()
    if f.name.startswith("RandomSequence"):
        for i, l in enumerate(lines):
            print(f"{i+1:5d} {l}")
        continue
    for i, l in enumerate(lines):
        if re.search(r"getNodeCount|this\.path\s*=|^\s*(public|protected|private)[^=;]*\(", l):
            print(f"{i+1:5d} {l.rstrip()}")
