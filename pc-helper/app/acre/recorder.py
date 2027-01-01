"""Turns a stream of frames into complete laps."""
import array
import time
import zlib
from dataclasses import dataclass, field

from .shm import LIVE, REPLAY, OFF

COLUMNS = ("t", "x", "z", "pos", "v", "gas", "brake", "steer", "gear", "lat", "lon",
           "sector")  # added in 0.2.0: always add columns at the end


@dataclass
class Lap:
    car: str
    track: str
    layout: str
    session: int
    started: float
    time_ms: int = 0
    cuts: int = 0
    first: object = None   # frames
    last: object = None
    sums: list = field(default_factory=lambda: [0.0] * 8)
    data: dict = field(default_factory=lambda: {c: array.array("f") for c in COLUMNS})

    def __len__(self):
        return len(self.data["t"])

    def add(self, f):
        for c, v in zip(COLUMNS, (f.t_ms / 1000, f.x, f.z, f.pos, f.speed, f.gas, f.brake,
                                  f.steer, f.gear, f.lat_g, f.lon_g, f.sector)):
            self.data[c].append(v)
        self.first, self.last = self.first or f, f
        for i, v in enumerate((*f.tyre_c, *f.tyre_psi)):
            self.sums[i] += v

    def state(self):
        """The car over the lap. None stands for what the game doesn't publish."""
        n, a, b = max(1, len(self)), self.first, self.last
        mean = [round(s / n, 1) for s in self.sums]
        used = a.fuel - b.fuel if a else 0
        return {"fuel_used": round(used, 2) if used > .01 else None,
                "tyre_c": mean[:4] if any(mean[:4]) else None, "tyre_psi": mean[4:] if any(mean[4:]) else None,
                "air_c": round(b.air_c) if b and b.road_c else None, "road_c": round(b.road_c) if b and b.road_c else None}


def pack(data):
    n = len(data["t"])
    raw = n.to_bytes(4, "little") + b"".join(data[c].tobytes() for c in COLUMNS)
    return zlib.compress(raw, 6)


def unpack(blob):
    raw = zlib.decompress(blob)
    n = int.from_bytes(raw[:4], "little")
    out = {}
    stored = (len(raw) - 4) // (n * 4) if n else len(COLUMNS)
    for i, c in enumerate(COLUMNS[:stored]):
        a = array.array("f")
        a.frombytes(raw[4 + i * n * 4:4 + (i + 1) * n * 4])
        out[c] = a
    return out


class Recorder:
    MAX_START_MS = 1500
    MAX_GAP_MS = 1000
    WAIT_FRAMES = 60

    def __init__(self, on_lap, on_skip=lambda reason: None, clock=time.time):
        self.on_lap, self.on_skip, self.clock = on_lap, on_skip, clock
        self.key = None
        self.live = None
        self._reset()
        self.pending = None

    def _reset(self):
        self.lap = None
        self.prev = None
        self.bad = None
        self.off = False

    def feed(self, f):
        self.live = f
        if f.status == REPLAY or f.status == OFF:
            self._flush()
            self._reset()
            return
        if f.status != LIVE:
            return
        key = (f.car, f.track, f.layout, f.session)
        if key != self.key:
            self._flush()
            self._reset()
            self.key = key
        if self.pending:
            self._settle(f)
        p = self.prev
        if p is not None:
            if f.laps < p.laps:
                self._reset()
            elif f.laps > p.laps:
                self._finish(f)
            elif f.t_ms < p.t_ms:
                self._reset()  # session or lap restarted
        if self.lap is None:
            self.lap = Lap(f.car, f.track, f.layout, f.session, self.clock())
            self.bad = None if f.t_ms <= self.MAX_START_MS else "started part-way round"
        p = self.prev
        if p is not None and len(self.lap):
            dt = (f.t_ms - p.t_ms) / 1000
            if dt <= 0:
                self.prev = f
                return
            moved = ((f.x - p.x) ** 2 + (f.z - p.z) ** 2) ** .5
            if moved > max(f.speed, p.speed) * dt * 2 + 15:
                self.bad = "car was moved"
            elif dt * 1000 > self.MAX_GAP_MS:
                self.bad = "gap in the data"
        if f.in_pit:
            self.bad = "drove through the pits"
        off = f.tyres_out >= 4
        if off and not self.off:
            self.lap.cuts += 1
        self.off = off
        self.lap.add(f)
        self.prev = f

    def _finish(self, f):
        lap, bad = self.lap, self.bad
        self._reset()
        if lap is None or not len(lap):
            return
        if bad:
            self.on_skip(bad)
            return
        self.pending = [lap, 0]
        self._settle(f)

    def _settle(self, f):
        """The game may publish the official lap time a few frames late."""
        lap = self.pending[0]
        end = lap.data["t"][-1] * 1000
        if -50 <= f.last_ms - end < 400:
            lap.time_ms = f.last_ms
        else:
            self.pending[1] += 1
            if self.pending[1] < self.WAIT_FRAMES:
                return
            lap.time_ms = round(end)
        self.pending = None
        self.on_lap(lap)

    def _flush(self):
        if self.pending:
            lap = self.pending[0]
            lap.time_ms = round(lap.data["t"][-1] * 1000)
            self.pending = None
            self.on_lap(lap)
