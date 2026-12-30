"""Compares a recorded lap with the ideal line.

The game's ideal line gives the path but not a speed that suits your car. The
speed is therefore estimated: we measure the cornering, braking and
acceleration your own laps reached in this car, then drive the ideal line at
those limits everywhere.
"""
import bisect
import math

G = 9.81
STEP_M = 3.0
BIN = 5.0   # m/s per grip bin
BINS = 26


class AnalysisError(Exception):
    pass


def _hann(w):
    k = [math.sin(math.pi * (i + 1) / (w + 1)) ** 2 for i in range(w)]
    s = sum(k)
    return [x / s for x in k]


def smooth_loop(a, w):
    k, h, n = _hann(w), w // 2, len(a)
    return [sum(k[j] * a[(i + j - h) % n] for j in range(w)) for i in range(n)]


def smooth_open(a, w):
    k, h, n = _hann(w), w // 2, len(a)
    return [sum(k[j] * a[min(n - 1, max(0, i + j - h))] for j in range(w)) for i in range(n)]


class Line:
    """The ideal line as evenly spaced stations around a closed lap."""

    def __init__(self, points, left=None, right=None):
        if len(points) < 20:
            raise AnalysisError("The ideal line is too short.")
        if math.dist(points[0], points[-1]) > 60:
            raise AnalysisError("Point-to-point tracks aren't supported yet.")
        keep = [i for i in range(len(points)) if i == 0 or math.dist(points[i], points[i - 1]) > 1e-3]
        p = [points[i] for i in keep]
        cum = [0.0]
        for a, b in zip(p, p[1:] + p[:1]):
            cum.append(cum[-1] + math.dist(a, b))
        self.length = cum[-1]
        self.n = n = max(50, round(self.length / STEP_M))
        self.ds = ds = self.length / n

        def at(vals):
            out, j = [], 0
            for i in range(n):
                s = i * ds
                while cum[j + 1] < s:
                    j += 1
                f = (s - cum[j]) / ((cum[j + 1] - cum[j]) or 1)
                out.append(vals[j] + (vals[(j + 1) % len(vals)] - vals[j]) * f)
            return out
        self.x = smooth_loop(at([q[0] for q in p]), 5)
        self.y = smooth_loop(at([q[1] for q in p]), 5)
        self.left = at([left[i] for i in keep]) if left else None
        self.right = at([right[i] for i in keep]) if right else None
        tx, ty, k = [], [], []
        for i in range(n):
            x0, x1, x2 = self.x[i - 1], self.x[i], self.x[(i + 1) % n]
            y0, y1, y2 = self.y[i - 1], self.y[i], self.y[(i + 1) % n]
            dx, dy = (x2 - x0) / 2 / ds, (y2 - y0) / 2 / ds
            ddx, ddy = (x2 - 2 * x1 + x0) / ds ** 2, (y2 - 2 * y1 + y0) / ds ** 2
            m = math.hypot(dx, dy) or 1e-9
            tx.append(dx / m)
            ty.append(dy / m)
            k.append((dx * ddy - dy * ddx) / m ** 3)
        self.tx, self.ty = tx, ty
        self.k = smooth_loop(k, 9)

    def project(self, xs, ys, start):
        """Distance along the line (unwrapped, never going back) and offset."""
        n, ds = self.n, self.ds
        best = min(range(n), key=lambda i: (self.x[i] - xs[0]) ** 2 + (self.y[i] - ys[0]) ** 2)
        s_out, off, i, top = [], [], best, None
        for x, y in zip(xs, ys):
            lo, hi = i - 4, i + 30
            d = lambda j: (self.x[j % n] - x) ** 2 + (self.y[j % n] - y) ** 2
            i = min(range(lo, hi), key=d)
            if d(i) > 60 ** 2:
                raise AnalysisError("The lap leaves the ideal line by more than 60 m.")
            j = i % n
            rx, ry = x - self.x[j], y - self.y[j]
            s = i * ds + max(-ds, min(ds, rx * self.tx[j] + ry * self.ty[j]))
            top = s if top is None else max(top, s)
            s_out.append(top)
            off.append(rx * -self.ty[j] + ry * self.tx[j])
        return s_out, off


def _interp(xs, ys, q):
    j = bisect.bisect_right(xs, q) - 1
    if j < 0:
        return ys[0]
    if j >= len(xs) - 1:
        return ys[-1]
    w = xs[j + 1] - xs[j]
    return ys[j] + (ys[j + 1] - ys[j]) * ((q - xs[j]) / w if w > 0 else 0)


class LapTrace:
    """A lap resampled onto the line's stations, in driving order."""

    def __init__(self, line, data, time_ms):
        t = list(data["t"])
        if len(t) < 50:
            raise AnalysisError("The lap has too few samples.")
        s, off = line.project(data["x"], data["z"], data["pos"][0])
        # Put the start line where the car was at t = 0.
        s0 = s[0] - data["v"][0] * max(0.0, t[0])
        end = s0 + line.length
        if s[-1] < end - 80:
            raise AnalysisError("The lap doesn't cover the whole track.")
        T = time_ms / 1000
        S, idx = [s0], [0]
        ts = [0.0]
        for i in range(len(s)):
            if S[-1] + 1e-3 < s[i] < end and ts[-1] < t[i] < T:
                S.append(s[i])
                ts.append(t[i])
                idx.append(i)
        S.append(end)
        ts.append(T)
        idx.append(idx[-1])
        n, ds = line.n, line.ds
        self.k0 = math.ceil(s0 / ds)
        q = [min(end, (self.k0 + i) * ds) for i in range(n)]
        col = lambda c: [_interp(S, c, u) for u in q]
        pick = lambda c: col([c[i] for i in idx])
        self.time_ms = time_ms
        self.t = col(ts) + [T]
        self.v = pick(data["v"])
        self.gas = pick(data["gas"])
        self.brake = pick(data["brake"])
        self.off = pick(off)
        self.gear = [round(g) for g in pick(data["gear"])]
        # Stations where the game moved on to the next timing sector.
        sec = data.get("sector") or ()
        self.sectors = [round((s[i] - s0) / ds) for i in range(1, len(sec))
                        if sec[i] == sec[i - 1] + 1 and s0 < s[i] < end]


def _pct(a, p):
    a = sorted(a)
    return a[min(len(a) - 1, int(p * len(a)))]


class Grip:
    """What the car has been shown to do, by speed (m/s²)."""

    def __init__(self, laps):
        lat, brk, acc = ([[] for _ in range(BINS)] for _ in range(3))
        self.vmax = 0.0
        for d in laps:
            la, lo = smooth_open(list(d["lat"]), 7), smooth_open(list(d["lon"]), 7)
            for v, a, b, gas, br in zip(d["v"], la, lo, d["gas"], d["brake"]):
                i = min(BINS - 1, int(v / BIN))
                self.vmax = max(self.vmax, v)
                lat[i].append(abs(a) * G)
                if br > .3 and b < 0:
                    brk[i].append(-b * G)
                elif gas > .95 and abs(a) < .5:
                    acc[i].append(b * G)
        self.lat = self._rising(lat, .97, 8.0)
        self.brk = self._rising(brk, .90, 8.0)
        known = [(i, max(.05, _pct(a, .7))) for i, a in enumerate(acc) if len(a) >= 5]
        if not known:
            raise AnalysisError("Not enough full-throttle driving to estimate the car.")
        xs, ys = [k[0] for k in known], [k[1] for k in known]
        self.acc = [_interp(xs, ys, i) for i in range(BINS)]

    @staticmethod
    def _rising(bins, p, floor):
        """Downforce only adds grip, so a faster bin never has less."""
        vals = [_pct(b, p) if len(b) >= 5 else None for b in bins]
        first = next((v for v in vals if v), floor)
        out, top = [], first
        for v in vals:
            top = max(top, v or 0)
            out.append(top)
        return out

    @staticmethod
    def at(tab, v):
        f = max(0.0, v / BIN - .5)
        i = min(BINS - 2, int(f))
        return tab[i] + (tab[i + 1] - tab[i]) * min(1.0, f - i)


def drive(line, grip, scale=1.0):
    """Fastest speed at every station within the grip limits."""
    n, ds, at = line.n, line.ds, Grip.at
    lat = [x * scale for x in grip.lat]
    brk = [x * scale for x in grip.brk]
    a = [abs(k) for k in line.k]
    cap = grip.vmax * (1 + (scale - 1) * .3)
    v = []
    for k in a:
        u = cap
        if k > 1e-5:
            for _ in range(12):
                u = min(cap, .5 * (u + math.sqrt(at(lat, u) / k)))
        v.append(u)
    left = lambda i, u: math.sqrt(max(.03, 1 - min(1.0, u * u * a[i] / at(lat, u)) ** 2))
    lo = v.index(min(v))
    for j in range(lo, lo + n):
        i, u = j % n, v[j % n]
        nxt = math.sqrt(u * u + 2 * at(grip.acc, u) * left(i, u) * ds)
        if nxt < v[(i + 1) % n]:
            v[(i + 1) % n] = nxt
    for j in range(lo + n, lo, -1):
        i, u = (j - 1) % n, v[j % n]
        prv = math.sqrt(u * u + 2 * at(brk, u) * left(i, u) * ds)
        if prv < v[i]:
            v[i] = prv
    return v


class Ideal:
    """The estimate, held within a believable distance of your best lap."""
    QUICKEST, SLOWEST = .955, .995

    def __init__(self, line, grip, best_ms):
        best = best_ms / 1000
        lap = lambda v: sum(line.ds / u for u in v)
        v = drive(line, grip)
        T = lap(v)
        self.adjusted = not best * self.QUICKEST <= T <= best * self.SLOWEST
        self.scale = 1.0
        if self.adjusted:
            goal = best * (self.QUICKEST if T < best * self.QUICKEST else self.SLOWEST)
            lo, hi = .4, 2.5
            for _ in range(14):
                mid = (lo + hi) / 2
                v = drive(line, grip, mid)
                if lap(v) > goal:
                    lo = mid
                else:
                    hi = mid
            self.scale = hi
            v = drive(line, grip, hi)
            if abs(lap(v) - goal) > best * .02:
                raise AnalysisError("This track's ideal line doesn't match the laps driven on it.")
        self.v = v
        n, at = line.n, Grip.at
        acc = [(v[(i + 1) % n] ** 2 - v[i] ** 2) / 2 / line.ds for i in range(n)]
        self.brake = [min(1.0, max(0.0, -x / at(grip.brk, u) / self.scale)) if x < -1.5 else 0.0
                      for x, u in zip(acc, v)]
        self.gas = [0.0 if b else min(1.0, max(0.0, (x + .6) / (at(grip.acc, u) + .6)))
                    for x, u, b in zip(acc, v, self.brake)]
        # At top speed the car no longer accelerates, but the throttle is still flat.
        cap = max(v)
        self.gas = [1.0 if g > .9 or (u > cap * .995 and not b) else g
                    for g, u, b in zip(self.gas, v, self.brake)]

    def trace(self, line, k0):
        """The same shape as LapTrace, starting from the same station."""
        o = object.__new__(LapTrace)
        n = line.n
        o.k0 = k0
        roll = lambda a: [a[(k0 + i) % n] for i in range(n)]
        o.v, o.gas, o.brake = roll(self.v), roll(self.gas), roll(self.brake)
        o.off, o.gear = [0.0] * n, None
        t = [0.0]
        for u in o.v:
            t.append(t[-1] + line.ds / u)
        o.t, o.time_ms = t, round(t[-1] * 1000)
        return o


# ---- corners ---------------------------------------------------------------

def find_corners(line, k0, sections=()):
    """[(first, last, name)] station ranges in driving order from station k0."""
    n, ds = line.n, line.ds
    k = [line.k[(k0 + i) % n] for i in range(n)]
    turning = [i for i in range(n) if abs(k[i]) > 1 / 400]
    runs, gap = [], 55 / ds
    for i in turning:
        if runs and i - runs[-1][1] <= gap:
            runs[-1][1] = i
        else:
            runs.append([i, i])
    runs = [r for r in runs
            if sum(abs(k[i]) for i in range(r[0], r[1] + 1)) * ds > math.radians(14)]
    out = []
    for a, b in runs:
        apex = max(range(a, b + 1), key=lambda i: abs(k[i]))
        frac = apex / n
        name = next((s[2] for s in sections
                     if (s[0] <= frac <= s[1] if s[0] < s[1] else frac >= s[0] or frac <= s[1])), None)
        if name and out and out[-1][2] == name:
            out[-1] = (out[-1][0], b, name)
        else:
            out.append((a, b, name))
    return [(a, b, name or f"Turn {i + 1}") for i, (a, b, name) in enumerate(out)]


def _brake_event(tr, lo, hi):
    """Start of the braking that sheds the most speed in stations lo..hi."""
    events, i = [], lo
    while i < hi:
        if tr.brake[i] > .1:
            j = i
            while j < hi and (tr.brake[j] > .1 or max(tr.brake[j:j + 4], default=0) > .1):
                j += 1
            events.append((tr.v[i] - min(tr.v[i:j + 1]), i, j))
            i = j
        i += 1
    big = max(events, default=None)
    return (big[1], big[2]) if big and big[0] > 2 else None


def _measure(tr, prev_end, a, b, stop, ds):
    n = len(tr.v)
    apex = min(range(a, min(b, n - 1) + 1), key=lambda i: tr.v[i])
    ev = _brake_event(tr, prev_end, apex + 1)
    full = next((i for i in range(apex, stop) if min(tr.gas[i:min(n, i + 5)]) >= .9), None)
    return {
        "apex": apex, "min_kmh": tr.v[apex] * 3.6, "brake": ev[0] if ev else None,
        "peak_brake": max(tr.brake[ev[0]:ev[1] + 1]) if ev else 0.0,
        "entry_kmh": tr.v[ev[0]] * 3.6 if ev else None, "throttle": full,
        "offset_m": tr.off[apex]}


KEEP_S = .03
COAST_S = .25


def _coast(tr, a, b):
    """Seconds spent on neither pedal between two stations."""
    return sum(tr.t[i + 1] - tr.t[i] for i in range(a, b) if tr.gas[i] < .05 and tr.brake[i] < .05)


def _fix(me, ref, entry, exit_, ds, before=0.0, after=0.0):
    """One change, taken from whichever half of the corner costs more.

    before, after: extra seconds of coasting before the brakes and after them.
    """
    if entry + exit_ < KEEP_S:
        return "keep", "Keep this"
    brake = (ref["brake"] - me["brake"]) * ds if me["brake"] is not None and ref["brake"] is not None else 0
    slow = ref["min_kmh"] - me["min_kmh"]
    late = (me["throttle"] - ref["throttle"]) * ds if me["throttle"] and ref["throttle"] else 0
    if me["brake"] is not None and ref["brake"] is None and entry > KEEP_S:
        return "brake", "Take this without braking"
    ins = []
    if before >= COAST_S:
        ins.append(("coast", f"Stay flat to the braking point, the car coasts for {before:.1f} s"))
    if brake >= 6:
        ins.append(("brake", f"Brake {brake:.0f} m later"))
    if slow >= 2:
        ins.append(("apex", f"Carry {slow:.0f} km/h more at the apex"))
    if brake <= -6 and slow > -2:
        ins.append(("brake", f"Brake {-brake:.0f} m earlier"))
    if ref["peak_brake"] - me["peak_brake"] >= .12:
        ins.append(("brake", "Press the brake harder"))
    outs = [("throttle", f"Full throttle {late:.0f} m earlier")] if late >= 6 else []
    if slow >= 2:
        outs.append(("apex", f"Carry {slow:.0f} km/h more at the apex"))
    if after >= COAST_S:
        (outs if exit_ > entry else ins).append(("coast", f"Shorten the coast after braking by {after:.1f} s"))
    order = outs + ins if exit_ > entry else ins + outs
    if order:
        return order[0]
    wide = abs(me["offset_m"] - ref["offset_m"])
    if wide >= 1:
        return "line", f"Move {wide:.0f} m closer to the line at the apex"
    if exit_ > entry:
        return "throttle", "Squeeze the throttle a little sooner"
    return "apex", "Carry a little more speed into the corner"


def compare(line, me, ref, sections=()):
    n, ds = line.n, line.ds
    delta = [a - b for a, b in zip(me.t, ref.t)]
    found = find_corners(line, me.k0, sections)
    if not found:
        raise AnalysisError("No corners were found on this track.")
    ms, prev = [], 0
    for i, (a, b, name) in enumerate(found):
        stop = found[i + 1][0] if i + 1 < len(found) else n
        ms.append((_measure(me, prev, a, b, stop, ds), _measure(ref, prev, a, b, stop, ds)))
        prev = b
    # Zones meet just before whoever slows down first, so they add up to the lap.
    cuts = [0]
    for i in range(1, len(found)):
        starts = []
        for tr, m in zip((me, ref), ms[i]):
            j = found[i][0] if m["brake"] is None else min(m["brake"], found[i][0])
            while j > found[i - 1][1] and tr.gas[j - 1] < .05:   # back to where the driver lifted
                j -= 1
            starts.append(j)
        cuts.append(max(found[i - 1][1], min(starts) - round(15 / ds)))
    cuts.append(n)
    dist = lambda i: None if i is None else round(i * ds)
    corners = []
    for i, (a, b, name) in enumerate(found):
        m, r = ms[i]
        z0, z1 = cuts[i], cuts[i + 1]
        mid = min(max(r["apex"], z0), z1)
        entry, exit_ = delta[mid] - delta[z0], delta[z1] - delta[mid]
        coast = []
        for tr, q in ((me, m), (ref, r)):
            on = z0 if q["brake"] is None else min(max(q["brake"], z0), z1)
            coast.append((_coast(tr, z0, on), _coast(tr, on, z1)))
        kind, text = _fix(m, r, entry, exit_, ds, coast[0][0] - coast[1][0], coast[0][1] - coast[1][1])
        side = lambda q, c: {"coast_s": round(sum(c), 2), "brake_m": dist(q["brake"]), "peak_brake": round(q["peak_brake"], 2),
                          "min_kmh": round(q["min_kmh"]), "full_throttle_m": dist(q["throttle"]),
                          "entry_kmh": q["entry_kmh"] and round(q["entry_kmh"]),
                          "apex_m": dist(q["apex"]), "offset_m": round(q["offset_m"], 1)}
        corners.append({"index": i, "name": name, "from_m": dist(z0), "to_m": dist(z1),
                        "loss_s": round(entry + exit_, 3), "entry_loss_s": round(entry, 3),
                        "exit_loss_s": round(exit_, 3), "fix_kind": kind, "fix": text,
                        "you": side(m, coast[0]), "reference": side(r, coast[1])})
    return delta, corners, cuts


def sector_losses(me, delta):
    if not me.sectors:
        return []
    cuts = [0, *me.sectors, len(delta) - 1]
    return [round(delta[b] - delta[a], 3) for a, b in zip(cuts, cuts[1:])]


def report(line, me, ref, sections=()):
    delta, corners, _ = compare(line, me, ref, sections)
    n, k0 = line.n, me.k0
    r1 = lambda a, d=1: [round(x, d) for x in a]
    ix = [(k0 + i) % n for i in range(n)]
    at = lambda o: ([line.x[j] - line.ty[j] * q for j, q in zip(ix, o)],
                    [line.y[j] + line.tx[j] * q for j, q in zip(ix, o)])
    side = lambda tr: {"time_ms": tr.time_ms, "x": r1(at(tr.off)[0]), "y": r1(at(tr.off)[1]),
                       "kmh": r1([v * 3.6 for v in tr.v]), "gas": r1(tr.gas, 2), "brake": r1(tr.brake, 2)}
    return {
        "length_m": round(line.length), "step_m": line.ds, "delta_s": r1(delta, 3),
        "gap_s": round(delta[-1], 3), "you": side(me), "reference": side(ref),
        "width": {"left": r1([line.left[j] for j in ix]), "right": r1([line.right[j] for j in ix])}
        if line.left else None,
        "sectors": sector_losses(me, delta), "corners": corners,
        "ranked": [c["index"] for c in sorted(corners, key=lambda c: -c["loss_s"])]}


# ---- several laps ----------------------------------------------------------

def _median(a):
    a = sorted(a)
    m = len(a) // 2
    return a[m] if len(a) % 2 else (a[m - 1] + a[m]) / 2


class LapSet:
    """Laps of one car and track, cut into the same corner zones."""

    def __init__(self, line, ideal, traces, sections=()):
        """traces: {lap id: LapTrace}, the lap to take the corners from first."""
        self.corners, self.times, cuts, base = {}, {}, {}, None
        n = line.n
        for i, tr in traces.items():
            _, corners, cut = compare(line, tr, ideal.trace(line, tr.k0), sections)
            names = [c["name"] for c in corners]
            if base is None:
                base, self.names = tr.k0, names
            if names != self.names:
                continue
            shift = (tr.k0 - base + n // 2) % n - n // 2
            self.corners[i], cuts[i] = corners, [c + shift for c in cut]
        # Each zone starts before whoever brakes first, so early braking counts in its own corner.
        self.cuts = [min(c) for c in zip(*cuts.values())]
        for i in self.corners:
            tr = traces[i]
            shift = (tr.k0 - base + n // 2) % n - n // 2
            at = [0.0, *(tr.t[min(n, max(0, c - shift))] for c in self.cuts[1:-1]), tr.t[-1]]
            self.times[i] = [b - a for a, b in zip(at, at[1:])]

    def best_corners_s(self):
        return sum(min(z) for z in zip(*self.times.values()))

    def habits(self, ids, least=.05, top=3):
        """Corners that cost time on a typical lap, the most expensive first."""
        ids = [i for i in ids if i in self.corners]
        out = []
        for k, name in enumerate(self.names):
            loss = {i: self.corners[i][k]["loss_s"] for i in ids}
            hit = [i for i in ids if loss[i] >= least]
            typical = _median(list(loss.values()))
            if typical < least or 2 * len(hit) <= len(ids):
                continue
            kinds = [self.corners[i][k]["fix_kind"] for i in hit]
            kind = max(dict.fromkeys(kinds), key=kinds.count)
            show = min((i for i in hit if self.corners[i][k]["fix_kind"] == kind),
                       key=lambda i: abs(loss[i] - typical))
            out.append({"corner": name, "corner_index": k, "laps": len(hit), "of": len(ids),
                        "typical_loss_s": round(typical, 3), "fix_kind": kind,
                        "fix": self.corners[show][k]["fix"], "lap_id": show})
        return sorted(out, key=lambda h: -h["typical_loss_s"])[:top]
