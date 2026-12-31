"""Serves made-up laps, for working on the phone app without the game.

  python3 tests/demo_server.py [--code 123456] [--port 9680] [--line line.csv --name Monza]
A line file holds one x,z pair in metres per row.
"""
import argparse
import math
import tempfile
import threading
import time
from datetime import datetime, timedelta
from pathlib import Path

import sim_game as G
from acre import cm, content, server
from acre.analysis import Line, find_corners
from acre.recorder import Recorder
from acre.service import Service
from acre.store import Store

ap = argparse.ArgumentParser()
ap.add_argument("--code")
ap.add_argument("--port", type=int, default=server.PORT)
ap.add_argument("--line")
ap.add_argument("--name", default="Test Ring")
ap.add_argument("--car", default="Test Car GT")
ap.add_argument("--corners", default="", help="corner names in order, separated by commas")
a = ap.parse_args()

pts = G.circuit()
if a.line:
    rows = [tuple(map(float, r.split(",")[:2])) for r in open(a.line) if r[0] not in "#x"]
    pts = []
    for p, q in zip(rows, rows[1:] + rows[:1]):
        k = max(1, round(math.dist(p, q) / 2))
        if math.dist(p, q) > .5:
            pts += [(p[0] + (q[0] - p[0]) * j / k, p[1] + (q[1] - p[1]) * j / k) for j in range(k)]
root = Path(tempfile.mkdtemp(prefix="acre-demo-"))
G.write_game(root, pts)
(root / "content/tracks/testring/ui/ui_track.json").write_text('{"name": "%s"}' % a.name)
(root / "content/cars/test_car/ui/ui_car.json").write_text('{"name": "%s"}' % a.car)
line = Line(pts)
cs = [(x * line.ds, y * line.ds) for x, y, _ in find_corners(line, 0)]
names = [n for n in a.corners.split(",") if n]
if names:
    d = root / "content/tracks/testring/data"
    d.mkdir()
    d.joinpath("sections.ini").write_text("".join(
        f"[SECTION_{i}]\nIN={x / line.length}\nOUT={y / line.length}\nTEXT={n}\n" for i, ((x, y), n) in enumerate(zip(cs, names))))
slip = [(cs[1][0], cs[1][1], "apex", .95), (cs[-2][0] - 200, cs[-2][0] + 10, "brake", .75),
        (cs[-1][0] - 200, cs[-1][0] + 10, "brake", .8), (cs[0][0], cs[0][1], "apex", .92)]
store = Store(root / "laps.db")
rec = Recorder(store.add_lap)
last, times = 0, []
for i, bad in enumerate((slip, slip[:3], slip[:2], slip, slip[:1])):
    drv = G.Driver([(line.x[k] - line.ty[k] * w, line.y[k] + line.tx[k] * w) for k in range(line.n)
                    for w in [1.6 * math.sin(2 * math.pi * 11 * k / line.n + i) * math.sin(2 * math.pi * 3 * k / line.n)]], bad)
    for f in drv.frames(i, last, seed=i):
        f["tyres_out"] = 4 if i == 1 and 40000 < f["iCurrentTime"] < 41000 else 0
        rec.feed(G.frame(f))
    last = round(drv.lap_s * 1000)
    times.append(last)
# A second car, with the same laps a little slower.
d = root / "content/cars/porsche/ui"
d.mkdir(parents=True)
d.joinpath("ui_car.json").write_text('{"name": "Porsche 911 GT3 Cup"}')
for l in list(reversed(store.laps())):
    store._w("INSERT INTO laps(car,track,layout,session,started,time_ms,cuts,samples,data) VALUES('porsche',?,?,?,?,?,?,?,?)",
             l["track"], l["layout"], l["session"], l["started"] - 4e5, l["time_ms"] + 700, l["cuts"], l["samples"], store.lap_blob(l["id"]))
now = datetime.now().replace(minute=15, second=0)
for i in range(9, 0, -1):
    G.cm_session(root / "Sessions" / ((now - timedelta(days=3 * i)).strftime("%y%m%d-%H%M%S") + ".json"),
                 [times[2] + 120 * i + 90 * (i % 3) + 1500, times[2] + 120 * i + 90 * (i % 3)])
G.cm_session(root / "Sessions" / (now.strftime("%y%m%d-%H%M%S") + ".json"), times[:4], cuts=(1,))
pair = server.Pairing()
if a.code:
    pair.new = lambda: setattr(pair, "code", a.code) or setattr(pair, "tries", 0)
    pair.new()
print("Pairing code", pair.code, "port", a.port, flush=True)
threading.Thread(target=server.discovery, args=(a.port, threading.Event()), daemon=True).start()
svc = Service(store, content.Content(root), cm.Sessions(root / "Sessions"), rec)
live = Recorder(lambda lap: None)


def keep_driving():
    drv, n = G.Driver(pts, slip), 0
    while True:
        t0 = time.time()
        for f in drv.frames(n, times[0]):
            time.sleep(max(0, t0 + f["iCurrentTime"] / 1000 - time.time()))
            live.feed(G.frame(f))
        n += 1


threading.Thread(target=keep_driving, daemon=True).start()
svc.recorder = live
server.Server(("0.0.0.0", a.port), server.make_handler(svc, store, pair)).serve_forever()
