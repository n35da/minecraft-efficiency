import sys
from pathlib import Path
for f in sorted(Path(sys.argv[1]).rglob("*.java")):
    print(f"########## {f}")
    for i, l in enumerate(f.read_text(errors="replace").splitlines()):
        print(f"{i+1:5d} {l}")
