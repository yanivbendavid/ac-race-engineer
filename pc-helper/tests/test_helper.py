import ctypes
import json
import os
import socket
import struct
import tempfile
import threading
import unittest
import urllib.error
import urllib.request
from pathlib import Path

import sim_game as G
from acre import cm, content, server, shm
from acre.analysis import AnalysisError, Line
from acre.recorder import Recorder, pack, unpack
from acre.service import NotFound, Service
from acre.store import Store


class Layout(unittest.TestCase):
    def test_offsets(self):
        # Worked out by hand from Content Manager's structs.
        off = lambda s, f: getattr(s, f).offset
        self.assertEqual(off(shm.Physics, "accG"), 44)
        self.assertEqual(off(shm.Physics, "fuel"), 12)
        self.assertEqual(off(shm.Physics, "wheelsPressure"), 88)
        self.assertEqual(off(shm.Physics, "tyreCoreTemperature"), 152)
        self.assertEqual(off(shm.Physics, "numberOfTyresOut"), 244)
        self.assertEqual(off(shm.Physics, "airTemp"), 288)
        self.assertEqual(off(shm.Physics, "roadTemp"), 292)
        self.assertEqual(off(shm.Graphics, "completedLaps"), 132)
        self.assertEqual(off(shm.Graphics, "tyreCompound"), 176)
        self.assertEqual(off(shm.Graphics, "normalizedCarPosition"), 248)
        self.assertEqual(off(shm.Graphics, "carCoordinates"), 252)
        self.assertEqual(off(shm.Static, "carModel"), 68)
        self.assertEqual(off(shm.Static, "track"), 134)
        self.assertEqual(off(shm.Static, "sectorCount"), 400)


class Recording(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.drv = G.Driver(G.circuit())

    def run_frames(self, *groups):
        laps, skips = [], []
        r = Recorder(laps.append, skips.append)
        for g in groups:
            for d in g:
                r.feed(G.frame(d))
        return laps, skips

    def lap(self, done, last=0, **o):
        return list(self.drv.frames(done, last, **o))

    @property
    def ms(self):
        return round(self.drv.lap_s * 1000)

    def test_outlap_skipped_then_laps_with_official_times(self):
        ms = self.ms
        laps, skips = self.run_frames(self.lap(0, pit=1), self.lap(1, ms), self.lap(2, ms), self.lap(3, ms)[:5])
        self.assertEqual([l.time_ms for l in laps], [ms, ms])
        self.assertEqual(skips, ["drove through the pits"])

    def test_late_official_time(self):
        nxt = self.lap(1, self.ms)
        for d in nxt[:20]:
            d["iLastTime"] = 99999999
        laps, _ = self.run_frames(self.lap(0), nxt[:60])
        self.assertEqual(laps[0].time_ms, self.ms)

    def test_restart_pause_replay_teleport(self):
        a = self.lap(0)
        laps, _ = self.run_frames(a[:500], self.lap(0), self.lap(1, self.ms)[:5])
        self.assertEqual(len(laps), 1)
        paused = a[:500] + [dict(a[499], status=3)] * 300 + a[500:]
        laps, _ = self.run_frames(paused, self.lap(1, self.ms)[:5])
        self.assertEqual(len(laps), 1)
        laps, _ = self.run_frames([dict(d, status=1) for d in a], [dict(d, status=1) for d in self.lap(1, self.ms)])
        self.assertEqual(laps, [])
        jump = a[:500] + [dict(d, x=d["x"] + 400) for d in a[500:]]
        laps, skips = self.run_frames(jump, self.lap(1, self.ms)[:5])
        self.assertEqual((laps, skips), ([], ["car was moved"]))

    def test_cuts_counted_once_each(self):
        a = self.lap(0)
        for i in list(range(300, 340)) + list(range(900, 910)):
            a[i]["tyres_out"] = 4
        laps, _ = self.run_frames(a, self.lap(1, self.ms)[:5])
        self.assertEqual(laps[0].cuts, 2)
        self.assertEqual(unpack(pack(laps[0].data)), laps[0].data)


class Files(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)

    def test_content(self):
        _, length = G.write_game(self.root)
        c = content.Content(self.root)
        self.assertEqual(c.car_name("test_car"), "Test Car GT")
        self.assertEqual(c.track_name("testring", ""), "Test Ring")
        self.assertAlmostEqual(c.track_length("testring", ""), length, delta=2)
        self.assertEqual(c.ai_line_count(), 1)
        self.assertEqual(c.car_name("..\\..\\secret"), "..\\..\\secret")
        with self.assertRaises(FileNotFoundError):
            c.ai_line("..", "")

    def test_track_length_texts(self):
        G.write_game(self.root)
        ui = self.root / "content/tracks/testring/ui/ui_track.json"
        for text, want in (("5793", 5793), ("5.793 km", 5793), ("5,793 m", 5793), ("20.8km", 20800), ("4.3", 4300)):
            ui.write_text(json.dumps({"length": text}))
            self.assertAlmostEqual(content.Content(self.root).track_length("testring", ""), want, delta=1, msg=text)

    def test_damaged_ai_line(self):
        p = self.root / "a.ai"
        for b in (struct.pack("<4i", 7, 10 ** 6, 0, 0) + b"\0" * 50, struct.pack("<4i", 5, 100, 0, 0) + b"\0" * 5000):
            p.write_bytes(b)
            with self.assertRaises(ValueError):
                content.AiLine(p)

    def test_sections(self):
        G.write_game(self.root)
        d = self.root / "content/tracks/testring/data"
        d.mkdir()
        (d / "sections.ini").write_text("[SECTION_0]\nIN=0.1\nOUT=0.2\nTEXT=Curva Grande\n[SECTION_1]\nIN=x\n")
        self.assertEqual(content.Content(self.root).sections("testring", ""), [(.1, .2, "Curva Grande")])

    def test_sessions(self):
        d = self.root / "Sessions"
        G.cm_session(d / "261229-201500.json", [90000, 88000, 91000], cuts=(1,))
        G.cm_session(d / "261230-201500.json", [89500], online=True)
        (d / "bad.json").write_text("{not json")
        (d / "odd.json").write_text('{"players": 5, "sessions": [{"laps": 3}]}')
        s = cm.Sessions(d)
        rows = s.all()
        self.assertEqual([r["id"] for r in rows], ["261230-201500", "261229-201500"])
        self.assertEqual([cm.best_ms(r) for r in rows], [89500, 90000])   # 88000 had a cut
        self.assertEqual(rows[0]["car"], "test_car")
        self.assertEqual(s.unreadable, 2)


class EndToEnd(unittest.TestCase):
    """Drive laps, then ask over HTTP the way the phone will."""

    @classmethod
    def setUpClass(cls):
        cls.tmp = tempfile.TemporaryDirectory()
        root = Path(cls.tmp.name)
        cls.pts, cls.length = G.write_game(root)
        line = Line(cls.pts)
        # Learn where the corners are, then hide a known mistake in two of them.
        from acre.analysis import find_corners
        cs = [(a * line.ds, b * line.ds) for a, b, _ in find_corners(line, 0)]
        cls.n_corners = len(cs)
        cls.brake_at, cls.apex_at = 1, 5
        b0, a0 = cs[cls.brake_at], cs[cls.apex_at]
        bad = [(b0[0] - 200, b0[0] + 10, "brake", .6), (a0[0] - 5, a0[1] + 5, "apex", .85)]
        cls.store = Store(root / "laps.db")
        cls.sessions = root / "Sessions"
        rec = Recorder(cls.store.add_lap)
        good, poor = cls.good, cls.poor = G.Driver(cls.pts), G.Driver(cls.pts, bad)
        cls.good_ms, cls.poor_ms = round(good.lap_s * 1000), round(poor.lap_s * 1000)
        last = 0
        for i, d in enumerate((poor, good, good, poor, good)):
            for fr in d.frames(i, last, seed=i):
                rec.feed(G.frame(fr))
            last = round(d.lap_s * 1000)
        G.cm_session(cls.sessions / "261229-201500.json", [cls.good_ms + 900])
        G.cm_session(cls.sessions / "261230-201500.json", [cls.poor_ms, cls.good_ms, cls.good_ms, cls.poor_ms])
        svc = Service(cls.store, content.Content(root), cm.Sessions(cls.sessions), rec)
        cls.pair = server.Pairing()
        cls.srv = server.Server(("127.0.0.1", 0), server.make_handler(svc, cls.store, cls.pair))
        threading.Thread(target=cls.srv.serve_forever, daemon=True).start()
        cls.token = cls.call("pair", {"code": cls.pair.code, "name": "Pixel"}, token=None)[1]["token"]

    @classmethod
    def tearDownClass(cls):
        cls.srv.shutdown()
        cls.srv.server_close()
        cls.store.db.close()
        cls.tmp.cleanup()

    @classmethod
    def call(cls, path, body=None, token=""):
        r = urllib.request.Request(f"http://127.0.0.1:{cls.srv.server_port}/api/{path}",
                                   json.dumps(body).encode() if body is not None else None)
        token = cls.token if token == "" else token
        if token:
            r.add_header("Authorization", "Bearer " + token)
        try:
            with urllib.request.urlopen(r, timeout=60) as x:
                return x.status, json.load(x)
        except urllib.error.HTTPError as e:
            return e.code, json.load(e)

    def test_locked_until_paired(self):
        for p in ("status", "home", "sessions", "laps", "laps/1/analysis", "stats", "live", "goal", "coach", "combos", "progress", "photos/test_car"):
            self.assertEqual(self.call(p, token=None)[0], 401, p)
            self.assertEqual(self.call(p, token="wrong")[0], 401, p)
        self.assertEqual(self.call("hello", token=None)[1]["app"], "ac-race-engineer")

    def test_pairing_code_changes(self):
        p = server.Pairing()
        used = p.code
        self.assertTrue(p.check(used))
        self.assertFalse(p.check(used) and used != p.code)
        first = p.code
        for _ in range(5):
            p.check("wrong")
        self.assertNotEqual(first, p.code)
        self.assertFalse(p.check(p.code))    # locked for a while after five tries

    def laps(self):
        rows = self.call("laps")[1]["laps"]
        return {k: next(l["id"] for l in rows if l["time_ms"] == ms)
                for k, ms in (("good", self.good_ms), ("poor", self.poor_ms))}

    def test_against_best_finds_the_planted_mistakes(self):
        code, r = self.call(f"laps/{self.laps()['poor']}/analysis?against=best")
        self.assertEqual(code, 200, r)
        self.assertAlmostEqual(r["gap_s"], (self.poor_ms - self.good_ms) / 1000, delta=.002)
        self.assertAlmostEqual(sum(c["loss_s"] for c in r["corners"]), r["gap_s"], delta=.01)
        self.assertEqual(set(r["ranked"][:2]), {self.brake_at, self.apex_at})
        b, a = r["corners"][self.brake_at], r["corners"][self.apex_at]
        self.assertRegex(b["fix"], r"^Brake \d+ m later$")
        self.assertRegex(a["fix"], r"^Carry \d+ km/h more")
        for i, c in enumerate(r["corners"]):
            if i not in (self.brake_at, self.apex_at):
                self.assertLess(abs(c["loss_s"]), .06, c)

    def test_sectors_add_up(self):
        r = self.call(f"laps/{self.laps()['poor']}/analysis?against=best")[1]
        self.assertEqual(len(r["sectors"]), 3)
        self.assertAlmostEqual(sum(r["sectors"]), r["gap_s"], delta=.004)

    def test_data_from_first_version(self):
        import sqlite3
        import zlib
        from acre.recorder import COLUMNS
        d = self.store.lap_data(self.laps()["good"])
        n = len(d["t"])
        old = zlib.compress(n.to_bytes(4, "little") + b"".join(d[c].tobytes() for c in COLUMNS[:-1]))
        got = unpack(old)
        self.assertNotIn("sector", got)
        self.assertEqual(got["lon"], d["lon"])
        from acre.analysis import LapTrace
        self.assertEqual(LapTrace(Line(self.pts), got, self.good_ms).sectors, [])
        with tempfile.TemporaryDirectory() as t:
            db = sqlite3.connect(t + "/a.db")
            db.execute("CREATE TABLE goals(id INTEGER PRIMARY KEY, created REAL, car TEXT, track TEXT,"
                       " layout TEXT, corner TEXT, fix TEXT, loss_s REAL)")
            db.execute("INSERT INTO goals VALUES(1,0,'c','t','','T1','x',.1)")
            db.commit()
            db.close()
            s = Store(t + "/a.db")
            self.assertIsNone(s.goal()["lap_id"])
            s.db.close()

    def test_against_ideal(self):
        code, r = self.call(f"laps/{self.laps()['good']}/analysis")
        self.assertEqual(code, 200, r)
        ref = r["reference"]["time_ms"]
        self.assertTrue(.95 * self.good_ms < ref < self.good_ms, (ref, self.good_ms))
        self.assertEqual(r["compared_with"]["estimated"], True)
        top = max(r["reference"]["kmh"])
        for v, g, b in zip(r["reference"]["kmh"], r["reference"]["gas"], r["reference"]["brake"]):
            if v > top - .5 and not b:
                self.assertEqual(g, 1)
        self.assertEqual(len(r["corners"]), self.n_corners)
        n = len(r["you"]["x"])
        for k in ("x", "y", "kmh", "gas", "brake"):
            self.assertEqual((len(r["you"][k]), len(r["reference"][k])), (n, n))
        self.assertEqual(len(r["delta_s"]), n + 1)

    def test_line_advice_only_when_off_the_line(self):
        from acre.analysis import _fix
        ref = {"brake": 10, "min_kmh": 100, "peak_brake": 1, "throttle": 50, "offset_m": 0.0}
        self.assertEqual(_fix({**ref, "offset_m": -2.0}, ref, .2, .1, 3)[0], "line")
        self.assertEqual(_fix({**ref, "offset_m": .3}, ref, .2, .1, 3)[0], "apex")
        self.assertEqual(_fix({**ref, "offset_m": .3}, ref, .1, .2, 3)[0], "throttle")

    def test_screens(self):
        h = self.call("home")[1]
        self.assertEqual(h["last"]["best_ms"], self.good_ms)
        self.assertEqual(h["last"]["previous_best_ms"], self.good_ms + 900)
        self.assertEqual(h["last"]["track_name"], "Test Ring")
        shown = next(l for l in self.call("laps")[1]["laps"] if l["id"] == h["last"]["review_lap_id"])
        self.assertEqual(shown["time_ms"], h["last"]["best_ms"])
        g = self.call("goal", {"lap_id": self.laps()["poor"], "corner": 1})[1]
        self.assertEqual(self.call("home")[1]["goal"]["corner"], g["corner"])
        self.assertEqual((g["lap_id"], g["corner_index"]), (self.laps()["poor"], 1))
        self.assertEqual(self.call("stats?days=1")[0], 200)
        c = self.call("combos")[1]["combos"][0]
        q = f"car={c['car']}&track={c['track']}&layout={c['layout']}"
        self.assertEqual(self.call(f"stats?{q}")[1]["focus"]["car"], c["car"])
        self.assertEqual(self.call(f"coach?{q}")[1]["focus"]["car"], c["car"])
        self.assertEqual(self.call("stats?car=never&track=driven")[1]["focus"]["trend"], [])
        ids = self.laps()
        self.assertEqual(self.call(f"laps/{ids['poor']}/analysis?against={ids['good']}")[1]["compared_with"]["lap_id"], ids["good"])
        s = self.call("stats")[1]
        self.assertEqual(s["laps"], 5)
        self.assertEqual(s["km"], round(5 * self.length / 1000))
        self.assertEqual(len(s["focus"]["trend"]), 2)
        self.assertIsNotNone(s["focus"]["ideal_ms"])
        d = self.call("sessions/261230-201500")[1]
        self.assertIsNotNone(d["parts"][0]["laps"][1]["recorded_id"])

    def test_report_file(self):
        import base64
        import zipfile
        from acre import report
        root = Path(self.tmp.name)
        svc = Service(self.store, content.Content(root), cm.Sessions(self.sessions))
        with tempfile.TemporaryDirectory() as t:
            with zipfile.ZipFile(report.write(svc, t, (root,))) as z:
                text = z.read("report.json").decode()
        d = json.loads(text)
        self.assertEqual(len(d["laps"]), 4)   # the fifth was never finished
        want = self.store.lap_data(d["laps"][0]["id"])
        self.assertEqual(unpack(base64.b64decode(d["laps"][0]["data"])), want)
        self.assertEqual(len(d["ideal_line"]["points"]), len(self.pts))
        self.assertEqual(len(d["analysis"]["corners"]), self.n_corners)
        for secret in ("Pixel", str(root), "Rival", '"Me"'):
            self.assertNotIn(secret, text)
        home = r"C:\Users\Ann"
        for said in (home + r"\x.ai", str(OSError(2, "No such file", home + r"\x.ai")), repr(home)):
            self.assertNotIn("Ann", report.scrub(json.dumps({"e": said}), (home,)), said)

    def test_live_gap(self):
        rec = Recorder(lambda lap: None)
        svc = Service(self.store, content.Content(Path(self.tmp.name)), cm.Sessions(self.sessions), rec)
        self.assertEqual(svc.live(), {"driving": False})
        poor, good = self.poor, self.good
        for i, fr in enumerate(poor.frames(3, self.good_ms)):
            rec.feed(G.frame(fr))
            if i % 400 == 200:
                s = fr["normalizedCarPosition"] * good.L
                k = min(range(len(good.cum)), key=lambda j: abs(good.cum[j] - s))
                self.assertAlmostEqual(svc.live()["gap_s"], fr["iCurrentTime"] / 1000 - good.T[k], delta=.1)
        self.assertGreater(svc.live()["gap_s"], .5)
        self.assertEqual(svc.live()["best_ms"], self.good_ms)

    def test_photos(self):
        skins = Path(self.tmp.name) / "content/cars/test_car/skins"
        jpg = lambda c: b"\xff\xd8\xff" + c * 50
        for name, raw in (("00_blue", jpg(b"b")), ("01_red", jpg(b"r")), ("02_fake", b"<script>")):
            (skins / name).mkdir(parents=True)
            (skins / name / "preview.jpg").write_bytes(raw)
        c = content.Content(Path(self.tmp.name))
        self.assertEqual(c.car_photo("test_car"), jpg(b"b"))
        self.assertEqual(c.car_photo("test_car", "01_red"), jpg(b"r"))
        for skin in ("02_fake", "../../x", "gone"):
            self.assertEqual(c.car_photo("test_car", skin), jpg(b"b"), skin)
        (Path(self.tmp.name) / "content/secret/skins/a").mkdir(parents=True)
        (Path(self.tmp.name) / "content/secret/skins/a/preview.jpg").write_bytes(jpg(b"s"))
        r = urllib.request.Request(f"http://127.0.0.1:{self.srv.server_port}/api/photos/test_car", headers={"Authorization": "Bearer " + self.token})
        with urllib.request.urlopen(r) as x:
            self.assertEqual((x.headers["Content-Type"], x.read()), ("image/jpeg", jpg(b"b")))
        for bad in ("..%2fsecret", "%2e%2e", "other", "..%5csecret"):
            self.assertEqual(self.call("photos/" + bad)[0], 404, bad)

    def test_outline(self):
        o = self.call("home")[1]["last"]["outline"]
        self.assertEqual(len(o), 180)
        self.assertEqual((min(o), max(o)), (0, 100))
        self.assertIsNone(content.Content(Path(self.tmp.name)).outline("nowhere", ""))
        self.assertIsNone(content.Content(None).outline("testring", ""))
        bad = Path(self.tmp.name) / "content/tracks/cut/ai/fast_lane.ai"
        bad.parent.mkdir(parents=True)
        bad.write_bytes(b"\x07\0\0\0\xff\0\0\0")
        self.assertIsNone(content.Content(Path(self.tmp.name)).outline("cut", ""))

    def test_home_figures(self):
        last = self.call("home")[1]["last"]
        self.assertEqual((last["clean_laps"], last["typical_ms"]), (4, round((self.good_ms + self.poor_ms) / 2)))
        self.assertIsNone(last["fuel_per_lap"])   # this game published no fuel

    def test_bad_requests(self):
        for p, want in (("laps/999/analysis", 404), ("laps/abc/analysis", 404), ("laps/1/analysis?against=x", 400),
                        ("sessions/..%2f..", 404), ("nothing", 404)):
            self.assertEqual(self.call(p)[0], want, p)
        for b in ({}, {"lap_id": "x", "corner": 0}, [1]):
            self.assertEqual(self.call("goal", b)[0], 400, b)

    def test_only_local_addresses(self):
        for a, ok in (("192.168.1.9", True), ("127.0.0.1", True), ("::ffff:10.0.0.2", True), ("8.8.8.8", False)):
            self.assertEqual(server.is_local(a), ok)

    def test_own_addresses(self):
        for a in server.addresses():
            self.assertTrue(server.is_local(a) and not a.startswith("127."), a)

    def test_discovery(self):
        stop = threading.Event()
        with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as probe:
            probe.bind(("127.0.0.1", 0))
            port = probe.getsockname()[1]
        t = threading.Thread(target=server.discovery, args=(1234, stop, port, "127.0.0.1"))
        t.start()
        with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as s:
            s.settimeout(.5)
            for _ in range(10):
                s.sendto(server.ASK, ("127.0.0.1", port))
                try:
                    r = json.loads(s.recv(500))
                    break
                except OSError:
                    continue
        stop.set()
        t.join()
        self.assertEqual(r["port"], 1234)


class SeveralLaps(unittest.TestCase):
    """Habits, goal results, best corners and coasting, from laps with planted mistakes."""

    @classmethod
    def setUpClass(cls):
        from acre.analysis import find_corners
        cls.tmp = tempfile.TemporaryDirectory()
        cls.root = Path(cls.tmp.name)
        cls.pts, _ = G.write_game(cls.root)
        line = Line(cls.pts)
        cls.cs = [(a * line.ds, b * line.ds) for a, b, _ in find_corners(line, 0)]
        cls.clean = G.Driver(cls.pts)
        cls.habit = G.Driver(cls.pts, [cls.apex(5, .88)])
        cls.both = G.Driver(cls.pts, [cls.apex(5, .88), cls.apex(2, .7)])

    @classmethod
    def tearDownClass(cls):
        cls.tmp.cleanup()

    @classmethod
    def apex(cls, i, f):
        return cls.cs[i][0] - 5, cls.cs[i][1] + 5, "apex", f

    def service(self):
        store = Store(":memory:")
        self.addCleanup(store.db.close)
        self.clock = 1000.0
        return Service(store, content.Content(self.root), cm.Sessions(self.root / "none"))

    def drive(self, svc, *drivers, edit=lambda f: f, cuts=0):
        """Records each driver's lap and returns their ids."""
        ids, laps = [], []
        for j, d in enumerate(drivers):
            r = Recorder(laps.append, clock=lambda: self.clock)
            for f in d.frames(0, 0, seed=j):
                r.feed(G.frame(edit(f)))
            for f in list(d.frames(1, round(d.lap_s * 1000), seed=9))[:3]:
                r.feed(G.frame(f))
            self.clock += 100
        for l in laps:
            l.cuts = cuts
            ids.append(svc.store.add_lap(l))
        self.assertEqual(len(ids), len(drivers))
        return ids

    def test_repeated_loss_is_a_habit_and_one_mistake_is_not(self):
        svc = self.service()
        self.drive(svc, self.clean, self.habit)
        self.assertRegex(svc.coach()["focus"]["note"], "3 clean laps")
        self.drive(svc, self.habit, self.both, self.habit)
        f = svc.coach()["focus"]
        self.assertEqual(f["laps_used"], 5)
        self.assertEqual(f["habits"][0]["corner_index"], 5)
        self.assertEqual((f["habits"][0]["laps"], f["habits"][0]["of"]), (4, 5))
        self.assertRegex(f["habits"][0]["fix"], r"^Carry \d+ km/h more")
        self.assertNotIn(2, [h["corner_index"] for h in f["habits"]])
        self.assertTrue(svc.store.lap(f["habits"][0]["lap_id"]))

    def test_slow_and_cut_laps_are_left_out(self):
        svc = self.service()
        self.drive(svc, self.clean, self.clean, self.clean)
        cruise = G.Driver(self.pts, [(0, 1e9, "apex", .75)])
        self.drive(svc, cruise)
        self.drive(svc, self.clean, cuts=1)
        self.assertEqual(svc.coach()["focus"]["laps_used"], 3)

    def test_laps_up_to_110_percent_count(self):
        svc = self.service()
        best = self.drive(svc, self.clean, self.clean, self.clean)[0]
        ms = svc.store.lap(best)["time_ms"]
        blob, combo = svc.store.lap_blob(best), ("test_car", "testring", "")
        for share in (1.09, 1.11):
            svc.store._w("INSERT INTO laps(car,track,layout,session,started,time_ms,cuts,samples,data)"
                         " VALUES(?,?,?,0,5000,?,0,1,?)", *combo, round(ms * share), blob)
        used = [l["time_ms"] for l in svc._pushed(combo)[1]]
        self.assertIn(round(ms * 1.09), used)
        self.assertNotIn(round(ms * 1.11), used)

    def test_compare_any_two_laps(self):
        svc = self.service()
        a, b = self.drive(svc, self.clean, self.habit)[:2]
        r, back = svc.analyse(a, b), svc.analyse(b, a)
        self.assertEqual((r["compared_with"]["kind"], r["compared_with"]["lap_id"]), ("lap", b))
        self.assertAlmostEqual(r["gap_s"], -back["gap_s"], delta=.02)
        blob = svc.store.lap_blob(a)
        other = svc.store._w("INSERT INTO laps(car,track,layout,session,started,time_ms,cuts,samples,data)"
                             " VALUES('other_car','testring','',0,5000,90000,0,1,?)", blob)
        with self.assertRaises(AnalysisError):
            svc.analyse(a, other)
        with self.assertRaises(NotFound):
            svc.analyse(a, 99999)

    def test_choosing_the_car_and_track(self):
        svc = self.service()
        self.drive(svc, self.clean, self.clean, self.clean)
        combo = ("test_car", "testring", "")
        blob = svc.store.lap_blob(1)
        svc.store._w("INSERT INTO laps(car,track,layout,session,started,time_ms,cuts,samples,data)"
                     " VALUES('other_car','testring','',0,99999999999,90000,0,1,?)", blob)
        cs = svc.combos()["combos"]
        self.assertEqual([c["car"] for c in cs], ["other_car", "test_car"])   # latest first
        self.assertEqual(cs[1]["recorded"], len(svc.store.laps(combo)))
        self.assertEqual({l["car"] for l in svc.laps(100, combo)["laps"]}, {"test_car"})
        self.assertEqual(svc.coach()["focus"]["car"], "other_car")
        self.assertEqual(svc.coach(combo)["focus"]["laps_used"], 3)
        f = svc.stats(combo)["focus"]
        self.assertEqual((f["car"], f["best_ms"]), ("test_car", svc.store.quickest(combo)[0]["time_ms"]))

    def test_progress(self):
        svc = self.service()
        self.assertIsNone(svc.progress()["focus"])
        self.drive(svc, *[self.habit] * 5)
        f = svc.progress()["focus"]
        self.assertEqual((f["laps"], f["corners"]), (5, []))
        self.assertIn("6 clean laps", f["note"])
        new = self.drive(svc, *[self.clean] * 5)
        f = svc.progress()["focus"]
        self.assertEqual((f["laps"], f["compared"], f["note"]), (10, 5, None))
        self.assertEqual((f["from"], f["to"]), (1000, 1900))
        c = f["corners"][0]
        self.assertEqual((c["corner_index"], c["trend"], c["lap_id"]), (5, "quicker", new[-1]))
        self.assertAlmostEqual(c["change_s"], self.clean.lap_s - self.habit.lap_s, delta=.03)
        self.assertEqual(len(c["times_s"]), 10)
        self.assertEqual({x["trend"] for x in f["corners"][1:]}, {"same"})
        self.assertIs(svc.progress()["focus"]["corners"], f["corners"])   # kept until a lap is added

    def test_progress_over_many_laps(self):
        svc = self.service()
        ids = self.drive(svc, self.habit, self.clean)
        row, blob = svc.store.lap(ids[0]), [svc.store.lap_blob(i) for i in ids]
        for i in range(60):
            svc.store._w("INSERT INTO laps(car,track,layout,session,started,time_ms,cuts,samples,data) VALUES(?,?,?,?,?,?,0,?,?)",
                         row["car"], row["track"], row["layout"], 0, 2000 + i, row["time_ms"], row["samples"], blob[i > 30])
        f = svc.progress()["focus"]
        self.assertEqual((f["laps"], len(f["corners"][0]["times_s"])), (62, 30))
        self.assertEqual((f["from"], f["to"]), (1000, 2059))
        self.assertEqual(f["corners"][0]["trend"], "quicker")

    def test_fuel_and_tyres(self):
        svc = self.service()
        self.drive(svc, self.clean)   # as recorded before 0.5.0
        svc.store._w("UPDATE laps SET state=NULL")
        burn = lambda f: {**f, "fuel": 40 - 2.5 * f["normalizedCarPosition"], "tyre_c": (80, 81, 82, 83),
                          "tyre_psi": (26, 26.5, 27, 27.5), "air": 22, "road": 31}
        new = self.drive(svc, self.clean, edit=burn)[0]
        rows = {l["id"]: l["state"] for l in svc.laps()["laps"]}
        self.assertEqual(rows.pop(new), {"fuel_used": 2.5, "tyre_c": [80, 81, 82, 83], "tyre_psi": [26, 26.5, 27, 27.5],
                                         "air_c": 22, "road_c": 31})
        self.assertEqual(list(rows.values()), [None])
        svc.recorder = Recorder(lambda lap: None)
        svc.recorder.feed(G.frame(burn(list(self.clean.frames(0, 0))[0])))
        live = svc.live()
        self.assertEqual((live["fuel_laps"], live["tyre_c"]), (16, [80, 81, 82, 83]))
        quiet = self.drive(svc, self.clean)[0]
        self.assertEqual(set(svc._lap(svc.store.lap(quiet))["state"].values()), {None})

    def test_laps_file_from_before_0_5(self):
        import sqlite3
        with tempfile.TemporaryDirectory() as t:
            p = Path(t) / "laps.db"
            db = sqlite3.connect(p)
            db.execute("CREATE TABLE laps(id INTEGER PRIMARY KEY, car TEXT NOT NULL, track TEXT NOT NULL, layout TEXT NOT NULL,"
                       " session INTEGER, started REAL, time_ms INTEGER NOT NULL, cuts INTEGER NOT NULL, samples INTEGER, data BLOB NOT NULL)")
            db.execute("INSERT INTO laps VALUES(1,'a','b','',0,1,90000,0,1,x'00')")
            db.commit()
            db.close()
            for _ in range(2):
                s = Store(p)
                self.assertEqual((s.lap(1)["time_ms"], s.lap(1)["state"]), (90000, None))
                s.db.close()

    def test_best_corners(self):
        svc = self.service()
        a, b = G.Driver(self.pts, [self.apex(5, .88)]), G.Driver(self.pts, [self.apex(2, .85)])
        self.drive(svc, a, b, a)
        f = svc.coach()["focus"]
        self.assertLessEqual(f["best_corners_ms"], f["best_ms"])
        # Each lap has one mistake, so the best corners together make the clean lap.
        self.assertAlmostEqual(f["best_corners_ms"], self.clean.lap_s * 1000, delta=60)
        svc = self.service()
        self.drive(svc, self.clean, self.clean, self.clean)
        f = svc.coach()["focus"]
        self.assertLessEqual(f["best_corners_ms"], f["best_ms"])

    def test_goal_result(self):
        from unittest import mock
        svc = self.service()
        self.assertIsNone(svc.coach()["goal_result"])
        poor = self.drive(svc, self.clean, self.habit)[1]
        with mock.patch("acre.store.time.time", lambda: self.clock):
            svc.set_goal(poor, 5)
        self.clock += 1
        self.assertEqual(svc.coach()["goal_result"], {"laps": 0, "gain_s": None})
        self.drive(svc, self.clean, self.both, self.clean)
        r = svc.coach()["goal_result"]
        self.assertEqual(r["laps"], 3)
        self.assertAlmostEqual(r["gain_s"], self.habit.lap_s - self.clean.lap_s, delta=.03)

    def test_early_braking_counts_in_its_own_corner(self):
        from unittest import mock
        svc = self.service()
        b0, b1 = self.cs[1]
        early = G.Driver(self.pts, [(b0 - 200, b0 + 10, "brake", .5)])
        poor = self.drive(svc, self.clean, early)[1]
        with mock.patch("acre.store.time.time", lambda: self.clock):
            svc.set_goal(poor, 1)
        self.clock += 1
        self.drive(svc, self.clean)
        self.assertAlmostEqual(svc.coach()["goal_result"]["gain_s"], early.lap_s - self.clean.lap_s, delta=.03)

    def test_laps_from_the_first_version(self):
        import base64
        import zlib
        from acre import report
        from acre.recorder import COLUMNS
        svc = self.service()
        ids = self.drive(svc, self.habit, self.habit, self.clean)
        for i in ids:
            d = svc.store.lap_data(i)
            old = zlib.compress(len(d["t"]).to_bytes(4, "little") + b"".join(d[c].tobytes() for c in COLUMNS[:-1]))
            svc.store._w("UPDATE laps SET data=? WHERE id=?", old, i)
        self.assertEqual(svc.coach()["focus"]["laps_used"], 3)
        self.assertEqual(svc._pace(("test_car", "testring", ""))[0], ids[2])
        d = json.loads(report.build(svc))
        self.assertNotIn("analysis_error", d)
        self.assertEqual(len(unpack(base64.b64decode(d["laps"][0]["data"]))), len(COLUMNS) - 1)

    def test_coasting(self):
        svc = self.service()
        b0, b1 = self.cs[1]
        early = G.Driver(self.pts, [(b0 - 200, b0 + 10, "brake", .5)])
        start = next(i for i, a in enumerate(early.a) if a < -2 and early.cum[i] > b0 - 200)
        t0 = early.T[start]

        def lift(f):
            return {**f, "gas": 0.0, "brake": 0.0} if t0 <= f["iCurrentTime"] / 1000 < t0 + .8 else f
        plain, coasting = self.drive(svc, self.clean, early)[1], self.drive(svc, early, edit=lift)[0]
        for against in ("ideal", "best"):
            c = svc.analyse(coasting, against)["corners"][1]
            self.assertEqual(c["fix_kind"], "coast", c)
            self.assertAlmostEqual(c["you"]["coast_s"], .8, delta=.15)
            c = svc.analyse(plain, against)["corners"][1]
            self.assertEqual(c["fix_kind"], "brake", c)


if __name__ == "__main__":
    unittest.main()
