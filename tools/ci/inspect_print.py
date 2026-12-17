import re, sys
from pathlib import Path
root = Path(sys.argv[1])
for f in sorted(root.rglob("*.java")):
    lines = f.read_text(errors="replace").splitlines()
    print(f"########## {f}")
    for i, l in enumerate(lines):
        if "void sendBlockUpdated" in l or "navigatingMobs" in l or "isUpdatingNavigations" in l:
            for j in range(max(0, i - 2), min(len(lines), i + 40 if "void sendBlockUpdated" in l else i + 1)):
                print(f"{j+1:5d} {lines[j]}")
