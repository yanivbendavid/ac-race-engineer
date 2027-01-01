"""A pretend game: builds a circuit's files and drives laps with known mistakes."""
import json
import math
import random
import struct
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "app"))
from acre import shm  # noqa: E402

# Polygon corners (x, z, radius): fast and slow, left and right.
SHAPE = [(0, 0, 60), (0, 900, 35), (260, 980, 90), (420, 700, 45), (700, 760, 70),
         (820, 300, 28), (560, 180, 50), (420, -120, 80)]


def circuit(shape=SHAPE, step=2.0):
    pts, n = [], len(shape)
    for i in range(n):
        (px, py, _), (x, y, r), (nx, ny, _) = shape[i - 1], shape[i], shape[(i + 1) % n]
        a, b = math.hypot(px - x, py - y), math.hypot(nx - x, ny - y)
        u, w = ((px - x) / a, (py - y) / a), ((nx - x) / b, (ny - y) / b)
        half = math.acos(max(-1, min(1, u[0] * w[0] + u[1] * w[1]))) / 2
        d = r / math.tan(half)
        p1, p2 = (x + u[0] * d, y + u[1] * d), (x + w[0] * d, y + w[1] * d)
        m = (u[0] + w[0], u[1] + w[1])
        q = r / math.sin(half) / math.hypot(*m)
        c = (x + m[0] * q, y + m[1] * q)
        a1, a2 = math.atan2(p1[1] - c[1], p1[0] - c[0]), math.atan2(p2[1] - c[1], p2[0] - c[0])
        da = (a2 - a1 + math.pi) % (2 * math.pi) - math.pi
        k = max(2, int(abs(da) * r / step))
        pts += [(c[0] + r * math.cos(a1 + da * j / k), c[1] + r * math.sin(a1 + da * j / k)) for j in range(k + 1)]
    # Straights between arcs, starting half-way along the first one.
    out = []
    for p, q in zip(pts, pts[1:] + pts[:1]):
        k = max(1, int(math.dist(p, q) / step))
        out += [(p[0] + (q[0] - p[0]) * j / k, p[1] + (q[1] - p[1]) * j / k) for j in range(k)]
    s = len(out) - 100
    return out[s:] + out[:s]


def write_ai(path, pts):
    path.parent.mkdir(parents=True, exist_ok=True)
    b, s = [struct.pack("<4i", 7, len(pts), 0, 0)], 0.0
    for i, p in enumerate(pts):
        b.append(struct.pack("<4fi", p[0], 0, p[1], s, i))
        s += math.dist(p, pts[(i + 1) % len(pts)])
    b.append(struct.pack("<i", len(pts)))
    b += [struct.pack("<18f", 0, 0, 0, 0, 0, 5.0, 6.0, *[0] * 11)] * len(pts) + [struct.pack("<i", 0)]
    path.write_bytes(b"".join(b))
    return s


def write_game(root, pts=None, track="testring"):
    pts = pts or circuit()
    t = root / "content" / "tracks" / track
    length = write_ai(t / "ai" / "fast_lane.ai", pts)
    (t / "ui").mkdir()
    (t / "ui" / "ui_track.json").write_text('{"name": "Test Ring",\n "length": "%d m", "description": "line\nbreak"}' % length)
    c = root / "content" / "cars" / "test_car" / "ui"
    c.mkdir(parents=True)
    (c / "ui_car.json").write_bytes(b'\xef\xbb\xbf{"name": "Test Car GT"}')
    return pts, length


MU, BRK, POWER = 15.0, 14.0, 330.0


class Driver:
    """Point mass on the line; `early` metres of early braking and `slow` apex factor per stretch."""

    def __init__(self, pts, mistakes=()):
        self.p, n = pts, len(pts)
        self.ds = [math.dist(pts[i], pts[(i + 1) % n]) for i in range(n)]
        self.cum = [0.0]
        for d in self.ds:
            self.cum.append(self.cum[-1] + d)
        L = self.L = self.cum[-1]
        k = []
        for i in range(n):
            a, b, c = pts[i - 4], pts[i], pts[(i + 4) % n]
            area = (b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0])
            k.append(2 * area / (math.dist(a, b) * math.dist(b, c) * math.dist(a, c)))
        self.k = k
        brk, cap = [BRK] * n, [math.sqrt(MU / max(abs(x), 1e-6)) for x in k]
        cap = [min(80, c) for c in cap]
        for a, b, kind, f in mistakes:
            for i in range(n):
                if a <= self.cum[i] <= b:
                    if kind == "brake":
                        brk[i] *= f
                    else:
                        cap[i] *= f
        v = cap[:]
        el = lambda i, u: math.sqrt(max(.03, 1 - min(1, u * u * abs(k[i]) / MU) ** 2))
        for i in list(range(n)) * 2:
            acc = min(9, POWER / max(v[i], 8)) - .0006 * v[i] ** 2
            v[(i + 1) % n] = min(v[(i + 1) % n], math.sqrt(v[i] ** 2 + 2 * acc * el(i, v[i]) * self.ds[i]))
        for i in list(range(n - 1, -1, -1)) * 2:
            u = v[(i + 1) % n]
            v[i] = min(v[i], math.sqrt(u * u + 2 * brk[i] * el(i, u) * self.ds[i]))
        self.v = v
        self.a = [(v[(i + 1) % n] ** 2 - v[i] ** 2) / 2 / self.ds[i] for i in range(n)]
        self.T = [0.0]
        for i in range(n):
            self.T.append(self.T[-1] + self.ds[i] / v[i])
        self.lap_s = self.T[-1]

    def frames(self, laps_done, last_ms, hz=60, seed=1, **over):
        import bisect
        rnd, n = random.Random(seed), len(self.p)
        t = rnd.random() / hz
        while t < self.lap_s:
            i = min(n - 1, bisect.bisect_right(self.T, t) - 1)
            f = (t - self.T[i]) / (self.T[i + 1] - self.T[i])
            p, q = self.p[i], self.p[(i + 1) % n]
            v, a = self.v[i], self.a[i]
            hold = POWER / max(v, 8) - .0006 * v * v
            yield dict(status=2, session=3, completedLaps=laps_done, currentSectorIndex=min(2, int(3 * t / self.lap_s)), iLastTime=last_ms,
                       iCurrentTime=int(t * 1000), normalizedCarPosition=(self.cum[i] + f * self.ds[i]) / self.L,
                       x=p[0] + (q[0] - p[0]) * f, z=p[1] + (q[1] - p[1]) * f, speedKmh=v * 3.6,
                       gas=1.0 if a > .8 * min(9, hold) else (.4 if a > -2 else 0.0),
                       brake=min(1, -a / BRK) if a < -2 else 0.0,
                       lat=v * v * self.k[i] / 9.81 + rnd.gauss(0, .02), lon=a / 9.81 + rnd.gauss(0, .02)) | over
            t += 1 / hz


def to_blocks(d, packet, car="test_car", track="testring", layout=""):
    """The exact bytes the game would publish."""
    p, g, s = shm.Physics(), shm.Graphics(), shm.Static()
    p.packetId = g.packetId = packet
    p.gas, p.brake, p.speedKmh, p.gear = d["gas"], d["brake"], d["speedKmh"], 4
    p.accG[0], p.accG[2] = d["lat"], d["lon"]
    p.fuel = d.get("fuel", 0)
    for k, a in (("tyre_c", p.tyreCoreTemperature), ("tyre_psi", p.wheelsPressure)):
        for i, v in enumerate(d.get(k, ())):
            a[i] = v
    p.airTemp, p.roadTemp = d.get("air", 0), d.get("road", 0)
    p.numberOfTyresOut = d.get("tyres_out", 0)
    for k in ("status", "session", "completedLaps", "currentSectorIndex", "iLastTime", "iCurrentTime", "normalizedCarPosition"):
        setattr(g, k, d[k])
    g.isInPit = d.get("pit", 0)
    g.carCoordinates[0], g.carCoordinates[2] = d["x"], d["z"]
    for fld, val in (("carModel", car), ("track", track), ("trackConfiguration", layout)):
        a = getattr(s, fld)
        for i, ch in enumerate(val):
            a[i] = ord(ch)
    return bytes(p), bytes(g), bytes(s)


def frame(d, packet=1, **kw):
    p, g, s = to_blocks(d, packet, **kw)
    return shm.to_frame(shm.Physics.from_buffer_copy(p), shm.Graphics.from_buffer_copy(g),
                        shm.Static.from_buffer_copy(s))


def cm_session(path, times, car="test_car", track="testring", layout="", cuts=(), online=False):
    path.parent.mkdir(parents=True, exist_ok=True)
    me = 1 if online else 0
    players = [{"name": "Me", "car": car}]
    if online:
        players.insert(0, {"name": "Rival", "car": "other"})
    laps = [{"lap": i, "car": me, "sectors": [t // 2, t - t // 2], "time": t, "cuts": int(i in cuts), "tyre": "SM"}
            for i, t in enumerate(times)] + [{"lap": 0, "car": 1 - me, "sectors": [], "time": 1000, "cuts": 0}]
    ini = f"[RACE]\nTRACK={track}\nCONFIG_TRACK={layout}\n[REMOTE]\nACTIVE={int(online)}\nNAME=Me\n"
    path.write_text(json.dumps({"track": track, "players": players, "sessions": [
        {"name": "Practice", "type": 1, "laps": laps}], "__raceIni": ini}))
