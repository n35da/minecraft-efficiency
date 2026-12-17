import re, sys
from pathlib import Path
root = Path(sys.argv[1])
DECL = re.compile(r"^\s*(public|protected|private|static|final|synchronized)[^=;]*\(.*\)\s*(throws [\w., ]+)?\s*\{?\s*$")
def method(text, name, maxlines=60):
    lines = text.splitlines()
    for i, l in enumerate(lines):
        if re.search(rf"\b{name}\s*\(", l) and DECL.match(l):
            depth, out = 0, []
            for j in range(i, min(len(lines), i + maxlines)):
                out.append(f"{j+1:5d} {lines[j]}")
                depth += lines[j].count("{") - lines[j].count("}")
                if depth <= 0 and j > i:
                    break
            print("\n".join(out)); print()
for f in sorted(root.rglob("*.java")):
    t = f.read_text(errors="replace")
    print(f"########## {f}")
    if f.name in ("ServerChunkCache.java", "DistanceManager.java", "TicketStorage.java"):
        for i, l in enumerate(t.splitlines()):
            if DECL.match(l):
                print(f"{i+1:5d} {l.strip()}")
    for n in ("move", "addTicket", "removeTicket", "addTicketWithRadius", "addRegionTicket",
              "updateChunkForced", "addPlayer", "removePlayer", "placeEnderPearlTicket",
              "registerEnderPearl", "addTicketAndLoadWithRadius"):
        method(t, n)
    for i, l in enumerate(t.splitlines()):
        if re.search(r"Ticket\(|getChunkSource\(\)\.(add|remove|move)", l):
            print(f"{i+1:5d} {l.strip()}")
