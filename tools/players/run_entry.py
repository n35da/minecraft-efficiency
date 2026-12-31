"""Run one QUEUE.md entry end to end and write its raw results, with no analysis.

The PC session only starts this, then commits the output folder to `pc-results`:

    python repo\\tools\\players\\run_entry.py --config runner-config.json --entry q37

An entry that this script can run has a fenced block marked `runner` holding JSON:

    ```runner
    {
      "builds": {
        "mt35": {"run": 51564009676,
                 "artifact": "tessellate-26.3-3f89...",
                 "jar": "fabric/build/libs/tessellate-fabric-1.3.0+26.3-mt.35.jar",
                 "sha256": null}
      },
      "runs": [
        {"name": "1-mt34", "build": "mt34",
         "bench": ["--scenarios", "travel", "--variants", "mod", "--measure", "600",
                   "--sprint", "0", "--extra-mods", "{content_mods}"]}
      ]
    }
    ```

`runner-config.json` stays on the PC and is never committed. It names the local paths:

    {"repo": "D:/.../repo", "server_dir": "D:/.../server", "java": "C:/.../java.exe",
     "xmx": "8G", "content_mods": "D:/.../mods-content", "results": "D:/.../results",
     "jars": "D:/.../jars", "gh": "gh"}

What it does, for each run in order:
- skips a run whose folder already has `summary.json` (so an entry resumes after a restart);
- downloads each build's CI artifact once with `gh run download`, checks the jar's sha256 when the
  entry gives one, and records it;
- samples the PC's total CPU load every 10 s while the run is going;
- runs players_bench.py with the run's arguments and copies its raw output: the table,
  `summary.json`, `reports.txt`, the first 100 lines of `problems.txt`, `error-stacks.txt`,
  crash reports and stall dumps;
- replaces the user's home folder, user name and computer name with placeholders in every text
  it copies, so nothing personal reaches the public repository.

At the end it writes `README.md` in the entry's folder: one row per run with the build, jar
hash, times, tick numbers from `summary.json`, CPU load and the counts that mark a problem.
"""

import argparse
import datetime as dt
import hashlib
import json
import os
import re
import shutil
import socket
import subprocess
import sys
import threading
import time
from pathlib import Path

HERE = Path(__file__).resolve().parent
RUNNER_BLOCK = re.compile(r"```runner\s*\n(.*?)\n```", re.S)
KEEP_WHOLE = ("summary.json", "reports.txt", "error-stacks.txt", "tessellate-lines.txt")
PROBLEM_LINES = 100


def entry_block(queue_text, entry_id):
    """The JSON of entry_id's runner block. The entry starts at a heading '### <id>' or
    '### <id>-...' and ends at the next heading of level 2 or 3."""
    pattern = re.compile(r"^#{3} " + re.escape(entry_id) + r"(?:-[^\n]*)?\s*$", re.M)
    start = pattern.search(queue_text)
    if not start:
        raise SystemExit(f"no entry {entry_id} in QUEUE.md")
    rest = queue_text[start.end():]
    end = re.search(r"^#{2,3} ", rest, re.M)
    body = rest[:end.start()] if end else rest
    block = RUNNER_BLOCK.search(body)
    if not block:
        raise SystemExit(f"entry {entry_id} has no ```runner block")
    spec = json.loads(block.group(1))
    for run in spec["runs"]:
        if run["build"] not in spec["builds"]:
            raise SystemExit(f"run {run['name']} names unknown build {run['build']}")
    return spec


def private_strings():
    """Text that names this PC or its user, longest first so a path goes before its parts."""
    found = set()
    for key in ("USERPROFILE", "HOME", "HOMEPATH"):
        value = os.environ.get(key)
        if value and len(value) > 3:
            found.add(value)
            found.add(value.replace("\\", "/"))
            found.add(value.replace("\\", "\\\\"))
    for key in ("USERNAME", "USER", "COMPUTERNAME"):
        value = os.environ.get(key)
        if value and len(value) > 2:
            found.add(value)
    try:
        host = socket.gethostname()
        if len(host) > 2:
            found.add(host)
    except OSError:
        pass
    return sorted(found, key=len, reverse=True)


def scrub(text, secrets):
    for secret in secrets:
        text = re.sub(re.escape(secret), "<redacted>", text, flags=re.I)
    return text


def sha256(path):
    digest = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            digest.update(chunk)
    return digest.hexdigest()


def fetch_build(cfg, name, build):
    """Downloads the build's artifact once and returns (jar path, sha256)."""
    target = Path(cfg["jars"]) / name
    jar = target / build["jar"]
    if not jar.exists():
        target.mkdir(parents=True, exist_ok=True)
        subprocess.run([cfg.get("gh", "gh"), "run", "download", str(build["run"]),
                        "-R", "n35da/minecraft-efficiency", "-n", build["artifact"],
                        "-D", str(target)], check=True)
    if not jar.exists():
        # An artifact with one folder of jars unpacks without that folder's path.
        jar = next(iter(sorted(target.rglob(jar.name))), jar)
    if not jar.exists():
        raise SystemExit(f"{jar} is not in the artifact of run {build['run']}")
    digest = sha256(jar)
    if build.get("sha256") and build["sha256"] != digest:
        raise SystemExit(f"{name}: jar sha256 {digest} is not the expected {build['sha256']}")
    return jar, digest


class LoadSampler:
    """Total CPU load every interval seconds, from typeperf on Windows or /proc/stat on Linux."""

    def __init__(self, interval=10):
        self.interval = interval
        self.samples = []
        self._stop = threading.Event()
        self._thread = threading.Thread(target=self._loop, daemon=True)

    def __enter__(self):
        self._thread.start()
        return self

    def __exit__(self, *exc):
        self._stop.set()
        self._thread.join(timeout=self.interval + 30)

    def _loop(self):
        while not self._stop.wait(self.interval):
            value = self._sample()
            if value is not None:
                self.samples.append(round(value, 1))

    def _sample(self):
        try:
            if os.name == "nt":
                out = subprocess.run(
                    ["typeperf", r"\Processor(_Total)\% Processor Time", "-sc", "1"],
                    capture_output=True, text=True, timeout=30).stdout
                rows = [l for l in out.splitlines() if l.startswith('"') and "," in l]
                return float(rows[-1].split(",")[1].strip('"')) if len(rows) >= 2 else None
            return self._proc_stat()
        except (OSError, ValueError, IndexError, subprocess.SubprocessError):
            return None

    _last = None

    def _proc_stat(self):
        with open("/proc/stat") as f:
            fields = [int(x) for x in f.readline().split()[1:]]
        idle, total = fields[3] + fields[4], sum(fields)
        last, self._last = self._last, (idle, total)
        if last is None or total == last[1]:
            return None
        return 100.0 * (1 - (idle - last[0]) / (total - last[1]))


def bench_args(cfg, run, jar, out):
    args = [a.replace("{content_mods}", cfg.get("content_mods", "")) for a in run["bench"]]
    return [sys.executable, str(HERE / "players_bench.py"),
            "--server-dir", cfg["server_dir"], "--java", cfg["java"], "--xmx", cfg["xmx"],
            "--tessellate-jar", str(jar), "--results", str(out)] + args


def copy_run_output(bench_root, target, secrets):
    """Copies the raw files of one players_bench call (one stamp folder) into target."""
    stamps = sorted(p for p in bench_root.iterdir() if p.is_dir())
    if not stamps:
        return
    stamp = stamps[-1]
    table = stamp / "players-summary.md"
    if table.exists():
        (target / "players-summary.md").write_text(
            scrub(table.read_text(encoding="utf-8", errors="replace"), secrets), encoding="utf-8")
    for sub in sorted(p for p in stamp.iterdir() if p.is_dir()):
        dest = target / sub.name
        dest.mkdir(parents=True, exist_ok=True)
        for name in KEEP_WHOLE:
            src = sub / name
            if src.exists():
                dest.joinpath(name).write_text(
                    scrub(src.read_text(encoding="utf-8", errors="replace"), secrets),
                    encoding="utf-8")
        problems = sub / "problems.txt"
        if problems.exists():
            lines = problems.read_text(encoding="utf-8", errors="replace").splitlines()
            dest.joinpath("problems-head.txt").write_text(
                scrub("\n".join(lines[:PROBLEM_LINES]), secrets)
                + f"\n... {len(lines)} line(s) in all\n", encoding="utf-8")
        for extra in list(sub.glob("crash-*.txt")) + list(sub.glob("tessellate-stall-*.txt")):
            dest.joinpath(extra.name).write_text(
                scrub(extra.read_text(encoding="utf-8", errors="replace"), secrets),
                encoding="utf-8")


def copy_stall_dumps(logs, since, target, secrets):
    """The watchdog writes its dumps to the server's logs folder, not to the run folder."""
    if not logs.exists():
        return
    for dump in logs.glob("tessellate-stall-*.txt"):
        if dump.stat().st_mtime >= since:
            target.joinpath(dump.name).write_text(
                scrub(dump.read_text(encoding="utf-8", errors="replace"), secrets),
                encoding="utf-8")


def summarize_spark(spark_dir, since, target, secrets):
    """A run with --spark-profile leaves a .sparkprofile in the server's spark folder. Only the
    text summary is copied (method names and times): the file itself holds JVM arguments and
    system details."""
    if not spark_dir.exists():
        return
    for profile in sorted(spark_dir.rglob("*.sparkprofile")):
        if profile.stat().st_mtime < since:
            continue
        result = subprocess.run([sys.executable, str(HERE / "spark_summary.py"), str(profile)],
                                capture_output=True, text=True, encoding="utf-8",
                                errors="replace")
        out = result.stdout if result.returncode == 0 else (
            f"spark_summary.py failed ({result.returncode}):\n{result.stderr[-3000:]}")
        target.joinpath(f"spark-summary-{profile.stem}.txt").write_text(
            scrub(out, secrets), encoding="utf-8")
        # The same profile as a tree of the tick, by mod and by ticked class.
        result = subprocess.run([sys.executable, str(HERE / "pack_breakdown.py"), str(profile),
                                 "--min", "0.5"], capture_output=True, text=True,
                                encoding="utf-8", errors="replace")
        out = result.stdout if result.returncode == 0 else (
            f"pack_breakdown.py failed ({result.returncode}):\n{result.stderr[-3000:]}")
        target.joinpath(f"pack-breakdown-{profile.stem}.txt").write_text(
            scrub(out, secrets), encoding="utf-8")


def run_one(cfg, spec, run, entry_dir, jars, secrets):
    target = entry_dir / run["name"]
    if any(target.glob("*/summary.json")):
        print(f"== {run['name']}: already done, skipped")
        return
    target.mkdir(parents=True, exist_ok=True)
    jar, digest = jars[run["build"]]
    bench_root = Path(cfg["results"]) / "runner-raw" / entry_dir.name / run["name"]
    if bench_root.exists():
        shutil.rmtree(bench_root)
    bench_root.mkdir(parents=True)
    started = dt.datetime.now(dt.timezone.utc)
    print(f"== {run['name']}: {run['build']} ({digest[:12]})")
    with LoadSampler() as load:
        code = subprocess.call(bench_args(cfg, run, jar, bench_root))
    finished = dt.datetime.now(dt.timezone.utc)
    copy_run_output(bench_root, target, secrets)
    copy_stall_dumps(Path(cfg["server_dir"]) / "logs", started.timestamp(), target, secrets)
    for spark_dir in (Path(cfg["server_dir"]) / "config" / "spark",
                      Path(cfg["server_dir"]) / "spark"):
        summarize_spark(spark_dir, started.timestamp(), target, secrets)
    (target / "run.json").write_text(json.dumps({
        "build": run["build"], "jar_sha256": digest, "bench": run["bench"],
        "started_utc": started.isoformat(timespec="seconds"),
        "finished_utc": finished.isoformat(timespec="seconds"),
        "bench_exit_code": code, "cpu_load_percent_every_10s": load.samples,
    }, indent=2), encoding="utf-8")


def readme_rows(entry_dir, spec):
    rows = ["| run | build | jar | started (UTC) | scenario | avg ms | p50 | p95 | p99 | sprint TPS | "
            "CPU load avg (min-max) | crash | races/serial | WARN/ERROR | clean save |",
            "|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|"]
    for run in spec["runs"]:
        target = entry_dir / run["name"]
        meta_file = target / "run.json"
        if not meta_file.exists():
            rows.append(f"| {run['name']} | {run['build']} | not run | | | | | | | | | | | | |")
            continue
        meta = json.loads(meta_file.read_text(encoding="utf-8"))
        load = meta["cpu_load_percent_every_10s"]
        load_text = (f"{sum(load) / len(load):.0f}% ({min(load):.0f}-{max(load):.0f})"
                     if load else "-")
        for summary_file in sorted(target.glob("*/summary.json")):
            s = json.loads(summary_file.read_text(encoding="utf-8"))
            t, sp = s.get("ticks", {}), s.get("sprint", {})
            crash = "yes" if s.get("crash_reports") or s.get("died") or s.get("error") else "no"
            rows.append(
                f"| {run['name']} | {run['build']} | {meta['jar_sha256'][:12]} | "
                f"{meta['started_utc'][:16]} | {s.get('scenario', '-')} | "
                f"{t.get('avg_ms_mean', '-')} | {t.get('p50_ms_mean', '-')} | "
                f"{t.get('p95_ms_mean', '-')} | {t.get('p99_ms_mean', '-')} | "
                f"{sp.get('tps', '-')} | {load_text} | {crash} | "
                f"{len(s.get('race_or_serial', []))} | {s.get('warn_error_lines', '-')} | "
                f"{s.get('clean_save', '-')} |")
    return rows


def main():
    p = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    p.add_argument("--config", type=Path, required=True)
    p.add_argument("--entry", required=True)
    args = p.parse_args()
    cfg = json.loads(args.config.read_text(encoding="utf-8"))
    queue = Path(cfg["repo"]) / "tools" / "players" / "QUEUE.md"
    spec = entry_block(queue.read_text(encoding="utf-8"), args.entry)
    secrets = private_strings()
    entry_dir = Path(cfg["results"]) / "runner" / args.entry
    entry_dir.mkdir(parents=True, exist_ok=True)
    needed = {run["build"] for run in spec["runs"]}
    jars = {name: fetch_build(cfg, name, spec["builds"][name]) for name in sorted(needed)}
    for run in spec["runs"]:
        run_one(cfg, spec, run, entry_dir, jars, secrets)
    head = [f"# {args.entry}", "",
            f"Written by run_entry.py at {dt.datetime.now(dt.timezone.utc).isoformat(timespec='seconds')}"
            " (UTC). Raw numbers only; no analysis.", ""]
    (entry_dir / "README.md").write_text("\n".join(head + readme_rows(entry_dir, spec)) + "\n",
                                         encoding="utf-8")
    print(f"\nresults in {entry_dir}; commit that folder to pc-results as results/{args.entry}/")


if __name__ == "__main__":
    main()
