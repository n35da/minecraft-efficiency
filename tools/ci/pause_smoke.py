#!/usr/bin/env python3
"""Checks that a Fabric 26.3 server keeps answering console commands after it pauses
because it is empty (pause-when-empty-seconds), with and without Tessellate.

Builds a real server from the Fabric server launcher, drives it through stdin, and when a
command goes unanswered takes thread dumps with jstack before killing the server.
Stdlib only. Meant for CI, where Mojang's and Fabric's servers can be reached.
"""
import argparse
import hashlib
import http.client
import json
import os
import queue
import re
import shutil
import subprocess
import sys
import threading
import time
import urllib.request
import zipfile
from pathlib import Path

META = "https://meta.fabricmc.net/v2/versions"


FETCH_TRIES = 6
FETCH_TIMEOUT = 60     # seconds without a single byte
FETCH_PAUSE = 5        # seconds before the second try; doubles after each


def sha_matches(path, hashes):
    """Compares with the strongest hash Modrinth gives; True when it gives none."""
    for kind in ("sha512", "sha1"):
        if hashes and hashes.get(kind):
            with open(path, "rb") as f:
                return hashlib.file_digest(f, kind).hexdigest() == hashes[kind].lower()
    return True


def intact(path, size=None, hashes=None):
    """Whether a downloaded file is there and whole. Without a size or hash to compare with, a
    jar or zip is whole when its table of contents, which is at its end, is there."""
    if not path.is_file() or path.stat().st_size == 0:
        return False
    if size is not None and path.stat().st_size != size:
        return False
    if hashes:
        return sha_matches(path, hashes)
    return path.suffix not in (".jar", ".zip", ".mrpack") or zipfile.is_zipfile(path)


def retrying(what, action):
    """Runs action again after a timeout, a lost connection or a damaged download. A web page
    that is not there (a 4xx answer) fails at once."""
    pause = FETCH_PAUSE
    for attempt in range(1, FETCH_TRIES + 1):
        try:
            return action()
        except (OSError, http.client.HTTPException, ValueError) as exc:
            code = getattr(exc, "code", None)
            if attempt == FETCH_TRIES or (code and code < 500 and code not in (408, 429)):
                raise
            print(f"== {what}: {exc!r}; trying again in {pause} s "
                  f"({attempt} of {FETCH_TRIES} tries failed)", flush=True)
            time.sleep(pause)
            pause *= 2


def fetch(url, dest, size=None, hashes=None):
    """Downloads url to dest, unless a whole copy is there already. The file gets its name only
    once it is complete, so a download that was stopped is never taken for a good one."""
    dest = Path(dest)
    if intact(dest, size, hashes):
        return dest
    if dest.exists():
        print(f"== {dest.name}: the copy here is damaged or cut short; fetching it again",
              flush=True)
    dest.parent.mkdir(parents=True, exist_ok=True)
    part = dest.with_name(dest.name + ".part")

    def download():
        req = urllib.request.Request(url, headers={"User-Agent": "tessellate-ci"})
        with urllib.request.urlopen(req, timeout=FETCH_TIMEOUT) as r, open(part, "wb") as f:
            shutil.copyfileobj(r, f)
            length = r.headers.get("Content-Length")
        got = part.stat().st_size
        if length is not None and got != int(length):
            raise OSError(f"got {got} of {length} bytes")
        if size is not None and got != size:
            raise OSError(f"got {got} bytes, the list says {size}")
        if not sha_matches(part, hashes):
            raise OSError("the file's hash is not the one in the list")
        os.replace(part, dest)
        return dest

    try:
        return retrying(dest.name, download)
    finally:
        part.unlink(missing_ok=True)


def fetch_listed(file, dest):
    """Downloads a file as Modrinth lists it, checked against the listed size and hash."""
    return fetch(file["url"], dest, file.get("size"), file.get("hashes"))


def fetch_json(url):
    def ask():
        req = urllib.request.Request(url, headers={"User-Agent": "tessellate-ci"})
        with urllib.request.urlopen(req, timeout=FETCH_TIMEOUT) as r:
            return json.load(r)
    return retrying(url.split("?")[0], ask)


class Server:
    def __init__(self, java, cwd, log_path, xmx, jvm_extra=()):
        self.cwd = Path(cwd)
        self.lines = queue.Queue()
        self.log = open(log_path, "w", encoding="utf-8", errors="replace")
        self.proc = subprocess.Popen(
            [java, f"-Xms{xmx}", f"-Xmx{xmx}", "-Dtessellate.stallSeconds=20", *jvm_extra,
             "-jar", "fabric-server-launch.jar", "nogui"],
            cwd=self.cwd, stdin=subprocess.PIPE, stdout=subprocess.PIPE,
            stderr=subprocess.STDOUT, text=True, encoding="utf-8", errors="replace", bufsize=1)
        threading.Thread(target=self._read, daemon=True).start()

    def _read(self):
        for line in self.proc.stdout:
            self.log.write(line)
            self.log.flush()
            self.lines.put(line.rstrip("\n"))
        self.lines.put(None)

    def drain(self):
        while True:
            try:
                self.lines.get_nowait()
            except queue.Empty:
                return

    def wait_for(self, pattern, timeout):
        rx = re.compile(pattern)
        end = time.time() + timeout
        while time.time() < end:
            try:
                line = self.lines.get(timeout=max(0.1, end - time.time()))
            except queue.Empty:
                break
            if line is None:
                return None
            if rx.search(line):
                return line
        return None

    def send(self, cmd):
        self.log.write(f">>> {cmd}\n")
        self.log.flush()
        self.proc.stdin.write(cmd + "\n")
        self.proc.stdin.flush()

    def command(self, cmd, expect, timeout=30):
        self.drain()
        self.send(cmd)
        return self.wait_for(expect, timeout)

    def alive(self):
        return self.proc.poll() is None


# Minecraft 1.20.1 has no /tick command. Carpet, which every smoke test with fake players already
# adds to both variants, brings its own: freeze on/off, step and warp. The average tick time comes
# from its script command, which reads the server's own last 100 tick times.
MSPT_CMD = "script run reduce(system_info('server_last_tick_times'),_a+_,0)/100"
MSPT_RE = r" = (\d+(?:\.\d+)?)"


# The player benchmark's command (tools/players/players_bench.py): average and percentiles.
TICK_CMD = ("script run t=sort(system_info('server_last_tick_times'));"
            "str('MSPT %.2f P50 %.2f P95 %.2f P99 %.2f',reduce(t,_a+_,0)/100,t:49,t:94,t:98)")


def freeze(server):
    return server.command("tick freeze on", r"(?i)game is frozen", 15)


def unfreeze(server):
    return server.command("tick freeze off", r"(?i)game runs normally", 15)


def mspt(server, timeout=30):
    """Average ms per tick over the last 100 ticks; None if the server did not answer."""
    line = server.command(MSPT_CMD, MSPT_RE, timeout)
    return float(re.search(MSPT_RE, line).group(1)) if line else None


def jstack(java, pid, out):
    exe = "jstack"
    for name in ("jstack", "jstack.exe"):
        tool = Path(java).with_name(name)
        if tool.exists():
            exe = str(tool)
    jcmd = "jcmd"
    for name in ("jcmd", "jcmd.exe"):
        tool = Path(java).with_name(name)
        if tool.exists():
            jcmd = str(tool)
    # A JRE has no jstack; jcmd from the PATH (a JDK) can still dump the server.
    for cmd in ([exe, "-l", str(pid)], [jcmd, str(pid), "Thread.print", "-l"]):
        with open(out, "w", encoding="utf-8") as f:
            try:
                done = subprocess.run(cmd, stdout=f, stderr=subprocess.STDOUT, timeout=60)
                if done.returncode == 0:
                    return
            except (OSError, subprocess.TimeoutExpired) as e:
                f.write(f"{cmd[0]} failed: {e}\n")


def print_console_and_crashes(name, console, work):
    """For a server that ended by itself: the end of its console and any crash report or JVM
    error file, in the job log, which CI readers can always reach."""
    lines = console.read_text(errors="replace").splitlines() if console.exists() else []
    print(f"===== {name}: last console lines =====")
    print("\n".join(lines[-80:]))
    reports = list((work / "crash-reports").glob("*.txt")) if (work / "crash-reports").exists() else []
    reports += list(work.glob("hs_err_pid*.log"))
    for report in reports:
        print(f"===== {name}: {report.name} =====")
        print("\n".join(report.read_text(errors="replace").splitlines()[:150]))
    sys.stdout.flush()


def print_dump(name, dump, console):
    """Job logs are the only output CI readers can always reach, so print the evidence."""
    print(f"===== {name}: last console lines =====")
    lines = console.read_text(errors="replace").splitlines()
    print("\n".join(lines[-60:]))
    print(f"===== {name}: thread dump (server, worker and blocked threads) =====")
    text = dump.read_text(errors="replace") if dump.exists() else "(no dump)"
    if "Server thread" not in text:
        print(text[:3000])  # the dump failed: say why
    for block in text.split("\n\n"):
        head = block.splitlines()[0] if block.strip() else ""
        if any(k in head for k in ("Server thread", "tessellate", "Region", "region",
                                    "Worker", "Server console", "DestroyJavaVM")) \
                or "BLOCKED" in block or "WAITING" in block and "Server" in head:
            print(block[:6000])
            print()
    sys.stdout.flush()


def server_pid(server):
    # The launcher is the server JVM itself.
    return server.proc.pid


def run_variant(name, args, base, mods, results):
    work = Path(args.workdir) / name
    if work.exists():
        shutil.rmtree(work)
    work.mkdir(parents=True)
    shutil.copy(base / "fabric-server-launch.jar", work)
    cache = base / "server-cache"
    for item in ("server.jar", ".fabric", "libraries", "versions"):
        src = cache / item
        if src.is_dir():
            shutil.copytree(src, work / item)
        elif src.is_file():
            shutil.copy(src, work / item)
    (work / "mods").mkdir()
    for m in mods:
        shutil.copy(m, work / "mods")
    if getattr(args, "worker_threads", 0) and name != "vanilla":
        # The PC has many more cores than a CI runner, so more region workers.
        (work / "config").mkdir(exist_ok=True)
        (work / "config" / "tessellate-common.toml").write_text(
            f"[regions]\nworkerThreads = {args.worker_threads}\n")
    (work / "eula.txt").write_text("eula=true\n")
    (work / "server.properties").write_text("\n".join([
        "online-mode=false",
        f"pause-when-empty-seconds={args.pause_seconds}",
        "view-distance=6",
        "simulation-distance=6",
        "level-seed=20260316",
        "spawn-protection=0",
        "max-tick-time=-1",
        "",
    ]))
    out = Path(results) / name
    out.mkdir(parents=True, exist_ok=True)
    result = {"variant": name, "mods": [Path(m).name for m in mods], "checks": {}}
    server = Server(args.java, work, out / "console.log", args.xmx)
    checks = result["checks"]
    try:
        checks["started"] = server.wait_for(r"Done \(\d", args.start_timeout) is not None
        if not checks["started"]:
            return result
        checks["answers_before_pause"] = server.command(
            "list", r"There are 0 of a max", 30) is not None
        # Give the regions something to do before the pause: load and populate an area,
        # then release it so the server is empty and idle.
        server.command("forceload add -64 -64 63 63", r"(?i)marked|forceload|chunks", 60)
        for i in range(args.mobs):
            server.send(f"summon cow {(i % 16) * 4 - 32} 100 {(i // 16) * 4 - 32}")
        if args.fake_players:
            for i in range(args.fake_players):
                server.command(f"player ci_{i} spawn at {i * 8} 100 0",
                               r"ci_%d joined" % i, 20)
            for i in range(args.fake_players):
                server.send(f"player ci_{i} move forward")
            time.sleep(20)
            for i in range(args.fake_players):
                server.command(f"player ci_{i} kill", r"ci_%d left" % i, 20)
        time.sleep(10)
        if not args.keep_loaded:
            server.command("forceload remove all", r"(?i)forceload|marked|removed", 60)
        pause_rx = r"Server empty for \d+ seconds, pausing"
        server.log.flush()
        paused = re.search(pause_rx, (out / "console.log").read_text(errors="replace"))
        if paused is None:
            paused = server.wait_for(pause_rx, args.pause_seconds + 120)
        checks["paused"] = paused is not None
        time.sleep(3)
        checks["answers_after_pause"] = server.command(
            "list", r"There are 0 of a max", 30) is not None
        if checks["answers_after_pause"]:
            # The PC benchmark sends tick queries every few seconds; do the same for a while.
            ok = True
            end = time.time() + args.paused_seconds
            while ok and time.time() < end:
                ok = server.command("tick query", r"(?i)average time per tick|tick", 20) is not None
                time.sleep(5)
            checks["answers_tick_query_while_paused"] = ok
            if args.spark:
                checks["spark_answers"] = server.command(
                    "spark tps", r"(?i)tps|mspt", 30) is not None
            checks["answers_after_pause"] = ok
        if not checks["answers_after_pause"]:
            for n in (1, 2):
                jstack(args.java, server_pid(server), out / f"threads-{n}.txt")
                time.sleep(5)
            time.sleep(25)  # give Tessellate's stall watchdog time to write its dump
            print_dump(name, out / "threads-2.txt", out / "console.log")
            for stall in sorted((work / "logs").glob("tessellate-stall-*.txt")):
                print(f"===== {name}: {stall.name} =====")
                print(stall.read_text(errors="replace")[:60000])
                shutil.copy(stall, out)
        else:
            if name != "vanilla":
                server.command("tessellate regions", r"(?i)region", 30)
            # Several commands in a row while paused, then a manual save.
            ok = True
            for _ in range(5):
                ok &= server.command("list", r"There are 0 of a max", 15) is not None
            checks["answers_repeatedly"] = ok
            checks["save_all"] = server.command(
                "save-all flush", r"Saved the game", 60) is not None
    except OSError as e:
        # On Windows a write to a server that has exited fails with EINVAL: the server is gone.
        checks["server_alive"] = False
        print(f"===== {name}: the server process went away ({e}) =====")
    finally:
        if not server.alive() and "stopped_cleanly" not in checks:
            server.proc.wait()
            print(f"===== {name}: server exited by itself, exit code {server.proc.returncode} =====")
            print_console_and_crashes(name, out / "console.log", work)
        if server.alive():
            try:
                server.send("stop")
            except OSError:
                pass
            try:
                server.proc.wait(timeout=90)
            except subprocess.TimeoutExpired:
                jstack(args.java, server_pid(server), out / "threads-stop.txt")
                server.proc.kill()
                server.proc.wait()
                checks["stopped_cleanly"] = False
        checks.setdefault("stopped_cleanly", server.proc.returncode == 0)
        if name != "vanilla":
            text = (out / "console.log").read_text(errors="replace")
            checks["watchdog_on"] = "stall watchdog on" in text
            # A dump in a run that never hung means the watchdog misfires. (Match the report's own
            # words: the watchdog thread's name, tessellate-stall-watchdog, is on every line it
            # logs, slow-tick lines included.)
            checks["no_false_stall_dump"] = not checks.get("answers_after_pause", True) or \
                "thread dump written to" not in text
        result["exit_code"] = server.proc.returncode
        for crash in (work / "crash-reports").glob("*.txt") if (work / "crash-reports").exists() else []:
            shutil.copy(crash, out)
        (out / "result.json").write_text(json.dumps(result, indent=2))
    return result


def fetch_spark(args, base):
    import urllib.parse
    q = urllib.parse.urlencode({"game_versions": json.dumps([args.mc]),
                                "loaders": json.dumps(["fabric"])})
    versions = fetch_json(f"https://api.modrinth.com/v2/project/spark/version?{q}")
    if not versions:
        raise RuntimeError(f"no spark build for {args.mc} on Modrinth")
    f = next(x for x in versions[0]["files"] if x.get("primary")) if any(
        x.get("primary") for x in versions[0]["files"]) else versions[0]["files"][0]
    return fetch_listed(f, base / "extra" / f["filename"])


def cache_ready(cache):
    """The launcher has fetched Minecraft and its libraries once the server itself has started
    far enough to ask for the EULA."""
    log = cache / "logs" / "latest.log"
    return (cache / "server.jar").exists() and log.exists() \
        and "eula" in log.read_text(encoding="utf-8", errors="replace").lower()


def fill_server_cache(java, base):
    """Lets the launcher download the Minecraft server once; each variant starts from a copy."""
    cache = base / "server-cache"
    if cache_ready(cache):
        return

    def fill():
        # What a stopped download left behind would be used as it is.
        shutil.rmtree(cache, ignore_errors=True)
        cache.mkdir(parents=True)
        shutil.copy(base / "fabric-server-launch.jar", cache)
        (cache / "eula.txt").write_text("eula=false\n")
        try:
            out = subprocess.run([java, "-jar", "fabric-server-launch.jar", "nogui"], cwd=cache,
                                 stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True,
                                 errors="replace", timeout=600).stdout
        except subprocess.TimeoutExpired:
            raise OSError("the launcher did not finish in 10 minutes") from None
        if not cache_ready(cache):
            raise OSError(f"the launcher stopped early: {out[-1500:]}")

    retrying("the Minecraft server's own files", fill)


def prepare_base(args):
    base = Path(args.workdir) / "base"
    base.mkdir(parents=True, exist_ok=True)
    installer = next(v["version"] for v in fetch_json(f"{META}/installer") if v.get("stable"))
    if args.loader == "newest":  # many mods want a newer loader than the one this mod builds with
        args.loader = next(v["version"] for v in fetch_json(f"{META}/loader") if v.get("stable"))
        print(f"== Fabric Loader {args.loader}", flush=True)
    fetch(f"{META}/loader/{args.mc}/{args.loader}/{installer}/server/jar",
          base / "fabric-server-launch.jar")
    mods = base / "mods"
    api = args.fabric_api
    fetch(f"https://maven.fabricmc.net/net/fabricmc/fabric-api/fabric-api/{api}/fabric-api-{api}.jar",
          mods / f"fabric-api-{api}.jar")
    arch = args.architectury
    fetch(f"https://maven.architectury.dev/dev/architectury/architectury-fabric/{arch}/"
          f"architectury-fabric-{arch}.jar", mods / f"architectury-fabric-{arch}.jar")
    fill_server_cache(args.java, base)
    return base, sorted(mods.glob("*.jar"))


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--workdir", default="build/pause-smoke")
    p.add_argument("--results", default="build/pause-smoke-results")
    p.add_argument("--java", default=shutil.which("java") or "java")
    p.add_argument("--mc", default="1.20.1")
    p.add_argument("--loader", required=True)
    p.add_argument("--fabric-api", required=True)
    p.add_argument("--architectury", required=True)
    p.add_argument("--mod-jar", required=True)
    p.add_argument("--extra-mod", action="append", default=[])
    p.add_argument("--fake-players", type=int, default=0)
    p.add_argument("--spark", action="store_true", help="add spark for 26.3 from Modrinth")
    p.add_argument("--paused-seconds", type=int, default=60,
                   help="how long to keep sending commands while paused")
    p.add_argument("--keep-loaded", action="store_true",
                   help="keep the forceloaded area and its mobs loaded through the pause")
    p.add_argument("--mobs", type=int, default=64)
    p.add_argument("--worker-threads", type=int, default=0,
                   help="Tessellate region workers for the mod variant (0: its default)")
    p.add_argument("--pause-seconds", type=int, default=60)
    p.add_argument("--start-timeout", type=int, default=600)
    p.add_argument("--xmx", default="3G")
    p.add_argument("--variants", default="vanilla,mod")
    args = p.parse_args()
    args.java = str(Path(args.java).resolve()) if os.sep in args.java else args.java

    base, base_mods = prepare_base(args)
    extra = [Path(e) for e in args.extra_mod]
    if args.spark:
        extra.append(fetch_spark(args, base))
    results = []
    for name in args.variants.split(","):
        mods = list(base_mods) + extra
        if name != "vanilla":
            mods.append(Path(args.mod_jar))
        r = run_variant(name, args, base, mods, args.results)
        print(json.dumps(r, indent=2), flush=True)
        results.append(r)
    Path(args.results, "summary.json").write_text(json.dumps(results, indent=2))
    failed = [r["variant"] for r in results
              if not all(v for k, v in r["checks"].items())]
    if failed:
        print("FAILED: " + ", ".join(failed), flush=True)
        return 1
    print("all variants passed", flush=True)
    return 0


if __name__ == "__main__":
    sys.exit(main())
