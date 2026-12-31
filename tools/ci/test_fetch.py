#!/usr/bin/env python3
"""Checks the downloads of the test tools against a small web server that misbehaves:

    python tools/ci/test_fetch.py
"""
import hashlib
import io
import json
import sys
import tempfile
import threading
import time
import unittest
import urllib.error
import zipfile
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import modded_smoke as ms  # noqa: E402
import pause_smoke as ps  # noqa: E402


def jar(mod_id, filler=5000):
    out = io.BytesIO()
    with zipfile.ZipFile(out, "w") as z:
        z.writestr("fabric.mod.json", json.dumps({"id": mod_id}))
        z.writestr("data", bytes(i * 7 % 251 for i in range(filler)))
    return out.getvalue()


def hashes(data):
    return {"sha1": hashlib.sha1(data).hexdigest(), "sha512": hashlib.sha512(data).hexdigest()}


class Web(BaseHTTPRequestHandler):
    files = {}      # path -> bytes
    trouble = {}    # path -> list of what goes wrong with the next requests
    asked = []

    def do_GET(self):
        Web.asked.append(self.path)
        data = Web.files.get(self.path)
        todo = Web.trouble.get(self.path) or [None]
        what = todo.pop(0)
        if data is None or isinstance(what, int):
            self.send_error(what or 404)
            return
        self.send_response(200)
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        if what == "wrong":
            data = bytes(len(data))
        if what in ("stall", "cut"):
            self.wfile.write(data[:len(data) // 2])
            self.wfile.flush()
            if what == "stall":
                time.sleep(ps.FETCH_TIMEOUT * 3)
            self.close_connection = True
            return
        self.wfile.write(data)

    def log_message(self, *args):
        pass


class FetchTest(unittest.TestCase):

    @classmethod
    def setUpClass(cls):
        ps.FETCH_TIMEOUT, ps.FETCH_PAUSE = 0.5, 0.01
        cls.server = ThreadingHTTPServer(("127.0.0.1", 0), Web)
        cls.server.daemon_threads = True
        threading.Thread(target=cls.server.serve_forever, daemon=True).start()
        cls.url = f"http://127.0.0.1:{cls.server.server_address[1]}"

    @classmethod
    def tearDownClass(cls):
        cls.server.shutdown()
        cls.server.server_close()

    def setUp(self):
        Web.files, Web.trouble, Web.asked = {}, {}, []
        self.temp = tempfile.TemporaryDirectory()
        self.folder = Path(self.temp.name)
        self.addCleanup(self.temp.cleanup)

    def get(self, name, data, *trouble, listed=True):
        Web.files["/" + name] = data
        Web.trouble["/" + name] = list(trouble)
        extra = (len(data), hashes(data)) if listed else ()
        return ps.fetch(f"{self.url}/{name}", self.folder / name, *extra)

    def check(self, name, data, requests):
        self.assertEqual((self.folder / name).read_bytes(), data)
        self.assertEqual(len(Web.asked), requests)
        self.assertEqual([p.name for p in self.folder.iterdir()], [name])

    def test_whole_file_is_kept(self):
        data = jar("a")
        (self.folder / "a.jar").write_bytes(data)
        self.get("a.jar", data)
        self.check("a.jar", data, 0)

    def test_cut_short_file_is_fetched_again(self):
        data = jar("a")
        for listed in (True, False):
            Web.asked = []
            (self.folder / "a.jar").write_bytes(data[:2000])
            self.get("a.jar", data, listed=listed)
            self.check("a.jar", data, 1)

    def test_same_size_with_other_contents_is_fetched_again(self):
        data = jar("a")
        (self.folder / "a.jar").write_bytes(bytes(len(data)))
        self.get("a.jar", data)
        self.check("a.jar", data, 1)

    def test_timeout_lost_connection_and_busy_server_are_tried_again(self):
        data = jar("a")
        self.get("a.jar", data, "stall", "cut", 503, 429)
        self.check("a.jar", data, 5)

    def test_cut_connection_is_noticed_without_a_list(self):
        data = b"no table of contents" * 1000
        self.get("a.bin", data, "cut", listed=False)
        self.check("a.bin", data, 2)

    def test_wrong_contents_are_never_kept(self):
        data = jar("a")
        with self.assertRaises(OSError):
            self.get("a.jar", data, *["wrong"] * ps.FETCH_TRIES)
        self.assertEqual(len(Web.asked), ps.FETCH_TRIES)
        self.assertEqual(list(self.folder.iterdir()), [])

    def test_missing_page_fails_at_once(self):
        with self.assertRaises(urllib.error.HTTPError):
            ps.fetch(f"{self.url}/none.jar", self.folder / "none.jar")
        self.assertEqual(len(Web.asked), 1)

    def pack(self):
        """A pack of five server mods, a client mod, a config and a mod of its own."""
        entries = []
        for name in [*(f"mods/m{i}.jar" for i in range(5)), "mods/screen.jar", "config/a.zip"]:
            data = jar(Path(name).stem)
            Web.files["/" + name] = data
            entry = {"path": name, "downloads": [f"{self.url}/{name}"], "fileSize": len(data),
                     "hashes": hashes(data)}
            if "screen" in name:
                entry["env"] = {"client": "required", "server": "unsupported"}
            entries.append(entry)
        out = io.BytesIO()
        with zipfile.ZipFile(out, "w") as z:
            z.writestr("modrinth.index.json", json.dumps(
                {"files": entries, "dependencies": {"fabric-loader": "0.15"}}))
            z.writestr("overrides/mods/own.jar", jar("own"))
            z.writestr("overrides/config/b.txt", "b")
        data = out.getvalue()
        Web.files["/pack.mrpack"] = data
        listing = {"url": f"{self.url}/pack.mrpack", "filename": "pack.mrpack",
                   "size": len(data), "hashes": hashes(data)}
        ms.pick_version = lambda slug, number, mc: ({"version_number": number}, listing)

    def check_pack(self, result):
        jars, overlay, loader = result
        self.assertEqual([j.name for j in jars], [*(f"m{i}.jar" for i in range(5)), "own.jar"])
        for j in jars[:5]:
            self.assertEqual(j.read_bytes(), Web.files["/mods/" + j.name])
        self.assertEqual((overlay / "config/a.zip").read_bytes(), Web.files["/config/a.zip"])
        self.assertEqual(list((overlay / "mods").iterdir()), [])
        self.assertEqual(loader, "0.15")
        self.assertEqual(list(self.folder.rglob("*.part")), [])

    def test_pack_goes_on_where_it_stopped(self):
        original = ms.pick_version
        self.addCleanup(setattr, ms, "pick_version", original)
        self.pack()
        # What a stopped run of the old script leaves: whole files, a cut-short one, the rest none.
        mods = self.folder / "overlay" / "mods"
        mods.mkdir(parents=True)
        for i in range(2):
            (mods / f"m{i}.jar").write_bytes(Web.files[f"/mods/m{i}.jar"])
        (mods / "m2.jar").write_bytes(Web.files["/mods/m2.jar"][:1500])
        Web.trouble["/mods/m3.jar"] = ["stall"]
        self.check_pack(ms.fetch_pack("p@1", "1.20.1", self.folder))
        self.assertEqual(sorted(Web.asked), sorted(
            ["/pack.mrpack", "/mods/m2.jar", "/mods/m3.jar", "/mods/m3.jar", "/mods/m4.jar",
             "/mods/screen.jar", "/config/a.zip"]))
        # A second run finds everything, also the mods that the first one moved.
        Web.asked = []
        self.check_pack(ms.fetch_pack("p@1", "1.20.1", self.folder))
        self.assertEqual(Web.asked, [])
        # A moved mod that was damaged since is fetched again.
        (self.folder / "m1.jar").write_bytes(b"x")
        self.check_pack(ms.fetch_pack("p@1", "1.20.1", self.folder))
        self.assertEqual(Web.asked, ["/mods/m1.jar"])

    def test_stopped_minecraft_download_starts_over(self):
        base, runs = self.folder / "base", []
        cache = base / "server-cache"
        cache.mkdir(parents=True)
        (cache / "server.jar").write_bytes(b"half")
        (base / "fabric-server-launch.jar").write_bytes(b"x")

        class Done:
            stdout = "no connection"

        def launcher(*args, cwd, **kwargs):
            self.assertFalse((cwd / "server.jar").exists())
            runs.append(cwd)
            (cwd / "server.jar").write_bytes(b"half" if len(runs) == 1 else b"whole")
            if len(runs) > 1:
                (cwd / "logs").mkdir()
                (cwd / "logs" / "latest.log").write_text("You need to agree to the EULA")
            return Done

        original = ps.subprocess.run
        ps.subprocess.run = launcher
        self.addCleanup(setattr, ps.subprocess, "run", original)
        ps.fill_server_cache("java", base)
        self.assertEqual((cache / "server.jar").read_bytes(), b"whole")
        ps.fill_server_cache("java", base)
        self.assertEqual(len(runs), 2)


if __name__ == "__main__":
    unittest.main()
