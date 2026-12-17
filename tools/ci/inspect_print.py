import re, sys
from pathlib import Path
root = Path(sys.argv[1])
def method(text, name, maxlines=140):
    lines = text.splitlines()
    for i, l in enumerate(lines):
        if re.search(rf"\b{name}\s*\(", l) and ("{" in l or (i + 1 < len(lines) and "{" in lines[i+1])) \
                and re.match(r"\s*(public|protected|private|static|final|\w)", l) and "=" not in l.split("(")[0]:
            depth, out = 0, []
            for j in range(i, min(len(lines), i + maxlines)):
                out.append(f"{j+1:5d} {lines[j]}")
                depth += lines[j].count("{") - lines[j].count("}")
                if depth <= 0 and j > i:
                    break
            print("\n".join(out)); print()
for f in root.rglob("*.java"):
    t = f.read_text(errors="replace")
    print(f"########## {f}")
    for n in ("runServer", "tickServer", "waitUntilNextTick", "haveTime", "tickConnection",
              "handleConsoleInputs", "autoSave", "pauseWhileEmptySeconds", "pauseWhenEmptySeconds",
              "tickChildren", "processPacketsAndTick", "isPaused", "managedBlock", "pollTask"):
        method(t, n)
    for i, l in enumerate(t.splitlines()):
        if "pausing" in l or "emptyTicks" in l:
            print(f"{i+1:5d} {l}")
